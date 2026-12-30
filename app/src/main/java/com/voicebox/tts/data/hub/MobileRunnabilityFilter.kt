package com.voicebox.tts.data.hub

import com.voicebox.tts.data.device.DeviceSpecs
import com.voicebox.tts.data.model.CompatibilityLevel
import com.voicebox.tts.data.model.ComponentCheckItem
import com.voicebox.tts.data.model.DownloadFileSpec
import com.voicebox.tts.data.model.ModelCategory
import com.voicebox.tts.data.model.QuantizationOption
import com.voicebox.tts.data.model.RuntimeAdapter
import com.voicebox.tts.data.model.TtsModelItem

data class HubFileEntry(
    val path: String,
    val sizeBytes: Long,
    val sha256: String? = null,
    val isDirectory: Boolean = false
)

data class RunnabilityReport(
    val runnable: Boolean,
    val runtimeAdapter: RuntimeAdapter,
    val compatibility: CompatibilityLevel,
    val variants: List<QuantizationOption>,
    val components: List<ComponentCheckItem>,
    val reason: String
)

object MobileRunnabilityFilter {

    private val MOBILE_EXTENSIONS = setOf(".onnx", ".ort", ".mnn", ".litertlm", ".tflite")
    private val ARCHIVE_EXTENSIONS = setOf(".tar.bz2", ".tar.gz", ".tgz", ".zip")
    private val SERVER_ONLY_EXTENSIONS = setOf(".safetensors", ".pt", ".pth", ".ckpt", ".bin")
    private val EXCLUDED_NOISE_EXTENSIONS = setOf(
        ".md", ".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg",
        ".wav", ".mp3", ".flac", ".ogg", ".mp4", ".py", ".ipynb", ".pyc"
    )
    private val HELPER_EXTENSIONS = setOf(
        ".json", ".txt", ".model", ".spm", ".vocab", ".bpe", ".tiktoken",
        ".lex", ".dic", ".dict", ".fst", ".far", ".yaml", ".yml",
        ".bin", ".npy", ".npz", ".q8", ".q4", ".weights", ".params",
        ".phontab", ".phonindex", ".phondata"
    )
    private val HELPER_DIRS = listOf("espeak-ng-data/", "tokenizer/", "phonemizer/", "dict/")
    private val EXTERNAL_DATA_SHARD_REGEX = Regex("""\.(?:onnx_)?data[_.\-]\d+$""")
    private val INT4_REGEX = Regex("""(^|[^a-z0-9])(int4|q4f16|q4|bnb4)([^a-z0-9]|$)""")
    private val INT8_REGEX = Regex("""(^|[^a-z0-9])(int8|q8|quantized|uint8)([^a-z0-9]|$)""")
    private val FP16_REGEX = Regex("""(^|[^a-z0-9])(fp16|f16|half)([^a-z0-9]|$)""")
    private val FP32_REGEX = Regex("""(^|[^a-z0-9])(fp32|f32)([^a-z0-9]|$)""")
    private val TIER_DIR_REGEX = Regex("""(^|/)(int4|int8|fp16|fp32|q4|q8|f16|f32|quantized)/""")
    private val TIER_BASENAME_ONLY_REGEX = Regex("""^(int4|int8|fp16|fp32|q4|q8|q4f16|bnb4|uint8|f16|f32|quantized|half)$""")
    private val TIER_SUFFIX_REGEX = Regex("""([._\-])(int4|int8|fp16|fp32|q4f16|q4|q8|bnb4|uint8|f16|f32|quantized|half)$""")
    private val MOBILE_KEYWORDS = listOf(
        "onnx", "sherpa-onnx", "sherpa", "mnn", "litert", "tflite",
        "tiny-voca", "int4", "int8", "mobile", "nano", "kokoro", "kitten", "supertonic"
    )

