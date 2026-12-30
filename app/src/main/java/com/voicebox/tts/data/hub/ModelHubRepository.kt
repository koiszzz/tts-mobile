package com.voicebox.tts.data.hub

import android.content.Context
import com.voicebox.tts.data.device.DeviceSpecs
import com.voicebox.tts.data.model.HubSource
import com.voicebox.tts.data.model.InstalledModelRecord
import com.voicebox.tts.data.model.RecommendedModelCatalog
import com.voicebox.tts.data.model.TtsModelItem
import com.voicebox.tts.data.model.modelVariantKey
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

class ModelHubRepository(
    context: Context,
    private val modelScopeClient: ModelScopeClient,
    private val huggingFaceClient: HuggingFaceClient
) {
    private val registryFile = File(context.filesDir, "installed_models.json")
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val mutex = Mutex()

    // Keyed by variantKey ("${modelId.lowercase()}::${tier.uppercase()}") so multiple quantizations coexist independently
    private val _installedModels = MutableStateFlow<Map<String, InstalledModelRecord>>(emptyMap())
    val installedModels: StateFlow<Map<String, InstalledModelRecord>> = _installedModels.asStateFlow()

    private val _discoveredModels = MutableStateFlow<Map<String, TtsModelItem>>(emptyMap())

    init {
        loadRegistry()
    }

    fun getRecommendedModels(): List<TtsModelItem> = RecommendedModelCatalog.MODELS

    fun findModelById(id: String): TtsModelItem? {
        return RecommendedModelCatalog.findById(id) ?: _discoveredModels.value[id]
    }

    fun getInstalledVariants(modelId: String): List<InstalledModelRecord> {
        return _installedModels.value.values
            .filter { it.modelId.equals(modelId, ignoreCase = true) }
            .sortedBy { it.tier }
    }

    fun getInstalledVariant(modelId: String, tier: String): InstalledModelRecord? {
        return _installedModels.value[modelVariantKey(modelId, tier)]
    }

    fun isVariantInstalled(modelId: String, tier: String): Boolean {
        return _installedModels.value.containsKey(modelVariantKey(modelId, tier))
    }

    fun hasAnyVariantInstalled(modelId: String): Boolean {
        return _installedModels.value.values.any { it.modelId.equals(modelId, ignoreCase = true) }
    }

    suspend fun searchDualSource(
        query: String,
        source: HubSource,
        hfMirrorUrl: String,
        hfToken: String,
        modelScopeToken: String
    ): Result<List<TtsModelItem>> = coroutineScope {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@coroutineScope Result.success(RecommendedModelCatalog.MODELS)

        val msDeferred = if (source == HubSource.ALL || source == HubSource.MODELSCOPE) {
            async { modelScopeClient.searchTtsModels(trimmed, limit = 15, token = modelScopeToken) }
        } else null

        val hfDeferred = if (source == HubSource.ALL || source == HubSource.HUGGINGFACE) {
            async { huggingFaceClient.searchTtsModels(trimmed, limit = 15, mirrorUrl = hfMirrorUrl, token = hfToken) }
        } else null

        val msRes = msDeferred?.await()
        val hfRes = hfDeferred?.await()

        val combined = mutableListOf<TtsModelItem>()
        msRes?.getOrNull()?.let { combined += it }
        hfRes?.getOrNull()?.let { combined += it }

        if (combined.isEmpty() && (msRes?.isFailure == true || hfRes?.isFailure == true)) {
            val err = msRes?.exceptionOrNull() ?: hfRes?.exceptionOrNull()
            return@coroutineScope Result.failure(err ?: IllegalStateException("双源搜索失败"))
        }

        val deduped = combined.distinctBy { it.name.lowercase() }
        _discoveredModels.value = _discoveredModels.value + deduped.associateBy { it.id }
        Result.success(deduped)
    }

    suspend fun probeModelManifest(
        model: TtsModelItem,
        preferredSource: HubSource,
        deviceSpecs: DeviceSpecs,
        hfMirrorUrl: String,
        hfToken: String,
        modelScopeToken: String
    ): RunnabilityReport? {
        val files = when {
            preferredSource == HubSource.MODELSCOPE && !model.modelScopeRepo.isNullOrBlank() ->
                modelScopeClient.listRepoFiles(model.modelScopeRepo, token = modelScopeToken).getOrNull()
            !model.huggingFaceRepo.isNullOrBlank() ->
                huggingFaceClient.listRepoFiles(model.huggingFaceRepo, mirrorUrl = hfMirrorUrl, token = hfToken).getOrNull()
            !model.modelScopeRepo.isNullOrBlank() ->
                modelScopeClient.listRepoFiles(model.modelScopeRepo, token = modelScopeToken).getOrNull()
            else -> null
        } ?: return null

        val repoName = model.huggingFaceRepo ?: model.modelScopeRepo ?: model.name
        val report = MobileRunnabilityFilter.inspectManifest(repoName, files, deviceSpecs)
        if (!model.isRecommended && report.variants.isNotEmpty()) {
            val enriched = model.copy(
                runtimeAdapter = report.runtimeAdapter,
                variants = report.variants,
                requiredComponents = report.components
            )
            _discoveredModels.value = _discoveredModels.value + (model.id to enriched)
        }
        return report
    }

    suspend fun registerInstalled(record: InstalledModelRecord) {
        mutex.withLock {
            val updated = _installedModels.value + (record.variantKey to record)
            _installedModels.value = updated
            saveRegistry(updated)
        }
    }

    suspend fun deleteInstalledVariant(variantKey: String): Boolean = mutex.withLock {
        val existing = _installedModels.value[variantKey] ?: return@withLock false
        runCatching { File(existing.localDir).deleteRecursively() }
        val updated = _installedModels.value - variantKey
        _installedModels.value = updated
        saveRegistry(updated)
        true
    }

    suspend fun deleteInstalled(modelIdOrVariantKey: String): Boolean {
        if (modelIdOrVariantKey.contains("::")) {
            return deleteInstalledVariant(modelIdOrVariantKey)
        }
        return mutex.withLock {
            val targets = _installedModels.value.filterValues { it.modelId.equals(modelIdOrVariantKey, ignoreCase = true) }
            if (targets.isEmpty()) return@withLock false
            targets.values.forEach { runCatching { File(it.localDir).deleteRecursively() } }
            val updated = _installedModels.value - targets.keys
            _installedModels.value = updated
            saveRegistry(updated)
            true
        }
    }

    fun totalInstalledBytes(): Long = _installedModels.value.values.sumOf { it.sizeBytes }

    private fun loadRegistry() {
        runCatching {
            if (!registryFile.exists()) return
            val rawMap = json.decodeFromString<Map<String, InstalledModelRecord>>(registryFile.readText())
            val migrated = migrateInstalledRegistry(rawMap) { path -> File(path).exists() }
            _installedModels.value = migrated
            if (migrated.keys != rawMap.keys) {
                saveRegistry(migrated)
            }
        }
    }

    private fun saveRegistry(map: Map<String, InstalledModelRecord>) {
        runCatching {
            registryFile.parentFile?.mkdirs()
            registryFile.writeText(json.encodeToString(map))
        }
    }

    companion object {
        fun migrateInstalledRegistry(
            rawMap: Map<String, InstalledModelRecord>,
            dirExists: (String) -> Boolean = { true }
        ): Map<String, InstalledModelRecord> {
            val result = linkedMapOf<String, InstalledModelRecord>()
            rawMap.values.forEach { record ->
                if (dirExists(record.localDir)) {
                    result[record.variantKey] = record
                }
            }
            return result
        }
    }
}
