package com.voicebox.tts.data.model

import kotlinx.serialization.Serializable

@Serializable
enum class ModelCategory(val label: String) {
    ALL("全部"),
    ULTRA_LIGHT("极速超轻"),
    BALANCED("均衡主力"),
    FLAGSHIP_CLONE("多音色高拟真")
}

@Serializable
enum class HubSource(val label: String) {
    ALL("全部"),
    MODELSCOPE("魔搭 ModelScope"),
    HUGGINGFACE("Hugging Face")
}

@Serializable
enum class RuntimeAdapter(val displayName: String) {
    SHERPA_KOKORO("sherpa-onnx · Kokoro"),
    SHERPA_SUPERTONIC("sherpa-onnx · Supertonic"),
    SHERPA_KITTEN("sherpa-onnx · Kitten"),
    SHERPA_VITS("sherpa-onnx · VITS"),
    SHERPA_MATCHA("sherpa-onnx · Matcha"),
    ORT_TINY_VOCA("ONNX Runtime Mobile · Tiny-Voca"),
    ORT_MOSS_NANO("ONNX Runtime Mobile · prefill+decode / mmap"),
    ORT_QWEN3("LiteRT-LM / ONNX / MNN 端侧适配器"),
    ORT_COSYVOICE2("ONNX / MNN 端侧分图适配器"),
    UNSUPPORTED("非端侧可运行格式")
}

@Serializable
enum class CompatibilityLevel(val label: String) {
    SMOOTH("流畅运行"),
    RECOMMEND_INT4("推荐 INT4"),
    TIGHT_RAM("内存偏紧"),
    UNSUPPORTED("不兼容")
}

@Serializable
enum class DownloadStatus {
    NOT_DOWNLOADED,
    DOWNLOADING,
    EXTRACTING,
    READY,
    FAILED
}

@Serializable
data class DownloadFileSpec(
    val relativePath: String,
    val sizeBytes: Long,
    val sha256: String? = null,
    val repoOverrideModelScope: String? = null,
    val repoOverrideHuggingFace: String? = null,
    val targetSubPath: String = relativePath,
    val directUrl: String? = null
)

@Serializable
data class QuantizationOption(
    val tier: String,
    val sizeBytes: Long,
    val estimatedRamMb: Int,
    val recommended: Boolean = false,
    val notRecommendedOnPhone: Boolean = false,
    val note: String = "",
    val archiveUrl: String? = null,
    val archiveMirrorNote: String? = null,
    val files: List<DownloadFileSpec> = emptyList()
) {
    val sizeDisplay: String
        get() = formatBytes(sizeBytes)
}

@Serializable
data class ComponentCheckItem(
    val label: String,
    val verified: Boolean,
    val detail: String = ""
)

@Serializable
data class VoicePreset(
    val id: String,
    val name: String,
    val language: String,
    val speakerId: Int = 0
)

@Serializable
data class TtsModelItem(
    val id: String,
    val name: String,
    val subtitle: String,
    val description: String,
    val category: ModelCategory,
    val secondaryTag: String? = null,
    val defaultRecommended: Boolean = false,
    val languagesLabel: String,
    val runtimeAdapter: RuntimeAdapter,
    val supportsCloning: Boolean = false,
    val modelScopeRepo: String? = null,
    val huggingFaceRepo: String? = null,
    val isRecommended: Boolean = false,
    val downloadsCount: Long = 0L,
    val variants: List<QuantizationOption> = emptyList(),
    val voices: List<VoicePreset> = emptyList(),
    val requiredComponents: List<ComponentCheckItem> = emptyList(),
    val minRecommendedRamMb: Int = 3072,
    val samplePreviewText: String = "欢迎使用声匣 TTS，这是本地离线语音合成试听。"
) {
    val primaryVariant: QuantizationOption?
        get() = variants.firstOrNull { it.recommended } ?: variants.firstOrNull()
}

fun modelVariantKey(modelId: String, tier: String): String =
    "${modelId.trim().lowercase()}::${tier.trim().uppercase()}"

@Serializable
data class InstalledModelRecord(
    val modelId: String,
    val modelName: String,
    val tier: String,
    val localDir: String,
    val sizeBytes: Long,
    val runtimeAdapter: RuntimeAdapter,
    val source: HubSource,
    val supportsCloning: Boolean,
    val installedAtEpochMs: Long
) {
    val variantKey: String
        get() = modelVariantKey(modelId, tier)
}

data class DownloadTaskState(
    val modelId: String,
    val tier: String,
    val status: DownloadStatus,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val statusMessage: String = "",
    val errorMessage: String? = null,
    val variantKey: String = modelVariantKey(modelId, tier)
)

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> String.format(java.util.Locale.US, "%.1f GB", bytes / gb)
        bytes >= mb -> {
            val valMb = bytes / mb
            if (valMb < 10.0) String.format(java.util.Locale.US, "%.1f MB", valMb)
            else String.format(java.util.Locale.US, "%.0f MB", valMb)
        }
        bytes >= kb -> String.format(java.util.Locale.US, "%.0f KB", bytes / kb)
        else -> "$bytes B"
    }
}