    fun isExcludedNoiseFile(path: String): Boolean {
        val lower = path.replace('\\', '/').lowercase()
        val fileName = lower.substringAfterLast('/')
        if (EXCLUDED_NOISE_EXTENSIONS.any { lower.endsWith(it) }) return true
        if (fileName == ".gitattributes" || fileName == ".gitignore" ||
            fileName == "license" || fileName == "notice" || fileName.startsWith("readme")
        ) {
            return true
        }
        if (lower.endsWith(".safetensors") || lower.endsWith(".pt") ||
            lower.endsWith(".pth") || lower.endsWith(".ckpt")
        ) {
            return true
        }
        if (fileName.startsWith("pytorch_model") && fileName.endsWith(".bin")) return true
        if (fileName == "training_args.bin" || fileName == "optimizer.bin" || fileName == "scheduler.bin") return true
        return false
    }

    fun isEdgeWeightFile(path: String): Boolean {
        val lower = path.replace('\\', '/').lowercase()
        return MOBILE_EXTENSIONS.any { lower.endsWith(it) }
    }

    fun isExternalDataFile(path: String): Boolean {
        val lower = path.replace('\\', '/').lowercase()
        return lower.endsWith(".data") ||
            lower.endsWith(".onnx_data") ||
            lower.endsWith(".onnx.data") ||
            EXTERNAL_DATA_SHARD_REGEX.containsMatchIn(lower)
    }

    fun isRuntimeHelperFile(path: String): Boolean {
        if (isExcludedNoiseFile(path) || isEdgeWeightFile(path) || isExternalDataFile(path)) return false
        val lower = path.replace('\\', '/').lowercase()
        if (HELPER_EXTENSIONS.any { lower.endsWith(it) }) return true
        return HELPER_DIRS.any { lower.contains(it) }
    }

    fun detectQuantTier(path: String): String? {
        val lower = path.replace('\\', '/').lowercase()
        return when {
            INT4_REGEX.containsMatchIn(lower) -> "INT4"
            INT8_REGEX.containsMatchIn(lower) -> "INT8"
            FP16_REGEX.containsMatchIn(lower) -> "FP16"
            FP32_REGEX.containsMatchIn(lower) -> "FP32"
            else -> null
        }
    }

    /**
     * Normalizes a weight or external-data path so quantized variants of the same graph
     * map to the same logical stem (e.g. `zh/onnx/int4.onnx` & `zh/onnx/int8.onnx` -> `zh/onnx/__model__`,
     * `int4/talker.onnx` & `talker_q8.onnx` -> `talker`, `onnx/model_q4.onnx_data` -> `onnx/model`).
     */
    fun normalizeWeightStem(path: String): String {
        var lower = path.replace('\\', '/').lowercase().removePrefix("./")
        lower = when {
            lower.endsWith(".onnx.data") -> lower.removeSuffix(".onnx.data")
            lower.endsWith(".onnx_data") -> lower.removeSuffix(".onnx_data")
            lower.endsWith(".data") -> lower.removeSuffix(".data")
            EXTERNAL_DATA_SHARD_REGEX.containsMatchIn(lower) -> lower.replace(EXTERNAL_DATA_SHARD_REGEX, "")
            else -> {
                val ext = MOBILE_EXTENSIONS.firstOrNull { lower.endsWith(it) }
                if (ext != null) lower.removeSuffix(ext) else lower
            }
        }
        lower = lower.replace(TIER_DIR_REGEX, "$1")
        val slashIdx = lower.lastIndexOf('/')
        val dir = if (slashIdx >= 0) lower.substring(0, slashIdx + 1) else ""
        var base = if (slashIdx >= 0) lower.substring(slashIdx + 1) else lower
        base = if (TIER_BASENAME_ONLY_REGEX.matches(base)) {
            "__model__"
        } else {
            base.replace(TIER_SUFFIX_REGEX, "")
        }
        return dir + base
    }

