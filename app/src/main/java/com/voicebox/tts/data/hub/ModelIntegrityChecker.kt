package com.voicebox.tts.data.hub

import com.voicebox.tts.data.model.DownloadFileSpec
import com.voicebox.tts.data.model.HubSource
import com.voicebox.tts.data.model.InstalledModelRecord
import com.voicebox.tts.data.model.QuantizationOption
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class InstallManifest(
    val version: Int = 1,
    val modelId: String,
    val tier: String,
    val source: HubSource,
    val modelScopeRepo: String? = null,
    val huggingFaceRepo: String? = null,
    val archiveUrl: String? = null,
    val files: List<DownloadFileSpec> = emptyList()
)

data class ModelIntegrityResult(
    val missingFiles: List<String>,
    val corruptFiles: List<String>
) {
    val isHealthy: Boolean
        get() = missingFiles.isEmpty() && corruptFiles.isEmpty()

    val allIssues: List<String>
        get() = (missingFiles + corruptFiles).distinct()
}

/**
 * Unified integrity verifier for all installed/staged TTS models (catalog models,
 * searched Hugging Face / ModelScope repos, and extracted archive packages).
 *
 * Checks:
 * 1. Expected files from both catalog specs and persisted [InstallManifest].
 * 2. Live `.onnx` protobuf integrity and referenced external `.data` / `.onnx_data` dependencies.
 * 3. Rejection of Git LFS pointers, HTML error pages, and empty/truncated stubs.
 */
object ModelIntegrityChecker {

    const val MANIFEST_FILE_NAME = "voicebox_install_manifest.json"

    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    private val BINARY_WEIGHT_EXTENSIONS = setOf(
        ".onnx", ".ort", ".mnn", ".litertlm", ".tflite",
        ".data", ".onnx_data", ".bin", ".npy", ".npz",
        ".model", ".q8", ".q4"
    )

    fun writeInstallManifest(dir: File, manifest: InstallManifest) {
        runCatching {
            dir.mkdirs()
            File(dir, MANIFEST_FILE_NAME).writeText(json.encodeToString(manifest), Charsets.UTF_8)
        }
    }

    fun readInstallManifest(dir: File): InstallManifest? {
        return runCatching {
            val f = File(dir, MANIFEST_FILE_NAME)
            if (!f.exists() || f.length() <= 0L) return null
            json.decodeFromString<InstallManifest>(f.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    fun checkInstalledVariant(
        record: InstalledModelRecord,
        catalogVariant: QuantizationOption? = null
    ): ModelIntegrityResult {
        return checkDirectory(File(record.localDir), catalogVariant?.files.orEmpty())
    }

    fun checkDirectory(
        localDir: File,
        expectedSpecs: List<DownloadFileSpec> = emptyList()
    ): ModelIntegrityResult {
        if (!localDir.exists() || !localDir.isDirectory) {
            return ModelIntegrityResult(
                missingFiles = listOf(localDir.name.ifBlank { "模型目录" }),
                corruptFiles = emptyList()
            )
        }

        val missing = linkedSetOf<String>()
        val corrupt = linkedSetOf<String>()

        val savedManifest = readInstallManifest(localDir)
        val combinedSpecs = (expectedSpecs + savedManifest?.files.orEmpty())
            .distinctBy { normalizeRelPath(it.targetSubPath) }

        val nonManifestChildren = localDir.listFiles().orEmpty()
            .filter { !it.name.equals(MANIFEST_FILE_NAME, ignoreCase = true) }
        val effectiveRoot = if (nonManifestChildren.size == 1 && nonManifestChildren[0].isDirectory) {
            nonManifestChildren[0]
        } else {
            localDir
        }

        for (spec in combinedSpecs) {
            val rel = normalizeRelPath(spec.targetSubPath)
            val directFile = File(localDir, rel)
            val nestedFile = if (effectiveRoot != localDir) File(effectiveRoot, rel) else null
            val file = when {
                directFile.exists() && directFile.length() > 0L -> directFile
                nestedFile != null && nestedFile.exists() && nestedFile.length() > 0L -> nestedFile
                else -> {
                    missing.add(rel)
                    continue
                }
            }
            if (isBinaryWeightFile(rel)) {
                OnnxExternalDataInspector.isWeightStubOrHtml(file)?.let { reason ->
                    corrupt.add("$rel ($reason)")
                }
            }
        }

        val rootCanonical = runCatching { localDir.canonicalFile }.getOrDefault(localDir)
        localDir.walkTopDown()
            .filter { it.isFile && it.extension.equals("onnx", ignoreCase = true) }
            .forEach { onnxFile ->
                val onnxRel = normalizeRelPath(onnxFile.relativeTo(localDir).path)
                val insp = OnnxExternalDataInspector.inspect(onnxFile)
                if (!insp.valid) {
                    corrupt.add("$onnxRel (${insp.errorReason ?: "ONNX 损坏"})")
                    return@forEach
                }
                for (loc in insp.externalDataLocations) {
                    val resolved = resolveSafeRelative(rootCanonical, onnxFile.parentFile ?: localDir, loc)
                    if (resolved == null) {
                        corrupt.add("$onnxRel (非法外部权重路径: $loc)")
                        continue
                    }
                    val depRel = normalizeRelPath(resolved.relativeTo(rootCanonical).path)
                    if (!resolved.exists() || resolved.length() <= 0L) {
                        missing.add(depRel)
                    } else {
                        OnnxExternalDataInspector.isWeightStubOrHtml(resolved)?.let { reason ->
                            corrupt.add("$depRel ($reason)")
                        }
                    }
                }
            }

        return ModelIntegrityResult(
            missingFiles = missing.toList(),
            corruptFiles = corrupt.toList()
        )
    }

    fun resolveSafeRelative(rootDir: File, baseDir: File, relativeLocation: String): File? {
        return runCatching {
            val clean = relativeLocation.replace('\\', '/').trim()
            if (clean.isEmpty() || clean.startsWith("/")) return null
            val rootCanon = rootDir.canonicalFile
            val candidate = File(baseDir, clean).canonicalFile
            val rootPath = rootCanon.path
            val candPath = candidate.path
            if (candPath == rootPath || candPath.startsWith(rootPath + File.separator)) {
                candidate
            } else {
                null
            }
        }.getOrNull()
    }

    private fun isBinaryWeightFile(relPath: String): Boolean {
        val lower = relPath.lowercase()
        if (BINARY_WEIGHT_EXTENSIONS.any { lower.endsWith(it) }) return true
        return MobileRunnabilityFilter.isExternalDataFile(lower)
    }

    private fun normalizeRelPath(path: String): String =
        path.replace('\\', '/').trim().removePrefix("./")
}
