package com.voicebox.tts.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.voicebox.tts.VoiceBoxApplication
import com.voicebox.tts.data.device.DeviceSpecs
import com.voicebox.tts.data.hub.MobileRunnabilityFilter
import com.voicebox.tts.data.hub.RunnabilityReport
import com.voicebox.tts.data.model.AppSettings
import com.voicebox.tts.data.model.CompatibilityLevel
import com.voicebox.tts.data.model.DownloadTaskState
import com.voicebox.tts.data.model.HubSource
import com.voicebox.tts.data.model.InstalledModelRecord
import com.voicebox.tts.data.model.ModelCategory
import com.voicebox.tts.data.model.RecommendedModelCatalog
import com.voicebox.tts.data.model.TtsModelItem
import com.voicebox.tts.data.model.formatBytes
import com.voicebox.tts.data.model.modelVariantKey
import com.voicebox.tts.engine.PlaybackUiState
import com.voicebox.tts.engine.TextChunker
import com.voicebox.tts.engine.TtsSynthesisRequest
import com.voicebox.tts.engine.WavEncoder
import com.voicebox.tts.service.DownloadForegroundService
import com.voicebox.tts.service.LanServerForegroundService
import com.voicebox.tts.service.LanServerRuntimeState
import com.voicebox.tts.service.LanTtsHttpServer
import com.voicebox.tts.service.ServerRequestLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import kotlin.random.Random

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as VoiceBoxApplication
    private val container = app.container

    val settings: StateFlow<AppSettings> = container.settingsRepository.currentSettings

    val installedModels: StateFlow<Map<String, InstalledModelRecord>> = container.hubRepository.installedModels
    val downloadTasks: StateFlow<Map<String, DownloadTaskState>> = container.downloadManager.tasks
    val playbackState: StateFlow<PlaybackUiState> = container.playbackController.state
    val isRecordingClone: StateFlow<Boolean> = container.voiceCloneRecorder.isRecording
    val lanServerState: StateFlow<LanServerRuntimeState> = LanServerForegroundService.runtimeState

    private val _deviceSpecs = MutableStateFlow(container.deviceProfiler.inspect())
    val deviceSpecs: StateFlow<DeviceSpecs> = _deviceSpecs.asStateFlow()

    private val _isSystemDefaultTts = MutableStateFlow(container.systemTtsHelper.isVoiceBoxDefaultEngine())
    val isSystemDefaultTts: StateFlow<Boolean> = _isSystemDefaultTts.asStateFlow()

    private val _synthesisText = MutableStateFlow(
        "欢迎使用声匣 TTS。所有语音均在手机本地离线合成，无需联网即可流畅朗读小说、新闻与学习资料。"
    )
    val synthesisText: StateFlow<String> = _synthesisText.asStateFlow()

    private val _isSynthesizing = MutableStateFlow(false)
    val isSynthesizing: StateFlow<Boolean> = _isSynthesizing.asStateFlow()
    val activeProviderLabel: StateFlow<String> = container.engineManager.activeProviderLabel

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedSource = MutableStateFlow(HubSource.ALL)
    val selectedSource: StateFlow<HubSource> = _selectedSource.asStateFlow()

    private val _selectedCategory = MutableStateFlow(ModelCategory.ALL)
    val selectedCategory: StateFlow<ModelCategory> = _selectedCategory.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _remoteSearchResults = MutableStateFlow<List<TtsModelItem>>(emptyList())
    val remoteSearchResults: StateFlow<List<TtsModelItem>> = _remoteSearchResults.asStateFlow()

    private val _searchError = MutableStateFlow<String?>(null)
    val searchError: StateFlow<String?> = _searchError.asStateFlow()

    private val _detailReport = MutableStateFlow<Map<String, RunnabilityReport>>(emptyMap())
    val detailReport: StateFlow<Map<String, RunnabilityReport>> = _detailReport.asStateFlow()

    private val _serverLogs = MutableStateFlow<List<ServerRequestLog>>(emptyList())
    val serverLogs: StateFlow<List<ServerRequestLog>> = _serverLogs.asStateFlow()

    private val _cacheBytes = MutableStateFlow(container.downloadManager.getCacheSizeBytes())
    val cacheBytes: StateFlow<Long> = _cacheBytes.asStateFlow()

    private val _toastMessage = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastMessage: SharedFlow<String> = _toastMessage.asSharedFlow()

    init {
        viewModelScope.launch {
            while (true) {
                val activeServer = LanServerForegroundService.activeServerRef
                if (activeServer != null) {
                    _serverLogs.value = activeServer.logs.value
                }
                delay(1200L)
            }
        }
        // Background pre-warm default engine on app launch for instant first playback
        viewModelScope.launch(Dispatchers.IO) {
            delay(400L)
            container.engineManager.prewarmDefault(settings.value)
        }
    }

    fun recommendedModels(): List<TtsModelItem> = container.hubRepository.getRecommendedModels()

    fun findModel(modelId: String): TtsModelItem {
        return container.hubRepository.findModelById(modelId) ?: RecommendedModelCatalog.MODELS.first()
    }

    fun compatibilityFor(model: TtsModelItem): CompatibilityLevel {
        return MobileRunnabilityFilter.evaluateCompatibility(model, _deviceSpecs.value)
    }

    fun installedVariantsFor(modelId: String): List<InstalledModelRecord> {
        return container.hubRepository.getInstalledVariants(modelId)
    }

    fun isVariantInstalled(modelId: String, tier: String): Boolean {
        return installedModels.value.containsKey(modelVariantKey(modelId, tier))
    }

    fun isVariantActive(modelId: String, tier: String): Boolean {
        val cur = settings.value
        return cur.activeModelId.equals(modelId, ignoreCase = true) &&
            cur.activeModelTier.equals(tier, ignoreCase = true) &&
            isVariantInstalled(modelId, tier)
    }

    fun hasAnyVariantInstalled(modelId: String): Boolean {
        return installedModels.value.values.any { it.modelId.equals(modelId, ignoreCase = true) }
    }

    fun downloadTaskFor(modelId: String, tier: String): DownloadTaskState? {
        return downloadTasks.value[modelVariantKey(modelId, tier)]
    }

    fun refreshSystemStatus() {
        _isSystemDefaultTts.value = container.systemTtsHelper.isVoiceBoxDefaultEngine()
        _deviceSpecs.value = container.deviceProfiler.inspect()
        _cacheBytes.value = container.downloadManager.getCacheSizeBytes()
        LanServerForegroundService.refreshHostIp()
    }

    fun updateSynthesisText(text: String) {
        _synthesisText.value = text
    }

    fun updateSpeechRate(rate: Float) {
        viewModelScope.launch { container.settingsRepository.setSpeechRate(rate) }
    }

    fun selectActiveModel(modelId: String, tier: String? = null, voiceId: String? = null) {
        val model = findModel(modelId)
        val resolvedTier = tier?.uppercase()
            ?: installedVariantsFor(modelId).firstOrNull()?.tier
            ?: model.primaryVariant?.tier
            ?: "INT8"
        val resolvedVoice = voiceId ?: model.voices.firstOrNull()?.id ?: "default"
        viewModelScope.launch {
            container.settingsRepository.setActiveModel(modelId, resolvedTier, resolvedVoice)
            emitToast("已切换：${model.name} ($resolvedTier)")
            container.engineManager.prewarmDefault(settings.value.copy(activeModelId = modelId, activeModelTier = resolvedTier))
        }
    }

    fun selectActiveVoice(voiceId: String, voiceName: String) {
        viewModelScope.launch {
            container.settingsRepository.setActiveVoice(voiceId)
            emitToast("已切换音色：$voiceName")
        }
    }

    fun synthesizeAndPlay() {
        val text = _synthesisText.value.trim()
        if (text.isEmpty()) {
            emitToast("请先输入要朗读的文字")
            return
        }
        if (_isSynthesizing.value) return

        val cur = settings.value
        val isHeavyAutoregressive = cur.activeModelId.equals("qwen3-tts-0.6b", ignoreCase = true) ||
            cur.activeModelId.equals("cosyvoice2-0.5b", ignoreCase = true)
        val streamingThreshold = if (isHeavyAutoregressive) 90 else 32
        val useStreaming = cur.streamingSynthesisEnabled && text.length > streamingThreshold
        if (useStreaming) {
            val chunks = TextChunker.splitForFastStartStreaming(text)
            _isSynthesizing.value = true
            container.playbackController.playStreaming(
                chunks = chunks,
                synthesizeChunk = { chunk ->
                    container.engineManager.synthesize(
                        request = TtsSynthesisRequest(
                            text = chunk,
                            modelId = cur.activeModelId,
                            modelTier = cur.activeModelTier,
                            voiceId = cur.activeVoiceId,
                            speed = cur.speechRate
                        ),
                        settings = cur
                    )
                },
                onFirstAudioReady = { _isSynthesizing.value = false },
                onError = { msg -> emitToast(msg) }
            )
            return
        }

        viewModelScope.launch {
            _isSynthesizing.value = true
            val result = container.engineManager.synthesize(
                request = TtsSynthesisRequest(
                    text = text,
                    modelId = cur.activeModelId,
                    modelTier = cur.activeModelTier,
                    voiceId = cur.activeVoiceId,
                    speed = cur.speechRate
                ),
                settings = cur
            )
            _isSynthesizing.value = false
            result.fold(
                onSuccess = { audio ->
                    if (audio.samples.isEmpty()) {
                        emitToast("模型未生成有效音频，请检查输入语言是否与模型匹配或切换其他模型")
                    } else {
                        container.playbackController.play(audio)
                    }
                },
                onFailure = { err -> emitToast(err.message ?: "合成失败") }
            )
        }
    }

    fun togglePlayPause() = container.playbackController.togglePlayPause()

    fun saveLastAudioToDevice() {
        val audio = container.playbackController.getLastAudio()
        if (audio == null || audio.samples.isEmpty()) {
            emitToast("暂无可保存的音频，请先点击「立即朗读」")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val dir = File(app.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: app.filesDir, "exports").apply { mkdirs() }
                val out = File(dir, "voicebox_${System.currentTimeMillis()}.wav")
                WavEncoder.writeWavFile(out, audio.samples, audio.sampleRate)
                out
            }.fold(
                onSuccess = { file -> emitToast("已保存音频：${file.name}") },
                onFailure = { err -> emitToast("保存失败：${err.message}") }
            )
        }
    }

    fun buildShareAudioIntent(): Intent? {
        val audio = container.playbackController.getLastAudio() ?: return null
        if (audio.samples.isEmpty()) return null
        val dir = File(app.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "voicebox_share.wav")
        WavEncoder.writeWavFile(file, audio.samples, audio.sampleRate)
        val uri: Uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = "audio/wav"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
        if (query.isBlank()) {
            _remoteSearchResults.value = emptyList()
            _searchError.value = null
        }
    }

    fun selectSource(source: HubSource) {
        _selectedSource.value = source
        if (_searchQuery.value.isNotBlank()) performSearch()
    }

    fun selectCategory(category: ModelCategory) {
        _selectedCategory.value = category
    }

    fun performSearch() {
        val q = _searchQuery.value.trim()
        if (q.isEmpty()) {
            _remoteSearchResults.value = emptyList()
            return
        }
        viewModelScope.launch {
            _isSearching.value = true
            _searchError.value = null
            val cur = settings.value
            val res = container.hubRepository.searchDualSource(
                query = q,
                source = _selectedSource.value,
                hfMirrorUrl = cur.hfMirrorUrl,
                hfToken = cur.hfToken,
                modelScopeToken = cur.modelScopeToken
            )
            _isSearching.value = false
            res.fold(
                onSuccess = { list -> _remoteSearchResults.value = list },
                onFailure = { err -> _searchError.value = err.message ?: "搜索失败，请检查网络连接" }
            )
        }
    }

    fun probeManifest(modelId: String, source: HubSource) {
        val model = findModel(modelId)
        viewModelScope.launch {
            val cur = settings.value
            val report = container.hubRepository.probeModelManifest(
                model = model,
                preferredSource = source,
                deviceSpecs = _deviceSpecs.value,
                hfMirrorUrl = cur.hfMirrorUrl,
                hfToken = cur.hfToken,
                modelScopeToken = cur.modelScopeToken
            )
            if (report != null) {
                _detailReport.value = _detailReport.value + (modelId to report)
            }
        }
    }

    fun startDownload(modelId: String, tier: String, source: HubSource) {
        val model = findModel(modelId)
        val variant = model.variants.firstOrNull { it.tier.equals(tier, ignoreCase = true) } ?: model.primaryVariant
        if (variant == null) {
            emitToast("该模型暂无可用端侧下载包，请先探测仓库文件树")
            return
        }
        val cur = settings.value
        container.downloadManager.startDownload(
            model = model,
            variant = variant,
            source = source,
            hfMirrorUrl = cur.hfMirrorUrl,
            hfToken = cur.hfToken,
            modelScopeToken = cur.modelScopeToken,
            wifiOnly = cur.wifiOnlyDownload,
            onNotificationUpdate = { title, msg, pct ->
                DownloadForegroundService.update(app, title, msg, pct)
            },
            onFinished = {
                DownloadForegroundService.stop(app)
                _cacheBytes.value = container.downloadManager.getCacheSizeBytes()
                _deviceSpecs.value = container.deviceProfiler.inspect()
            }
        )
    }

    fun cancelDownload(modelId: String, tier: String) {
        container.downloadManager.cancelDownload(modelVariantKey(modelId, tier))
        DownloadForegroundService.stop(app)
    }

    fun deleteModelVariant(variantKey: String) {
        viewModelScope.launch {
            container.engineManager.unloadVariant(variantKey)
            container.hubRepository.deleteInstalledVariant(variantKey)
            container.downloadManager.clearTaskState(variantKey)
            refreshSystemStatus()
            emitToast("已删除该量化版本")
        }
    }

    fun deleteModel(modelId: String) {
        viewModelScope.launch {
            container.engineManager.unloadIfMatches(modelId)
            container.hubRepository.deleteInstalled(modelId)
            refreshSystemStatus()
            emitToast("已删除本地模型文件")
        }
    }

    fun clearCache() {
        viewModelScope.launch(Dispatchers.IO) {
            val freed = container.downloadManager.clearDownloadCache()
            _cacheBytes.value = container.downloadManager.getCacheSizeBytes()
            emitToast("已清理缓存（释放 ${formatBytes(freed)}）")
        }
    }

    fun startCloneRecording() {
        container.voiceCloneRecorder.startRecording(
            onSaved = { file ->
                viewModelScope.launch {
                    container.settingsRepository.setReferenceAudioPath(file.absolutePath)
                    emitToast("已保存 3 秒参考音：${file.name}")
                }
            },
            onError = { msg -> emitToast(msg) }
        )
    }

    fun stopCloneRecording() = container.voiceCloneRecorder.stopRecording()

    fun importCloneReference(uri: Uri) {
        viewModelScope.launch {
            container.voiceCloneRecorder.importReferenceUri(uri).fold(
                onSuccess = { file ->
                    container.settingsRepository.setReferenceAudioPath(file.absolutePath)
                    emitToast("已导入参考音频：${file.name}")
                },
                onFailure = { err -> emitToast("导入失败：${err.message}") }
            )
        }
    }

    fun toggleLanServer(enable: Boolean) {
        val cur = settings.value
        viewModelScope.launch {
            container.settingsRepository.setServerPrefs(enabled = enable)
            if (enable) {
                LanServerForegroundService.start(app, cur.serverPort)
                emitToast("正在开启局域网共享服务...")
            } else {
                LanServerForegroundService.stop(app)
                emitToast("已关闭局域网共享服务")
            }
        }
    }

    fun updateServerAuth(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.setServerPrefs(authEnabled = enabled) }
    }

    fun regeneratePairingCode() {
        val code = Random.nextInt(1000, 9999).toString()
        viewModelScope.launch {
            container.settingsRepository.setServerPrefs(pairingCode = code)
            emitToast("已刷新配对码：$code")
        }
    }

    fun updateServerDefaultModel(modelId: String) {
        viewModelScope.launch {
            container.settingsRepository.setServerPrefs(defaultModelId = modelId)
            emitToast("已更新对外默认模型")
        }
    }

    fun buildLegadoConfig(): String {
        val cur = settings.value
        val base = lanServerState.value.baseUrl
        return LanTtsHttpServer.buildLegadoTtsConfigJson(base, cur.serverAuthEnabled, cur.serverPairingCode)
    }

    fun buildOpenAiExample(): String {
        val cur = settings.value
        val base = lanServerState.value.baseUrl
        return LanTtsHttpServer.buildOpenAiCurlExample(base, cur.serverAuthEnabled, cur.serverPairingCode)
    }

    fun openSystemTtsSettings() = container.systemTtsHelper.openSystemTtsSettings()

    fun testSystemSpeech() {
        container.systemTtsHelper.testSystemSpeech { _, message -> emitToast(message) }
    }

    fun updateLanguageRoute(langGroup: String, modelId: String) {
        viewModelScope.launch { container.settingsRepository.setLanguageRoute(langGroup, modelId) }
    }

    fun updateSystemSpeechPrefs(speed: Float? = null, pitch: Float? = null, streaming: Boolean? = null) {
        viewModelScope.launch { container.settingsRepository.setSystemSpeechPrefs(speed, pitch, streaming) }
    }

    fun updateHubPrefs(
        preferredHub: HubSource? = null,
        hfMirrorUrl: String? = null,
        hfToken: String? = null,
        modelScopeToken: String? = null,
        wifiOnly: Boolean? = null
    ) {
        viewModelScope.launch {
            container.settingsRepository.setHubPreferences(preferredHub, hfMirrorUrl, hfToken, modelScopeToken, wifiOnly)
        }
    }

    fun updateComputePrefs(cpuThreads: Int? = null, gpuNpuAccel: Boolean? = null) {
        viewModelScope.launch { container.settingsRepository.setComputePrefs(cpuThreads, gpuNpuAccel) }
    }

    fun emitToast(message: String) {
        _toastMessage.tryEmit(message)
    }

    override fun onCleared() {
        container.systemTtsHelper.release()
        container.playbackController.stop()
        super.onCleared()
    }
}
