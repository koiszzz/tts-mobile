package com.voicebox.tts

import com.voicebox.tts.data.device.DeviceSpecs
import com.voicebox.tts.data.hub.HubFileEntry
import com.voicebox.tts.data.hub.InstallManifest
import com.voicebox.tts.data.hub.MobileRunnabilityFilter
import com.voicebox.tts.data.hub.ModelIntegrityChecker
import com.voicebox.tts.data.hub.OnnxExternalDataInspector
import com.voicebox.tts.data.model.CompatibilityLevel
import com.voicebox.tts.data.model.DownloadFileSpec
import com.voicebox.tts.data.model.HubSource
import com.voicebox.tts.engine.EnglishIpaPhonemizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

class DownloadIntegrityTest {

    @Test
    fun onnxInspectorFindsExternalDataAndSkipsInlineRawData() {
        val dir = Files.createTempDirectory("onnx_insp_").toFile()
        try {
            val onnxFile = File(dir, "decoder.onnx")
            val rawPayload = ByteArray(1024) { (it % 127).toByte() }
            val modelBytes = buildSyntheticOnnxModel(
                irVersion = 8L,
                graphBytes = buildGraphWithInitializers(
                    initializers = listOf(
                        buildTensorProto(rawData = rawPayload),
                        buildTensorProto(externalLocation = "shared_weights.data")
                    )
                )
            )
            onnxFile.writeBytes(modelBytes)

            val res = OnnxExternalDataInspector.inspect(onnxFile)
            assertTrue("Expected valid ONNX: ${res.errorReason}", res.valid)
            assertEquals(8L, res.irVersion)
            assertEquals(setOf("shared_weights.data"), res.externalDataLocations)
            assertNull(OnnxExternalDataInspector.isWeightStubOrHtml(onnxFile))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun onnxInspectorFindsExternalDataInsideNestedSubgraph() {
        val dir = Files.createTempDirectory("onnx_sub_").toFile()
        try {
            val onnxFile = File(dir, "control.onnx")
            val innerGraph = buildGraphWithInitializers(
                initializers = listOf(buildTensorProto(externalLocation = "sub_ext.onnx_data"))
            )
            val attr = buildLengthDelimited(5, innerGraph) // AttributeProto.g = field 5
            val node = buildLengthDelimited(5, attr)       // NodeProto.attribute = field 5
            val outerGraph = buildLengthDelimited(1, node) // GraphProto.node = field 1
            onnxFile.writeBytes(buildSyntheticOnnxModel(irVersion = 10L, graphBytes = outerGraph))

            val res = OnnxExternalDataInspector.inspect(onnxFile)
            assertTrue(res.valid)
            assertEquals(10L, res.irVersion)
            assertEquals(setOf("sub_ext.onnx_data"), res.externalDataLocations)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun onnxInspectorRejectsGitLfsPointerAndHtmlStub() {
        val dir = Files.createTempDirectory("onnx_stub_").toFile()
        try {
            val lfsFile = File(dir, "lfs.onnx").apply {
                writeText(
                    """
                    version https://git-lfs.github.com/spec/v1
                    oid sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef
                    size 12345678
                    """.trimIndent()
                )
            }
            val htmlFile = File(dir, "err.data").apply {
                writeText("<!DOCTYPE html><html><body>404 Not Found</body></html>")
            }

            val lfsInsp = OnnxExternalDataInspector.inspect(lfsFile)
            assertFalse(lfsInsp.valid)
            assertNotNull(lfsInsp.errorReason)
            assertNotNull(OnnxExternalDataInspector.isWeightStubOrHtml(lfsFile))
            assertNotNull(OnnxExternalDataInspector.isWeightStubOrHtml(htmlFile))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun integrityCheckerDetectsMissingExternalDataEvenWithoutCatalogSpecs() {
        val dir = Files.createTempDirectory("integrity_ext_").toFile()
        try {
            val codecDir = File(dir, "codec").apply { mkdirs() }
            val onnxFile = File(codecDir, "decode.onnx")
            onnxFile.writeBytes(
                buildSyntheticOnnxModel(
                    irVersion = 8L,
                    graphBytes = buildGraphWithInitializers(
                        listOf(buildTensorProto(externalLocation = "decode_shared.data"))
                    )
                )
            )

            // No catalog specs passed -> still catches missing codec/decode_shared.data
            val before = ModelIntegrityChecker.checkDirectory(dir)
            assertFalse(before.isHealthy)
            assertEquals(listOf("codec/decode_shared.data"), before.missingFiles)

            // Write valid external data file -> healthy
            File(codecDir, "decode_shared.data").writeBytes(ByteArray(128) { 7 })
            val after = ModelIntegrityChecker.checkDirectory(dir)
            assertTrue("Expected healthy: ${after.allIssues}", after.isHealthy)

            // Persist manifest and delete an unrelated helper file -> caught via manifest
            ModelIntegrityChecker.writeInstallManifest(
                dir,
                InstallManifest(
                    modelId = "custom-model",
                    tier = "INT8",
                    source = HubSource.HUGGINGFACE,
                    huggingFaceRepo = "user/custom-model",
                    files = listOf(
                        DownloadFileSpec("codec/decode.onnx", onnxFile.length()),
                        DownloadFileSpec("codec/decode_shared.data", 128L),
                        DownloadFileSpec("tokenizer.model", 64L)
                    )
                )
            )
            val afterManifest = ModelIntegrityChecker.checkDirectory(dir)
            assertFalse(afterManifest.isHealthy)
            assertTrue(afterManifest.missingFiles.contains("tokenizer.model"))

            File(dir, "tokenizer.model").writeBytes(ByteArray(64) { 1 })
            assertTrue(ModelIntegrityChecker.checkDirectory(dir).isHealthy)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun selectFilesForTierKeepsSharedFp32SubgraphsAndExcludesUnrelatedTiers() {
        val repoEntries = listOf(
            HubFileEntry("talker_q8.onnx", 1000L),
            HubFileEntry("decoder_12hz_fp32.onnx", 800L),
            HubFileEntry("text_embed_bf16.npy", 500L),
            HubFileEntry("text_projection.npz", 200L),
            HubFileEntry("pytorch_model.bin", 5_000_000L),
            HubFileEntry("README.md", 100L),
            HubFileEntry("onnx/model_q4.onnx", 400L),
            HubFileEntry("onnx/model_q4.onnx_data", 600L),
            HubFileEntry("onnx/model_fp16.onnx", 900L),
            HubFileEntry("onnx/model_fp16.onnx_data", 1200L),
            HubFileEntry("config.json", 50L)
        )

        val int8Paths = MobileRunnabilityFilter.selectFilesForTier(repoEntries, "INT8").map { it.path }.toSet()
        assertTrue(int8Paths.contains("talker_q8.onnx"))
        assertTrue(int8Paths.contains("decoder_12hz_fp32.onnx"))
        assertTrue(int8Paths.contains("text_embed_bf16.npy"))
        assertTrue(int8Paths.contains("text_projection.npz"))
        assertTrue(int8Paths.contains("config.json"))
        assertFalse(int8Paths.contains("pytorch_model.bin"))
        assertFalse(int8Paths.contains("README.md"))

        val int4Paths = MobileRunnabilityFilter.selectFilesForTier(repoEntries, "INT4").map { it.path }.toSet()
        assertTrue(int4Paths.contains("onnx/model_q4.onnx"))
        assertTrue(int4Paths.contains("onnx/model_q4.onnx_data"))
        assertTrue(int4Paths.contains("decoder_12hz_fp32.onnx"))
        assertFalse(int4Paths.contains("onnx/model_fp16.onnx"))
        assertFalse(int4Paths.contains("onnx/model_fp16.onnx_data"))
        assertTrue(int4Paths.contains("config.json"))
    }

    @Test
    fun integrityCheckerResolvesCompanionVocoderInsideNestedArchiveFolder() {
        val dir = Files.createTempDirectory("matcha_nested_").toFile()
        try {
            val nested = File(dir, "matcha-icefall-zh-en").apply { mkdirs() }
            val validOnnx = buildSyntheticOnnxModel(
                irVersion = 8L,
                graphBytes = buildLengthDelimited(2, "minimal_test_graph".toByteArray(Charsets.UTF_8))
            )
            File(nested, "model-steps-3.onnx").writeBytes(validOnnx)
            File(nested, "vocos-16khz-univ.onnx").writeBytes(validOnnx)
            File(nested, "tokens.txt").writeText("sil 0\n")

            val result = ModelIntegrityChecker.checkDirectory(
                dir,
                listOf(DownloadFileSpec("vocos-16khz-univ.onnx", validOnnx.size.toLong()))
            )
            assertTrue("Expected nested companion vocoder to pass: ${result.allIssues}", result.isHealthy)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun filterRejectsIncompleteSupertonicZhRepo() {
        val specs = DeviceSpecs(
            totalRamMb = 8192,
            availableRamMb = 4200,
            supportedAbis = listOf("arm64-v8a"),
            availableStorageBytes = 40L * 1024L * 1024L * 1024L,
            cpuCoreCount = 8,
            supportsNnapi = true
        )
        val entries = listOf(
            HubFileEntry("duration_predictor_zh.onnx", 8_758_506L),
            HubFileEntry("text_encoder_zh.onnx", 56_552_841L),
            HubFileEntry("vector_estimator_zh.onnx", 255_515_319L),
            HubFileEntry("unicode_indexer_zh.json", 337_170L),
            HubFileEntry("voice_zh.json", 289_195L)
        )
        val report = MobileRunnabilityFilter.inspectManifest("dove88/supertonic-zh", entries, specs)
        assertFalse(report.runnable)
        assertEquals(CompatibilityLevel.UNSUPPORTED, report.compatibility)
        assertTrue(report.reason.contains("vocoder.onnx"))
    }

    @Test
    fun englishIpaPhonemizerEncodesForKittenAndDetectsChineseOnly() {
        val dir = Files.createTempDirectory("kitten_tok_").toFile()
        try {
            val tokensFile = File(dir, "tokens.txt").apply {
                writeText(
                    buildString {
                        appendLine("  16")
                        appendLine("! 5")
                        appendLine(", 3")
                        appendLine(". 4")
                        "abcdefghijklmnopqrstuvwxyzɑɐɒæəɚɛɜɝɡɪŋɔɹʃθðʊʌʒˈˌːʧʤ".forEachIndexed { idx, ch ->
                            appendLine("$ch ${idx + 20}")
                        }
                    }
                )
            }
            val vocab = EnglishIpaPhonemizer.loadSingleCodepointVocab(tokensFile)
            assertTrue(vocab.contains(' '.code))
            assertTrue(vocab.contains('ʧ'.code))

            assertTrue(EnglishIpaPhonemizer.containsEnglishText("Hello, welcome to VoiceBox TTS!"))
            assertFalse(EnglishIpaPhonemizer.containsEnglishText("你好世界，欢迎使用声匣"))

            val cps = EnglishIpaPhonemizer.textToCodepoints("Hello, welcome to VoiceBox TTS!", vocab)
            assertTrue("Expected non-empty IPA codepoints", cps.isNotEmpty())
            assertTrue("Every codepoint must exist in tokens.txt vocab", cps.all { vocab.contains(it) })
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun buildSyntheticOnnxModel(irVersion: Long, graphBytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarint(out, (1L shl 3) or 0L)
        writeVarint(out, irVersion)
        out.write(buildLengthDelimited(7, graphBytes))
        return out.toByteArray()
    }

    private fun buildGraphWithInitializers(initializers: List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        for (init in initializers) {
            out.write(buildLengthDelimited(5, init))
        }
        return out.toByteArray()
    }

    private fun buildTensorProto(
        rawData: ByteArray? = null,
        externalLocation: String? = null
    ): ByteArray {
        val out = ByteArrayOutputStream()
        if (rawData != null) {
            out.write(buildLengthDelimited(9, rawData))
        }
        if (externalLocation != null) {
            val entry = ByteArrayOutputStream()
            entry.write(buildLengthDelimited(1, "location".toByteArray(Charsets.UTF_8)))
            entry.write(buildLengthDelimited(2, externalLocation.toByteArray(Charsets.UTF_8)))
            out.write(buildLengthDelimited(13, entry.toByteArray()))
        }
        return out.toByteArray()
    }

    private fun buildLengthDelimited(fieldNumber: Int, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarint(out, (fieldNumber.toLong() shl 3) or 2L)
        writeVarint(out, payload.size.toLong())
        out.write(payload)
        return out.toByteArray()
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while ((v and 0x7FL.inv()) != 0L) {
            out.write(((v and 0x7FL) or 0x80L).toInt())
            v = v ushr 7
        }
        out.write((v and 0x7FL).toInt())
    }
}