    /**
     * Stem-aware file selector shared by both manifest probing and download resolution.
     * Ensures shared unquantized subgraphs (e.g. `decoder_12hz_fp32.onnx`, `vocoder.onnx`),
     * paired external `.data`/`.onnx_data` blobs, and runtime assets (`.npy`, `.npz`, `.bin`,
     * `.model`, `.json`, `espeak-ng-data/`) are never dropped while avoiding duplicate tiers.
     */
    fun selectFilesForTier(
        allBlobs: List<HubFileEntry>,
        targetTier: String
    ): List<HubFileEntry> {
        val normTier = targetTier.trim().uppercase()
        val blobs = allBlobs.filter { !it.isDirectory && !isExcludedNoiseFile(it.path) }

        val edgeWeights = blobs.filter { isEdgeWeightFile(it.path) }
        val extData = blobs.filter { isExternalDataFile(it.path) }
        val helpers = blobs.filter { isRuntimeHelperFile(it.path) }

        fun pickByStem(entries: List<HubFileEntry>): List<HubFileEntry> {
            val grouped = entries.groupBy { normalizeWeightStem(it.path) }
            val picked = mutableListOf<HubFileEntry>()
            for ((_, group) in grouped) {
                val exact = group.filter { detectQuantTier(it.path) == normTier }
                if (exact.isNotEmpty()) {
                    picked += exact
                } else {
                    val unmarked = group.filter { detectQuantTier(it.path) == null }
                    if (unmarked.isNotEmpty()) {
                        picked += unmarked
                    } else {
                        val fp32 = group.filter { detectQuantTier(it.path) == "FP32" }
                        if (fp32.isNotEmpty()) {
                            picked += fp32
                        } else if (normTier == "FP32" || normTier == "PACK") {
                            picked += group
                        }
                    }
                }
            }
            return picked
        }

        return (pickByStem(edgeWeights) + pickByStem(extData) + helpers).distinctBy { it.path }
    }

    fun isCandidateMobileRunnable(
        repoId: String,
        tags: List<String> = emptyList(),
        tasks: List<String> = emptyList(),
        filePaths: List<String> = emptyList()
    ): Boolean {
        val lowerRepo = repoId.lowercase()
        val lowerTags = tags.map { it.lowercase() }
        val lowerTasks = tasks.map { it.lowercase() }

        val isTtsTask = lowerTasks.isEmpty() && lowerTags.isEmpty() ||
            lowerTasks.any { it.contains("text-to-speech") || it.contains("tts") } ||
            lowerTags.any { it.contains("text-to-speech") || it == "tts" } ||
            lowerRepo.contains("tts") || lowerRepo.contains("kokoro") ||
            lowerRepo.contains("cosyvoice") || lowerRepo.contains("supertonic") ||
            lowerRepo.contains("tiny-voca")

        if (!isTtsTask) return false

        if (filePaths.isNotEmpty()) {
            val lowerFiles = filePaths.map { it.lowercase() }
            val hasMobileWeight = lowerFiles.any { path ->
                MOBILE_EXTENSIONS.any { path.endsWith(it) } ||
                    (ARCHIVE_EXTENSIONS.any { path.endsWith(it) } &&
                        (path.contains("sherpa") || path.contains("onnx") || path.contains("kokoro") ||
                            path.contains("kitten") || path.contains("supertonic") || path.contains("vits")))
            }
            if (!hasMobileWeight) {
                val onlyServerWeights = lowerFiles.any { path ->
                    SERVER_ONLY_EXTENSIONS.any { path.endsWith(it) }
                }
                if (onlyServerWeights) return false
            }
            return hasMobileWeight
        }

        // Metadata-only layer before file-tree probe
        return MOBILE_KEYWORDS.any { kw ->
            lowerRepo.contains(kw) || lowerTags.any { it.contains(kw) }
        }
    }

