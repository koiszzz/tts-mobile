package com.voicebox.tts

import com.voicebox.tts.data.device.DeviceSpecs
import com.voicebox.tts.data.hub.HubFileEntry
import com.voicebox.tts.data.hub.MobileRunnabilityFilter
import com.voicebox.tts.data.model.CompatibilityLevel
import com.voicebox.tts.data.model.RecommendedModelCatalog
import com.voicebox.tts.data.model.RuntimeAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MobileRunnabilityFilterTest {

    private val phone8Gb = DeviceSpecs(
        totalRamMb = 8192,
        availableRamMb = 4200,
        supportedAbis = listOf("arm64-v8a"),
        availableStorageBytes = 40L * 1024L * 1024L * 1024L,
        cpuCoreCount = 8,
        supportsNnapi = true
    )

    private val phone4Gb = phone8Gb.copy(totalRamMb = 4096, availableRamMb = 1800)

    @Test
    fun rejectsPyTorchOnlyServerRepository() {
        val files = listOf(
            HubFileEntry("model.safetensors", 1_800_000_000L),
            HubFileEntry("config.json", 4096L)
        )
        assertFalse(
            MobileRunnabilityFilter.isCandidateMobileRunnable(
                repoId = "org/big-server-tts",
                tasks = listOf("text-to-speech"),
                filePaths = files.map { it.path }
            )
        )
        val report = MobileRunnabilityFilter.inspectManifest("org/big-server-tts", files, phone8Gb)
        assertFalse(report.runnable)
        assertEquals(RuntimeAdapter.UNSUPPORTED, report.runtimeAdapter)
        assertEquals(CompatibilityLevel.UNSUPPORTED, report.compatibility)
    }

    @Test
    fun approvesTinyVocaOnnxManifest() {
        val files = listOf(
            HubFileEntry("zh/onnx/int4.onnx", 4_301_939L),
            HubFileEntry("zh/onnx/int8.onnx", 6_464_627L),
            HubFileEntry("zh/onnx/config.json", 2_940L),
            HubFileEntry("runtime/pypinyin/pinyin_dict.json", 788_780L)
        )
        val report = MobileRunnabilityFilter.inspectManifest("uezo/maid-k2-3481-tiny-voca", files, phone4Gb)
        assertTrue(report.runnable)
        assertEquals(RuntimeAdapter.ORT_TINY_VOCA, report.runtimeAdapter)
        assertEquals(CompatibilityLevel.SMOOTH, report.compatibility)
        assertTrue(report.variants.any { it.tier == "INT4" })
        assertTrue(report.variants.any { it.tier == "INT8" })
        assertTrue(report.components.all { it.verified })
    }

    @Test
    fun degradesHeavyCloneModelsOnLowerRamDevices() {
        val qwen = RecommendedModelCatalog.findById("qwen3-tts-0.6b")!!
        val cosy = RecommendedModelCatalog.findById("cosyvoice2-0.5b")!!
        val tiny = RecommendedModelCatalog.findById("uezo-maid-k2-3481-tiny-voca")!!

        assertEquals(CompatibilityLevel.RECOMMEND_INT4, MobileRunnabilityFilter.evaluateCompatibility(qwen, phone8Gb))
        assertEquals(CompatibilityLevel.TIGHT_RAM, MobileRunnabilityFilter.evaluateCompatibility(qwen, phone4Gb))
        assertEquals(CompatibilityLevel.TIGHT_RAM, MobileRunnabilityFilter.evaluateCompatibility(cosy, phone4Gb))
        assertEquals(CompatibilityLevel.SMOOTH, MobileRunnabilityFilter.evaluateCompatibility(tiny, phone4Gb))
    }
}
