package com.voicebox.tts.engine

import com.voicebox.tts.data.model.InstalledModelRecord
import com.voicebox.tts.data.model.VoicePreset

data class TtsSynthesisRequest(
    val text: String,
    val modelId: String? = null,
    val modelTier: String? = null,
    val voiceId: String? = null,
    val speakerId: Int = 0,
    val speed: Float = 1.0f,
    val pitch: Float = 1.0f,
    val language: String = "zh-CN",
    val referenceAudioPath: String? = null
)

data class SynthesizedAudio(
    val samples: FloatArray,
    val sampleRate: Int
) {
    val durationMs: Long
        get() = if (sampleRate <= 0) 0L else (samples.size.toLong() * 1000L) / sampleRate.toLong()
}

interface TtsBackend {
    val modelRecord: InstalledModelRecord
    val activeExecutionProvider: String get() = "CPU"
    suspend fun load(numThreads: Int, useHardwareAccel: Boolean)
    suspend fun synthesize(request: TtsSynthesisRequest): SynthesizedAudio
    suspend fun synthesizeStreaming(
        request: TtsSynthesisRequest,
        onChunk: suspend (samples: FloatArray, sampleRate: Int) -> Boolean
    ) {
        val chunks = TextChunker.splitForStreaming(request.text)
        for (chunk in chunks) {
            val audio = synthesize(request.copy(text = chunk))
            if (!onChunk(audio.samples, audio.sampleRate)) break
        }
    }
    fun listVoices(): List<VoicePreset>
    fun release()
}
