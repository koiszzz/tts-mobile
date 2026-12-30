package com.voicebox.tts.data.model

data class AppSettings(
    val activeModelId: String = "kokoro-82m",
    val activeModelTier: String = "INT8",
    val activeVoiceId: String = "kokoro_zf_xiaojing",
    val speechRate: Float = 1.0f,
    val systemDefaultSpeed: Float = 1.0f,
    val systemDefaultPitch: Float = 1.0f,
    val streamingSynthesisEnabled: Boolean = true,
    val routeZhModelId: String = "kokoro-82m",
    val routeEnModelId: String = "kitten-tts",
    val routeOtherModelId: String = "supertonic",
    val preferredHub: HubSource = HubSource.MODELSCOPE,
    val hfMirrorUrl: String = "https://hf-mirror.com",
    val hfToken: String = "",
    val modelScopeToken: String = "",
    val wifiOnlyDownload: Boolean = true,
    val cpuThreads: Int = 4,
    val gpuNpuAccelEnabled: Boolean = true,
    val serverEnabled: Boolean = false,
    val serverPort: Int = 8765,
    val serverAuthEnabled: Boolean = true,
    val serverPairingCode: String = "4829",
    val serverDefaultModelId: String = "kokoro-82m",
    val serverDefaultModelTier: String = "",
    val serverMaxChars: Int = 500,
    val referenceAudioPath: String = ""
)
