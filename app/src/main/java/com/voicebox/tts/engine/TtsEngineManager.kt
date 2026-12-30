package com.voicebox.tts.engine

import com.voicebox.tts.data.hub.ModelHubRepository
import com.voicebox.tts.data.hub.ModelIntegrityChecker
import com.voicebox.tts.data.model.AppSettings
import com.voicebox.tts.data.model.InstalledModelRecord
import com.voicebox.tts.data.model.RecommendedModelCatalog
import com.voicebox.tts.data.model.RuntimeAdapter
import com.voicebox.tts.data.model.VoicePreset
import com.voicebox.tts.data.model.modelVariantKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class TtsEngineManager(
    private val hubRepository: ModelHubRepository
) {
    private val loadMutex = Mutex()
    private val cacheLock = Any()
    private val _activeProviderLabel = MutableStateFlow("待加载")
    val activeProviderLabel: StateFlow<String> = _activeProviderLabel.asStateFlow()

    // 2-slot LRU warm backend cache for lightweight models (< 350 MB) to eliminate reload lag on zh/en switching
    private val warmBackends = LinkedHashMap<String, TtsBackend>(4, 0.75f, true)

    // Small LRU audio cache for short repeated utterances (<= 60 chars, max 16 entries / ~8 MB floats)
    private data class AudioCacheKey(
        val variantKey: String,
        val voiceId: String,
        val speedBucket: Int,
        val text: String
    )
    private val audioCache = object : LinkedHashMap<AudioCacheKey, SynthesizedAudio>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<AudioCacheKey, SynthesizedAudio>?): Boolean {
            return size > 16 || totalCachedFloats() > 2_000_000L
        }
    }

    private fun totalCachedFloats(): Long = audioCache.values.sumOf { it.samples.size.toLong() }

    suspend fun prewarmDefault(settings: AppSettings) {
        runCatching {
            val target = resolveInstalledModel(
                request = TtsSynthesisRequest(text = "预热", modelId = settings.activeModelId, modelTier = settings.activeModelTier),
                settings = settings
            ) ?: return
            ensureLoaded(target, settings)
        }
    }

    suspend fun synthesize(
        request: TtsSynthesisRequest,
        settings: AppSettings
    ): Result<SynthesizedAudio> = runCatching {
        val targetRecord = resolveInstalledModel(request, settings)
            ?: error("尚未下载任何本地语音模型，请先前往「模型库」下载 Kokoro-82M、Supertonic、Kitten TTS 或 Tiny-Voca。")

        val resolvedVoiceId = request.voiceId ?: settings.activeVoiceId
        val cacheKey = if (request.text.length <= 60) {
            AudioCacheKey(
                variantKey = targetRecord.variantKey,
                voiceId = resolvedVoiceId,
                speedBucket = (request.speed * 10f).toInt(),
                text = request.text.trim()
            )
        } else null

        if (cacheKey != null) {
            synchronized(cacheLock) {
                audioCache[cacheKey]?.let { return@runCatching it }
            }
        }

        val backend = ensureLoaded(targetRecord, settings)
        val resolvedSpeakerId = resolveSpeakerId(request, backend)
        val audio = backend.synthesize(
            request.copy(
                speakerId = resolvedSpeakerId,
                referenceAudioPath = request.referenceAudioPath ?: settings.referenceAudioPath.takeIf { it.isNotBlank() }
            )
        )

        if (cacheKey != null && audio.samples.isNotEmpty() && audio.samples.size < 400_000) {
            synchronized(cacheLock) { audioCache[cacheKey] = audio }
        }
        audio
    }

    suspend fun synthesizeStreaming(
        request: TtsSynthesisRequest,
        settings: AppSettings,
        streamingEnabled: Boolean,
        onChunk: suspend (samples: FloatArray, sampleRate: Int) -> Boolean
    ): Result<Unit> = runCatching {
        val targetRecord = resolveInstalledModel(request, settings)
            ?: error("尚未下载任何本地语音模型")

        val backend = ensureLoaded(targetRecord, settings)
        val resolvedSpeakerId = resolveSpeakerId(request, backend)
        val enriched = request.copy(
            speakerId = resolvedSpeakerId,
            referenceAudioPath = request.referenceAudioPath ?: settings.referenceAudioPath.takeIf { it.isNotBlank() }
        )

        if (!streamingEnabled) {
            val audio = backend.synthesize(enriched)
            onChunk(audio.samples, audio.sampleRate)
            return@runCatching
        }

        val chunks = TextChunker.splitForFastStartStreaming(enriched.text)
            .ifEmpty { listOf(enriched.text.trim()) }

        TextChunker.runPrefetchPipeline(
            chunks = chunks,
            bufferCapacity = 4,
            producer = { chunk, _ ->
                backend.synthesize(enriched.copy(text = chunk))
            },
            consumer = { audio, _ ->
                if (audio.samples.isEmpty()) true else onChunk(audio.samples, audio.sampleRate)
            }
        )
    }

    fun getVoicesForModel(modelId: String): List<VoicePreset> {
        val loaded = synchronized(cacheLock) {
            warmBackends.values.firstOrNull { it.modelRecord.modelId.equals(modelId, ignoreCase = true) }
        }?.listVoices()
        if (!loaded.isNullOrEmpty()) return loaded
        return RecommendedModelCatalog.findById(modelId)?.voices ?: listOf(
            VoicePreset("default", "默认音色", "multi", 0)
        )
    }

    suspend fun unloadVariant(variantKey: String) {
        loadMutex.withLock {
            warmBackends.remove(variantKey)?.release()
            synchronized(cacheLock) {
                audioCache.keys.removeAll { it.variantKey == variantKey }
            }
        }
    }

    suspend fun unloadIfMatches(modelId: String) {
        loadMutex.withLock {
            val keys = warmBackends.keys.filter { key ->
                warmBackends[key]?.modelRecord?.modelId.equals(modelId, ignoreCase = true)
            }
            keys.forEach { warmBackends.remove(it)?.release() }
            synchronized(cacheLock) {
                audioCache.keys.removeAll { it.variantKey.startsWith("${modelId.lowercase()}::") }
            }
        }
    }

    fun releaseAll() {
        warmBackends.values.forEach { runCatching { it.release() } }
        warmBackends.clear()
        synchronized(cacheLock) { audioCache.clear() }
    }

    fun resolveRoutedModelId(text: String, settings: AppSettings): String {
        return when (TextChunker.detectLanguageGroup(text)) {
            "en" -> settings.routeEnModelId
            "other" -> settings.routeOtherModelId
            else -> settings.routeZhModelId
        }
    }

    private fun isMultilingualModel(modelId: String): Boolean {
        return modelId.lowercase() in setOf(
            "kokoro-82m", "supertonic", "uezo-maid-k2-3481-tiny-voca", "qwen3-tts-0.6b", "moss-tts-nano"
        )
    }

    private fun resolveInstalledModel(
        request: TtsSynthesisRequest,
        settings: AppSettings
    ): InstalledModelRecord? {
        val installed = hubRepository.installedModels.value
        if (installed.isEmpty()) return null

        // 1. Exact requested (modelId, modelTier)
        val reqId = request.modelId?.takeIf { it.isNotBlank() }
        val reqTier = request.modelTier?.takeIf { it.isNotBlank() }
        if (reqId != null && reqTier != null) {
            installed[modelVariantKey(reqId, reqTier)]?.let { return it }
        }
        // 2. Active (modelId, activeModelTier) when request matches active model or didn't specify tier
        if (reqId != null && reqId.equals(settings.activeModelId, ignoreCase = true)) {
            installed[modelVariantKey(settings.activeModelId, settings.activeModelTier)]?.let { return it }
        }
        if (reqId != null) {
            installed.values.firstOrNull {
                it.modelId.equals(reqId, ignoreCase = true) || it.modelName.equals(reqId, ignoreCase = true)
            }?.let { return it }
        }

        // 3. Multilingual stay-warm smart routing: avoid reloading model for short mixed-language segments
        val warmHit = synchronized(cacheLock) { warmBackends.values.lastOrNull() }?.modelRecord
        if (warmHit != null && isMultilingualModel(warmHit.modelId) && installed.containsKey(warmHit.variantKey)) {
            return warmHit
        }

        // 4. Exact active (modelId, activeModelTier)
        installed[modelVariantKey(settings.activeModelId, settings.activeModelTier)]?.let { return it }

        // 5. Language routed fallback
        val routed = resolveRoutedModelId(request.text, settings)
        installed.values.firstOrNull { it.modelId.equals(routed, ignoreCase = true) }?.let { return it }

        return installed.values.firstOrNull()
    }

    private suspend fun ensureLoaded(
        record: InstalledModelRecord,
        settings: AppSettings
    ): TtsBackend = loadMutex.withLock {
        warmBackends[record.variantKey]?.let {
            _activeProviderLabel.value = it.activeExecutionProvider
            return@withLock it
        }

        val catalogVariant = RecommendedModelCatalog.findById(record.modelId)
            ?.variants?.firstOrNull { it.tier.equals(record.tier, ignoreCase = true) }
        val integrity = ModelIntegrityChecker.checkInstalledVariant(record, catalogVariant)
        if (!integrity.isHealthy) {
            val preview = integrity.allIssues.take(3).joinToString("、")
            error(
                "${record.modelName} (${record.tier}) 检测到 ${integrity.allIssues.size} 个缺失或损坏文件（$preview）。" +
                    "请前往「模型库 → ${record.modelName}」点击「补全缺失权重」。"
            )
        }

        val isHeavy = record.sizeBytes >= 350L * 1024L * 1024L
        if (isHeavy) {
            // Release all cached backends before loading heavy 0.5B/0.6B models to prevent mobile OOM
            warmBackends.values.forEach { runCatching { it.release() } }
            warmBackends.clear()
        } else {
            // Evict any heavy model or oldest lightweight model when cache exceeds 2 slots
            val heavyKeys = warmBackends.entries.filter { it.value.modelRecord.sizeBytes >= 350L * 1024L * 1024L }.map { it.key }
            heavyKeys.forEach { warmBackends.remove(it)?.release() }
            while (warmBackends.size >= 2) {
                val eldestKey = warmBackends.keys.firstOrNull() ?: break
                warmBackends.remove(eldestKey)?.release()
            }
        }

        val created = createBackend(record)
        created.load(settings.cpuThreads, settings.gpuNpuAccelEnabled)
        warmBackends[record.variantKey] = created
        _activeProviderLabel.value = created.activeExecutionProvider
        created
    }

    private fun createBackend(record: InstalledModelRecord): TtsBackend {
        return when (record.runtimeAdapter) {
            RuntimeAdapter.SHERPA_KOKORO,
            RuntimeAdapter.SHERPA_SUPERTONIC,
            RuntimeAdapter.SHERPA_KITTEN,
            RuntimeAdapter.SHERPA_VITS,
            RuntimeAdapter.SHERPA_MATCHA -> SherpaOnnxBackend(record)
            RuntimeAdapter.ORT_TINY_VOCA -> TinyVocaOnnxBackend(record)
            RuntimeAdapter.ORT_QWEN3 -> Qwen3OnnxBackend(record)
            RuntimeAdapter.ORT_MOSS_NANO -> MossNanoOnnxBackend(record)
            RuntimeAdapter.ORT_COSYVOICE2 -> OnnxAutoregressiveBackend(record)
            RuntimeAdapter.UNSUPPORTED -> error("不支持的模型运行格式")
        }
    }

    private fun resolveSpeakerId(request: TtsSynthesisRequest, backend: TtsBackend): Int {
        if (request.speakerId != 0) return request.speakerId
        val voiceId = request.voiceId ?: return 0
        return backend.listVoices().firstOrNull { it.id == voiceId || it.name == voiceId }?.speakerId ?: 0
    }
}
