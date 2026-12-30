package com.voicebox.tts.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.voicebox.tts.data.model.AppSettings
import com.voicebox.tts.data.model.HubSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

private val Context.voiceBoxDataStore: DataStore<Preferences> by preferencesDataStore(name = "voicebox_settings")

class SettingsRepository(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private object Keys {
        val ACTIVE_MODEL_ID = stringPreferencesKey("active_model_id")
        val ACTIVE_MODEL_TIER = stringPreferencesKey("active_model_tier")
        val ACTIVE_VOICE_ID = stringPreferencesKey("active_voice_id")
        val SPEECH_RATE = floatPreferencesKey("speech_rate")
        val SYSTEM_SPEED = floatPreferencesKey("system_default_speed")
        val SYSTEM_PITCH = floatPreferencesKey("system_default_pitch")
        val STREAMING_ENABLED = booleanPreferencesKey("streaming_synthesis_enabled")
        val ROUTE_ZH = stringPreferencesKey("route_zh_model_id")
        val ROUTE_EN = stringPreferencesKey("route_en_model_id")
        val ROUTE_OTHER = stringPreferencesKey("route_other_model_id")
        val PREFERRED_HUB = stringPreferencesKey("preferred_hub")
        val HF_MIRROR_URL = stringPreferencesKey("hf_mirror_url")
        val HF_TOKEN = stringPreferencesKey("hf_token")
        val MODELSCOPE_TOKEN = stringPreferencesKey("modelscope_token")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only_download")
        val CPU_THREADS = intPreferencesKey("cpu_threads")
        val GPU_NPU_ACCEL = booleanPreferencesKey("gpu_npu_accel_enabled")
        val SERVER_ENABLED = booleanPreferencesKey("server_enabled")
        val SERVER_PORT = intPreferencesKey("server_port")
        val SERVER_AUTH_ENABLED = booleanPreferencesKey("server_auth_enabled")
        val SERVER_PAIRING_CODE = stringPreferencesKey("server_pairing_code")
        val SERVER_DEFAULT_MODEL_ID = stringPreferencesKey("server_default_model_id")
        val SERVER_DEFAULT_MODEL_TIER = stringPreferencesKey("server_default_model_tier")
        val SERVER_MAX_CHARS = intPreferencesKey("server_max_chars")
        val REFERENCE_AUDIO_PATH = stringPreferencesKey("reference_audio_path")
    }

    val settingsFlow: Flow<AppSettings> = context.voiceBoxDataStore.data.map { prefs ->
        AppSettings(
            activeModelId = prefs[Keys.ACTIVE_MODEL_ID] ?: "kokoro-82m",
            activeModelTier = prefs[Keys.ACTIVE_MODEL_TIER] ?: "INT8",
            activeVoiceId = prefs[Keys.ACTIVE_VOICE_ID] ?: "kokoro_zf_xiaojing",
            speechRate = prefs[Keys.SPEECH_RATE] ?: 1.0f,
            systemDefaultSpeed = prefs[Keys.SYSTEM_SPEED] ?: 1.0f,
            systemDefaultPitch = prefs[Keys.SYSTEM_PITCH] ?: 1.0f,
            streamingSynthesisEnabled = prefs[Keys.STREAMING_ENABLED] ?: true,
            routeZhModelId = prefs[Keys.ROUTE_ZH] ?: "kokoro-82m",
            routeEnModelId = prefs[Keys.ROUTE_EN] ?: "kitten-tts",
            routeOtherModelId = prefs[Keys.ROUTE_OTHER] ?: "supertonic",
            preferredHub = prefs[Keys.PREFERRED_HUB]?.let { runCatching { HubSource.valueOf(it) }.getOrNull() }
                ?: HubSource.MODELSCOPE,
            hfMirrorUrl = prefs[Keys.HF_MIRROR_URL] ?: "https://hf-mirror.com",
            hfToken = prefs[Keys.HF_TOKEN] ?: "",
            modelScopeToken = prefs[Keys.MODELSCOPE_TOKEN] ?: "",
            wifiOnlyDownload = prefs[Keys.WIFI_ONLY] ?: true,
            cpuThreads = prefs[Keys.CPU_THREADS] ?: 4,
            gpuNpuAccelEnabled = prefs[Keys.GPU_NPU_ACCEL] ?: true,
            serverEnabled = prefs[Keys.SERVER_ENABLED] ?: false,
            serverPort = prefs[Keys.SERVER_PORT] ?: 8765,
            serverAuthEnabled = prefs[Keys.SERVER_AUTH_ENABLED] ?: true,
            serverPairingCode = prefs[Keys.SERVER_PAIRING_CODE] ?: "4829",
            serverDefaultModelId = prefs[Keys.SERVER_DEFAULT_MODEL_ID] ?: "kokoro-82m",
            serverDefaultModelTier = prefs[Keys.SERVER_DEFAULT_MODEL_TIER] ?: "",
            serverMaxChars = prefs[Keys.SERVER_MAX_CHARS] ?: 500,
            referenceAudioPath = prefs[Keys.REFERENCE_AUDIO_PATH] ?: ""
        )
    }

    // Hot in-memory snapshot so VoiceBoxTtsService & LAN server avoid DataStore I/O per paragraph
    val currentSettings: StateFlow<AppSettings> = settingsFlow
        .stateIn(scope, SharingStarted.Eagerly, AppSettings())

    suspend fun setActiveModel(modelId: String, tier: String? = null, voiceId: String? = null) {
        context.voiceBoxDataStore.edit {
            it[Keys.ACTIVE_MODEL_ID] = modelId
            if (!tier.isNullOrBlank()) it[Keys.ACTIVE_MODEL_TIER] = tier.uppercase()
            if (voiceId != null) it[Keys.ACTIVE_VOICE_ID] = voiceId
        }
    }

    suspend fun setActiveVoice(voiceId: String) {
        context.voiceBoxDataStore.edit { it[Keys.ACTIVE_VOICE_ID] = voiceId }
    }

    suspend fun setSpeechRate(rate: Float) {
        context.voiceBoxDataStore.edit { it[Keys.SPEECH_RATE] = rate.coerceIn(0.5f, 2.0f) }
    }

    suspend fun setSystemSpeechPrefs(speed: Float? = null, pitch: Float? = null, streaming: Boolean? = null) {
        context.voiceBoxDataStore.edit {
            if (speed != null) it[Keys.SYSTEM_SPEED] = speed.coerceIn(0.5f, 2.0f)
            if (pitch != null) it[Keys.SYSTEM_PITCH] = pitch.coerceIn(0.5f, 2.0f)
            if (streaming != null) it[Keys.STREAMING_ENABLED] = streaming
        }
    }

    suspend fun setLanguageRoute(langGroup: String, modelId: String) {
        context.voiceBoxDataStore.edit {
            when (langGroup) {
                "zh" -> it[Keys.ROUTE_ZH] = modelId
                "en" -> it[Keys.ROUTE_EN] = modelId
                else -> it[Keys.ROUTE_OTHER] = modelId
            }
        }
    }

    suspend fun setHubPreferences(
        preferredHub: HubSource? = null,
        hfMirrorUrl: String? = null,
        hfToken: String? = null,
        modelScopeToken: String? = null,
        wifiOnly: Boolean? = null
    ) {
        context.voiceBoxDataStore.edit {
            if (preferredHub != null) it[Keys.PREFERRED_HUB] = preferredHub.name
            if (hfMirrorUrl != null) it[Keys.HF_MIRROR_URL] = hfMirrorUrl.trim()
            if (hfToken != null) it[Keys.HF_TOKEN] = hfToken.trim()
            if (modelScopeToken != null) it[Keys.MODELSCOPE_TOKEN] = modelScopeToken.trim()
            if (wifiOnly != null) it[Keys.WIFI_ONLY] = wifiOnly
        }
    }

    suspend fun setComputePrefs(cpuThreads: Int? = null, gpuNpuAccel: Boolean? = null) {
        context.voiceBoxDataStore.edit {
            if (cpuThreads != null) it[Keys.CPU_THREADS] = cpuThreads.coerceIn(1, 8)
            if (gpuNpuAccel != null) it[Keys.GPU_NPU_ACCEL] = gpuNpuAccel
        }
    }

    suspend fun setServerPrefs(
        enabled: Boolean? = null,
        port: Int? = null,
        authEnabled: Boolean? = null,
        pairingCode: String? = null,
        defaultModelId: String? = null,
        defaultModelTier: String? = null,
        maxChars: Int? = null
    ) {
        context.voiceBoxDataStore.edit {
            if (enabled != null) it[Keys.SERVER_ENABLED] = enabled
            if (port != null) it[Keys.SERVER_PORT] = port.coerceIn(1024, 65535)
            if (authEnabled != null) it[Keys.SERVER_AUTH_ENABLED] = authEnabled
            if (pairingCode != null) it[Keys.SERVER_PAIRING_CODE] = pairingCode
            if (defaultModelId != null) it[Keys.SERVER_DEFAULT_MODEL_ID] = defaultModelId
            if (defaultModelTier != null) it[Keys.SERVER_DEFAULT_MODEL_TIER] = defaultModelTier.uppercase()
            if (maxChars != null) it[Keys.SERVER_MAX_CHARS] = maxChars.coerceIn(50, 5000)
        }
    }

    suspend fun setReferenceAudioPath(path: String) {
        context.voiceBoxDataStore.edit { it[Keys.REFERENCE_AUDIO_PATH] = path }
    }
}
