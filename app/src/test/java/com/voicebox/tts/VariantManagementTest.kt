package com.voicebox.tts

import com.voicebox.tts.data.hub.ModelHubRepository
import com.voicebox.tts.data.model.HubSource
import com.voicebox.tts.data.model.InstalledModelRecord
import com.voicebox.tts.data.model.RuntimeAdapter
import com.voicebox.tts.data.model.modelVariantKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VariantManagementTest {

    @Test
    fun generatesDistinctVariantKeysForQuantizations() {
        val kInt4 = modelVariantKey("uezo-maid-k2-3481-tiny-voca", "int4")
        val kInt8 = modelVariantKey("uezo-maid-k2-3481-tiny-voca", "INT8")
        assertNotEquals(kInt4, kInt8)
        assertEquals("uezo-maid-k2-3481-tiny-voca::INT4", kInt4)
        assertEquals("uezo-maid-k2-3481-tiny-voca::INT8", kInt8)
    }

    @Test
    fun migratesLegacyRegistryKeysWithoutOverwritingOtherTiers() {
        val recInt4 = InstalledModelRecord(
            modelId = "uezo-maid-k2-3481-tiny-voca",
            modelName = "uezo/maid-k2-3481-tiny-voca",
            tier = "INT4",
            localDir = "/tmp/maid_int4",
            sizeBytes = 4_300_000L,
            runtimeAdapter = RuntimeAdapter.ORT_TINY_VOCA,
            source = HubSource.HUGGINGFACE,
            supportsCloning = false,
            installedAtEpochMs = 1L
        )
        val recInt8 = recInt4.copy(tier = "INT8", localDir = "/tmp/maid_int8", sizeBytes = 6_400_000L)

        // Legacy map keyed by bare modelId plus a new variant keyed properly
        val raw = mapOf(
            "uezo-maid-k2-3481-tiny-voca" to recInt4,
            recInt8.variantKey to recInt8
        )
        val migrated = ModelHubRepository.migrateInstalledRegistry(raw) { true }
        assertEquals(2, migrated.size)
        assertTrue(migrated.containsKey("uezo-maid-k2-3481-tiny-voca::INT4"))
        assertTrue(migrated.containsKey("uezo-maid-k2-3481-tiny-voca::INT8"))
        assertEquals("INT4", migrated["uezo-maid-k2-3481-tiny-voca::INT4"]?.tier)
        assertEquals("INT8", migrated["uezo-maid-k2-3481-tiny-voca::INT8"]?.tier)
    }
}
