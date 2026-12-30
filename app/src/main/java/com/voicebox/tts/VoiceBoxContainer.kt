package com.voicebox.tts

import android.content.Context
import com.voicebox.tts.data.device.DeviceProfiler
import com.voicebox.tts.data.hub.HuggingFaceClient
import com.voicebox.tts.data.hub.ModelDownloadManager
import com.voicebox.tts.data.hub.ModelHubRepository
import com.voicebox.tts.data.hub.ModelScopeClient
import com.voicebox.tts.data.prefs.SettingsRepository
import com.voicebox.tts.engine.AudioPlaybackController
import com.voicebox.tts.engine.OrtHardwareAccel
import com.voicebox.tts.engine.TtsEngineManager
import com.voicebox.tts.engine.VoiceCloneRecorder
import com.voicebox.tts.service.SystemTtsHelper
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class VoiceBoxContainer(val context: Context) {

    init {
        OrtHardwareAccel.init(context)
    }

    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    val settingsRepository: SettingsRepository by lazy { SettingsRepository(context) }
    val deviceProfiler: DeviceProfiler by lazy { DeviceProfiler(context) }
    val modelScopeClient: ModelScopeClient by lazy { ModelScopeClient(httpClient) }
    val huggingFaceClient: HuggingFaceClient by lazy { HuggingFaceClient(httpClient) }

    val hubRepository: ModelHubRepository by lazy {
        ModelHubRepository(context, modelScopeClient, huggingFaceClient)
    }

    val downloadManager: ModelDownloadManager by lazy {
        ModelDownloadManager(
            context = context,
            httpClient = httpClient,
            modelScopeClient = modelScopeClient,
            huggingFaceClient = huggingFaceClient,
            onInstalled = { record ->
                hubRepository.registerInstalled(record)
                engineManager.unloadVariant(record.variantKey)
            }
        )
    }

    val engineManager: TtsEngineManager by lazy { TtsEngineManager(hubRepository) }
    val playbackController: AudioPlaybackController by lazy { AudioPlaybackController() }
    val voiceCloneRecorder: VoiceCloneRecorder by lazy { VoiceCloneRecorder(context) }
    val systemTtsHelper: SystemTtsHelper by lazy { SystemTtsHelper(context) }
}
