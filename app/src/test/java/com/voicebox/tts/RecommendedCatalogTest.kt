package com.voicebox.tts

import com.voicebox.tts.data.model.ModelCategory
import com.voicebox.tts.data.model.RecommendedModelCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendedCatalogTest {

    @Test
    fun containsAllEightNpuFriendlyRecommendedModels() {
        val expectedNames = setOf(
            "Kokoro-82M",
            "Supertonic",
            "MeloTTS 中英双语",
            "Matcha-TTS 中英双语",
            "VITS 中文多音色 · Fanchen",
            "VITS-AISHELL3 174 音色",
            "uezo/maid-k2-3481-tiny-voca",
            "Kitten TTS"
        )
        val actualNames = RecommendedModelCatalog.MODELS.map { it.name }.toSet()
        assertEquals(8, RecommendedModelCatalog.MODELS.size)
        assertEquals(expectedNames, actualNames)

        // Heavy non-NPU LLM TTS models must NOT appear on the recommended shelf
        assertFalse(actualNames.contains("Qwen3-TTS-0.6B"))
        assertFalse(actualNames.contains("CosyVoice2-0.5B"))
        assertFalse(actualNames.contains("MOSS-TTS-Nano"))
    }

    @Test
    fun eachModelHasUniqueIdVariantsAndVoices() {
        val ids = RecommendedModelCatalog.MODELS.map { it.id }.toSet()
        assertEquals(8, ids.size)

        RecommendedModelCatalog.MODELS.forEach { model ->
            assertTrue("Model ${model.name} should have variants", model.variants.isNotEmpty())
            assertTrue("Model ${model.name} should have voices", model.voices.isNotEmpty())
            assertTrue("Model ${model.name} should have component checks", model.requiredComponents.size >= 3)
            assertTrue(
                "Model ${model.name} should have ModelScope or HuggingFace repo",
                !model.modelScopeRepo.isNullOrBlank() || !model.huggingFaceRepo.isNullOrBlank()
            )
            assertNotNull(model.primaryVariant)
        }
    }

    @Test
    fun matchaIncludesCompanionVocosVocoder() {
        val matcha = RecommendedModelCatalog.findById("matcha-icefall-zh-en")!!
        val fp32 = matcha.primaryVariant!!
        assertTrue(fp32.archiveUrl!!.contains("matcha-icefall-zh-en.tar.bz2"))
        val vocos = fp32.files.firstOrNull { it.relativePath == "vocos-16khz-univ.onnx" }
        assertNotNull(vocos)
        assertTrue(vocos!!.directUrl!!.contains("vocos-16khz-univ.onnx"))
    }

    @Test
    fun legacyModelsRemainResolvableForExistingInstalls() {
        val moss = RecommendedModelCatalog.findById("moss-tts-nano")!!
        assertEquals(ModelCategory.BALANCED, moss.category)
        assertTrue(moss.supportsCloning)
        assertEquals(null, moss.modelScopeRepo)
        val mossPaths = moss.variants.first { it.tier == "INT8" }.files.map { it.targetSubPath }.toSet()
        assertTrue(mossPaths.contains("codec/moss_audio_tokenizer_decode_shared.data"))
        assertTrue(mossPaths.contains("codec/moss_audio_tokenizer_encode.data"))

        val qwen = RecommendedModelCatalog.findById("qwen3-tts-0.6b")!!
        val int8 = qwen.variants.first { it.tier == "INT8" }
        assertTrue(int8.files.any { it.relativePath == "talker_q8.onnx" })
        assertTrue(int8.files.any { it.relativePath == "decoder_12hz_fp32.onnx" })

        val piper = RecommendedModelCatalog.findById("vits-piper-zh-huayan")
        assertNotNull(piper)
        assertFalse(RecommendedModelCatalog.MODELS.any { it.id == "vits-piper-zh-huayan" })

        val kitten = RecommendedModelCatalog.findById("kitten-tts")!!
        assertTrue(kitten.samplePreviewText.contains("Hello", ignoreCase = true))
    }
}