    fun inspectManifest(
        repoId: String,
        files: List<HubFileEntry>,
        deviceSpecs: DeviceSpecs
    ): RunnabilityReport {
        val blobs = files.filter { !it.isDirectory }
        val lowerPaths = blobs.map { it.path.lowercase() }
        val lowerRepo = repoId.lowercase()

        val onnxFiles = blobs.filter { it.path.lowercase().endsWith(".onnx") }
        val otherEdgeFiles = blobs.filter { entry ->
            val p = entry.path.lowercase()
            p.endsWith(".ort") || p.endsWith(".mnn") || p.endsWith(".litertlm") || p.endsWith(".tflite")
        }
        val archiveFiles = blobs.filter { entry ->
            val p = entry.path.lowercase()
            ARCHIVE_EXTENSIONS.any { p.endsWith(it) }
        }

        if (onnxFiles.isEmpty() && otherEdgeFiles.isEmpty() && archiveFiles.isEmpty()) {
            return RunnabilityReport(
                runnable = false,
                runtimeAdapter = RuntimeAdapter.UNSUPPORTED,
                compatibility = CompatibilityLevel.UNSUPPORTED,
                variants = emptyList(),
                components = listOf(
                    ComponentCheckItem("端侧模型权重", false, "未检测到 .onnx / .mnn / .litertlm 权重"),
                    ComponentCheckItem("分词器与词表", false, "需先转换为端侧格式"),
                    ComponentCheckItem("音色配置与元数据", false, "无法在手机直接运行")
                ),
                reason = "该仓库仅包含服务端 PyTorch/Safetensors 权重，无法直接在手机运行。"
            )
        }

        val adapter = detectAdapter(lowerRepo, lowerPaths)
        if (adapter == RuntimeAdapter.SHERPA_SUPERTONIC && archiveFiles.isEmpty()) {
            val hasDuration = lowerPaths.any { it.contains("duration_predictor") && it.endsWith(".onnx") }
            val hasTextEnc = lowerPaths.any { it.contains("text_encoder") && it.endsWith(".onnx") }
            val hasVectorEst = lowerPaths.any { it.contains("vector_estimator") && it.endsWith(".onnx") }
            val hasVocoder = lowerPaths.any { it.contains("vocoder") && it.endsWith(".onnx") }
            val hasTtsJson = lowerPaths.any { it.endsWith("tts.json") }
            val hasUnicodeBin = lowerPaths.any { it.endsWith("unicode_indexer.bin") }
            if (!(hasDuration && hasTextEnc && hasVectorEst && hasVocoder && hasTtsJson && hasUnicodeBin)) {
                val missingList = buildList {
                    if (!hasDuration) add("duration_predictor.onnx")
                    if (!hasTextEnc) add("text_encoder.onnx")
                    if (!hasVectorEst) add("vector_estimator.onnx")
                    if (!hasVocoder) add("vocoder.onnx")
                    if (!hasTtsJson) add("tts.json")
                    if (!hasUnicodeBin) add("unicode_indexer.bin")
                }
                val preview = missingList.joinToString(" / ")
                return RunnabilityReport(
                    runnable = false,
                    runtimeAdapter = RuntimeAdapter.SHERPA_SUPERTONIC,
                    compatibility = CompatibilityLevel.UNSUPPORTED,
                    variants = emptyList(),
                    components = listOf(
                        ComponentCheckItem(
                            "端侧模型权重",
                            hasDuration && hasTextEnc && hasVectorEst && hasVocoder,
                            if (hasVocoder) "部分子图缺失" else "缺少 vocoder.onnx 等子图"
                        ),
                        ComponentCheckItem("分词器与词表", hasUnicodeBin, if (hasUnicodeBin) "unicode_indexer.bin" else "缺少 unicode_indexer.bin"),
                        ComponentCheckItem("音色配置与元数据", hasTtsJson, if (hasTtsJson) "tts.json" else "缺少 tts.json")
                    ),
                    reason = "该仓库缺少 Supertonic 必需的完整 ONNX 子图或二进制词表（$preview），无法直接运行，请下载推荐列表中的官方 Supertonic 完整包。"
                )
            }
        }
        val hasTokenizer = lowerPaths.any {
            it.endsWith("tokens.txt") || it.endsWith("tokenizer.model") ||
                it.endsWith("tokenizer.json") || it.contains("pinyin_dict") ||
                it.endsWith("unicode_indexer.bin") || it.endsWith("lexicon.json") ||
                it.endsWith("lexicon.txt") || it.endsWith("merges.txt")
        }
        val hasMetadata = lowerPaths.any {
            it.endsWith("config.json") || it.endsWith("tts.json") ||
                it.endsWith("voices.bin") || it.endsWith("voice.bin") ||
                it.endsWith("manifest.json") || it.contains("voices/")
        }

        val variants = buildVariants(blobs, onnxFiles, otherEdgeFiles, archiveFiles)
        val primarySizeMb = ((variants.firstOrNull { it.recommended } ?: variants.firstOrNull())?.sizeBytes ?: 0L) / (1024L * 1024L)
        val estRamMb = (variants.firstOrNull { it.recommended } ?: variants.firstOrNull())?.estimatedRamMb
            ?: (primarySizeMb.toInt() * 3).coerceAtLeast(256)

        val compatibility = evaluateCompatibility(
            minRecommendedRamMb = estRamMb,
            supportsInt4 = variants.any { it.tier == "INT4" },
            hasHeavyWeight = primarySizeMb >= 400L,
            deviceSpecs = deviceSpecs
        )

        val components = listOf(
            ComponentCheckItem(
                label = "端侧模型权重",
                verified = onnxFiles.isNotEmpty() || otherEdgeFiles.isNotEmpty() || archiveFiles.isNotEmpty(),
                detail = when {
                    onnxFiles.isNotEmpty() -> "${onnxFiles.size} 个 .onnx 文件"
                    otherEdgeFiles.isNotEmpty() -> "${otherEdgeFiles.size} 个端侧格式权重"
                    else -> "${archiveFiles.size} 个预打包归档"
                }
            ),
            ComponentCheckItem(
                label = "分词器与词表",
                verified = hasTokenizer || archiveFiles.isNotEmpty(),
                detail = if (hasTokenizer) "已检测到词表/分词器" else if (archiveFiles.isNotEmpty()) "预计内嵌于归档包" else "未单独检测到分词器"
            ),
            ComponentCheckItem(
                label = "音色配置与元数据",
                verified = hasMetadata || archiveFiles.isNotEmpty(),
                detail = if (hasMetadata) "已检测到配置/音色文件" else if (archiveFiles.isNotEmpty()) "预计内嵌于归档包" else "缺少音色元数据"
            )
        )

        return RunnabilityReport(
            runnable = adapter != RuntimeAdapter.UNSUPPORTED || onnxFiles.isNotEmpty() || otherEdgeFiles.isNotEmpty(),
            runtimeAdapter = adapter,
            compatibility = compatibility,
            variants = variants,
            components = components,
            reason = if (hasTokenizer || archiveFiles.isNotEmpty()) "已通过端侧格式与组件探测" else "检测到端侧权重，但建议检查分词器是否齐全"
        )
    }

