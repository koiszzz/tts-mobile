package com.voicebox.tts.data.hub

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.voicebox.tts.data.model.DownloadFileSpec
import com.voicebox.tts.data.model.DownloadStatus
import com.voicebox.tts.data.model.DownloadTaskState
import com.voicebox.tts.data.model.HubSource
import com.voicebox.tts.data.model.InstalledModelRecord
import com.voicebox.tts.data.model.QuantizationOption
import com.voicebox.tts.data.model.TtsModelItem
import com.voicebox.tts.data.model.modelVariantKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream
import kotlinx.coroutines.delay

class ModelDownloadManager(
    private val context: Context,
    private val httpClient: OkHttpClient,
    private val modelScopeClient: ModelScopeClient,
    private val huggingFaceClient: HuggingFaceClient,
    private val onInstalled: suspend (InstalledModelRecord) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val _tasks = MutableStateFlow<Map<String, DownloadTaskState>>(emptyMap())
    val tasks: StateFlow<Map<String, DownloadTaskState>> = _tasks.asStateFlow()

    val modelsRootDir: File
        get() = File(context.filesDir, "tts_models").apply { mkdirs() }

    val cacheDir: File
        get() = File(context.cacheDir, "model_downloads").apply { mkdirs() }

    fun isOnWifi(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    fun getCacheSizeBytes(): Long {
        return cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun clearDownloadCache(): Long {
        val before = getCacheSizeBytes()
        cacheDir.listFiles()?.forEach { file ->
            if (activeJobs.isEmpty()) file.deleteRecursively()
        }
        return before
    }

    fun startDownload(
        model: TtsModelItem,
        variant: QuantizationOption,
        source: HubSource,
        hfMirrorUrl: String,
        hfToken: String,
        modelScopeToken: String,
        wifiOnly: Boolean,
        onNotificationUpdate: ((title: String, message: String, progressPercent: Int) -> Unit)? = null,
        onFinished: (() -> Unit)? = null
    ) {
        val taskKey = modelVariantKey(model.id, variant.tier)
        if (activeJobs.containsKey(taskKey)) return

        if (wifiOnly && !isOnWifi()) {
            _tasks.update {
                it + (taskKey to DownloadTaskState(
                    modelId = model.id,
                    tier = variant.tier,
                    status = DownloadStatus.FAILED,
                    errorMessage = "当前非 Wi-Fi 网络，已按设置暂停下载。连接 Wi-Fi 或在设置中关闭「仅 Wi-Fi 下载」后重试。"
                ))
            }
            return
        }

        val job = scope.launch {
            val totalExpected = variant.sizeBytes.coerceAtLeast(1L)
            try {
                updateTask(
                    taskKey,
                    DownloadTaskState(
                        modelId = model.id,
                        tier = variant.tier,
                        status = DownloadStatus.DOWNLOADING,
                        progress = 0f,
                        totalBytes = totalExpected,
                        statusMessage = "准备下载 ${model.name} (${variant.tier})..."
                    )
                )

                val targetDir = File(modelsRootDir, "${model.id}_${variant.tier.lowercase()}")
                val stagingDir = File(cacheDir, "staging_${model.id}_${variant.tier.lowercase()}").apply { mkdirs() }

                val downloadedSize: Long
                val manifestSpecs = mutableListOf<DownloadFileSpec>()
                if (!variant.archiveUrl.isNullOrBlank()) {
                    val alreadyExtracted = variant.files.isNotEmpty() &&
                        targetDir.exists() &&
                        targetDir.walkTopDown().any { it.isFile && it.name.equals("tokens.txt", ignoreCase = true) } &&
                        targetDir.walkTopDown().any { it.isFile && it.extension.equals("onnx", ignoreCase = true) }

                    if (alreadyExtracted) {
                        if (stagingDir.exists()) stagingDir.deleteRecursively()
                        stagingDir.mkdirs()
                        targetDir.copyRecursively(stagingDir, overwrite = true)
                        File(stagingDir, ModelIntegrityChecker.MANIFEST_FILE_NAME).delete()
                    } else {
                        val archiveFile = File(cacheDir, "${model.id}_${variant.tier.lowercase()}_archive.bin")
                        val bearer = ""
                        downloadFileWithResume(
                            url = variant.archiveUrl,
                            destination = archiveFile,
                            bearerToken = bearer,
                            onProgress = { got, total, speed ->
                                val denom = if (total > 0L) total else totalExpected
                                val pct = (got.toFloat() / denom.toFloat()).coerceIn(0f, 0.92f)
                                updateTask(
                                    taskKey,
                                    DownloadTaskState(
                                        modelId = model.id,
                                        tier = variant.tier,
                                        status = DownloadStatus.DOWNLOADING,
                                        progress = pct,
                                        downloadedBytes = got,
                                        totalBytes = denom,
                                        speedBytesPerSec = speed,
                                        statusMessage = "正在下载归档 ${(pct * 100).toInt()}%"
                                    )
                                )
                                onNotificationUpdate?.invoke("正在下载 ${model.name} (${variant.tier})", "${(pct * 100).toInt()}%", (pct * 100).toInt())
                            }
                        )

                        updateTask(
                            taskKey,
                            DownloadTaskState(
                                modelId = model.id,
                                tier = variant.tier,
                                status = DownloadStatus.EXTRACTING,
                                progress = 0.94f,
                                downloadedBytes = archiveFile.length(),
                                totalBytes = archiveFile.length(),
                                statusMessage = "正在解压并校验端侧模型..."
                            )
                        )
                        onNotificationUpdate?.invoke("正在解压 ${model.name} (${variant.tier})", "校验组件完整性...", 95)

                        if (stagingDir.exists()) stagingDir.deleteRecursively()
                        stagingDir.mkdirs()
                        extractArchive(variant.archiveUrl, archiveFile, stagingDir)
                        archiveFile.delete()
                    }

                    // Download any companion files required alongside an archive (e.g. Matcha-TTS vocos-16khz-univ.onnx)
                    if (variant.files.isNotEmpty()) {
                        val nonManifest = stagingDir.listFiles().orEmpty()
                            .filter { !it.name.equals(ModelIntegrityChecker.MANIFEST_FILE_NAME, ignoreCase = true) }
                        val effectiveRoot = if (nonManifest.size == 1 && nonManifest[0].isDirectory) nonManifest[0] else stagingDir
                        for ((idx, spec) in variant.files.withIndex()) {
                            val (url, token) = buildDownloadUrlAndToken(
                                model = model,
                                spec = spec,
                                preferredSource = source,
                                hfMirrorUrl = hfMirrorUrl,
                                hfToken = hfToken,
                                modelScopeToken = modelScopeToken
                            )
                            val destFile = File(effectiveRoot, spec.targetSubPath)
                            destFile.parentFile?.mkdirs()
                            val relToStaging = normalizeRelPath(destFile.relativeTo(stagingDir).path)
                            val existingCompanion = File(targetDir, relToStaging)
                            val expectedMinBytes = if (spec.sizeBytes > 0L) (spec.sizeBytes * 9L) / 10L else 1L
                            if (
                                existingCompanion.exists() &&
                                existingCompanion.length() >= expectedMinBytes &&
                                OnnxExternalDataInspector.isWeightStubOrHtml(existingCompanion) == null
                            ) {
                                if (!destFile.exists() || destFile.length() != existingCompanion.length()) {
                                    existingCompanion.copyTo(destFile, overwrite = true)
                                }
                            }
                            val progressCb: (Long, Long, Long) -> Unit = { _, _, speed ->
                                updateTask(
                                    taskKey,
                                    DownloadTaskState(
                                        modelId = model.id,
                                        tier = variant.tier,
                                        status = DownloadStatus.DOWNLOADING,
                                        progress = 0.96f,
                                        downloadedBytes = stagingDir.walkTopDown().filter { it.isFile }.sumOf { it.length() },
                                        totalBytes = totalExpected,
                                        speedBytesPerSec = speed,
                                        statusMessage = "下载配套声码器 (${idx + 1}/${variant.files.size}): ${destFile.name}"
                                    )
                                )
                            }
                            try {
                                downloadFileWithResume(
                                    url = url,
                                    destination = destFile,
                                    bearerToken = token,
                                    expectedSha256 = spec.sha256,
                                    expectedMinBytes = expectedMinBytes,
                                    onProgress = progressCb
                                )
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (t: Throwable) {
                                val fallbackUrl = spec.directUrl
                                if (!fallbackUrl.isNullOrBlank() && fallbackUrl != url) {
                                    downloadFileWithResume(
                                        url = fallbackUrl,
                                        destination = destFile,
                                        bearerToken = "",
                                        expectedSha256 = spec.sha256,
                                        expectedMinBytes = expectedMinBytes,
                                        onProgress = progressCb
                                    )
                                } else {
                                    throw t
                                }
                            }
                            manifestSpecs += spec.copy(sizeBytes = destFile.length(), targetSubPath = relToStaging)
                        }
                    }

                    downloadedSize = stagingDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                } else {
                    val filesToDownload = resolveFilesList(
                        model = model,
                        variant = variant,
                        targetDir = targetDir,
                        source = source,
                        hfMirrorUrl = hfMirrorUrl,
                        hfToken = hfToken,
                        modelScopeToken = modelScopeToken
                    )
                    if (filesToDownload.isEmpty()) {
                        error("未找到可直接下载的端侧权重文件，请切换来源或检查仓库文件树。")
                    }
                    val sumExpected = filesToDownload.sumOf { it.sizeBytes }.coerceAtLeast(totalExpected)
                    val downloadedByTarget = linkedMapOf<String, DownloadFileSpec>()
                    var completedBytes = 0L

                    for ((index, spec) in filesToDownload.withIndex()) {
                        val (url, token) = buildDownloadUrlAndToken(
                            model = model,
                            spec = spec,
                            preferredSource = source,
                            hfMirrorUrl = hfMirrorUrl,
                            hfToken = hfToken,
                            modelScopeToken = modelScopeToken
                        )
                        val destFile = File(stagingDir, spec.targetSubPath)
                        destFile.parentFile?.mkdirs()

                        // Reuse intact files from existing installation to allow incremental missing-file repair
                        val existingFile = File(targetDir, spec.targetSubPath)
                        val expectedMinBytes = if (spec.sizeBytes > 0L) (spec.sizeBytes * 9L) / 10L else 1L
                        if (
                            existingFile.exists() &&
                            existingFile.length() >= expectedMinBytes &&
                            OnnxExternalDataInspector.isWeightStubOrHtml(existingFile) == null &&
                            (spec.sha256.isNullOrBlank() || verifySha256(existingFile, spec.sha256))
                        ) {
                            if (!destFile.exists() || destFile.length() != existingFile.length()) {
                                existingFile.copyTo(destFile, overwrite = true)
                            }
                        }

                        downloadFileWithResume(
                            url = url,
                            destination = destFile,
                            bearerToken = token,
                            expectedSha256 = spec.sha256,
                            expectedMinBytes = expectedMinBytes,
                            onProgress = { got, _, speed ->
                                val currentTotal = completedBytes + got
                                val pct = (currentTotal.toFloat() / sumExpected.toFloat()).coerceIn(0f, 0.96f)
                                updateTask(
                                    taskKey,
                                    DownloadTaskState(
                                        modelId = model.id,
                                        tier = variant.tier,
                                        status = DownloadStatus.DOWNLOADING,
                                        progress = pct,
                                        downloadedBytes = currentTotal,
                                        totalBytes = sumExpected,
                                        speedBytesPerSec = speed,
                                        statusMessage = "下载组件 ${index + 1}/${filesToDownload.size}: ${destFile.name}"
                                    )
                                )
                                onNotificationUpdate?.invoke("正在下载 ${model.name} (${variant.tier})", "${(pct * 100).toInt()}%", (pct * 100).toInt())
                            }
                        )
                        val normTarget = normalizeRelPath(spec.targetSubPath)
                        val recorded = spec.copy(sizeBytes = destFile.length(), targetSubPath = normTarget)
                        downloadedByTarget[normTarget] = recorded
                        manifestSpecs += recorded
                        completedBytes += destFile.length()
                    }

                    // Automatic ONNX external-data discovery pass: fetch any missing .data/.onnx_data referenced by graphs
                    val autoFetched = discoverAndFetchMissingExternalData(
                        model = model,
                        stagingDir = stagingDir,
                        targetDir = targetDir,
                        downloadedByTarget = downloadedByTarget,
                        preferredSource = source,
                        hfMirrorUrl = hfMirrorUrl,
                        hfToken = hfToken,
                        modelScopeToken = modelScopeToken,
                        onStatus = { msg ->
                            updateTask(
                                taskKey,
                                DownloadTaskState(
                                    modelId = model.id,
                                    tier = variant.tier,
                                    status = DownloadStatus.DOWNLOADING,
                                    progress = 0.97f,
                                    downloadedBytes = completedBytes,
                                    totalBytes = sumExpected.coerceAtLeast(completedBytes),
                                    statusMessage = msg
                                )
                            )
                        }
                    )
                    for (extra in autoFetched) {
                        manifestSpecs += extra
                        completedBytes += extra.sizeBytes
                    }
                    downloadedSize = completedBytes
                }

                // Final post-download integrity gate: never mark a broken/incomplete model READY
                updateTask(
                    taskKey,
                    DownloadTaskState(
                        modelId = model.id,
                        tier = variant.tier,
                        status = DownloadStatus.EXTRACTING,
                        progress = 0.98f,
                        downloadedBytes = downloadedSize,
                        totalBytes = downloadedSize.coerceAtLeast(totalExpected),
                        statusMessage = "正在校验 ONNX 图结构与外部权重..."
                    )
                )
                val postIntegrity = ModelIntegrityChecker.checkDirectory(stagingDir, manifestSpecs)
                if (!postIntegrity.isHealthy) {
                    error(
                        "组件完整性校验未通过，缺失或损坏: ${postIntegrity.allIssues.take(3).joinToString("、")}"
                    )
                }

                if (targetDir.exists()) targetDir.deleteRecursively()
                if (!stagingDir.renameTo(targetDir)) {
                    stagingDir.copyRecursively(targetDir, overwrite = true)
                    stagingDir.deleteRecursively()
                }

                // Persist install manifest so future repairs & integrity checks know the exact file set
                ModelIntegrityChecker.writeInstallManifest(
                    targetDir,
                    InstallManifest(
                        modelId = model.id,
                        tier = variant.tier,
                        source = source,
                        modelScopeRepo = model.modelScopeRepo,
                        huggingFaceRepo = model.huggingFaceRepo,
                        archiveUrl = variant.archiveUrl,
                        files = manifestSpecs.distinctBy { normalizeRelPath(it.targetSubPath) }
                    )
                )

                val record = InstalledModelRecord(
                    modelId = model.id,
                    modelName = model.name,
                    tier = variant.tier,
                    localDir = targetDir.absolutePath,
                    sizeBytes = downloadedSize.coerceAtLeast(variant.sizeBytes),
                    runtimeAdapter = model.runtimeAdapter,
                    source = source,
                    supportsCloning = model.supportsCloning,
                    installedAtEpochMs = System.currentTimeMillis()
                )
                onInstalled(record)

                updateTask(
                    taskKey,
                    DownloadTaskState(
                        modelId = model.id,
                        tier = variant.tier,
                        status = DownloadStatus.READY,
                        progress = 1f,
                        downloadedBytes = record.sizeBytes,
                        totalBytes = record.sizeBytes,
                        statusMessage = "下载完成 · 已通过 SHA256 与组件校验"
                    )
                )
            } catch (_: CancellationException) {
                updateTask(
                    taskKey,
                    DownloadTaskState(
                        modelId = model.id,
                        tier = variant.tier,
                        status = DownloadStatus.NOT_DOWNLOADED,
                        statusMessage = "已取消下载（保留断点分片）"
                    )
                )
            } catch (t: Throwable) {
                updateTask(
                    taskKey,
                    DownloadTaskState(
                        modelId = model.id,
                        tier = variant.tier,
                        status = DownloadStatus.FAILED,
                        errorMessage = t.message ?: "下载失败，请检查网络或切换下载源"
                    )
                )
            } finally {
                activeJobs.remove(taskKey)
                onFinished?.invoke()
            }
        }
        activeJobs[taskKey] = job
    }

    fun cancelDownload(variantKey: String) {
        activeJobs[variantKey]?.cancel()
        activeJobs.remove(variantKey)
    }

    fun clearTaskState(variantKey: String) {
        _tasks.update { it - variantKey }
    }

    private suspend fun resolveFilesList(
        model: TtsModelItem,
        variant: QuantizationOption,
        targetDir: File,
        source: HubSource,
        hfMirrorUrl: String,
        hfToken: String,
        modelScopeToken: String
    ): List<DownloadFileSpec> {
        if (variant.files.isNotEmpty()) return variant.files

        val savedManifest = ModelIntegrityChecker.readInstallManifest(targetDir)
        if (savedManifest != null && savedManifest.files.isNotEmpty()) {
            return savedManifest.files
        }

        val entries = when {
            source == HubSource.MODELSCOPE && !model.modelScopeRepo.isNullOrBlank() ->
                modelScopeClient.listRepoFiles(model.modelScopeRepo, token = modelScopeToken).getOrNull()
            !model.huggingFaceRepo.isNullOrBlank() ->
                huggingFaceClient.listRepoFiles(model.huggingFaceRepo, mirrorUrl = hfMirrorUrl, token = hfToken).getOrNull()
            !model.modelScopeRepo.isNullOrBlank() ->
                modelScopeClient.listRepoFiles(model.modelScopeRepo, token = modelScopeToken).getOrNull()
            else -> null
        }.orEmpty()

        return MobileRunnabilityFilter
            .selectFilesForTier(entries, variant.tier)
            .map { DownloadFileSpec(it.path, it.sizeBytes, it.sha256) }
    }

    private suspend fun discoverAndFetchMissingExternalData(
        model: TtsModelItem,
        stagingDir: File,
        targetDir: File,
        downloadedByTarget: MutableMap<String, DownloadFileSpec>,
        preferredSource: HubSource,
        hfMirrorUrl: String,
        hfToken: String,
        modelScopeToken: String,
        onStatus: (String) -> Unit
    ): List<DownloadFileSpec> {
        val fetched = mutableListOf<DownloadFileSpec>()
        val rootCanon = runCatching { stagingDir.canonicalFile }.getOrDefault(stagingDir)
        val onnxFiles = stagingDir.walkTopDown()
            .filter { it.isFile && it.extension.equals("onnx", ignoreCase = true) }
            .toList()

        for (onnxFile in onnxFiles) {
            val onnxRel = normalizeRelPath(onnxFile.relativeTo(stagingDir).path)
            val insp = OnnxExternalDataInspector.inspect(onnxFile)
            if (!insp.valid) {
                error("下载的 ONNX 文件损坏或被截断: $onnxRel (${insp.errorReason ?: "未知错误"})")
            }
            val parentSpec = downloadedByTarget[onnxRel]
            for (loc in insp.externalDataLocations) {
                val depFile = ModelIntegrityChecker.resolveSafeRelative(rootCanon, onnxFile.parentFile ?: stagingDir, loc)
                    ?: error("检测到非法外部权重引用路径: $onnxRel -> $loc")
                val depRel = normalizeRelPath(depFile.relativeTo(rootCanon).path)
                if (depFile.exists() && depFile.length() > 0L && OnnxExternalDataInspector.isWeightStubOrHtml(depFile) == null) {
                    continue
                }
                val remoteParentDir = parentSpec?.relativePath?.replace('\\', '/')?.substringBeforeLast('/', "") ?: ""
                val remotePath = joinNormalizedRelative(remoteParentDir, loc)
                val depSpec = DownloadFileSpec(
                    relativePath = remotePath,
                    sizeBytes = 0L,
                    repoOverrideModelScope = parentSpec?.repoOverrideModelScope,
                    repoOverrideHuggingFace = parentSpec?.repoOverrideHuggingFace,
                    targetSubPath = depRel
                )
                depFile.parentFile?.mkdirs()

                val existing = File(targetDir, depRel)
                if (existing.exists() && existing.length() > 0L && OnnxExternalDataInspector.isWeightStubOrHtml(existing) == null) {
                    existing.copyTo(depFile, overwrite = true)
                } else {
                    onStatus("自动补全外部权重: ${depFile.name}")
                    val (url, token) = buildDownloadUrlAndToken(
                        model = model,
                        spec = depSpec,
                        preferredSource = preferredSource,
                        hfMirrorUrl = hfMirrorUrl,
                        hfToken = hfToken,
                        modelScopeToken = modelScopeToken
                    )
                    downloadFileWithResume(
                        url = url,
                        destination = depFile,
                        bearerToken = token,
                        expectedMinBytes = 1L,
                        onProgress = { _, _, _ -> }
                    )
                }
                val finalSpec = depSpec.copy(sizeBytes = depFile.length())
                downloadedByTarget[depRel] = finalSpec
                fetched += finalSpec
            }
        }
        return fetched
    }

    private fun buildDownloadUrlAndToken(
        model: TtsModelItem,
        spec: DownloadFileSpec,
        preferredSource: HubSource,
        hfMirrorUrl: String,
        hfToken: String,
        modelScopeToken: String
    ): Pair<String, String> {
        val useModelScope = when (preferredSource) {
            HubSource.MODELSCOPE -> !spec.repoOverrideModelScope.isNullOrBlank() || (!model.modelScopeRepo.isNullOrBlank() && spec.repoOverrideHuggingFace.isNullOrBlank())
            HubSource.HUGGINGFACE -> false
            HubSource.ALL -> !model.modelScopeRepo.isNullOrBlank() && spec.repoOverrideHuggingFace.isNullOrBlank()
        }

        if (useModelScope) {
            val repo = spec.repoOverrideModelScope ?: model.modelScopeRepo!!
            return modelScopeClient.buildResolveUrl(repo, spec.relativePath) to modelScopeToken
        }
        if (!spec.directUrl.isNullOrBlank() && spec.repoOverrideHuggingFace.isNullOrBlank()) {
            return spec.directUrl to ""
        }
        val repo = spec.repoOverrideHuggingFace ?: model.huggingFaceRepo ?: error("该模型暂无可用 Hugging Face 仓库地址")
        return huggingFaceClient.buildResolveUrl(repo, spec.relativePath, mirrorUrl = hfMirrorUrl) to hfToken
    }

    private suspend fun downloadFileWithResume(
        url: String,
        destination: File,
        bearerToken: String,
        expectedSha256: String? = null,
        expectedMinBytes: Long = 0L,
        onProgress: (downloadedBytes: Long, totalBytes: Long, speedBytesPerSec: Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        val minValid = expectedMinBytes.coerceAtLeast(1L)
        if (destination.exists() && destination.length() >= minValid) {
            val stubOk = OnnxExternalDataInspector.isWeightStubOrHtml(destination) == null
            if (stubOk && (expectedSha256.isNullOrBlank() || verifySha256(destination, expectedSha256))) {
                onProgress(destination.length(), destination.length(), 0L)
                return@withContext
            }
            destination.delete()
        } else if (destination.exists()) {
            destination.delete()
        }

        val partFile = File(destination.parentFile, "${destination.name}.part")
        var lastError: Throwable? = null

        for (attempt in 1..MAX_DOWNLOAD_ATTEMPTS) {
            try {
                downloadSingleAttempt(url, destination, partFile, bearerToken, expectedSha256, onProgress)
                return@withContext
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                lastError = t
                val isPermanent = t is NonRetryableDownloadException
                if (isPermanent || attempt == MAX_DOWNLOAD_ATTEMPTS) {
                    throw t
                }
                delay(800L * attempt)
            }
        }
        throw lastError ?: IOException("下载失败: ${destination.name}")
    }

    private fun downloadSingleAttempt(
        url: String,
        destination: File,
        partFile: File,
        bearerToken: String,
        expectedSha256: String?,
        onProgress: (downloadedBytes: Long, totalBytes: Long, speedBytesPerSec: Long) -> Unit
    ) {
        var existingLength = if (partFile.exists()) partFile.length() else 0L

        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "VoiceBoxTTS-Android/1.1")
        if (existingLength > 0L) {
            reqBuilder.header("Range", "bytes=$existingLength-")
        }
        if (bearerToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $bearerToken")
        }

        var downloaded = existingLength
        var totalBytes = -1L

        httpClient.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                val msg = "下载失败: HTTP ${response.code} (${destination.name})"
                if (response.code in listOf(401, 403, 404, 410)) {
                    throw NonRetryableDownloadException(msg)
                }
                throw IOException(msg)
            }
            val body = response.body ?: throw IOException("响应体为空: ${destination.name}")
            val isResumed = response.code == 206 && existingLength > 0L
            if (!isResumed) {
                existingLength = 0L
                downloaded = 0L
            }

            val contentLength = body.contentLength()
            totalBytes = if (contentLength > 0L) existingLength + contentLength else -1L

            RandomAccessFile(partFile, "rw").use { raf ->
                if (isResumed) {
                    raf.seek(existingLength)
                } else {
                    raf.setLength(0L)
                }
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var lastReportTime = System.currentTimeMillis()
                    var lastReportBytes = downloaded
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        raf.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastReportTime >= 250L) {
                            val elapsedSec = ((now - lastReportTime) / 1000.0).coerceAtLeast(0.05)
                            val speed = ((downloaded - lastReportBytes) / elapsedSec).toLong().coerceAtLeast(0L)
                            onProgress(downloaded, totalBytes, speed)
                            lastReportTime = now
                            lastReportBytes = downloaded
                        }
                    }
                    onProgress(downloaded, totalBytes, 0L)
                }
            }
        }

        if (totalBytes > 0L && downloaded != totalBytes) {
            throw IOException("文件传输不完整: ${destination.name} ($downloaded / $totalBytes 字节)")
        }
        if (partFile.length() <= 0L) {
            partFile.delete()
            throw IOException("下载结果为空文件: ${destination.name}")
        }
        OnnxExternalDataInspector.isWeightStubOrHtml(partFile)?.let { stubErr ->
            partFile.delete()
            throw NonRetryableDownloadException("下载内容异常（${destination.name}）: $stubErr")
        }
        if (!expectedSha256.isNullOrBlank() && !verifySha256(partFile, expectedSha256)) {
            partFile.delete()
            throw NonRetryableDownloadException("文件 SHA256 校验未通过: ${destination.name}")
        }
        if (destination.exists()) destination.delete()
        if (!partFile.renameTo(destination)) {
            partFile.copyTo(destination, overwrite = true)
            partFile.delete()
        }
    }

    private class NonRetryableDownloadException(message: String) : IllegalStateException(message)

    private fun normalizeRelPath(path: String): String =
        path.replace('\\', '/').trim().removePrefix("./")

    private fun joinNormalizedRelative(parentDir: String, child: String): String {
        val raw = buildList {
            if (parentDir.isNotBlank()) addAll(parentDir.replace('\\', '/').split('/'))
            addAll(child.replace('\\', '/').split('/'))
        }
        val stack = ArrayDeque<String>()
        for (seg in raw) {
            when {
                seg.isEmpty() || seg == "." -> Unit
                seg == ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(seg)
            }
        }
        return stack.joinToString("/")
    }

    private fun extractArchive(url: String, archiveFile: File, targetDir: File) {
        val lower = url.lowercase()
        when {
            lower.endsWith(".tar.bz2") -> {
                BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archiveFile))).use { bz ->
                    TarArchiveInputStream(bz).use { tar -> extractTar(tar, targetDir) }
                }
            }
            lower.endsWith(".tar.gz") || lower.endsWith(".tgz") -> {
                GzipCompressorInputStream(BufferedInputStream(FileInputStream(archiveFile))).use { gz ->
                    TarArchiveInputStream(gz).use { tar -> extractTar(tar, targetDir) }
                }
            }
            lower.endsWith(".zip") -> {
                ZipInputStream(BufferedInputStream(FileInputStream(archiveFile))).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        val outFile = safeResolve(targetDir, entry.name)
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { out -> zip.copyTo(out) }
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
            }
            else -> error("不支持的归档格式: $url")
        }
    }

    private fun extractTar(tar: TarArchiveInputStream, targetDir: File) {
        var entry = tar.nextEntry
        while (entry != null) {
            val outFile = safeResolve(targetDir, entry.name)
            if (entry.isDirectory) {
                outFile.mkdirs()
            } else {
                outFile.parentFile?.mkdirs()
                FileOutputStream(outFile).use { out -> tar.copyTo(out) }
            }
            entry = tar.nextEntry
        }
    }

    private fun safeResolve(baseDir: File, entryName: String): File {
        val resolved = File(baseDir, entryName)
        val baseCanonical = baseDir.canonicalPath
        val resolvedCanonical = resolved.canonicalPath
        if (!resolvedCanonical.startsWith(baseCanonical)) {
            error("检测到非法压缩路径: $entryName")
        }
        return resolved
    }

    private fun verifySha256(file: File, expectedHex: String): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read == -1) break
                digest.update(buf, 0, read)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        return actual.equals(expectedHex.trim(), ignoreCase = true)
    }

    private fun updateTask(taskKey: String, state: DownloadTaskState) {
        _tasks.update { it + (taskKey to state) }
    }

    companion object {
        private const val MAX_DOWNLOAD_ATTEMPTS = 3

        fun findMissingVariantFiles(localDir: String, variant: QuantizationOption?): List<String> {
            return ModelIntegrityChecker
                .checkDirectory(File(localDir), variant?.files.orEmpty())
                .allIssues
        }
    }
}
