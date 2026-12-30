package com.voicebox.tts.service

import android.media.AudioFormat
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.Voice
import com.voicebox.tts.VoiceBoxApplication
import com.voicebox.tts.engine.TextChunker
import com.voicebox.tts.engine.TtsSynthesisRequest
import com.voicebox.tts.engine.WavEncoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.Locale

class VoiceBoxTtsService : TextToSpeechService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var stopped = false

    private var currentLanguage: Array<String> = arrayOf("zho", "CHN", "")

    private val supportedLocales = listOf(
        Locale.SIMPLIFIED_CHINESE,
        Locale.US,
        Locale.UK,
        Locale.JAPAN,
        Locale.KOREA
    )

    override fun onCreate() {
        super.onCreate()
        // Pre-warm the default model in background so the first novel paragraph speaks immediately
        val app = application as? VoiceBoxApplication ?: return
        serviceScope.launch {
            val settings = app.container.settingsRepository.currentSettings.value
            app.container.engineManager.prewarmDefault(settings)
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onIsLanguageAvailable(lang: String?, country: String?, variant: String?): Int {
        val code = lang.orEmpty().lowercase()
        return when {
            code in setOf("zho", "zh", "cmn", "eng", "en") -> TextToSpeech.LANG_COUNTRY_AVAILABLE
            code in setOf("jpn", "ja", "kor", "ko", "fra", "fr", "deu", "de", "spa", "es") -> TextToSpeech.LANG_AVAILABLE
            else -> TextToSpeech.LANG_NOT_SUPPORTED
        }
    }

    override fun onGetLanguage(): Array<String> = currentLanguage

    override fun onLoadLanguage(lang: String?, country: String?, variant: String?): Int {
        val avail = onIsLanguageAvailable(lang, country, variant)
        if (avail >= TextToSpeech.LANG_AVAILABLE && !lang.isNullOrBlank()) {
            currentLanguage = arrayOf(lang, country.orEmpty(), variant.orEmpty())
        }
        return avail
    }

    override fun onGetVoices(): MutableList<Voice> {
        return supportedLocales.map { locale ->
            val tag = "${locale.language}-${locale.country.ifEmpty { "XX" }}"
            Voice(
                "voicebox_$tag",
                locale,
                Voice.QUALITY_HIGH,
                Voice.LATENCY_LOW,
                false,
                setOf("local", "offline")
            )
        }.toMutableList()
    }

    override fun onLoadVoice(voiceName: String?): Int = TextToSpeech.SUCCESS

    override fun onStop() {
        stopped = true
    }

    override fun onSynthesizeText(request: SynthesisRequest?, callback: SynthesisCallback?) {
        if (callback == null || request == null) return
        val text = request.charSequenceText?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            callback.done()
            return
        }

        stopped = false
        val app = application as VoiceBoxApplication
        val container = app.container

        // Hot in-memory snapshot — zero DataStore disk I/O per paragraph
        val settings = container.settingsRepository.currentSettings.value
        val reqRate = (request.speechRate.takeIf { it > 0 } ?: 100) / 100f
        val reqPitch = (request.pitch.takeIf { it > 0 } ?: 100) / 100f
        val finalSpeed = (reqRate * settings.systemDefaultSpeed).coerceIn(0.5f, 2.0f)
        val finalPitch = (reqPitch * settings.systemDefaultPitch).coerceIn(0.5f, 2.0f)

        val synthesisRequest = TtsSynthesisRequest(
            text = text,
            modelId = settings.activeModelId,
            modelTier = settings.activeModelTier,
            voiceId = settings.activeVoiceId,
            speed = finalSpeed,
            pitch = finalPitch,
            language = request.language ?: "zh-CN"
        )

        var started = false
        val maxBuf = callback.maxBufferSize.coerceAtLeast(4096)

        val result = runBlocking {
            container.engineManager.synthesizeStreaming(
                request = synthesisRequest,
                settings = settings,
                streamingEnabled = settings.streamingSynthesisEnabled
            ) { samples, sampleRate ->
                if (stopped) return@synthesizeStreaming false
                if (!started) {
                    callback.start(sampleRate, AudioFormat.ENCODING_PCM_16BIT, 1)
                    started = true
                }
                val pcm = WavEncoder.floatToPcm16Bytes(samples)
                var offset = 0
                while (offset < pcm.size && !stopped) {
                    val count = (pcm.size - offset).coerceAtMost(maxBuf)
                    callback.audioAvailable(pcm, offset, count)
                    offset += count
                }
                !stopped
            }
        }

        if (result.isFailure && !stopped) {
            callback.error()
        } else {
            callback.done()
        }
    }
}