    fun evaluateCompatibility(
        model: TtsModelItem,
        deviceSpecs: DeviceSpecs
    ): CompatibilityLevel {
        val primary = model.primaryVariant
        val sizeMb = (primary?.sizeBytes ?: 0L) / (1024L * 1024L)
        return evaluateCompatibility(
            minRecommendedRamMb = model.minRecommendedRamMb,
            supportsInt4 = model.variants.any { it.tier == "INT4" },
            hasHeavyWeight = sizeMb >= 400L,
            deviceSpecs = deviceSpecs
        )
    }

    fun evaluateCompatibility(
        minRecommendedRamMb: Int,
        supportsInt4: Boolean,
        hasHeavyWeight: Boolean,
        deviceSpecs: DeviceSpecs
    ): CompatibilityLevel {
        val ram = deviceSpecs.totalRamMb
        if (!deviceSpecs.supportedAbis.any { it.startsWith("arm64") || it.startsWith("x86_64") || it.startsWith("armeabi") }) {
            return CompatibilityLevel.UNSUPPORTED
        }
        return when {
            ram < 2500 && hasHeavyWeight -> CompatibilityLevel.UNSUPPORTED
            ram < minRecommendedRamMb -> CompatibilityLevel.TIGHT_RAM
            hasHeavyWeight && supportsInt4 && ram < 10_000 -> CompatibilityLevel.RECOMMEND_INT4
            else -> CompatibilityLevel.SMOOTH
        }
    }

