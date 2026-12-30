package com.voicebox.tts.engine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OnnxValue
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.voicebox.tts.data.model.InstalledModelRecord
import com.voicebox.tts.data.model.RecommendedModelCatalog
import com.voicebox.tts.data.model.VoicePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.util.Random

/**
 * Full end-to-end ONNX Runtime backend for MOSS-TTS-Nano-100M (INT8 shared external data)
 * paired with MOSS-Audio-Tokenizer-Nano-ONNX (48 kHz stereo neural codec).
 */
class MossNanoOnnxBackend(
    override val modelRecord: InstalledModelRecord
) : TtsBackend {

    private data class MossManifest(
        val userPromptPrefixIds: IntArray,
        val userPromptAfterRefIds: IntArray,
        val assistantPromptPrefixIds: IntArray,
        val audioStartId: Int,
        val audioEndId: Int,
        val audioUserSlotId: Int,
        val audioAssistantSlotId: Int,
        val audioPadId: Int,
        val nVq: Int,
        val codebookSize: Int,
        val hiddenSize: Int,
        val maxNewFrames: Int,
        val prefillOutputNames: List<String>,
        val decodeInputNames: List<String>,
        val decodeOutputNames: List<String>,
        val codecSampleRate: Int,
        val codecChannels: Int,
        val codecNumQuantizers: Int,
        val builtinVoices: Map<String, List<IntArray>>
    )

    private data class KvTensor(val shape: LongArray, val data: FloatArray)

    private data class CachedRefCodes(
        val path: String,
        val lastModified: Long,
        val codes: List<IntArray>
    )

    private val mutex = Mutex()
    private var env: OrtEnvironment? = null
    private var manifest: MossManifest? = null
    private var tokenizer: SentencePieceBpeTokenizer? = null
    private var loadedThreads: Int = 2
    private var loadedUseHardwareAccel: Boolean = false
    override var activeExecutionProvider: String = "CPU"

    private var prefillSess: OrtSession? = null
    private var decodeStepSess: OrtSession? = null
    private var localSampledSess: OrtSession? = null
    private var codecDecodeSess: OrtSession? = null
    private var codecEncodeSess: OrtSession? = null

    private var prefillOutIdx: Map<String, Int> = emptyMap()
    private var decodeOutIdx: Map<String, Int> = emptyMap()
    private var localOutIdx: Map<String, Int> = emptyMap()
    private var codecDecodeOutIdx: Map<String, Int> = emptyMap()
    private var codecEncodeOutIdx: Map<String, Int> = emptyMap()

    private var cachedRef: CachedRefCodes? = null

    override suspend fun load(numThreads: Int, useHardwareAccel: Boolean) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (prefillSess != null) return@withLock
            val root = File(modelRecord.localDir)
            require(root.exists()) { "模型目录不存在: ${root.absolutePath}" }

            val missing = REQUIRED_MODEL_FILES.filter { rel ->
                val f = File(root, rel)
                !f.exists() || f.length() <= 0L
            }
            if (missing.isNotEmpty()) {
                val preview = missing.take(3).joinToString("、")
                error(
                    "MOSS-TTS-Nano 缺少 ${missing.size} 个必需文件（$preview）。" +
                        "请前往「模型库 → MOSS-TTS-Nano」点击「补全缺失权重」，会自动跳过已下载文件并仅补全缺失部分。"
                )
            }

            loadedThreads = numThreads.coerceIn(1, 6)
            loadedUseHardwareAccel = useHardwareAccel
            val ortEnv = OrtEnvironment.getEnvironment()
            env = ortEnv

            try {
                manifest = parseManifest(root)
                tokenizer = SentencePieceBpeTokenizer.load(File(root, "tokenizer.model"))

                val (pSess, lmEp) = OrtHardwareAccel.createSession(
                    env = ortEnv,
                    modelPath = File(root, "moss_tts_prefill.onnx").absolutePath,
                    threads = loadedThreads,
                    useHardwareAccel = useHardwareAccel,
                    allowQnnNpu = false,
                    allowNnapi = false,
                    allowXnnpack = true
                )
                prefillSess = pSess

                val (dSess, _) = OrtHardwareAccel.createSession(
                    env = ortEnv,
                    modelPath = File(root, "moss_tts_decode_step.onnx").absolutePath,
                    threads = loadedThreads,
                    useHardwareAccel = useHardwareAccel,
                    allowQnnNpu = false,
                    allowNnapi = false,
                    allowXnnpack = true
                )
                decodeStepSess = dSess

                val (lSess, _) = OrtHardwareAccel.createSession(
                    env = ortEnv,
                    modelPath = File(root, "moss_tts_local_fixed_sampled_frame.onnx").absolutePath,
                    threads = loadedThreads,
                    useHardwareAccel = useHardwareAccel,
                    allowQnnNpu = false,
                    allowNnapi = false,
                    allowXnnpack = true
                )
                localSampledSess = lSess

                val (cSess, codecEp) = OrtHardwareAccel.createSession(
                    env = ortEnv,
                    modelPath = File(root, "codec/moss_audio_tokenizer_decode_full.onnx").absolutePath,
                    threads = loadedThreads,
                    useHardwareAccel = useHardwareAccel,
                    allowQnnNpu = true,
                    allowNnapi = true,
                    allowXnnpack = true
                )
                codecDecodeSess = cSess
                activeExecutionProvider = "Codec:$codecEp / LM:$lmEp"

                prefillOutIdx = indexNames(prefillSess!!.outputNames)
                decodeOutIdx = indexNames(decodeStepSess!!.outputNames)
                localOutIdx = indexNames(localSampledSess!!.outputNames)
                codecDecodeOutIdx = indexNames(codecDecodeSess!!.outputNames)
            } catch (t: Throwable) {
                release()
                throw t
            }
        }
    }

    override suspend fun synthesize(request: TtsSynthesisRequest): SynthesizedAudio = withContext(Dispatchers.IO) {
        mutex.withLock {
            val ortEnv = env ?: error("ONNX 环境未初始化")
            val m = manifest ?: error("MOSS-TTS-Nano 清单尚未加载")
            val tok = tokenizer ?: error("MOSS-TTS-Nano 分词器未就绪")
            val prefill = prefillSess ?: error("Prefill 会话未就绪")
            val decodeStep = decodeStepSess ?: error("Decode 会话未就绪")
            val localSampler = localSampledSess ?: error("LocalSampler 会话未就绪")
            val codecDecode = codecDecodeSess ?: error("CodecDecode 会话未就绪")

            val text = request.text.trim()
            if (text.isEmpty()) return@withLock SynthesizedAudio(FloatArray(0), m.codecSampleRate)

            val promptCodes = resolvePromptAudioCodes(ortEnv, m, request)
            val textTokenIds = tok.encode(text)
            if (textTokenIds.isEmpty()) return@withLock SynthesizedAudio(FloatArray(0), m.codecSampleRate)

            val rowWidth = m.nVq + 1
            val rows = buildVoiceCloneRequestRows(
                userPromptPrefixIds = m.userPromptPrefixIds,
                userPromptAfterRefIds = m.userPromptAfterRefIds,
                assistantPromptPrefixIds = m.assistantPromptPrefixIds,
                audioStartId = m.audioStartId,
                audioEndId = m.audioEndId,
                audioUserSlotId = m.audioUserSlotId,
                audioPadId = m.audioPadId,
                nVq = m.nVq,
                promptAudioCodes = promptCodes,
                textTokenIds = textTokenIds
            )
            val seqLen = rows.size
            val flatPrefillIds = IntArray(seqLen * rowWidth)
            for (r in 0 until seqLen) {
                System.arraycopy(rows[r], 0, flatPrefillIds, r * rowWidth, rowWidth)
            }
            val attnMask = IntArray(seqLen) { 1 }

            var globalHidden: FloatArray
            val pastKv = HashMap<String, KvTensor>()

            val prefillInputs = mutableMapOf<String, OnnxTensor>()
            try {
                prefillInputs["input_ids"] = OnnxTensor.createTensor(
                    ortEnv,
                    IntBuffer.wrap(flatPrefillIds),
                    longArrayOf(1L, seqLen.toLong(), rowWidth.toLong())
                )
                prefillInputs["attention_mask"] = OnnxTensor.createTensor(
                    ortEnv,
                    IntBuffer.wrap(attnMask),
                    longArrayOf(1L, seqLen.toLong())
                )
                prefill.run(prefillInputs).use { res ->
                    val ghVal = res.get(prefillOutIdx.getValue("global_hidden"))
                    globalHidden = extractLastHidden(readTensorFloats(ghVal), m.hiddenSize)
                    for (outName in m.prefillOutputNames.drop(1)) {
                        val idx = prefillOutIdx[outName] ?: continue
                        val tv = res.get(idx)
                        val pastName = outName.replaceFirst("present_", "past_")
                        pastKv[pastName] = KvTensor(tensorShape(tv), readTensorFloats(tv))
                    }
                }
            } finally {
                prefillInputs.values.forEach { runCatching { it.close() } }
            }

            var pastValidLength = seqLen
            val repSeenMask = IntArray(m.nVq * m.codebookSize)
            val rng = Random(42L)
            val maxFrames = (textTokenIds.size * 12 + 80).coerceIn(80, m.maxNewFrames)
            val generatedFrames = ArrayList<IntArray>(maxFrames.coerceAtMost(256))
            val assistantRandomBuf = FloatArray(1)
            val audioRandomBuf = FloatArray(m.nVq)
            val nextRowBuf = IntArray(rowWidth)
            val pastLenBuf = IntArray(1)

            for (step in 0 until maxFrames) {
                assistantRandomBuf[0] = rng.nextFloat().coerceIn(0f, MAX_RANDOM_U)
                for (ch in 0 until m.nVq) {
                    audioRandomBuf[ch] = rng.nextFloat().coerceIn(0f, MAX_RANDOM_U)
                }

                var shouldContinue = 0
                val frame: IntArray
                val localInputs = mutableMapOf<String, OnnxTensor>()
                try {
                    localInputs["global_hidden"] = OnnxTensor.createTensor(
                        ortEnv,
                        FloatBuffer.wrap(globalHidden),
                        longArrayOf(1L, m.hiddenSize.toLong())
                    )
                    localInputs["repetition_seen_mask"] = OnnxTensor.createTensor(
                        ortEnv,
                        IntBuffer.wrap(repSeenMask),
                        longArrayOf(1L, m.nVq.toLong(), m.codebookSize.toLong())
                    )
                    localInputs["assistant_random_u"] = OnnxTensor.createTensor(
                        ortEnv,
                        FloatBuffer.wrap(assistantRandomBuf),
                        longArrayOf(1L)
                    )
                    localInputs["audio_random_u"] = OnnxTensor.createTensor(
                        ortEnv,
                        FloatBuffer.wrap(audioRandomBuf),
                        longArrayOf(1L, m.nVq.toLong())
                    )
                    localSampler.run(localInputs).use { res ->
                        val sc = readTensorInts(res.get(localOutIdx.getValue("should_continue")))
                        shouldContinue = if (sc.isNotEmpty()) sc[0] else 0
                        frame = readTensorInts(res.get(localOutIdx.getValue("frame_token_ids")))
                    }
                } finally {
                    localInputs.values.forEach { runCatching { it.close() } }
                }

                if (shouldContinue == 0 || frame.size < m.nVq) break

                val trimmedFrame = if (frame.size == m.nVq) frame else frame.copyOf(m.nVq)
                for (ch in 0 until m.nVq) {
                    val tokId = trimmedFrame[ch]
                    if (tokId in 0 until m.codebookSize) {
                        repSeenMask[ch * m.codebookSize + tokId] = 1
                    }
                }
                generatedFrames.add(trimmedFrame)
                if (step + 1 >= maxFrames) break

                nextRowBuf[0] = m.audioAssistantSlotId
                for (ch in 0 until m.nVq) {
                    nextRowBuf[ch + 1] = trimmedFrame[ch]
                }
                pastLenBuf[0] = pastValidLength

                val decodeInputs = mutableMapOf<String, OnnxTensor>()
                try {
                    decodeInputs["input_ids"] = OnnxTensor.createTensor(
                        ortEnv,
                        IntBuffer.wrap(nextRowBuf),
                        longArrayOf(1L, 1L, rowWidth.toLong())
                    )
                    decodeInputs["past_valid_lengths"] = OnnxTensor.createTensor(
                        ortEnv,
                        IntBuffer.wrap(pastLenBuf),
                        longArrayOf(1L)
                    )
                    for (inName in m.decodeInputNames.drop(2)) {
                        val kv = pastKv[inName] ?: error("缺少 KV Cache 张量: $inName")
                        decodeInputs[inName] = OnnxTensor.createTensor(
                            ortEnv,
                            FloatBuffer.wrap(kv.data),
                            kv.shape
                        )
                    }
                    decodeStep.run(decodeInputs).use { res ->
                        val ghVal = res.get(decodeOutIdx.getValue("global_hidden"))
                        globalHidden = extractLastHidden(readTensorFloats(ghVal), m.hiddenSize)
                        for (outName in m.decodeOutputNames.drop(1)) {
                            val idx = decodeOutIdx[outName] ?: continue
                            val tv = res.get(idx)
                            val pastName = outName.replaceFirst("present_", "past_")
                            pastKv[pastName] = KvTensor(tensorShape(tv), readTensorFloats(tv))
                        }
                    }
                } finally {
                    decodeInputs.values.forEach { runCatching { it.close() } }
                }
                pastValidLength++
            }

            if (generatedFrames.isEmpty()) {
                return@withLock SynthesizedAudio(FloatArray(0), m.codecSampleRate)
            }

            // Decode full generated audio codes via MOSS-Audio-Tokenizer-Nano
            val numFrames = generatedFrames.size
            val flatCodes = IntArray(numFrames * m.nVq)
            for (t in 0 until numFrames) {
                System.arraycopy(generatedFrames[t], 0, flatCodes, t * m.nVq, m.nVq)
            }

            val codecInputs = mutableMapOf<String, OnnxTensor>()
            val monoSamples: FloatArray
            try {
                codecInputs["audio_codes"] = OnnxTensor.createTensor(
                    ortEnv,
                    IntBuffer.wrap(flatCodes),
                    longArrayOf(1L, numFrames.toLong(), m.nVq.toLong())
                )
                codecInputs["audio_code_lengths"] = OnnxTensor.createTensor(
                    ortEnv,
                    IntBuffer.wrap(intArrayOf(numFrames)),
                    longArrayOf(1L)
                )
                codecDecode.run(codecInputs).use { res ->
                    val audioVal = res.get(codecDecodeOutIdx.getValue("audio"))
                    val lenVal = res.get(codecDecodeOutIdx.getValue("audio_lengths"))
                    val shape = tensorShape(audioVal)
                    val rawAudio = readTensorFloats(audioVal)
                    val audioLengths = readTensorInts(lenVal)
                    val channels = if (shape.size >= 2) shape[1].toInt() else m.codecChannels
                    val totalSamples = if (shape.size >= 3) shape[2].toInt() else (rawAudio.size / channels.coerceAtLeast(1))
                    val validLength = audioLengths.firstOrNull() ?: totalSamples
                    monoSamples = downmixChannelMajorToMono(rawAudio, channels, totalSamples, validLength)
                }
            } finally {
                codecInputs.values.forEach { runCatching { it.close() } }
            }

            SynthesizedAudio(samples = monoSamples, sampleRate = m.codecSampleRate)
        }
    }

    private fun resolvePromptAudioCodes(
        ortEnv: OrtEnvironment,
        m: MossManifest,
        request: TtsSynthesisRequest
    ): List<IntArray> {
        val voiceId = request.voiceId?.trim().orEmpty()
        if (voiceId.equals("moss_clone", ignoreCase = true)) {
            val refPath = request.referenceAudioPath?.takeIf { it.isNotBlank() }
                ?: error("使用「3 秒参考音克隆」前，请先录制或导入参考音频。")
            val refFile = File(refPath)
            require(refFile.exists() && refFile.length() > 44L) { "参考音频文件不存在或为空: $refPath" }
            return encodeReferenceAudio(ortEnv, m, refFile)
        }

        val normalized = when (voiceId.lowercase()) {
            "", "moss_default", "default" -> "junhao"
            else -> voiceId.lowercase()
        }
        m.builtinVoices[normalized]?.let { return it }

        val bySpeaker = RecommendedModelCatalog.findById(modelRecord.modelId)?.voices
            ?.firstOrNull { it.speakerId == request.speakerId && !it.id.equals("moss_clone", ignoreCase = true) }
            ?.id?.lowercase()
        if (bySpeaker != null) {
            m.builtinVoices[bySpeaker]?.let { return it }
        }

        return m.builtinVoices["junhao"]
            ?: m.builtinVoices.values.firstOrNull()
            ?: error("MOSS-TTS-Nano 清单缺少内置音色参考编码")
    }

    private fun encodeReferenceAudio(
        ortEnv: OrtEnvironment,
        m: MossManifest,
        refFile: File
    ): List<IntArray> {
        val lm = refFile.lastModified()
        cachedRef?.let { if (it.path == refFile.absolutePath && it.lastModified == lm) return it.codes }

        val root = File(modelRecord.localDir)
        val encOnnx = File(root, "codec/moss_audio_tokenizer_encode.onnx")
        val encData = File(root, "codec/moss_audio_tokenizer_encode.data")
        if (!encOnnx.exists() || encOnnx.length() <= 0L || !encData.exists() || encData.length() <= 0L) {
            error(
                "缺少语音克隆编码器组件（codec/moss_audio_tokenizer_encode.onnx / .data）。" +
                    "请前往「模型库 → MOSS-TTS-Nano」点击「补全缺失权重」。"
            )
        }

        val sess = codecEncodeSess ?: run {
            val (created, _) = OrtHardwareAccel.createSession(
                env = ortEnv,
                modelPath = encOnnx.absolutePath,
                threads = loadedThreads,
                useHardwareAccel = loadedUseHardwareAccel,
                allowQnnNpu = true,
                allowNnapi = true,
                allowXnnpack = true
            )
            codecEncodeSess = created
            codecEncodeOutIdx = indexNames(created.outputNames)
            created
        }

        val (planarStereo, frameLen) = readWavAsPlanarStereo(refFile, m.codecSampleRate, maxSeconds = 12)
        val inputs = mutableMapOf<String, OnnxTensor>()
        val encoded: List<IntArray>
        try {
            inputs["waveform"] = OnnxTensor.createTensor(
                ortEnv,
                FloatBuffer.wrap(planarStereo),
                longArrayOf(1L, 2L, frameLen.toLong())
            )
            inputs["input_lengths"] = OnnxTensor.createTensor(
                ortEnv,
                IntBuffer.wrap(intArrayOf(frameLen)),
                longArrayOf(1L)
            )
            sess.run(inputs).use { res ->
                val codesVal = res.get(codecEncodeOutIdx.getValue("audio_codes"))
                val lenVal = res.get(codecEncodeOutIdx.getValue("audio_code_lengths"))
                val rawCodes = readTensorInts(codesVal)
                val codeLen = (readTensorInts(lenVal).firstOrNull() ?: 0)
                    .coerceAtMost(rawCodes.size / m.codecNumQuantizers)
                val list = ArrayList<IntArray>(codeLen.coerceAtLeast(0))
                for (t in 0 until codeLen) {
                    val row = IntArray(m.nVq)
                    for (q in 0 until minOf(m.nVq, m.codecNumQuantizers)) {
                        row[q] = rawCodes[t * m.codecNumQuantizers + q]
                    }
                    list.add(row)
                }
                encoded = list
            }
        } finally {
            inputs.values.forEach { runCatching { it.close() } }
        }

        cachedRef = CachedRefCodes(refFile.absolutePath, lm, encoded)
        return encoded
    }

    private fun parseManifest(root: File): MossManifest {
        val manifestJson = JSONObject(File(root, "browser_poc_manifest.json").readText(Charsets.UTF_8))
        val metaJson = JSONObject(File(root, "tts_browser_onnx_meta.json").readText(Charsets.UTF_8))

        val codecMetaFile = File(root, "codec/codec_browser_onnx_meta.json")
        val codecCfg = if (codecMetaFile.exists() && codecMetaFile.length() > 0L) {
            JSONObject(codecMetaFile.readText(Charsets.UTF_8)).optJSONObject("codec_config")
        } else null

        val templates = manifestJson.getJSONObject("prompt_templates")
        val ttsCfg = manifestJson.getJSONObject("tts_config")
        val genDefaults = manifestJson.optJSONObject("generation_defaults") ?: JSONObject()
        val modelCfg = metaJson.getJSONObject("model_config")
        val onnxCfg = metaJson.getJSONObject("onnx")

        val cbSizes = ttsCfg.optJSONArray("audio_codebook_sizes")
        val codebookSize = if (cbSizes != null && cbSizes.length() > 0) cbSizes.getInt(0) else 1024

        val builtinVoices = linkedMapOf<String, List<IntArray>>()
        val voicesArr = manifestJson.optJSONArray("builtin_voices") ?: JSONArray()
        for (i in 0 until voicesArr.length()) {
            val vObj = voicesArr.getJSONObject(i)
            val name = vObj.optString("voice").trim().lowercase()
            val codesArr = vObj.optJSONArray("prompt_audio_codes") ?: continue
            val frames = ArrayList<IntArray>(codesArr.length())
            for (t in 0 until codesArr.length()) {
                frames.add(jsonToIntArray(codesArr.getJSONArray(t)))
            }
            if (name.isNotEmpty() && frames.isNotEmpty()) {
                builtinVoices[name] = frames
            }
        }

        return MossManifest(
            userPromptPrefixIds = jsonToIntArray(templates.getJSONArray("user_prompt_prefix_token_ids")),
            userPromptAfterRefIds = jsonToIntArray(templates.getJSONArray("user_prompt_after_reference_token_ids")),
            assistantPromptPrefixIds = jsonToIntArray(templates.getJSONArray("assistant_prompt_prefix_token_ids")),
            audioStartId = ttsCfg.optInt("audio_start_token_id", 6),
            audioEndId = ttsCfg.optInt("audio_end_token_id", 7),
            audioUserSlotId = ttsCfg.optInt("audio_user_slot_token_id", 8),
            audioAssistantSlotId = ttsCfg.optInt("audio_assistant_slot_token_id", 9),
            audioPadId = ttsCfg.optInt("audio_pad_token_id", 1024),
            nVq = ttsCfg.optInt("n_vq", 16),
            codebookSize = codebookSize,
            hiddenSize = modelCfg.optInt("hidden_size", 768),
            maxNewFrames = genDefaults.optInt("max_new_frames", 375),
            prefillOutputNames = jsonToStringList(onnxCfg.getJSONArray("prefill_output_names")),
            decodeInputNames = jsonToStringList(onnxCfg.getJSONArray("decode_input_names")),
            decodeOutputNames = jsonToStringList(onnxCfg.getJSONArray("decode_output_names")),
            codecSampleRate = codecCfg?.optInt("sample_rate", 48000) ?: 48000,
            codecChannels = codecCfg?.optInt("channels", 2) ?: 2,
            codecNumQuantizers = codecCfg?.optInt("num_quantizers", 16) ?: 16,
            builtinVoices = builtinVoices
        )
    }

    override fun listVoices(): List<VoicePreset> {
        return RecommendedModelCatalog.findById(modelRecord.modelId)?.voices.orEmpty()
    }

    override fun release() {
        runCatching { prefillSess?.close() }
        runCatching { decodeStepSess?.close() }
        runCatching { localSampledSess?.close() }
        runCatching { codecDecodeSess?.close() }
        runCatching { codecEncodeSess?.close() }
        prefillSess = null
        decodeStepSess = null
        localSampledSess = null
        codecDecodeSess = null
        codecEncodeSess = null
        tokenizer = null
        manifest = null
        cachedRef = null
    }

    private fun makeSessionOptions(threads: Int): OrtSession.SessionOptions {
        return OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setInterOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
    }

    private fun indexNames(names: Set<String>): Map<String, Int> {
        val map = LinkedHashMap<String, Int>(names.size)
        names.forEachIndexed { idx, name -> map[name] = idx }
        return map
    }

    private fun tensorShape(value: OnnxValue): LongArray {
        return (value as? OnnxTensor)?.info?.shape ?: longArrayOf()
    }

    private fun readTensorFloats(value: OnnxValue): FloatArray {
        val fb = (value as? OnnxTensor)?.floatBuffer
        if (fb != null) {
            val dup = fb.duplicate()
            dup.rewind()
            val out = FloatArray(dup.remaining())
            if (out.isNotEmpty()) dup.get(out)
            return out
        }
        return flattenFloats(value.value)
    }

    private fun readTensorInts(value: OnnxValue): IntArray {
        val ib = (value as? OnnxTensor)?.intBuffer
        if (ib != null) {
            val dup = ib.duplicate()
            dup.rewind()
            val out = IntArray(dup.remaining())
            if (out.isNotEmpty()) dup.get(out)
            return out
        }
        return flattenInts(value.value)
    }

    private fun flattenFloats(value: Any?): FloatArray = when (value) {
        is FloatArray -> value
        is Array<*> -> {
            val parts = value.map { flattenFloats(it) }
            val out = FloatArray(parts.sumOf { it.size })
            var pos = 0
            for (p in parts) {
                System.arraycopy(p, 0, out, pos, p.size)
                pos += p.size
            }
            out
        }
        else -> FloatArray(0)
    }

    private fun flattenInts(value: Any?): IntArray = when (value) {
        is IntArray -> value
        is Array<*> -> {
            val parts = value.map { flattenInts(it) }
            val out = IntArray(parts.sumOf { it.size })
            var pos = 0
            for (p in parts) {
                System.arraycopy(p, 0, out, pos, p.size)
                pos += p.size
            }
            out
        }
        else -> IntArray(0)
    }

    private fun jsonToIntArray(arr: JSONArray): IntArray = IntArray(arr.length()) { arr.getInt(it) }

    private fun jsonToStringList(arr: JSONArray): List<String> = List(arr.length()) { arr.getString(it) }

    companion object {
        private const val MAX_RANDOM_U = 0.99999994f

        val REQUIRED_MODEL_FILES = listOf(
            "moss_tts_prefill.onnx",
            "moss_tts_decode_step.onnx",
            "moss_tts_global_shared_int8.data",
            "moss_tts_local_fixed_sampled_frame.onnx",
            "moss_tts_local_fixed_sampled_frame_int8.data",
            "tokenizer.model",
            "browser_poc_manifest.json",
            "tts_browser_onnx_meta.json",
            "codec/moss_audio_tokenizer_decode_full.onnx",
            "codec/moss_audio_tokenizer_decode_shared.data"
        )

        internal fun buildVoiceCloneRequestRows(
            userPromptPrefixIds: IntArray,
            userPromptAfterRefIds: IntArray,
            assistantPromptPrefixIds: IntArray,
            audioStartId: Int,
            audioEndId: Int,
            audioUserSlotId: Int,
            audioPadId: Int,
            nVq: Int,
            promptAudioCodes: List<IntArray>,
            textTokenIds: IntArray
        ): List<IntArray> {
            val rowWidth = nVq + 1
            val rows = ArrayList<IntArray>(
                userPromptPrefixIds.size + 1 + promptAudioCodes.size + 1 +
                    userPromptAfterRefIds.size + textTokenIds.size + assistantPromptPrefixIds.size + 1
            )

            fun addTextRow(tokenId: Int) {
                val row = IntArray(rowWidth) { audioPadId }
                row[0] = tokenId
                rows.add(row)
            }

            for (id in userPromptPrefixIds) addTextRow(id)
            addTextRow(audioStartId)

            for (codeRow in promptAudioCodes) {
                val row = IntArray(rowWidth) { audioPadId }
                row[0] = audioUserSlotId
                val limit = minOf(codeRow.size, nVq)
                for (q in 0 until limit) {
                    row[q + 1] = codeRow[q]
                }
                rows.add(row)
            }

            addTextRow(audioEndId)
            for (id in userPromptAfterRefIds) addTextRow(id)
            for (id in textTokenIds) addTextRow(id)
            for (id in assistantPromptPrefixIds) addTextRow(id)
            addTextRow(audioStartId)

            return rows
        }

        internal fun extractLastHidden(flatHidden: FloatArray, hiddenSize: Int): FloatArray {
            if (flatHidden.size <= hiddenSize) return flatHidden
            return flatHidden.copyOfRange(flatHidden.size - hiddenSize, flatHidden.size)
        }

        internal fun downmixChannelMajorToMono(
            rawChannelMajor: FloatArray,
            channels: Int,
            totalSamples: Int,
            validLength: Int
        ): FloatArray {
            if (channels <= 0 || totalSamples <= 0 || rawChannelMajor.isEmpty()) return FloatArray(0)
            val usable = validLength.coerceIn(0, minOf(totalSamples, rawChannelMajor.size / channels))
            if (usable == 0) return FloatArray(0)
            if (channels == 1) return rawChannelMajor.copyOfRange(0, usable)

            val out = FloatArray(usable)
            val invCh = 1f / channels.toFloat()
            for (i in 0 until usable) {
                var sum = 0f
                for (ch in 0 until channels) {
                    sum += rawChannelMajor[ch * totalSamples + i]
                }
                out[i] = sum * invCh
            }
            return out
        }

        /**
         * Reads a 16-bit PCM WAV file (mono or stereo), resamples linearly to [targetSampleRate],
         * trims to [maxSeconds], and returns planar stereo float32 `[L..., R...]` with frame count.
         */
        internal fun readWavAsPlanarStereo(
            file: File,
            targetSampleRate: Int = 48000,
            maxSeconds: Int = 12
        ): Pair<FloatArray, Int> {
            val bytes = file.readBytes()
            require(bytes.size >= 44) { "WAV 文件过小或损坏" }
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

            val riff = String(bytes, 0, 4, Charsets.US_ASCII)
            val wave = String(bytes, 8, 4, Charsets.US_ASCII)
            require(riff == "RIFF" && wave == "WAVE") { "仅支持 PCM WAV 格式参考音频" }

            var offset = 12
            var audioFormat = 1
            var numChannels = 1
            var sampleRate = 16000
            var bitsPerSample = 16
            var dataStart = -1
            var dataSize = 0

            while (offset + 8 <= bytes.size) {
                val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
                val chunkSize = bb.getInt(offset + 4)
                val bodyStart = offset + 8
                if (chunkSize < 0) break
                when (chunkId) {
                    "fmt " -> {
                        if (bodyStart + 16 <= bytes.size) {
                            audioFormat = bb.getShort(bodyStart).toInt() and 0xFFFF
                            numChannels = bb.getShort(bodyStart + 2).toInt() and 0xFFFF
                            sampleRate = bb.getInt(bodyStart + 4)
                            bitsPerSample = bb.getShort(bodyStart + 14).toInt() and 0xFFFF
                        }
                    }
                    "data" -> {
                        dataStart = bodyStart
                        dataSize = chunkSize.coerceAtMost(bytes.size - bodyStart)
                    }
                }
                offset = bodyStart + chunkSize + (chunkSize and 1)
            }

            require(dataStart >= 0 && dataSize > 0) { "WAV 文件缺少有效音频数据块" }
            require(audioFormat == 1 && bitsPerSample == 16) { "参考音频目前仅支持 16-bit PCM WAV" }
            require(numChannels in 1..2 && sampleRate > 0) { "不支持的 WAV 声道数或采样率" }

            val bytesPerFrame = numChannels * 2
            val srcFrames = dataSize / bytesPerFrame
            require(srcFrames > 0) { "参考音频为空" }

            val maxSrcFrames = (sampleRate.toLong() * maxSeconds.toLong()).toInt().coerceAtLeast(1)
            val useSrcFrames = minOf(srcFrames, maxSrcFrames)

            val srcLeft = FloatArray(useSrcFrames)
            val srcRight = FloatArray(useSrcFrames)
            for (i in 0 until useSrcFrames) {
                val pos = dataStart + i * bytesPerFrame
                val l = bb.getShort(pos).toFloat() / 32768f
                val r = if (numChannels == 2) bb.getShort(pos + 2).toFloat() / 32768f else l
                srcLeft[i] = l
                srcRight[i] = r
            }

            val dstFrames = if (sampleRate == targetSampleRate) {
                useSrcFrames
            } else {
                ((useSrcFrames.toLong() * targetSampleRate.toLong()) / sampleRate.toLong()).toInt().coerceAtLeast(1)
            }

            val planar = FloatArray(dstFrames * 2)
            if (sampleRate == targetSampleRate) {
                System.arraycopy(srcLeft, 0, planar, 0, dstFrames)
                System.arraycopy(srcRight, 0, planar, dstFrames, dstFrames)
            } else {
                val scale = sampleRate.toDouble() / targetSampleRate.toDouble()
                for (i in 0 until dstFrames) {
                    val srcPos = i * scale
                    val idx0 = srcPos.toInt().coerceIn(0, useSrcFrames - 1)
                    val idx1 = (idx0 + 1).coerceIn(0, useSrcFrames - 1)
                    val frac = (srcPos - idx0).toFloat()
                    planar[i] = srcLeft[idx0] + (srcLeft[idx1] - srcLeft[idx0]) * frac
                    planar[dstFrames + i] = srcRight[idx0] + (srcRight[idx1] - srcRight[idx0]) * frac
                }
            }
            return planar to dstFrames
        }
    }
}
