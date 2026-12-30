package com.voicebox.tts.engine

import ai.onnxruntime.OnnxTensor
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
import kotlin.math.abs

class TinyVocaOnnxBackend(
    override val modelRecord: InstalledModelRecord
) : TtsBackend {

    private data class TinyVocaMeta(
        val symbolToId: Map<String, Long>,
        val maxTokens: Int = 512,
        val maxFrames: Int = 3000,
        val hop: Int = 256,
        val sampleRate: Int = 24000
    )

    private val mutex = Mutex()
    private var env: OrtEnvironment? = null
    private var zhSession: OrtSession? = null
    private var enSession: OrtSession? = null
    private var zhMeta = TinyVocaMeta(emptyMap())
    private var enMeta = TinyVocaMeta(emptyMap())
    private var pinyinMap: Map<Int, String> = emptyMap()
    override var activeExecutionProvider: String = "CPU"

    override suspend fun load(numThreads: Int, useHardwareAccel: Boolean) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (zhSession != null || enSession != null) return@withLock
            val root = File(modelRecord.localDir)
            val ortEnv = OrtEnvironment.getEnvironment()
            env = ortEnv
            val providers = linkedSetOf<String>()

            try {
                val tier = modelRecord.tier.lowercase()
                val zhModel = File(root, "zh/onnx/$tier.onnx").takeIf { it.exists() }
                    ?: root.walkTopDown().firstOrNull { it.path.contains("zh") && it.extension == "onnx" }
                val enModel = File(root, "en/onnx/$tier.onnx").takeIf { it.exists() }
                    ?: root.walkTopDown().firstOrNull { it.path.contains("en") && it.extension == "onnx" }

                if (zhModel != null) {
                    val (sess, ep) = OrtHardwareAccel.createSession(
                        env = ortEnv,
                        modelPath = zhModel.absolutePath,
                        threads = numThreads.coerceIn(1, 4),
                        useHardwareAccel = useHardwareAccel,
                        allowQnnNpu = true,
                        allowNnapi = true,
                        allowXnnpack = true
                    )
                    zhSession = sess
                    providers += ep
                    val cfg = File(zhModel.parentFile, "config.json")
                    if (cfg.exists()) zhMeta = parseConfig(cfg.readText())
                }
                if (enModel != null) {
                    val (sess, ep) = OrtHardwareAccel.createSession(
                        env = ortEnv,
                        modelPath = enModel.absolutePath,
                        threads = numThreads.coerceIn(1, 4),
                        useHardwareAccel = useHardwareAccel,
                        allowQnnNpu = true,
                        allowNnapi = true,
                        allowXnnpack = true
                    )
                    enSession = sess
                    providers += ep
                    val cfg = File(enModel.parentFile, "config.json")
                    if (cfg.exists()) enMeta = parseConfig(cfg.readText())
                }

                val pyDict = File(root, "runtime/pypinyin/pinyin_dict.json").takeIf { it.exists() }
                    ?: root.walkTopDown().firstOrNull { it.name == "pinyin_dict.json" }
                if (pyDict != null) {
                    pinyinMap = parsePinyinDict(pyDict.readText())
                }

                require(zhSession != null || enSession != null) {
                    "Tiny-Voca 模型目录中未找到 zh/en .onnx 文件"
                }
                activeExecutionProvider = providers.joinToString(" / ").ifBlank { "CPU" }
            } catch (t: Throwable) {
                release()
                throw t
            }
        }
    }

    override suspend fun synthesize(request: TtsSynthesisRequest): SynthesizedAudio = withContext(Dispatchers.IO) {
        val maxLen = (200 * request.speed.coerceIn(0.5f, 2.0f)).toInt().coerceIn(40, 220)
        val chunks = TextChunker.splitForFastStartStreaming(request.text, firstChunkMaxChars = maxLen, nextChunkMaxChars = maxLen)
            .ifEmpty { listOf(request.text.trim()) }
        val waves = mutableListOf<FloatArray>()
        var sampleRate = 24000
        for ((idx, chunk) in chunks.withIndex()) {
            val out = synthesizeSingleChunk(chunk, request.speed, request.pitch, request.speakerId, seed = 42L + idx)
            sampleRate = out.sampleRate
            if (out.samples.isNotEmpty()) waves += out.samples
        }
        if (waves.isEmpty()) return@withContext SynthesizedAudio(FloatArray(0), sampleRate)
        val combined = concatFloatArrays(waves)
        SynthesizedAudio(normalizePeak(combined), sampleRate)
    }

    override suspend fun synthesizeStreaming(
        request: TtsSynthesisRequest,
        onChunk: suspend (samples: FloatArray, sampleRate: Int) -> Boolean
    ) {
        val maxLen = (200 * request.speed.coerceIn(0.5f, 2.0f)).toInt().coerceIn(40, 220)
        val chunks = TextChunker.splitForFastStartStreaming(request.text, firstChunkMaxChars = 28, nextChunkMaxChars = maxLen)
            .ifEmpty { listOf(request.text.trim()) }
        for ((idx, chunk) in chunks.withIndex()) {
            val out = withContext(Dispatchers.IO) {
                synthesizeSingleChunk(chunk, request.speed, request.pitch, request.speakerId, seed = 42L + idx)
            }
            if (out.samples.isNotEmpty()) {
                val keepGoing = onChunk(normalizePeak(out.samples), out.sampleRate)
                if (!keepGoing) break
            }
        }
    }

    private suspend fun synthesizeSingleChunk(
        chunkText: String,
        speedVal: Float,
        pitchVal: Float,
        speakerId: Int,
        seed: Long
    ): SynthesizedAudio = mutex.withLock {
        val ortEnv = env ?: error("ONNX 环境未初始化")
        val isZh = TextChunker.detectLanguageGroup(chunkText) == "zh"
        val session = if (isZh) zhSession ?: enSession else enSession ?: zhSession
        requireNotNull(session) { "Tiny-Voca 会话未就绪" }
        val meta = if (isZh && zhSession != null) zhMeta else enMeta

        val phonemized = if (isZh && zhSession != null) {
            TinyVocaFrontend.phonemizeZh(chunkText, pinyinMap, meta.symbolToId)
        } else {
            TinyVocaFrontend.phonemizeEn(chunkText, meta.symbolToId)
        }

        val maxTok = (meta.maxTokens - 12).coerceAtLeast(32)
        val tokenIds = if (phonemized.tokenIds.size > maxTok) {
            phonemized.tokenIds.copyOf(maxTok).also { it[it.lastIndex] = phonemized.tokenIds.last() }
        } else phonemized.tokenIds
        val stress = if (phonemized.stress.size > maxTok) {
            phonemized.stress.copyOf(maxTok)
        } else phonemized.stress

        if (tokenIds.size <= 2) {
            return@withLock SynthesizedAudio(FloatArray(0), meta.sampleRate)
        }

        val n = tokenIds.size.toLong()
        val inputNames = session.inputNames
        val inputs = mutableMapOf<String, OnnxTensor>()
        try {
            if ("tokens" in inputNames) {
                inputs["tokens"] = OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(tokenIds), longArrayOf(1L, n))
            }
            if ("stress" in inputNames) {
                inputs["stress"] = OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(stress), longArrayOf(1L, n))
            }
            if ("voice" in inputNames) {
                inputs["voice"] = OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(longArrayOf(speakerId.toLong().coerceAtLeast(0L))), longArrayOf(1L))
            }
            if ("speed" in inputNames) {
                inputs["speed"] = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(floatArrayOf(speedVal.coerceIn(0.5f, 2.0f))), longArrayOf(1L))
            }
            if ("pitch_shift" in inputNames) {
                val shift = ((pitchVal - 1.0f) * 0.2f).coerceIn(-0.5f, 0.5f)
                inputs["pitch_shift"] = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(floatArrayOf(shift)), longArrayOf(1L))
            }
            if ("pitch_range" in inputNames) {
                inputs["pitch_range"] = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(floatArrayOf(1.0f)), longArrayOf(1L))
            }
            if ("noise" in inputNames) {
                val noiseLen = meta.maxFrames * meta.hop
                val noise = generateGaussianNoise(noiseLen, seed)
                inputs["noise"] = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(noise), longArrayOf(1L, noiseLen.toLong()))
            }

            session.run(inputs).use { results ->
                val audioTensor = results.get("audio").orElse(null) ?: results.get(0)
                val samples = flattenToFloatArray(audioTensor.value)
                SynthesizedAudio(samples = samples, sampleRate = meta.sampleRate)
            }
        } finally {
            inputs.values.forEach { runCatching { it.close() } }
        }
    }

    override fun listVoices(): List<VoicePreset> {
        return RecommendedModelCatalog.findById(modelRecord.modelId)?.voices ?: listOf(
            VoicePreset("maid_zh", "AI 女仆 K2-3481 · 中文", "zh-CN", 0),
            VoicePreset("maid_en", "AI 女仆 K2-3481 · 英文", "en-US", 0)
        )
    }

    override fun release() {
        runCatching { zhSession?.close() }
        runCatching { enSession?.close() }
        zhSession = null
        enSession = null
    }

    private fun parseConfig(jsonText: String): TinyVocaMeta = runCatching {
        val root = JSONObject(jsonText)
        val map = mutableMapOf<String, Long>()
        val symbolsArr = root.optJSONArray("symbols") ?: root.optJSONArray("phonemes") ?: root.optJSONArray("vocab")
        if (symbolsArr != null) {
            for (i in 0 until symbolsArr.length()) {
                map[symbolsArr.getString(i)] = i.toLong()
            }
        }
        TinyVocaMeta(
            symbolToId = map,
            maxTokens = root.optInt("max_tokens", 512),
            maxFrames = root.optInt("max_frames", 3000),
            hop = root.optInt("hop", 256),
            sampleRate = root.optInt("sample_rate", 24000)
        )
    }.getOrDefault(TinyVocaMeta(emptyMap()))

    private fun parsePinyinDict(jsonText: String): Map<Int, String> = runCatching {
        val obj = JSONObject(jsonText)
        val out = HashMap<Int, String>(obj.length())
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            k.toIntOrNull()?.let { code -> out[code] = obj.optString(k) }
        }
        out
    }.getOrDefault(emptyMap())

    private fun flattenToFloatArray(value: Any?): FloatArray = when (value) {
        is FloatArray -> value
        is Array<*> -> value.flatMap { flattenToFloatArray(it).toList() }.toFloatArray()
        else -> FloatArray(0)
    }

    private fun normalizePeak(audio: FloatArray): FloatArray {
        var peak = 0f
        for (s in audio) {
            val a = abs(s)
            if (a > peak) peak = a
        }
        if (peak <= 0.99f || peak <= 1e-6f) return audio
        val scale = 0.99f / peak
        return FloatArray(audio.size) { i -> audio[i] * scale }
    }

    private fun concatFloatArrays(arrays: List<FloatArray>): FloatArray {
        val total = arrays.sumOf { it.size }
        val out = FloatArray(total)
        var pos = 0
        for (arr in arrays) {
            System.arraycopy(arr, 0, out, pos, arr.size)
            pos += arr.size
        }
        return out
    }

    companion object {
        fun generateGaussianNoise(length: Int, seed: Long = 42L): FloatArray {
            val rng = Random(seed)
            return FloatArray(length) { rng.nextGaussian().toFloat() }
        }
    }
}