object RecommendedModelCatalog {
    private const val MB = 1024L * 1024L

    /**
     * 8 verified NPU / NNAPI / QNN-friendly, non-autoregressive mobile-realtime TTS models.
     * Heavy dynamic-KV LLM TTS models (Qwen3-TTS-0.6B / CosyVoice2-0.5B / MOSS-TTS-Nano)
     * are no longer recommended here because they cannot run on mobile NPU in realtime.
     */
    val MODELS: List<TtsModelItem> = listOf(
        TtsModelItem(
            id = "kokoro-82m",
            name = "Kokoro-82M",
            subtitle = "中英等多语种 · 53+ 音色 · NNAPI",
            description = "StyleTTS2 + ISTFTNet 非自回归架构，质量与体积比极佳，支持 Android NNAPI 硬件加速（CPU 亦可 5×+ 实时朗读）。",
            category = ModelCategory.BALANCED,
            secondaryTag = "NNAPI 加速",
            defaultRecommended = true,
            languagesLabel = "中 / 英 / 多语种",
            runtimeAdapter = RuntimeAdapter.SHERPA_KOKORO,
            supportsCloning = false,
            modelScopeRepo = "onnx-community/Kokoro-82M-ONNX",
            huggingFaceRepo = "onnx-community/Kokoro-82M-v1.1-zh-ONNX",
            isRecommended = true,
            minRecommendedRamMb = 3072,
            variants = listOf(
                QuantizationOption(
                    tier = "INT8",
                    sizeBytes = 95L * MB,
                    estimatedRamMb = 680,
                    recommended = true,
                    note = "推荐 · 平衡速度与自然度（支持 NNAPI）",
                    archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2",
                    archiveMirrorNote = "sherpa-onnx 官方 INT8 多语种打包"
                ),
                QuantizationOption(
                    tier = "FP32",
                    sizeBytes = 330L * MB,
                    estimatedRamMb = 1400,
                    recommended = false,
                    note = "完整多语种 v1.1（103 音色）",
                    archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-multi-lang-v1_1.tar.bz2",
                    archiveMirrorNote = "sherpa-onnx 官方 v1.1 打包"
                )
            ),
            voices = listOf(
                VoicePreset("kokoro_zf_xiaojing", "中文女声 · 晓静", "zh-CN", speakerId = 45),
                VoicePreset("kokoro_zm_chenxi", "中文男声 · 晨曦", "zh-CN", speakerId = 49),
                VoicePreset("kokoro_af_bella", "英文女声 · Bella", "en-US", speakerId = 0),
                VoicePreset("kokoro_am_adam", "英文男声 · Adam", "en-US", speakerId = 11)
            ),
            requiredComponents = listOf(
                ComponentCheckItem("端侧模型权重", true, "model.int8.onnx / model.onnx"),
                ComponentCheckItem("分词器与词表", true, "tokens.txt + lexicon.txt"),
                ComponentCheckItem("音色配置与元数据", true, "voices.bin（53+ 音色）")
            )
        ),
        TtsModelItem(
            id = "supertonic",
            name = "Supertonic",
            subtitle = "31 语种 · ConvNeXt Flow · 极速",
            description = "Supertone 开源 Flow-Matching + ConvNeXt 端侧多语种 TTS（高通社区已有 Snapdragon QNN 优化生态），原生规范化数字/日期并支持表情标签。",
            category = ModelCategory.BALANCED,
            secondaryTag = "NNAPI / NPU",
            languagesLabel = "31 语种",
            runtimeAdapter = RuntimeAdapter.SHERPA_SUPERTONIC,
            supportsCloning = false,
            modelScopeRepo = "Supertone/supertonic-3",
            huggingFaceRepo = "Supertone/supertonic-3",
            isRecommended = true,
            minRecommendedRamMb = 3584,
            variants = listOf(
                QuantizationOption(
                    tier = "INT8",
                    sizeBytes = 160L * MB,
                    estimatedRamMb = 950,
                    recommended = true,
                    note = "推荐 · 手机端极速生成（支持 NNAPI）",
                    archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2",
                    archiveMirrorNote = "sherpa-onnx 官方 Supertonic-3 INT8 包"
                )
            ),
            voices = listOf(
                VoicePreset("supertonic_f1", "多语种女声 · F1", "multi", speakerId = 0),
                VoicePreset("supertonic_m1", "多语种男声 · M1", "multi", speakerId = 1)
            ),
            requiredComponents = listOf(
                ComponentCheckItem("端侧模型权重", true, "duration/text/vector/vocoder.onnx"),
                ComponentCheckItem("分词器与词表", true, "unicode_indexer.bin"),
                ComponentCheckItem("音色配置与元数据", true, "tts.json + voice.bin")
            )
        ),
        TtsModelItem(
            id = "vits-melo-tts-zh-en",
            name = "MeloTTS 中英双语",
            subtitle = "高通 AI Hub 同源 · 44.1kHz 高音质",
            description = "MyShell 开源高质量中英混读 VITS 架构（高通 AI Hub 官方收录 NPU 适配架构），内置中文规则 FST 文本规范化，小说与新闻朗读自然清晰。",
            category = ModelCategory.FLAGSHIP_CLONE,
            secondaryTag = "高通 AI Hub 同源",
            languagesLabel = "中 / 英混读",
            runtimeAdapter = RuntimeAdapter.SHERPA_VITS,
            supportsCloning = false,
            modelScopeRepo = "csukuangfj/vits-melo-tts-zh_en",
            huggingFaceRepo = "csukuangfj/vits-melo-tts-zh_en",
            isRecommended = true,
            minRecommendedRamMb = 3072,
            variants = listOf(
                QuantizationOption(
                    tier = "FP32",
                    sizeBytes = 167_218_472L,
                    estimatedRamMb = 720,
                    recommended = true,
                    note = "推荐 · 含中英混读 FST 规则与词典（支持 NNAPI）",
                    archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-melo-tts-zh_en.tar.bz2",
                    archiveMirrorNote = "sherpa-onnx 官方 MeloTTS 中英双语打包"
                )
            ),
            voices = listOf(
                VoicePreset("melo_zh_en", "中英双语女声 · 标准", "zh-CN", speakerId = 0)
            ),
            requiredComponents = listOf(
                ComponentCheckItem("端侧模型权重", true, "model.onnx (VITS 44.1kHz)"),
                ComponentCheckItem("分词器与词表", true, "tokens.txt + lexicon.txt + dict/"),
                ComponentCheckItem("音色配置与元数据", true, "phone/date/number/heteronym.fst")
            )
        ),
        TtsModelItem(
            id = "matcha-icefall-zh-en",
            name = "Matcha-TTS 中英双语",
            subtitle = "Flow-Matching + Vocos · 极速混读",
            description = "基于 Matcha-TTS 3 步 Flow-Matching 声学模型与 Vocos 轻量声码器，自动配套下载 vocos-16khz-univ.onnx，端侧推理快且中英混读流畅。",
            category = ModelCategory.FLAGSHIP_CLONE,
            secondaryTag = "Flow + Vocos",
            languagesLabel = "中 / 英混读",
            runtimeAdapter = RuntimeAdapter.SHERPA_MATCHA,
            supportsCloning = false,
            modelScopeRepo = "dengcunqin/matcha_tts_zh_en_20251010",
            huggingFaceRepo = "csukuangfj/matcha-icefall-zh-en",
            isRecommended = true,
            minRecommendedRamMb = 2560,
            variants = listOf(
                QuantizationOption(
                    tier = "FP32",
                    sizeBytes = 132_916_686L,
                    estimatedRamMb = 620,
                    recommended = true,
                    note = "推荐 · 自动配套下载 Vocos 声码器（支持 NNAPI）",
                    archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/matcha-icefall-zh-en.tar.bz2",
                    archiveMirrorNote = "sherpa-onnx 官方 Matcha-TTS 中英包 + Vocos 16kHz",
                    files = listOf(
                        DownloadFileSpec(
                            relativePath = "vocos-16khz-univ.onnx",
                            sizeBytes = 53_882_848L,
                            repoOverrideModelScope = "dengcunqin/matcha_tts_zh_en_20251010",
                            targetSubPath = "vocos-16khz-univ.onnx",
                            directUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/vocoder-models/vocos-16khz-univ.onnx"
                        )
                    )
                )
            ),
            voices = listOf(
                VoicePreset("matcha_zh_en", "中英双语女声 · 清新", "zh-CN", speakerId = 0)
            ),
            requiredComponents = listOf(
                ComponentCheckItem("端侧模型权重", true, "model-steps-3.onnx + vocos-16khz-univ.onnx"),
                ComponentCheckItem("分词器与词表", true, "tokens.txt + lexicon.txt + espeak-ng-data/"),
                ComponentCheckItem("音色配置与元数据", true, "phone/date/number.fst")
            )
        ),
        TtsModelItem(
            id = "vits-zh-hf-fanchen-c",
            name = "VITS 中文多音色 · Fanchen",
            subtitle = "187 位中文音色 · 自带词典免 espeak",
            description = "自带 2.4 MB 中文词典、jieba 分词与 4 组中文 FST 规范化规则，完美兼容 sherpa-onnx 2.0，开箱即用 187 种男/女/角色音色。",
            category = ModelCategory.BALANCED,
            secondaryTag = "187 音色 · 自带词典",
            languagesLabel = "中文（187 音色）",
            runtimeAdapter = RuntimeAdapter.SHERPA_VITS,
            supportsCloning = false,
            modelScopeRepo = null,
            huggingFaceRepo = "csukuangfj/vits-zh-hf-fanchen-C",
            isRecommended = true,
            minRecommendedRamMb = 2560,
            variants = listOf(
                QuantizationOption(
                    tier = "FP32",
                    sizeBytes = 119_326_431L,
                    estimatedRamMb = 520,
                    recommended = true,
                    note = "推荐 · 187 音色中文主力（自带词典与 FST 规则）",
                    archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-zh-hf-fanchen-C.tar.bz2",
                    archiveMirrorNote = "sherpa-onnx 官方 VITS-Fanchen-C 中文包"
                )
            ),
            voices = listOf(
                VoicePreset("fanchen_0", "中文角色 #0", "zh-CN", speakerId = 0),
                VoicePreset("fanchen_15", "中文角色 #15", "zh-CN", speakerId = 15),
                VoicePreset("fanchen_36", "中文角色 #36", "zh-CN", speakerId = 36),
                VoicePreset("fanchen_66", "中文角色 #66", "zh-CN", speakerId = 66),
                VoicePreset("fanchen_90", "中文角色 #90", "zh-CN", speakerId = 90),
                VoicePreset("fanchen_120", "中文角色 #120", "zh-CN", speakerId = 120),
                VoicePreset("fanchen_150", "中文角色 #150", "zh-CN", speakerId = 150),
                VoicePreset("fanchen_180", "中文角色 #180", "zh-CN", speakerId = 180)
            ),
            requiredComponents = listOf(
                ComponentCheckItem("端侧模型权重", true, "vits-zh-hf-fanchen-C.onnx (187 音色)"),
                ComponentCheckItem("分词器与词表", true, "lexicon.txt + tokens.txt + dict/"),
                ComponentCheckItem("音色配置与元数据", true, "phone/date/number/new_heteronym.fst")
            )
        ),
        TtsModelItem(
            id = "vits-icefall-zh-aishell3",
            name = "VITS-AISHELL3 174 音色",
            subtitle = "仅 32 MB · 174 位中文说话人",
            description = "极度轻量的多说话人中文 VITS 模型，仅 32 MB 却包含 174 种不同中文音色（男/女/青年/长辈），入门手机与老机型也能毫秒级起播。",
            category = ModelCategory.ULTRA_LIGHT,
            secondaryTag = "174 音色 · NNAPI",
            languagesLabel = "中文（174 音色）",
            runtimeAdapter = RuntimeAdapter.SHERPA_VITS,
            supportsCloning = false,
            modelScopeRepo = null,
            huggingFaceRepo = "csukuangfj/vits-icefall-zh-aishell3",
            isRecommended = true,
            minRecommendedRamMb = 1536,
            variants = listOf(
                QuantizationOption(
                    tier = "FP32",
                    sizeBytes = 31_559_701L,
                    estimatedRamMb = 260,
                    recommended = true,
                    note = "推荐 · 32 MB 全机型秒开（174 音色）",
                    archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-icefall-zh-aishell3.tar.bz2",
                    archiveMirrorNote = "sherpa-onnx 官方 AISHELL3 打包"
                )
            ),
            voices = listOf(
                VoicePreset("aishell_0", "中文说话人 #0", "zh-CN", speakerId = 0),
                VoicePreset("aishell_12", "中文说话人 #12", "zh-CN", speakerId = 12),
                VoicePreset("aishell_28", "中文说话人 #28", "zh-CN", speakerId = 28),
                VoicePreset("aishell_50", "中文说话人 #50", "zh-CN", speakerId = 50),
                VoicePreset("aishell_77", "中文说话人 #77", "zh-CN", speakerId = 77),
                VoicePreset("aishell_100", "中文说话人 #100", "zh-CN", speakerId = 100),
                VoicePreset("aishell_135", "中文说话人 #135", "zh-CN", speakerId = 135),
                VoicePreset("aishell_170", "中文说话人 #170", "zh-CN", speakerId = 170)
            ),
            requiredComponents = listOf(
                ComponentCheckItem("端侧模型权重", true, "model.onnx (VITS 174 音色)"),
                ComponentCheckItem("分词器与词表", true, "tokens.txt + lexicon.txt"),
                ComponentCheckItem("音色配置与元数据", true, "date/number/new_heteronym.fst")
            )
        ),
        TtsModelItem(
            id = "uezo-maid-k2-3481-tiny-voca",
            name = "uezo/maid-k2-3481-tiny-voca",
            subtitle = "中英双语 AI 女仆 · 直连 QNN NPU",
            description = "基于 tiny-voca 非自回归架构的极致轻量中英双语角色音色模型（仅 4.2 MB INT4），无需神经声码器，优先直连高通 QNN Hexagon NPU / NNAPI。",
            category = ModelCategory.ULTRA_LIGHT,
            secondaryTag = "直连 QNN NPU",
            languagesLabel = "中 / 英双语",
            runtimeAdapter = RuntimeAdapter.ORT_TINY_VOCA,
            supportsCloning = false,
            modelScopeRepo = null,
            huggingFaceRepo = "uezo/maid-k2-3481-tiny-voca",
            isRecommended = true,
            minRecommendedRamMb = 1024,
            variants = listOf(
                QuantizationOption(
                    tier = "INT4",
                    sizeBytes = 4_301_939L,
                    estimatedRamMb = 120,
                    recommended = true,
                    note = "推荐 · 仅 4.2 MB 全机型秒开",
                    files = listOf(
                        DownloadFileSpec("zh/onnx/int4.onnx", 4_301_939L),
                        DownloadFileSpec("zh/onnx/config.json", 2_940L),
                        DownloadFileSpec("en/onnx/int4.onnx", 4_181_770L),
                        DownloadFileSpec("en/onnx/config.json", 1_330L),
                        DownloadFileSpec("runtime/pypinyin/pinyin_dict.json", 788_780L),
                        DownloadFileSpec("en/phonemizer/lexicon.json", 245L),
                        DownloadFileSpec("manifest.json", 2_408L)
                    )
                ),
                QuantizationOption(
                    tier = "INT8",
                    sizeBytes = 6_464_627L,
                    estimatedRamMb = 160,
                    recommended = false,
                    note = "更均衡 · 仅 6.4 MB",
                    files = listOf(
                        DownloadFileSpec("zh/onnx/int8.onnx", 6_464_627L),
                        DownloadFileSpec("zh/onnx/config.json", 2_940L),
                        DownloadFileSpec("en/onnx/int8.onnx", 6_344_458L),
                        DownloadFileSpec("en/onnx/config.json", 1_330L),
                        DownloadFileSpec("runtime/pypinyin/pinyin_dict.json", 788_780L),
                        DownloadFileSpec("en/phonemizer/lexicon.json", 245L),
                        DownloadFileSpec("manifest.json", 2_408L)
                    )
                ),
                QuantizationOption(
                    tier = "FP32",
                    sizeBytes = 18_892_753L,
                    estimatedRamMb = 240,
                    recommended = false,
                    note = "全精度 · 18.8 MB",
                    files = listOf(
                        DownloadFileSpec("zh/onnx/fp32.onnx", 18_892_753L),
                        DownloadFileSpec("zh/onnx/config.json", 2_940L),
                        DownloadFileSpec("en/onnx/fp32.onnx", 18_772_584L),
                        DownloadFileSpec("en/onnx/config.json", 1_330L),
                        DownloadFileSpec("runtime/pypinyin/pinyin_dict.json", 788_780L),
                        DownloadFileSpec("en/phonemizer/lexicon.json", 245L),
                        DownloadFileSpec("manifest.json", 2_408L)
                    )
                )
            ),
            voices = listOf(
                VoicePreset("maid_zh", "AI 女仆 K2-3481 · 中文", "zh-CN", speakerId = 0),
                VoicePreset("maid_en", "AI 女仆 K2-3481 · 英文", "en-US", speakerId = 0)
            ),
            requiredComponents = listOf(
                ComponentCheckItem("端侧模型权重", true, "zh/en int4.onnx（无声码器）"),
                ComponentCheckItem("分词器与词表", true, "pinyin_dict.json + lexicon.json"),
                ComponentCheckItem("音色配置与元数据", true, "config.json + manifest.json")
            ),
            samplePreviewText = "主人，你好！我是你的智能女仆 K2-3481。"
        ),
        TtsModelItem(
            id = "kitten-tts",
            name = "Kitten TTS",
            subtitle = "英文极速低功耗 · 内置 IPA 前端",
            description = "超轻量级英文 TTS 模型，极低内存与电量消耗，内置纯 Kotlin 英文 IPA 前端适配 sherpa-onnx 2.0，仅支持英文文本朗读。",
            category = ModelCategory.ULTRA_LIGHT,
            secondaryTag = "NNAPI 加速",
            languagesLabel = "英文",
            runtimeAdapter = RuntimeAdapter.SHERPA_KITTEN,
            supportsCloning = false,
            modelScopeRepo = "KittenML/kitten-tts-nano-0.1",
            huggingFaceRepo = "KittenML/kitten-tts-nano-0.1",
            isRecommended = true,
            minRecommendedRamMb = 2048,
            variants = listOf(
                QuantizationOption(
                    tier = "FP16",
                    sizeBytes = 25L * MB,
                    estimatedRamMb = 280,
                    recommended = true,
                    note = "推荐 · 入门机流畅低功耗",
                    archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kitten-nano-en-v0_1-fp16.tar.bz2",
                    archiveMirrorNote = "sherpa-onnx 官方 Kitten Nano FP16 包"
                )
            ),
            voices = listOf(
                VoicePreset("kitten_0", "英文女声 · Luna", "en-US", speakerId = 0),
                VoicePreset("kitten_1", "英文男声 · Jasper", "en-US", speakerId = 1),
                VoicePreset("kitten_2", "英文女声 · Rosie", "en-US", speakerId = 2)
            ),
            requiredComponents = listOf(
                ComponentCheckItem("端侧模型权重", true, "model.fp16.onnx"),
                ComponentCheckItem("分词器与词表", true, "tokens.txt"),
                ComponentCheckItem("音色配置与元数据", true, "voices.bin（8 预设英文音色）")
            ),
            samplePreviewText = "Hello! Welcome to VoiceBox TTS. This is an offline English speech preview powered by Kitten TTS."
        )
    )

