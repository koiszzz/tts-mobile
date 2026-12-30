package com.voicebox.tts.engine

import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKittenModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsMatchaModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import com.voicebox.tts.data.model.InstalledModelRecord
import com.voicebox.tts.data.model.RecommendedModelCatalog
import com.voicebox.tts.data.model.RuntimeAdapter
import com.voicebox.tts.data.model.VoicePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class SherpaOnnxBackend(
    override val modelRecord: InstalledModelRecord
) : TtsBackend {

    private var tts: OfflineTts? = null
    private val mutex = Mutex()
    private var hasLexiconFiles: Boolean = false
    private var validSingleCodepoints: Set<Int> = emptySet()
    private var isEnglishOnlyModel: Boolean = false
    override var activeExecutionProvider: String = "CPU"

    override suspend fun load(numThreads: Int, useHardwareAccel: Boolean) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (tts != null) return@withLock
            val root = File(modelRecord.localDir)
            require(root.exists()) { "模型目录不存在: ${root.absolutePath}" }

            val baseDir = resolveEffectiveModelDir(root)
            val ruleFsts = collectRuleFsts(baseDir)
            val provider = if (useHardwareAccel) "nnapi" else "cpu"

            val modelConfig = tryBuildConfig(baseDir, numThreads.coerceIn(1, 8), provider)
            if (useHardwareAccel) {
                val nnapiEngine = runCatching {
                    OfflineTts(
                        assetManager = null,
                        config = OfflineTtsConfig(model = modelConfig, ruleFsts = ruleFsts)
                    )
                }.getOrNull()
                if (nnapiEngine != null) {
                    tts = nnapiEngine
                    activeExecutionProvider = "NNAPI (NPU/GPU)"
                    return@withLock
                }
            }

            val cpuConfig = modelConfig.copy(provider = "cpu")
            tts = OfflineTts(
                assetManager = null,
                config = OfflineTtsConfig(model = cpuConfig, ruleFsts = ruleFsts)
            )
            activeExecutionProvider = "CPU"
        }
    }

    override suspend fun synthesize(request: TtsSynthesisRequest): SynthesizedAudio = withContext(Dispatchers.IO) {
        mutex.withLock {
            val engine = tts ?: error("模型尚未加载: ${modelRecord.modelName}")
            val maxSid = (engine.numSpeakers() - 1).coerceAtLeast(0)
            val sid = request.speakerId.coerceIn(0, maxSid)
            val speed = request.speed.coerceIn(0.5f, 2.0f)
            val generated = generateAudio(engine, request.text, sid, speed)
            SynthesizedAudio(
                samples = generated.samples,
                sampleRate = generated.sampleRate
            )
        }
    }

    override suspend fun synthesizeStreaming(
        request: TtsSynthesisRequest,
        onChunk: suspend (samples: FloatArray, sampleRate: Int) -> Boolean
    ) {
        val chunks = TextChunker.splitForFastStartStreaming(request.text)
            .ifEmpty { listOf(request.text.trim()) }
        var aborted = false
        for (chunk in chunks) {
            if (aborted) break
            val audio = withContext(Dispatchers.IO) {
                mutex.withLock {
                    val engine = tts ?: error("模型尚未加载: ${modelRecord.modelName}")
                    val maxSid = (engine.numSpeakers() - 1).coerceAtLeast(0)
                    val sid = request.speakerId.coerceIn(0, maxSid)
                    val speed = request.speed.coerceIn(0.5f, 2.0f)
                    val generated = generateAudio(engine, chunk, sid, speed) { _ ->
                        if (aborted) 0 else 1
                    }
                    SynthesizedAudio(generated.samples, generated.sampleRate)
                }
            }
            if (audio.samples.isNotEmpty()) {
                if (!onChunk(audio.samples, audio.sampleRate)) {
                    aborted = true
                    break
                }
            }
        }
    }

    private fun generateAudio(
        engine: OfflineTts,
        text: String,
        sid: Int,
        speed: Float,
        callback: ((FloatArray) -> Int)? = null
    ): GeneratedAudio {
        val trimmed = text.trim()
        require(trimmed.isNotEmpty()) { "请输入要朗读的文本" }

        val generated = if (modelRecord.runtimeAdapter == RuntimeAdapter.SHERPA_KITTEN && !hasLexiconFiles) {
            if (!EnglishIpaPhonemizer.containsEnglishText(trimmed)) {
                error("Kitten TTS 为纯英文模型，不支持朗读纯中文。请输入英文文本，或切换至 Kokoro-82M / MeloTTS / Matcha-TTS / VITS 中文多音色。")
            }
            val cps = EnglishIpaPhonemizer.textToCodepoints(trimmed, validSingleCodepoints)
            if (cps.isEmpty()) {
                error("Kitten TTS 未能从输入文本提取有效英文音素，请检查输入内容。")
            }
            val genCfg = GenerationConfig().apply {
                this.sid = sid
                this.speed = speed
                this.phonemeCodepoints = arrayOf(cps)
            }
            if (callback != null) {
                engine.generateWithConfigAndCallback(trimmed, genCfg, callback)
            } else {
                engine.generateWithConfig(trimmed, genCfg)
            }
        } else {
            if (callback != null) {
                engine.generateWithCallback(trimmed, sid, speed, callback)
            } else {
                engine.generate(trimmed, sid, speed)
            }
        }

        if (generated.samples.isEmpty()) {
            when {
                modelRecord.runtimeAdapter == RuntimeAdapter.SHERPA_VITS && !hasLexiconFiles ->
                    error(
                        "${modelRecord.modelName} 未生成音频：该 Piper 模型依赖已从 sherpa-onnx 2.0 移除的 GPL espeak-ng 前端且缺少 lexicon.txt 词典。" +
                            "请切换至推荐列表中的 Kokoro-82M、MeloTTS、Matcha-TTS 或 VITS 中文多音色 · Fanchen。"
                    )
                isEnglishOnlyModel ->
                    error("${modelRecord.modelName} 为纯英文模型，未生成有效音频，请输入英文文本或切换中文模型。")
                else ->
                    error("${modelRecord.modelName} 未生成有效音频，请检查输入文本语言是否与模型匹配。")
            }
        }
        return generated
    }

    override fun listVoices(): List<VoicePreset> {
        val catalogVoices = RecommendedModelCatalog.findById(modelRecord.modelId)?.voices.orEmpty()
        if (catalogVoices.isNotEmpty()) return catalogVoices
        val speakers = runCatching { tts?.numSpeakers() ?: 1 }.getOrDefault(1).coerceAtLeast(1)
        return (0 until speakers.coerceAtMost(12)).map { idx ->
            VoicePreset("spk_$idx", "音色 #$idx", "multi", speakerId = idx)
        }
    }

    override fun release() {
        runCatching { tts?.release() }
        tts = null
    }

    private fun tryBuildConfig(dir: File, numThreads: Int, provider: String): OfflineTtsModelConfig {
        val files = dir.walkTopDown().filter { it.isFile }.toList()
        fun findByName(vararg names: String): String {
            for (n in names) {
                val hit = files.firstOrNull { it.name.equals(n, ignoreCase = true) }
                if (hit != null) return hit.absolutePath
            }
            return ""
        }
        fun findFirstMatching(predicate: (File) -> Boolean): String {
            return files.firstOrNull(predicate)?.absolutePath ?: ""
        }
        fun findDirNamed(name: String): String {
            return dir.walkTopDown().firstOrNull { it.isDirectory && it.name.equals(name, ignoreCase = true) }?.absolutePath ?: ""
        }

        val espeakDir = findDirNamed("espeak-ng-data")
        val dictDir = findDirNamed("dict")
        val lexicons = files.filter { it.name.startsWith("lexicon", true) && it.name.endsWith(".txt", true) }
            .joinToString(",") { it.absolutePath }
        val tokensFile = files.firstOrNull { it.name.equals("tokens.txt", ignoreCase = true) }

        hasLexiconFiles = lexicons.isNotBlank()
        validSingleCodepoints = tokensFile?.let { EnglishIpaPhonemizer.loadSingleCodepointVocab(it) }.orEmpty()
        isEnglishOnlyModel = modelRecord.runtimeAdapter == RuntimeAdapter.SHERPA_KITTEN ||
            (modelRecord.modelId.contains("en", ignoreCase = true) && !modelRecord.modelId.contains("zh", ignoreCase = true))

        return when (modelRecord.runtimeAdapter) {
            RuntimeAdapter.SHERPA_KOKORO -> {
                val modelPath = findByName("model.int8.onnx", "model.onnx", "model.fp16.onnx")
                    .ifEmpty { findFirstMatching { it.extension.equals("onnx", true) } }
                val voicesPath = findByName("voices.bin")
                val tokensPath = findByName("tokens.txt")
                require(modelPath.isNotEmpty() && voicesPath.isNotEmpty() && tokensPath.isNotEmpty()) {
                    "Kokoro 模型缺少必需文件（model.onnx / voices.bin / tokens.txt）"
                }
                OfflineTtsModelConfig(
                    kokoro = OfflineTtsKokoroModelConfig(
                        model = modelPath,
                        voices = voicesPath,
                        tokens = tokensPath,
                        dataDir = espeakDir,
                        lexicon = lexicons,
                        dictDir = dictDir,
                        lengthScale = 1.0f
                    ),
                    numThreads = numThreads,
                    debug = false,
                    provider = provider
                )
            }

            RuntimeAdapter.SHERPA_KITTEN -> {
                val modelPath = findByName("model.fp16.onnx", "model.int8.onnx", "model.onnx")
                    .ifEmpty { findFirstMatching { it.extension.equals("onnx", true) } }
                val voicesPath = findByName("voices.bin")
                val tokensPath = findByName("tokens.txt")
                require(modelPath.isNotEmpty() && voicesPath.isNotEmpty() && tokensPath.isNotEmpty()) {
                    "Kitten TTS 缺少必需文件（model.onnx / voices.bin / tokens.txt）"
                }
                OfflineTtsModelConfig(
                    kitten = OfflineTtsKittenModelConfig(
                        model = modelPath,
                        voices = voicesPath,
                        tokens = tokensPath,
                        dataDir = espeakDir,
                        lengthScale = 1.0f,
                        lexicon = lexicons
                    ),
                    numThreads = numThreads,
                    debug = false,
                    provider = provider
                )
            }

            RuntimeAdapter.SHERPA_SUPERTONIC -> {
                val duration = findByName("duration_predictor.int8.onnx", "duration_predictor.onnx")
                    .ifEmpty { findFirstMatching { it.extension.equals("onnx", true) && it.name.contains("duration_predictor", true) } }
                val textEnc = findByName("text_encoder.int8.onnx", "text_encoder.onnx")
                    .ifEmpty { findFirstMatching { it.extension.equals("onnx", true) && it.name.contains("text_encoder", true) } }
                val vectorEst = findByName("vector_estimator.int8.onnx", "vector_estimator.onnx")
                    .ifEmpty { findFirstMatching { it.extension.equals("onnx", true) && it.name.contains("vector_estimator", true) } }
                val vocoder = findByName("vocoder.int8.onnx", "vocoder.onnx")
                    .ifEmpty { findFirstMatching { it.extension.equals("onnx", true) && it.name.contains("vocoder", true) } }
                val ttsJson = findByName("tts.json")
                val unicodeIndexer = findByName("unicode_indexer.bin")
                val voiceStyle = findByName("voice.bin", "voices.bin")
                    .ifEmpty { findFirstMatching { it.name.endsWith(".bin", true) && !it.name.contains("unicode") } }
                val missing = buildList {
                    if (duration.isEmpty()) add("duration_predictor.onnx")
                    if (textEnc.isEmpty()) add("text_encoder.onnx")
                    if (vectorEst.isEmpty()) add("vector_estimator.onnx")
                    if (vocoder.isEmpty()) add("vocoder.onnx")
                    if (ttsJson.isEmpty()) add("tts.json")
                    if (unicodeIndexer.isEmpty()) add("unicode_indexer.bin")
                    if (voiceStyle.isEmpty()) add("voice.bin")
                }
                require(missing.isEmpty()) {
                    "Supertonic 模型缺少组件（${missing.joinToString(" / ")}）。请删除该不完整社区包，改用推荐列表中的官方 Supertonic 完整包。"
                }
                OfflineTtsModelConfig(
                    supertonic = OfflineTtsSupertonicModelConfig(
                        durationPredictor = duration,
                        textEncoder = textEnc,
                        vectorEstimator = vectorEst,
                        vocoder = vocoder,
                        ttsJson = ttsJson,
                        unicodeIndexer = unicodeIndexer,
                        voiceStyle = voiceStyle
                    ),
                    numThreads = numThreads,
                    debug = false,
                    provider = provider
                )
            }

            RuntimeAdapter.SHERPA_MATCHA -> {
                val acoustic = findFirstMatching { it.extension.equals("onnx", true) && !it.name.contains("vocos", true) && !it.name.contains("hifi", true) }
                val vocoder = findFirstMatching { it.extension.equals("onnx", true) && (it.name.contains("vocos", true) || it.name.contains("hifi", true)) }
                val tokens = findByName("tokens.txt")
                OfflineTtsModelConfig(
                    matcha = OfflineTtsMatchaModelConfig(
                        acousticModel = acoustic,
                        vocoder = vocoder,
                        lexicon = lexicons,
                        tokens = tokens,
                        dataDir = espeakDir,
                        dictDir = dictDir
                    ),
                    numThreads = numThreads,
                    debug = false,
                    provider = provider
                )
            }

            else -> {
                val modelPath = findByName("model.int8.onnx", "model.onnx", "model.fp16.onnx")
                    .ifEmpty { findFirstMatching { it.extension.equals("onnx", true) } }
                val tokensPath = findByName("tokens.txt")
                require(modelPath.isNotEmpty() && tokensPath.isNotEmpty()) {
                    "通用 sherpa-onnx 模型缺少 .onnx 或 tokens.txt"
                }
                OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = modelPath,
                        lexicon = lexicons,
                        tokens = tokensPath,
                        dataDir = espeakDir,
                        dictDir = dictDir
                    ),
                    numThreads = numThreads,
                    debug = false,
                    provider = provider
                )
            }
        }
    }

    private fun collectRuleFsts(dir: File): String {
        val fstFiles = dir.walkTopDown()
            .filter { it.isFile && it.extension.equals("fst", ignoreCase = true) }
            .sortedBy { file ->
                val lower = file.name.lowercase()
                when {
                    lower.contains("phone") -> 0
                    lower.contains("date") -> 1
                    lower.contains("number") -> 2
                    lower.contains("heteronym") -> 3
                    else -> 4
                }
            }
            .map { it.absolutePath }
            .toList()
        return fstFiles.joinToString(",")
    }

    private fun resolveEffectiveModelDir(root: File): File {
        val children = root.listFiles().orEmpty()
        if (children.size == 1 && children[0].isDirectory) return children[0]
        return root
    }
}
