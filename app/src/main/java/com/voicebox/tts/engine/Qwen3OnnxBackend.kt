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
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Random
import kotlin.math.exp

/**
 * Real end-to-end ONNX Runtime runner for Qwen3-TTS-12Hz-0.6B-CustomVoice-ONNX (INT8/Q8).
 * For the Base INT4 variant (`Yofardev/qwen3-tts-0.6b-base-onnx`), validates and loads all ONNX sessions cleanly.
 */
class Qwen3OnnxBackend(
    override val modelRecord: InstalledModelRecord
) : TtsBackend {

    private data class Qwen3Config(
        val hiddenSize: Int = 1024,
        val numTalkerLayers: Int = 28,
        val numCpLayers: Int = 5,
        val numKvHeads: Int = 8,
        val headDim: Int = 128,
        val numCodeGroups: Int = 16,
        val vocabSize: Int = 3072,
        val codecEosId: Int = 2150,
        val codecPadId: Int = 2148,
        val codecBosId: Int = 2149,
        val codecThinkId: Int = 2154,
        val codecNothinkId: Int = 2155,
        val codecThinkBosId: Int = 2156,
        val codecThinkEosId: Int = 2157,
        val ttsBosId: Long = 151672L,
        val ttsEosId: Long = 151673L,
        val ttsPadId: Long = 151671L,
        val spkIds: Map<String, Int> = emptyMap(),
        val spkIsDialect: Map<String, String> = emptyMap(),
        val codecLanguageIds: Map<String, Int> = emptyMap()
    )

    private val mutex = Mutex()
    private var env: OrtEnvironment? = null
    private var isCustomVoicePack = false

    private var config = Qwen3Config()
    private var tokenizer: Qwen2BpeTokenizer? = null
    private var textEmbedReader: NpyRowReader? = null
    private var cpCodecEmbedReader: NpyRowReader? = null
    private var talkerCodecEmbed: FloatArray = FloatArray(0)
    private var talkerCodecRows: Int = 0

    // Text projection MLP: silu(x @ fc1W + fc1B) @ fc2W + fc2B (stored transposed as [in, out])
    private var tpInDim: Int = 0
    private var tpMidDim: Int = 0
    private var tpOutDim: Int = 0
    private var tpFc1WT: FloatArray = FloatArray(0)
    private var tpFc1B: FloatArray = FloatArray(0)
    private var tpFc2WT: FloatArray = FloatArray(0)
    private var tpFc2B: FloatArray = FloatArray(0)

    private var talkerSess: OrtSession? = null
    private var cpBackboneSess: OrtSession? = null
    private val cpHeadSessions = mutableListOf<OrtSession>()
    private var decoderSess: OrtSession? = null

    private var talkerInputNames: List<String> = emptyList()
    private var talkerOutputNames: List<String> = emptyList()
    private var cpInputNames: List<String> = emptyList()
    private var cpOutputNames: List<String> = emptyList()
    override var activeExecutionProvider: String = "CPU"

    override suspend fun load(numThreads: Int, useHardwareAccel: Boolean) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (talkerSess != null) return@withLock
            val root = File(modelRecord.localDir)
            require(root.exists()) { "模型目录不存在: ${root.absolutePath}" }

            val talkerQ8 = File(root, "talker_q8.onnx")
            val cpBackboneQ8 = File(root, "cp_backbone_q8.onnx")
            val decoderFp32 = File(root, "decoder_12hz_fp32.onnx")

            val ortEnv = OrtEnvironment.getEnvironment()
            env = ortEnv

            try {
                if (talkerQ8.exists() && cpBackboneQ8.exists() && decoderFp32.exists()) {
                    isCustomVoicePack = true
                    loadCustomVoicePack(root, ortEnv, numThreads.coerceIn(1, 6), useHardwareAccel)
                } else {
                    // Check Yofardev Base INT4 layout
                    val int4Talker = File(root, "int4/talker.onnx")
                    val int4Cp = File(root, "int4/code_predictor.onnx")
                    val vocoder = File(root, "vocoder.onnx")
                    if (int4Talker.exists() && int4Cp.exists() && vocoder.exists()) {
                        isCustomVoicePack = false
                        makeSessionOptions(numThreads.coerceIn(1, 4)).use { opts ->
                            talkerSess = ortEnv.createSession(int4Talker.absolutePath, opts)
                            cpBackboneSess = ortEnv.createSession(int4Cp.absolutePath, opts)
                        }
                        val (decSess, decEp) = OrtHardwareAccel.createSession(
                            env = ortEnv,
                            modelPath = vocoder.absolutePath,
                            threads = numThreads.coerceIn(1, 4),
                            useHardwareAccel = useHardwareAccel,
                            allowQnnNpu = true,
                            allowNnapi = true,
                            allowXnnpack = true
                        )
                        decoderSess = decSess
                        activeExecutionProvider = "Vocoder:$decEp / Talker:CPU INT4"
                    } else {
                        error(
                            "未检测到完整的 Qwen3-TTS 端侧 ONNX 子图权重。请在详情页删除旧版本后重新下载 INT8（CustomVoice Q8 完整推理包）。"
                        )
                    }
                }
            } catch (t: Throwable) {
                release()
                throw t
            }
        }
    }

    private fun loadCustomVoicePack(root: File, ortEnv: OrtEnvironment, threads: Int, useHardwareAccel: Boolean) {
        val cfgFile = File(root, "config.json")
        require(cfgFile.exists()) { "缺少 config.json" }
        config = parseConfig(cfgFile.readText(Charsets.UTF_8))

        tokenizer = Qwen2BpeTokenizer.loadFromDirectory(root)

        val textEmbedFile = File(root, "text_embed_bf16.npy")
        val cpEmbedFile = File(root, "cp_codec_embeds.npy")
        val talkerEmbedFile = File(root, "talker_codec_embed.npy")
        val tpFile = File(root, "text_projection.npz")
        require(textEmbedFile.exists() && cpEmbedFile.exists() && talkerEmbedFile.exists() && tpFile.exists()) {
            "缺少 Qwen3 必需嵌入文件（text_embed_bf16.npy / cp_codec_embeds.npy / talker_codec_embed.npy / text_projection.npz）"
        }

        textEmbedReader = NpyRowReader(textEmbedFile)
        cpCodecEmbedReader = NpyRowReader(cpEmbedFile)

        val (tcShape, tcData) = NpyReader.readFloatArray(talkerEmbedFile)
        talkerCodecEmbed = tcData
        talkerCodecRows = tcShape.firstOrNull() ?: (tcData.size / config.hiddenSize)

        val npz = NpyReader.readNpzFloatArrays(tpFile)
        val (fc1Shape, fc1W) = npz["fc1_w"] ?: error("text_projection.npz 缺少 fc1_w")
        val (_, fc1B) = npz["fc1_b"] ?: error("text_projection.npz 缺少 fc1_b")
        val (fc2Shape, fc2W) = npz["fc2_w"] ?: error("text_projection.npz 缺少 fc2_w")
        val (_, fc2B) = npz["fc2_b"] ?: error("text_projection.npz 缺少 fc2_b")
        tpMidDim = fc1Shape[0]
        tpInDim = fc1Shape[1]
        tpOutDim = fc2Shape[0]
        tpFc1WT = transpose2d(fc1W, fc1Shape[0], fc1Shape[1])
        tpFc1B = fc1B
        tpFc2WT = transpose2d(fc2W, fc2Shape[0], fc2Shape[1])
        tpFc2B = fc2B

        // big.LITTLE tuning: talker uses up to 4 threads, tiny cp_backbone uses up to 2 threads,
        // and decoder_12hz_fp32 tries QNN NPU -> NNAPI -> XNNPACK -> CPU.
        makeSessionOptions(threads.coerceIn(1, 4)).use { talkerOpts ->
            talkerSess = ortEnv.createSession(File(root, "talker_q8.onnx").absolutePath, talkerOpts)
        }
        makeSessionOptions(threads.coerceIn(1, 2)).use { cpOpts ->
            cpBackboneSess = ortEnv.createSession(File(root, "cp_backbone_q8.onnx").absolutePath, cpOpts)
        }
        val (decSess, decEp) = OrtHardwareAccel.createSession(
            env = ortEnv,
            modelPath = File(root, "decoder_12hz_fp32.onnx").absolutePath,
            threads = threads.coerceIn(1, 4),
            useHardwareAccel = useHardwareAccel,
            allowQnnNpu = true,
            allowNnapi = true,
            allowXnnpack = true
        )
        decoderSess = decSess
        activeExecutionProvider = "Decoder:$decEp / Talker:CPU Q8"

        cpHeadSessions.clear()
        makeSessionOptions(1, allowSpinning = false).use { headOpts ->
            for (k in 0 until (config.numCodeGroups - 1)) {
                val headFile = File(root, "cp_heads/head_${k}_q8.onnx")
                require(headFile.exists()) { "缺少子码本头权重: cp_heads/head_${k}_q8.onnx" }
                cpHeadSessions += ortEnv.createSession(headFile.absolutePath, headOpts)
            }
        }

        talkerInputNames = talkerSess!!.inputNames.toList()
        talkerOutputNames = talkerSess!!.outputNames.toList()
        cpInputNames = cpBackboneSess!!.inputNames.toList()
        cpOutputNames = cpBackboneSess!!.outputNames.toList()
    }

    override suspend fun synthesize(request: TtsSynthesisRequest): SynthesizedAudio = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!isCustomVoicePack) {
                error("当前已加载 Qwen3-TTS INT4 Base 包（ONNX 会话已校验就绪，零样本克隆解码正在适配中）。请切换至 INT8（CustomVoice Q8）直接进行多音色语音合成。")
            }
            val ortEnv = env ?: error("ONNX 环境未初始化")
            val tok = tokenizer ?: error("分词器未就绪")
            val talker = talkerSess ?: error("Talker 会话未就绪")
            val cpBb = cpBackboneSess ?: error("CodePredictor 会话未就绪")
            val decoder = decoderSess ?: error("Decoder 会话未就绪")

            val lang = detectQwenLanguage(request.text, request.language)
            val speaker = resolveSpeakerName(request.voiceId, request.speakerId)
            val (prefill, prefillLen, ttsPad) = buildPrefill(tok, request.text, speaker, lang)

            val rng = Random(42L)
            val suppressMask = BooleanArray(config.vocabSize)
            for (i in (config.vocabSize - 1024).coerceAtLeast(0) until config.vocabSize) {
                suppressMask[i] = true
            }
            if (config.codecEosId in suppressMask.indices) suppressMask[config.codecEosId] = false

            val maxNewTokens = (request.text.length * 10 + 60).coerceIn(60, 260)
            val emptyKvShape = longArrayOf(1L, config.numKvHeads.toLong(), 0L, config.headDim.toLong())
            val emptyKvData = FloatArray(0)

            val generatedC0 = mutableListOf<Int>()
            val frames = mutableListOf<IntArray>()

            var logits: FloatArray
            var pastHidden: FloatArray
            var talkerResult: OrtSession.Result? = null
            var curPos = prefillLen
            val h = config.hiddenSize

            try {
                // --- Prefill step (zero-copy native KV-Cache retained in talkerResult) ---
                val prefillOwned = mutableListOf<OnnxTensor>()
                val prefillInputs = mutableMapOf<String, OnnxTensor>()
                try {
                    val t0 = OnnxTensor.createTensor(
                        ortEnv, FloatBuffer.wrap(prefill), longArrayOf(1L, prefillLen.toLong(), h.toLong())
                    ).also { prefillOwned += it }
                    val t1 = OnnxTensor.createTensor(
                        ortEnv, LongBuffer.wrap(LongArray(prefillLen) { 1L }), longArrayOf(1L, prefillLen.toLong())
                    ).also { prefillOwned += it }
                    val t2 = OnnxTensor.createTensor(
                        ortEnv, LongBuffer.wrap(LongArray(prefillLen) { it.toLong() }), longArrayOf(1L, prefillLen.toLong())
                    ).also { prefillOwned += it }
                    prefillInputs[talkerInputNames[0]] = t0
                    prefillInputs[talkerInputNames[1]] = t1
                    prefillInputs[talkerInputNames[2]] = t2
                    val emptyKvTensor = if (talkerInputNames.size > 3) {
                        OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(emptyKvData), emptyKvShape)
                            .also { prefillOwned += it }
                    } else null
                    if (emptyKvTensor != null) {
                        for (i in 3 until talkerInputNames.size) {
                            prefillInputs[talkerInputNames[i]] = emptyKvTensor
                        }
                    }
                    val res = talker.run(prefillInputs)
                    talkerResult = res
                    logits = readTensorFloats(res.get(0))
                    pastHidden = readTensorFloats(res.get(1))
                } finally {
                    prefillOwned.forEach { runCatching { it.close() } }
                }

                // --- Autoregressive decode loop (zero-copy KV-Cache handoff across steps) ---
                for (step in 0 until maxNewTokens) {
                    val c0 = sampleLogits(
                        logits = logits,
                        rng = rng,
                        temperature = 0.8f,
                        topK = 50,
                        topP = 0.9f,
                        repetitionPenalty = 1.05f,
                        generated = generatedC0,
                        suppressMask = suppressMask,
                        suppressEos = step < 2,
                        eosId = config.codecEosId
                    )
                    generatedC0 += c0
                    if (c0 == config.codecEosId) break

                    val codes = IntArray(config.numCodeGroups)
                    codes[0] = c0
                    val c0Emb = talkerCodecRow(c0)
                    val sumEmb = c0Emb.copyOf()

                    val cpIn0 = FloatArray(h * 2)
                    System.arraycopy(pastHidden, 0, cpIn0, 0, h)
                    System.arraycopy(c0Emb, 0, cpIn0, h, h)

                    var cpResult: OrtSession.Result? = null
                    try {
                        // Code Predictor step 0: [past_hidden, c0_emb]
                        val cpOwned0 = mutableListOf<OnnxTensor>()
                        val cpInputs0 = mutableMapOf<String, OnnxTensor>()
                        try {
                            cpInputs0[cpInputNames[0]] = OnnxTensor.createTensor(
                                ortEnv, FloatBuffer.wrap(cpIn0), longArrayOf(1L, 2L, h.toLong())
                            ).also { cpOwned0 += it }
                            cpInputs0[cpInputNames[1]] = OnnxTensor.createTensor(
                                ortEnv, LongBuffer.wrap(longArrayOf(0L, 1L)), longArrayOf(1L, 2L)
                            ).also { cpOwned0 += it }
                            if (cpInputNames.size > 2) {
                                val emptyCpKv = OnnxTensor.createTensor(
                                    ortEnv, FloatBuffer.wrap(emptyKvData), emptyKvShape
                                ).also { cpOwned0 += it }
                                for (i in 2 until cpInputNames.size) {
                                    cpInputs0[cpInputNames[i]] = emptyCpKv
                                }
                            }
                            cpResult = cpBb.run(cpInputs0)
                        } finally {
                            cpOwned0.forEach { runCatching { it.close() } }
                        }

                        var ck = runCpHeadFromValue(0, cpResult!!.get(0), rng)
                        codes[1] = ck
                        var prevEmb = cpCodecEmbedReader!!.read3dRowFloat(0, ck)
                        addInPlace(sumEmb, prevEmb)

                        for (k in 1 until (config.numCodeGroups - 1)) {
                            val prevCpResult = cpResult!!
                            val cpOwnedK = mutableListOf<OnnxTensor>()
                            val cpInputsK = mutableMapOf<String, OnnxTensor>()
                            val nextCpResult: OrtSession.Result
                            try {
                                cpInputsK[cpInputNames[0]] = OnnxTensor.createTensor(
                                    ortEnv, FloatBuffer.wrap(prevEmb), longArrayOf(1L, 1L, h.toLong())
                                ).also { cpOwnedK += it }
                                cpInputsK[cpInputNames[1]] = OnnxTensor.createTensor(
                                    ortEnv, LongBuffer.wrap(longArrayOf((k + 1).toLong())), longArrayOf(1L, 1L)
                                ).also { cpOwnedK += it }
                                for (i in 2 until cpInputNames.size) {
                                    cpInputsK[cpInputNames[i]] = prevCpResult.get(i - 1) as OnnxTensor
                                }
                                nextCpResult = cpBb.run(cpInputsK)
                            } finally {
                                cpOwnedK.forEach { runCatching { it.close() } }
                            }
                            cpResult = nextCpResult
                            runCatching { prevCpResult.close() }

                            ck = runCpHeadFromValue(k, nextCpResult.get(0), rng)
                            codes[k + 1] = ck
                            prevEmb = cpCodecEmbedReader!!.read3dRowFloat(k, ck)
                            addInPlace(sumEmb, prevEmb)
                        }
                    } finally {
                        runCatching { cpResult?.close() }
                    }

                    frames += codes
                    if (step + 1 >= maxNewTokens) break

                    // Next talker step: pass previous native KV-Cache tensors zero-copy
                    addInPlace(sumEmb, ttsPad)
                    val prevTalkerResult = talkerResult!!
                    val stepOwned = mutableListOf<OnnxTensor>()
                    val stepInputs = mutableMapOf<String, OnnxTensor>()
                    val nextTalkerResult: OrtSession.Result
                    try {
                        stepInputs[talkerInputNames[0]] = OnnxTensor.createTensor(
                            ortEnv, FloatBuffer.wrap(sumEmb), longArrayOf(1L, 1L, h.toLong())
                        ).also { stepOwned += it }
                        stepInputs[talkerInputNames[1]] = OnnxTensor.createTensor(
                            ortEnv, LongBuffer.wrap(LongArray(curPos + 1) { 1L }), longArrayOf(1L, (curPos + 1).toLong())
                        ).also { stepOwned += it }
                        stepInputs[talkerInputNames[2]] = OnnxTensor.createTensor(
                            ortEnv, LongBuffer.wrap(longArrayOf(curPos.toLong())), longArrayOf(1L, 1L)
                        ).also { stepOwned += it }
                        for (i in 3 until talkerInputNames.size) {
                            stepInputs[talkerInputNames[i]] = prevTalkerResult.get(i - 1) as OnnxTensor
                        }
                        nextTalkerResult = talker.run(stepInputs)
                    } finally {
                        stepOwned.forEach { runCatching { it.close() } }
                    }
                    talkerResult = nextTalkerResult
                    runCatching { prevTalkerResult.close() }

                    logits = readTensorFloats(nextTalkerResult.get(0))
                    pastHidden = readTensorFloats(nextTalkerResult.get(1))
                    curPos++
                }
            } finally {
                runCatching { talkerResult?.close() }
            }

            if (frames.isEmpty()) return@withLock SynthesizedAudio(FloatArray(0), 24000)

            val wav = decodeChunked(ortEnv, decoder, frames)
            SynthesizedAudio(samples = wav, sampleRate = 24000)
        }
    }

    private fun runCpHeadFromValue(headIdx: Int, cpHiddenVal: OnnxValue, rng: Random): Int {
        val sess = cpHeadSessions[headIdx]
        val tensor = cpHiddenVal as OnnxTensor
        return sess.run(mapOf("last_hidden" to tensor)).use { res ->
            val logits = readTensorFloats(res.get(0))
            sampleLogits(
                logits = logits,
                rng = rng,
                temperature = 0.8f,
                topK = 50,
                topP = 0.9f,
                repetitionPenalty = 1.0f,
                generated = emptyList(),
                suppressMask = null,
                suppressEos = false,
                eosId = -1
            )
        }
    }

    private fun decodeChunked(ortEnv: OrtEnvironment, decoder: OrtSession, frames: List<IntArray>): FloatArray {
        val totalT = frames.size
        val numGroups = config.numCodeGroups
        val chunkSize = 150
        val leftCtx = 25
        val upsample = 1920

        if (totalT <= chunkSize) {
            val codes = packCodes(frames, 0, totalT, numGroups)
            val tensor = OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(codes), longArrayOf(1L, numGroups.toLong(), totalT.toLong()))
            return tensor.use { t ->
                decoder.run(mapOf("audio_codes" to t)).use { res -> readTensorFloats(res.get(0)) }
            }
        }

        val parts = mutableListOf<FloatArray>()
        var start = 0
        while (start < totalT) {
            val end = minOf(start + chunkSize, totalT)
            val ctx = if (start > leftCtx) leftCtx else start
            val winLen = end - (start - ctx)
            val codes = packCodes(frames, start - ctx, end, numGroups)
            val tensor = OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(codes), longArrayOf(1L, numGroups.toLong(), winLen.toLong()))
            val wav = tensor.use { t ->
                decoder.run(mapOf("audio_codes" to t)).use { res -> readTensorFloats(res.get(0)) }
            }
            val skip = (ctx * upsample).coerceAtMost(wav.size)
            parts += wav.copyOfRange(skip, wav.size)
            start = end
        }
        val totalSamples = parts.sumOf { it.size }
        val out = FloatArray(totalSamples)
        var pos = 0
        for (p in parts) {
            System.arraycopy(p, 0, out, pos, p.size)
            pos += p.size
        }
        return out
    }

    private fun buildPrefill(
        tok: Qwen2BpeTokenizer,
        text: String,
        speaker: String,
        language: String
    ): Triple<FloatArray, Int, FloatArray> {
        val h = config.hiddenSize
        val inputIds = tok.encode("<|im_start|>assistant\n$text<|im_end|>\n<|im_start|>assistant\n")
        val ttsBos = projectSingleToken(config.ttsBosId)
        val ttsEos = projectSingleToken(config.ttsEosId)
        val ttsPad = projectSingleToken(config.ttsPadId)

        var langId = config.codecLanguageIds[language.lowercase()]
        val spkLow = speaker.lowercase()
        val dialect = config.spkIsDialect[spkLow]
        if (!dialect.isNullOrBlank() && (language == "chinese" || language == "auto")) {
            langId = config.codecLanguageIds[dialect.lowercase()] ?: langId
        }

        val prefixIds = if (langId == null) {
            intArrayOf(config.codecNothinkId, config.codecThinkBosId, config.codecThinkEosId)
        } else {
            intArrayOf(config.codecThinkId, config.codecThinkBosId, langId, config.codecThinkEosId)
        }

        val codecEmbRows = mutableListOf<FloatArray>()
        prefixIds.forEach { codecEmbRows += talkerCodecRow(it) }
        config.spkIds[spkLow]?.let { codecEmbRows += talkerCodecRow(it) }
        codecEmbRows += talkerCodecRow(config.codecPadId)
        codecEmbRows += talkerCodecRow(config.codecBosId)

        val rows = mutableListOf<FloatArray>()
        // Role embedding: first 3 tokens
        for (i in 0 until minOf(3, inputIds.size)) {
            rows += projectSingleToken(inputIds[i])
        }
        // Body prefix: (len - 2) tts_pad + tts_bos + codec_emb[:-1]
        for (i in 0 until codecEmbRows.size - 1) {
            val textEmb = if (i == codecEmbRows.size - 2) ttsBos else ttsPad
            rows += addVectors(textEmb, codecEmbRows[i])
        }
        // Text tokens (slice 3 .. size-5) + tts_eos paired with codec_pad
        val padCodec = talkerCodecRow(config.codecPadId)
        val textEnd = (inputIds.size - 5).coerceAtLeast(3)
        for (i in 3 until textEnd) {
            rows += addVectors(projectSingleToken(inputIds[i]), padCodec)
        }
        rows += addVectors(ttsEos, padCodec)
        // Final bos block
        rows += addVectors(ttsPad, talkerCodecRow(config.codecBosId))

        val seqLen = rows.size
        val packed = FloatArray(seqLen * h)
        for (r in 0 until seqLen) {
            System.arraycopy(rows[r], 0, packed, r * h, h)
        }
        return Triple(packed, seqLen, ttsPad)
    }

    private fun projectSingleToken(tokenId: Long): FloatArray {
        val x = textEmbedReader!!.readRowFloat(tokenId.toInt())
        val mid = FloatArray(tpMidDim)
        for (j in 0 until tpMidDim) {
            var sum = tpFc1B[j]
            var idx = j
            for (i in 0 until tpInDim) {
                sum += x[i] * tpFc1WT[idx]
                idx += tpMidDim
            }
            // SiLU activation
            val sig = if (sum >= 0f) {
                1f / (1f + exp(-sum))
            } else {
                val e = exp(sum)
                e / (1f + e)
            }
            mid[j] = sum * sig
        }
        val out = FloatArray(tpOutDim)
        for (j in 0 until tpOutDim) {
            var sum = tpFc2B[j]
            var idx = j
            for (i in 0 until tpMidDim) {
                sum += mid[i] * tpFc2WT[idx]
                idx += tpOutDim
            }
            out[j] = sum
        }
        return out
    }

    private fun talkerCodecRow(row: Int): FloatArray {
        val h = config.hiddenSize
        val safeRow = row.coerceIn(0, (talkerCodecRows - 1).coerceAtLeast(0))
        return talkerCodecEmbed.copyOfRange(safeRow * h, safeRow * h + h)
    }

    private fun sampleLogits(
        logits: FloatArray,
        rng: Random,
        temperature: Float,
        topK: Int,
        topP: Float,
        repetitionPenalty: Float,
        generated: List<Int>,
        suppressMask: BooleanArray?,
        suppressEos: Boolean,
        eosId: Int
    ): Int {
        val n = logits.size
        val scores = logits.copyOf()
        if (suppressMask != null) {
            for (i in 0 until minOf(n, suppressMask.size)) {
                if (suppressMask[i]) scores[i] = Float.NEGATIVE_INFINITY
            }
        }
        if (suppressEos && eosId in scores.indices) {
            scores[eosId] = Float.NEGATIVE_INFINITY
        }
        if (repetitionPenalty != 1.0f && generated.isNotEmpty()) {
            for (gid in generated) {
                if (gid in scores.indices && scores[gid].isFinite()) {
                    scores[gid] = if (scores[gid] > 0f) scores[gid] / repetitionPenalty else scores[gid] * repetitionPenalty
                }
            }
        }

        // Top-K selection
        val k = topK.coerceIn(1, n)
        val indices = (0 until n).filter { scores[it].isFinite() }
            .sortedByDescending { scores[it] }
            .take(k)
        if (indices.isEmpty()) return if (eosId >= 0) eosId else 0

        val invTemp = if (temperature <= 1e-4f) 1f else 1f / temperature
        val maxLogit = scores[indices[0]]
        val probs = DoubleArray(indices.size)
        var sumExp = 0.0
        for (i in indices.indices) {
            val v = exp(((scores[indices[i]] - maxLogit) * invTemp).toDouble())
            probs[i] = v
            sumExp += v
        }
        for (i in probs.indices) probs[i] /= sumExp

        // Top-P nucleus filtering
        var cum = 0.0
        var cut = probs.size
        for (i in probs.indices) {
            cum += probs[i]
            if (cum >= topP) {
                cut = i + 1
                break
            }
        }
        var norm = 0.0
        for (i in 0 until cut) norm += probs[i]
        var r = rng.nextDouble() * norm
        for (i in 0 until cut) {
            r -= probs[i]
            if (r <= 0.0) return indices[i]
        }
        return indices[cut - 1]
    }

    private fun packCodes(frames: List<IntArray>, from: Int, to: Int, numGroups: Int): LongArray {
        val len = to - from
        val out = LongArray(numGroups * len)
        for (g in 0 until numGroups) {
            for (t in 0 until len) {
                out[g * len + t] = frames[from + t][g].toLong()
            }
        }
        return out
    }

    private fun resolveSpeakerName(voiceId: String?, speakerId: Int): String {
        if (!voiceId.isNullOrBlank() && config.spkIds.containsKey(voiceId.lowercase())) {
            return voiceId.lowercase()
        }
        val byId = config.spkIds.entries.firstOrNull { it.value == speakerId }?.key
        return byId ?: config.spkIds.keys.firstOrNull() ?: "vivian"
    }

    private fun detectQwenLanguage(text: String, hint: String): String {
        val grp = TextChunker.detectLanguageGroup(text)
        return when {
            grp == "zh" -> "chinese"
            grp == "en" -> "english"
            hint.startsWith("ja", true) -> "japanese"
            hint.startsWith("ko", true) -> "korean"
            else -> "auto"
        }
    }

    private fun addVectors(a: FloatArray, b: FloatArray): FloatArray = FloatArray(a.size) { i -> a[i] + b[i] }

    private fun addInPlace(dst: FloatArray, src: FloatArray) {
        for (i in dst.indices) dst[i] += src[i]
    }

    private fun transpose2d(src: FloatArray, rows: Int, cols: Int): FloatArray {
        val dst = FloatArray(src.size)
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                dst[c * rows + r] = src[r * cols + c]
            }
        }
        return dst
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
            if (out.isNotEmpty()) {
                dup.get(out)
            }
            return out
        }
        return flattenFloats(value.value)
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

    private fun makeSessionOptions(threads: Int, allowSpinning: Boolean = true): OrtSession.SessionOptions {
        return OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setInterOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            if (!allowSpinning) {
                addConfigEntry("session.intra_op.allow_spinning", "0")
            }
        }
    }

    private fun parseConfig(jsonText: String): Qwen3Config {
        val root = JSONObject(jsonText)
        val tcfg = root.getJSONObject("talker_config")
        val cpCfg = tcfg.getJSONObject("code_predictor_config")

        val spkMap = mutableMapOf<String, Int>()
        tcfg.optJSONObject("spk_id")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                spkMap[k.lowercase()] = obj.getInt(k)
            }
        }
        val dialectMap = mutableMapOf<String, String>()
        tcfg.optJSONObject("spk_is_dialect")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.opt(k)
                if (v is String && v.isNotBlank()) dialectMap[k.lowercase()] = v
            }
        }
        val langMap = mutableMapOf<String, Int>()
        tcfg.optJSONObject("codec_language_id")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                langMap[k.lowercase()] = obj.getInt(k)
            }
        }

        return Qwen3Config(
            hiddenSize = tcfg.optInt("hidden_size", 1024),
            numTalkerLayers = tcfg.optInt("num_hidden_layers", 28),
            numCpLayers = cpCfg.optInt("num_hidden_layers", 5),
            numKvHeads = tcfg.optInt("num_key_value_heads", 8),
            headDim = tcfg.optInt("head_dim", 128),
            numCodeGroups = tcfg.optInt("num_code_groups", 16),
            vocabSize = tcfg.optInt("vocab_size", 3072),
            codecEosId = tcfg.optInt("codec_eos_token_id", 2150),
            codecPadId = tcfg.optInt("codec_pad_id", 2148),
            codecBosId = tcfg.optInt("codec_bos_id", 2149),
            codecThinkId = tcfg.optInt("codec_think_id", 2154),
            codecNothinkId = tcfg.optInt("codec_nothink_id", 2155),
            codecThinkBosId = tcfg.optInt("codec_think_bos_id", 2156),
            codecThinkEosId = tcfg.optInt("codec_think_eos_id", 2157),
            ttsBosId = root.optLong("tts_bos_token_id", 151672L),
            ttsEosId = root.optLong("tts_eos_token_id", 151673L),
            ttsPadId = root.optLong("tts_pad_token_id", 151671L),
            spkIds = spkMap,
            spkIsDialect = dialectMap,
            codecLanguageIds = langMap
        )
    }

    override fun listVoices(): List<VoicePreset> {
        return RecommendedModelCatalog.findById(modelRecord.modelId)?.voices.orEmpty()
    }

    override fun release() {
        runCatching { talkerSess?.close() }
        runCatching { cpBackboneSess?.close() }
        runCatching { decoderSess?.close() }
        cpHeadSessions.forEach { runCatching { it.close() } }
        cpHeadSessions.clear()
        runCatching { textEmbedReader?.close() }
        runCatching { cpCodecEmbedReader?.close() }
        talkerSess = null
        cpBackboneSess = null
        decoderSess = null
        textEmbedReader = null
        cpCodecEmbedReader = null
    }
}