    fun detectAdapter(lowerRepo: String, lowerPaths: List<String>): RuntimeAdapter {
        return when {
            lowerRepo.contains("tiny-voca") -> RuntimeAdapter.ORT_TINY_VOCA
            lowerRepo.contains("moss-tts-nano") || lowerPaths.any { it.contains("moss_tts_prefill") } ->
                RuntimeAdapter.ORT_MOSS_NANO
            lowerRepo.contains("qwen3-tts") -> RuntimeAdapter.ORT_QWEN3
            lowerRepo.contains("cosyvoice2") || lowerRepo.contains("cosyvoice") -> RuntimeAdapter.ORT_COSYVOICE2
            lowerRepo.contains("supertonic") || lowerPaths.any { it.contains("vector_estimator") } ->
                RuntimeAdapter.SHERPA_SUPERTONIC
            lowerRepo.contains("kitten") -> RuntimeAdapter.SHERPA_KITTEN
            lowerRepo.contains("kokoro") -> RuntimeAdapter.SHERPA_KOKORO
            lowerRepo.contains("matcha") -> RuntimeAdapter.SHERPA_MATCHA
            lowerRepo.contains("sherpa") || lowerRepo.contains("vits") || lowerRepo.contains("piper") ||
                lowerPaths.any { it.endsWith("tokens.txt") } -> RuntimeAdapter.SHERPA_VITS
            lowerPaths.any { it.endsWith(".onnx") || it.endsWith(".ort") || it.endsWith(".mnn") || it.endsWith(".litertlm") } ->
                RuntimeAdapter.SHERPA_VITS
            else -> RuntimeAdapter.UNSUPPORTED
        }
    }

    fun inferCategory(sizeBytes: Long, supportsCloning: Boolean, lowerRepo: String): ModelCategory {
        val mb = sizeBytes / (1024L * 1024L)
        return when {
            supportsCloning && mb >= 300L -> ModelCategory.FLAGSHIP_CLONE
            lowerRepo.contains("qwen3") || lowerRepo.contains("cosyvoice") -> ModelCategory.FLAGSHIP_CLONE
            mb in 1L..50L || lowerRepo.contains("tiny") || lowerRepo.contains("kitten") -> ModelCategory.ULTRA_LIGHT
            else -> ModelCategory.BALANCED
        }
    }

    private fun buildVariants(
        allBlobs: List<HubFileEntry>,
        onnxFiles: List<HubFileEntry>,
        otherEdgeFiles: List<HubFileEntry>,
        archiveFiles: List<HubFileEntry>
    ): List<QuantizationOption> {
        val result = mutableListOf<QuantizationOption>()
        val allEdge = onnxFiles + otherEdgeFiles

        val discoveredTiers = allEdge.mapNotNull { detectQuantTier(it.path) }.toSet()

        fun makeOpt(tier: String, note: String): QuantizationOption? {
            val selected = selectFilesForTier(allBlobs, tier)
            if (selected.isEmpty()) return null
            val total = selected.sumOf { it.sizeBytes }.coerceAtLeast(1L)
            val estRam = ((total / (1024L * 1024L)).toInt() * 3).coerceIn(120, 6000)
            return QuantizationOption(
                tier = tier,
                sizeBytes = total,
                estimatedRamMb = estRam,
                note = note,
                notRecommendedOnPhone = tier == "FP16" && total > 1_000L * 1024L * 1024L,
                files = selected.map { DownloadFileSpec(it.path, it.sizeBytes, it.sha256) }
            )
        }

        if ("INT4" in discoveredTiers) makeOpt("INT4", "极致轻量 · 推荐手机端")?.let { result += it }
        if ("INT8" in discoveredTiers) makeOpt("INT8", "平衡音质与速度")?.let { result += it }
        if ("FP16" in discoveredTiers) makeOpt("FP16", "半精度浮点")?.let { result += it }
        if (result.isEmpty() && allEdge.isNotEmpty()) makeOpt("FP32", "默认端侧权重")?.let { result += it }

        if (result.isEmpty() && archiveFiles.isNotEmpty()) {
            val main = archiveFiles.first()
            result += QuantizationOption(
                tier = if (main.path.lowercase().contains("int8")) "INT8" else "PACK",
                sizeBytes = main.sizeBytes,
                estimatedRamMb = ((main.sizeBytes / (1024L * 1024L)).toInt() * 3).coerceIn(200, 4096),
                recommended = true,
                note = "预打包归档文件",
                files = listOf(DownloadFileSpec(main.path, main.sizeBytes, main.sha256))
            )
        }

        if (result.isNotEmpty() && result.none { it.recommended }) {
            result[0] = result[0].copy(recommended = true)
        }
        return result
    }
}
