package com.voicebox.tts.engine

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.voicebox.tts.data.model.InstalledModelRecord
import com.voicebox.tts.data.model.RecommendedModelCatalog
import com.voicebox.tts.data.model.RuntimeAdapter
import com.voicebox.tts.data.model.VoicePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class OnnxAutoregressiveBackend(
    override val modelRecord: InstalledModelRecord
) : TtsBackend {

    private val mutex = Mutex()
    private var env: OrtEnvironment? = null
    private val sessions = mutableMapOf<String, OrtSession>()

    override suspend fun load(numThreads: Int, useHardwareAccel: Boolean) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (sessions.isNotEmpty()) return@withLock
            val root = File(modelRecord.localDir)
            require(root.exists()) { "模型目录不存在: ${root.absolutePath}" }

            val onnxFiles = root.walkTopDown()
                .filter { it.isFile && it.extension.equals("onnx", ignoreCase = true) }
                .sortedBy { it.name }
                .toList()

            if (onnxFiles.isEmpty()) {
                error(
                    when (modelRecord.runtimeAdapter) {
                        RuntimeAdapter.ORT_QWEN3 ->
                            "已下载 ${modelRecord.modelName} 配置，但缺少移动端量化 ONNX/LiteRT-LM 子图权重。请在模型库搜索包含 .onnx 的社区转换包。"
                        RuntimeAdapter.ORT_COSYVOICE2 ->
                            "已下载 ${modelRecord.modelName}，但未检测到已转换的 ONNX/MNN 分图权重（LLM/Flow/HiFT）。"
                        else ->
                            "模型目录未找到可加载的 .onnx 文件: ${root.absolutePath}"
                    }
                )
            }

            val ortEnv = OrtEnvironment.getEnvironment()
            env = ortEnv
            try {
                OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(numThreads.coerceIn(1, 6))
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
                }.use { opts ->
                    for (file in onnxFiles.take(4)) {
                        sessions[file.name] = ortEnv.createSession(file.absolutePath, opts)
                    }
                }
            } catch (t: Throwable) {
                release()
                throw t
            }
        }
    }

    override suspend fun synthesize(request: TtsSynthesisRequest): SynthesizedAudio = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (sessions.isEmpty()) error("模型会话尚未就绪: ${modelRecord.modelName}")
            val loadedNames = sessions.keys.joinToString("、")
            val refHint = if (modelRecord.supportsCloning && request.referenceAudioPath.isNullOrBlank()) {
                "（建议先在「3 秒声音克隆」中录制或上传参考音频）"
            } else ""
            error(
                "已成功通过 ONNX Runtime 加载 ${modelRecord.modelName} 子图（$loadedNames）。" +
                    "当前版本对该自回归分图模型的完整解码调度正在适配中$refHint；" +
                    "系统 TTS 与局域网服务建议优先使用 Kokoro-82M / Supertonic / Kitten TTS。"
            )
        }
    }

    override fun listVoices(): List<VoicePreset> {
        return RecommendedModelCatalog.findById(modelRecord.modelId)?.voices ?: listOf(
            VoicePreset("clone_ref", "参考音克隆", "multi", 0)
        )
    }

    override fun release() {
        sessions.values.forEach { runCatching { it.close() } }
        sessions.clear()
    }
}