    // Retained ONLY for backward compatibility with users who previously downloaded these heavy models.
    // They are NOT displayed on the recommended shelf.
    private val LEGACY_MODELS: List<TtsModelItem> = listOf(
        TtsModelItem(
            id = "vits-piper-zh-huayan",
            name = "Piper 中文女声 · Huayan",
            subtitle = "需 espeak-ng 前端（sherpa-onnx 2.0 已移除）",
            description = "该 Piper 中文包缺少 lexicon.txt 且依赖 sherpa-onnx 2.0 已移除的 GPL espeak-ng 前端，仅保留供旧安装管理或清理。",
            category = ModelCategory.BALANCED,
            secondaryTag = "已归档",
            languagesLabel = "中文（普通话）",
            runtimeAdapter = RuntimeAdapter.SHERPA_VITS,
            supportsCloning = false,
            modelScopeRepo = null,
            huggingFaceRepo = "csukuangfj/vits-piper-zh_CN-huayan-medium",
            isRecommended = false,
            minRecommendedRamMb = 2048,
            variants = listOf(
                QuantizationOption(
                    tier = "FP32",
                    sizeBytes = 67_255_926L,
                    estimatedRamMb = 360,
                    recommended = true,
                    note = "旧版归档 · 建议改用 Fanchen / MeloTTS / Kokoro-82M",
                    archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-zh_CN-huayan-medium.tar.bz2"
                )
            ),
            voices = listOf(
                VoicePreset("piper_huayan", "中文女声 · 华言", "zh-CN", speakerId = 0)
            ),
            requiredComponents = listOf(
                ComponentCheckItem("端侧模型权重", true, "zh_CN-huayan-medium.onnx"),
                ComponentCheckItem("分词器与词表", true, "tokens.txt + espeak-ng-data/"),
                ComponentCheckItem("音色配置与元数据", true, "zh_CN-huayan-medium.onnx.json")
            )
        ),
        TtsModelItem(
            id = "moss-tts-nano",
            name = "MOSS-TTS-Nano",
            subtitle = "100M 参数 · 48kHz · 零样本克隆（已移出推荐）",
            description = "OpenMOSS 开源百兆参数多语种 TTS（自回归结构，仅建议在已下载旧模型时继续使用或管理删除）。",
            category = ModelCategory.BALANCED,
            secondaryTag = "已归档",
            languagesLabel = "多语种 · 48kHz",
            runtimeAdapter = RuntimeAdapter.ORT_MOSS_NANO,
            supportsCloning = true,
            modelScopeRepo = null,
            huggingFaceRepo = "REALBITS/MOSS-TTS-Nano-100M-ONNX-int8",
            isRecommended = false,
            minRecommendedRamMb = 4096,
            variants = listOf(
                QuantizationOption(
                    tier = "INT8",
                    sizeBytes = 286L * MB,
                    estimatedRamMb = 1400,
                    recommended = true,
                    note = "旧版归档 · prefill+decode 共享 mmap 权重",
                    files = listOf(
                        DownloadFileSpec("moss_tts_prefill.onnx", 477_742L),
                        DownloadFileSpec("moss_tts_decode_step.onnx", 489_413L),
                        DownloadFileSpec("moss_tts_global_shared_int8.data", 110_512_128L),
                        DownloadFileSpec("moss_tts_local_fixed_sampled_frame.onnx", 744_178L),
                        DownloadFileSpec("moss_tts_local_fixed_sampled_frame_int8.data", 84_974_592L),
                        DownloadFileSpec("tokenizer.model", 470_897L),
                        DownloadFileSpec("browser_poc_manifest.json", 503_354L),
                        DownloadFileSpec("tts_browser_onnx_meta.json", 4_487L),
                        DownloadFileSpec(
                            relativePath = "moss_audio_tokenizer_decode_full.onnx",
                            sizeBytes = 681_902L,
                            repoOverrideHuggingFace = "OpenMOSS-Team/MOSS-Audio-Tokenizer-Nano-ONNX",
                            targetSubPath = "codec/moss_audio_tokenizer_decode_full.onnx"
                        ),
                        DownloadFileSpec(
                            relativePath = "moss_audio_tokenizer_decode_shared.data",
                            sizeBytes = 44_198_912L,
                            repoOverrideHuggingFace = "OpenMOSS-Team/MOSS-Audio-Tokenizer-Nano-ONNX",
                            targetSubPath = "codec/moss_audio_tokenizer_decode_shared.data"
                        ),
                        DownloadFileSpec(
                            relativePath = "moss_audio_tokenizer_encode.onnx",
                            sizeBytes = 815_775L,
                            repoOverrideHuggingFace = "OpenMOSS-Team/MOSS-Audio-Tokenizer-Nano-ONNX",
                            targetSubPath = "codec/moss_audio_tokenizer_encode.onnx"
                        ),
                        DownloadFileSpec(
                            relativePath = "moss_audio_tokenizer_encode.data",
                            sizeBytes = 44_507_136L,
                            repoOverrideHuggingFace = "OpenMOSS-Team/MOSS-Audio-Tokenizer-Nano-ONNX",
                            targetSubPath = "codec/moss_audio_tokenizer_encode.data"
                        ),
                        DownloadFileSpec(
                            relativePath = "codec_browser_onnx_meta.json",
                            sizeBytes = 17_036L,
                            repoOverrideHuggingFace = "OpenMOSS-Team/MOSS-Audio-Tokenizer-Nano-ONNX",
                            targetSubPath = "codec/codec_browser_onnx_meta.json"
                        )
                    )
                )
            ),
            voices = listOf(
                VoicePreset("Junhao", "中文男声 · 俊豪（标准）", "zh-CN", speakerId = 0),
                VoicePreset("Xiaoyu", "中文女声 · 小雨", "zh-CN", speakerId = 1),
                VoicePreset("Lingyu", "中文女声 · 深夜电台", "zh-CN", speakerId = 2),
                VoicePreset("Weiguo", "中文男声 · 说书", "zh-CN", speakerId = 3),
                VoicePreset("Zhiming", "中文男声 · 京味闲聊", "zh-CN", speakerId = 4),
                VoicePreset("Yuewen", "中文女声 · 机车", "zh-CN", speakerId = 5),
                VoicePreset("Ava", "英文女声 · Ava", "en-US", speakerId = 6),
                VoicePreset("Adam", "英文男声 · Adam", "en-US", speakerId = 7),
                VoicePreset("Soyo", "日文女声 · Soyo", "ja-JP", speakerId = 8),
                VoicePreset("moss_clone", "3 秒参考音克隆", "multi", speakerId = 9)
            ),
            requiredComponents = listOf(
                ComponentCheckItem("端侧模型权重", true, "prefill + decode_step + shared_int8.data"),
                ComponentCheckItem("分词器与词表", true, "tokenizer.model (SentencePiece)"),
                ComponentCheckItem("音色配置与元数据", true, "MOSS Audio Tokenizer + manifest.json")
            )
        ),
        TtsModelItem(
            id = "qwen3-tts-0.6b",
            name = "Qwen3-TTS-0.6B",
            subtitle = "不支持 NPU 实时加速（已移出推荐）",
            description = "6 亿参数动态 KV 自回归模型，手机端难以实时运行，已移出推荐列表；仅保留旧安装兼容以便使用或清理空间。",
            category = ModelCategory.FLAGSHIP_CLONE,
            secondaryTag = "已归档",
            languagesLabel = "10 语种",
            runtimeAdapter = RuntimeAdapter.ORT_QWEN3,
            supportsCloning = true,
            modelScopeRepo = null,
            huggingFaceRepo = "iNdioNicarao/Qwen3-TTS-12Hz-0.6B-CustomVoice-ONNX",
            isRecommended = false,
            minRecommendedRamMb = 6144,
            variants = listOf(
                QuantizationOption(
                    tier = "INT8",
                    sizeBytes = 1_845_000_000L,
                    estimatedRamMb = 2600,
                    recommended = true,
                    note = "旧版归档 · CustomVoice Q8",
                    files = buildList {
                        add(DownloadFileSpec("config.json", 4908L))
                        add(DownloadFileSpec("generation_config.json", 245L))
                        add(DownloadFileSpec("tokenizer.json", 11_424_108L))
                        add(DownloadFileSpec("vocab.json", 2_776_833L))
                        add(DownloadFileSpec("merges.txt", 1_671_839L))
                        add(DownloadFileSpec("tokenizer_config.json", 7344L))
                        add(DownloadFileSpec("talker_q8.onnx", 467_743_601L))
                        add(DownloadFileSpec("cp_backbone_q8.onnx", 81_284_622L))
                        add(DownloadFileSpec("decoder_12hz_fp32.onnx", 456_395_708L))
                        for (k in 0..14) {
                            add(DownloadFileSpec("cp_heads/head_${k}_q8.onnx", 2_163_075L))
                        }
                        add(DownloadFileSpec("talker_codec_embed.npy", 12_583_040L))
                        add(DownloadFileSpec("cp_codec_embeds.npy", 125_829_248L))
                        add(DownloadFileSpec("text_embed_bf16.npy", 622_329_984L))
                        add(DownloadFileSpec("text_projection.npz", 25_179_102L))
                    }
                ),
                QuantizationOption(
                    tier = "INT4",
                    sizeBytes = 1_006_000_000L,
                    estimatedRamMb = 2100,
                    recommended = false,
                    note = "旧版归档 · Base INT4",
                    files = listOf(
                        DownloadFileSpec("config.json", 1264L, repoOverrideHuggingFace = "Yofardev/qwen3-tts-0.6b-base-onnx"),
                        DownloadFileSpec("tokenizer/vocab.json", 2_776_833L, repoOverrideHuggingFace = "Yofardev/qwen3-tts-0.6b-base-onnx"),
                        DownloadFileSpec("tokenizer/merges.txt", 1_671_839L, repoOverrideHuggingFace = "Yofardev/qwen3-tts-0.6b-base-onnx"),
                        DownloadFileSpec("tokenizer/special_tokens.json", 870L, repoOverrideHuggingFace = "Yofardev/qwen3-tts-0.6b-base-onnx"),
                        DownloadFileSpec("int4/talker.onnx", 279_333_288L, repoOverrideHuggingFace = "Yofardev/qwen3-tts-0.6b-base-onnx"),
                        DownloadFileSpec("int4/code_predictor.onnx", 143_242_285L, repoOverrideHuggingFace = "Yofardev/qwen3-tts-0.6b-base-onnx"),
                        DownloadFileSpec("vocoder.onnx", 231_473_971L, repoOverrideHuggingFace = "Yofardev/qwen3-tts-0.6b-base-onnx"),
                        DownloadFileSpec("speaker_encoder.onnx", 20_407_518L, repoOverrideHuggingFace = "Yofardev/qwen3-tts-0.6b-base-onnx"),
                        DownloadFileSpec("codec_encoder.onnx", 166_011_959L, repoOverrideHuggingFace = "Yofardev/qwen3-tts-0.6b-base-onnx"),
                        DownloadFileSpec("text_embeddings.q8", 156_190_220L, repoOverrideHuggingFace = "Yofardev/qwen3-tts-0.6b-base-onnx"),
                        DownloadFileSpec("codec_embeddings.bin", 524_288L, repoOverrideHuggingFace = "Yofardev/qwen3-tts-0.6b-base-onnx")
                    )
                )
            ),
            voices = listOf(
                VoicePreset("vivian", "Vivian · 温柔女声", "zh-CN", speakerId = 3065),
                VoicePreset("serena", "Serena · 明亮女声", "zh-CN", speakerId = 3066),
                VoicePreset("uncle_fu", "Uncle Fu · 沉稳男声", "zh-CN", speakerId = 3010),
                VoicePreset("dylan", "Dylan · 北京话男声", "zh-CN", speakerId = 2878),
                VoicePreset("eric", "Eric · 四川话男声", "zh-CN", speakerId = 2875),
                VoicePreset("ryan", "Ryan · 英文男声", "en-US", speakerId = 3061),
                VoicePreset("aiden", "Aiden · 英文青年", "en-US", speakerId = 2861),
                VoicePreset("ono_anna", "Ono Anna · 日语女声", "ja-JP", speakerId = 2873),
                VoicePreset("sohee", "Sohee · 韩语女声", "ko-KR", speakerId = 2864)
            ),
            requiredComponents = listOf(
                ComponentCheckItem("端侧模型权重", true, "talker_q8 + cp_backbone + 15 heads + decoder_12hz"),
                ComponentCheckItem("分词器与词表", true, "vocab.json + merges.txt + tokenizer.json"),
                ComponentCheckItem("音色配置与元数据", true, "config.json + text/codec embeddings (.npy/.npz)")
            )
        ),
        TtsModelItem(
            id = "cosyvoice2-0.5b",
            name = "CosyVoice2-0.5B",
            subtitle = "不支持 NPU 实时加速（已移出推荐）",
            description = "重型自回归模型，手机端难以实时运行，已移出推荐列表。",
            category = ModelCategory.FLAGSHIP_CLONE,
            secondaryTag = "已归档",
            languagesLabel = "中 / 英 / 日 / 韩 / 方言",
            runtimeAdapter = RuntimeAdapter.ORT_COSYVOICE2,
            supportsCloning = true,
            modelScopeRepo = "iic/CosyVoice2-0.5B",
            huggingFaceRepo = "FunAudioLLM/CosyVoice2-0.5B",
            isRecommended = false,
            minRecommendedRamMb = 7168,
            variants = listOf(
                QuantizationOption(
                    tier = "INT4",
                    sizeBytes = 580L * MB,
                    estimatedRamMb = 2800,
                    recommended = true,
                    note = "旧版归档"
                )
            ),
            voices = listOf(
                VoicePreset("cosy_clone", "零样本参考音克隆", "multi", speakerId = 0),
                VoicePreset("cosy_zh_warm", "中文温暖旁白", "zh-CN", speakerId = 1)
            ),
            requiredComponents = listOf(
                ComponentCheckItem("端侧模型权重", true, "LLM + Flow + HiFT 分图权重"),
                ComponentCheckItem("分词器与词表", true, "CosyVoice 分词配置"),
                ComponentCheckItem("音色配置与元数据", true, "speaker embedding 提取器")
            )
        )
    )

    fun findById(id: String): TtsModelItem? =
        MODELS.firstOrNull { it.id == id } ?: LEGACY_MODELS.firstOrNull { it.id == id }
}
