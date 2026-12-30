package com.voicebox.tts

import com.voicebox.tts.data.hub.ModelDownloadManager
import com.voicebox.tts.data.model.DownloadFileSpec
import com.voicebox.tts.data.model.QuantizationOption
import com.voicebox.tts.engine.MossNanoOnnxBackend
import com.voicebox.tts.engine.SentencePieceBpeTokenizer
import com.voicebox.tts.engine.WavEncoder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class MossNanoComponentsTest {

    @Test
    fun sentencePieceTokenizerParsesProtoAndEncodesWithBpeAndByteFallback() {
        val protoBytes = buildSyntheticSentencePieceModel(
            listOf(
                Triple("<unk>", 0f, 2),
                Triple("<s>", 0f, 3),
                Triple("▁", -10f, 1),
                Triple("h", -5f, 1),
                Triple("e", -5f, 1),
                Triple("l", -5f, 1),
                Triple("o", -5f, 1),
                Triple("he", -1f, 1),
                Triple("ll", -2f, 1),
                Triple("hel", -0.5f, 1),
                Triple("lo", -3f, 1),
                Triple("▁he", -0.2f, 1),
                Triple("，", 0f, 3), // ignored control; comma normalizes via NFKC to ','
                Triple(",", -1f, 1)
            ) + (0..255).map { b ->
                Triple("<0x%02X>".format(b), 0f, 6)
            }
        )

        val tok = SentencePieceBpeTokenizer.parse(protoBytes)
        // "hello，" -> NFKC "hello," -> "\u2581hello,"
        // BPE merges: "▁"+"he" (-0.2) vs "he" (-1) -> wait: "he" (-1) merges first, then "▁"+"he" (-0.2), then "ll" (-2), then "lo" (-3)?
        // Actually greedy picks highest score each step:
        // Step 1: pairs ▁h, he(-1), el, ll(-2), lo(-3), o, -> merge "he"
        // Step 2: pairs ▁he(-0.2), hel(-0.5), ll(-2), lo(-3) -> merge "▁he"
        // Step 3: pairs ll(-2), lo(-3) -> merge "ll"
        // Final symbols: ["▁he"(11), "ll"(8), "o"(6), ","(13)]
        val ids = tok.encode("hello，")
        assertArrayEquals(intArrayOf(11, 8, 6, 13), ids)

        // Unseen character triggers UTF-8 byte fallback (3 bytes for '中': E4 B8 AD)
        val zhIds = tok.encode("中")
        val byteOffset = 14
        assertArrayEquals(
            intArrayOf(2, byteOffset + 0xE4, byteOffset + 0xB8, byteOffset + 0xAD),
            zhIds
        )
    }

    @Test
    fun buildVoiceCloneRequestRowsInterleavesTextAndAudioPrefixCorrectly() {
        val rows = MossNanoOnnxBackend.buildVoiceCloneRequestRows(
            userPromptPrefixIds = intArrayOf(10, 11),
            userPromptAfterRefIds = intArrayOf(20),
            assistantPromptPrefixIds = intArrayOf(30),
            audioStartId = 6,
            audioEndId = 7,
            audioUserSlotId = 8,
            audioPadId = 1024,
            nVq = 4,
            promptAudioCodes = listOf(intArrayOf(1, 2, 3, 4), intArrayOf(5, 6, 7, 8)),
            textTokenIds = intArrayOf(99, 100)
        )

        // Total rows: 2 + 1 (audioStart) + 2 (audio) + 1 (audioEnd) + 1 + 2 + 1 + 1 (audioStart) = 11
        assertEquals(11, rows.size)
        rows.forEach { assertEquals(5, it.size) }

        assertArrayEquals(intArrayOf(10, 1024, 1024, 1024, 1024), rows[0])
        assertArrayEquals(intArrayOf(6, 1024, 1024, 1024, 1024), rows[2])
        assertArrayEquals(intArrayOf(8, 1, 2, 3, 4), rows[3])
        assertArrayEquals(intArrayOf(8, 5, 6, 7, 8), rows[4])
        assertArrayEquals(intArrayOf(7, 1024, 1024, 1024, 1024), rows[5])
        assertArrayEquals(intArrayOf(99, 1024, 1024, 1024, 1024), rows[7])
        assertArrayEquals(intArrayOf(6, 1024, 1024, 1024, 1024), rows[10])
    }

    @Test
    fun downmixChannelMajorToMonoHandlesStereoMonoAndLengthClamp() {
        // Stereo channel-major: totalSamples=4, ch0=[0.2, 0.4, 0.6, 0.8], ch1=[0.6, 0.4, 0.2, 0.0], validLength=3
        val stereo = floatArrayOf(0.2f, 0.4f, 0.6f, 0.8f, 0.6f, 0.4f, 0.2f, 0.0f)
        val mono = MossNanoOnnxBackend.downmixChannelMajorToMono(stereo, channels = 2, totalSamples = 4, validLength = 3)
        assertArrayEquals(floatArrayOf(0.4f, 0.4f, 0.4f), mono, 1e-5f)

        val single = MossNanoOnnxBackend.downmixChannelMajorToMono(
            floatArrayOf(0.1f, 0.2f, 0.3f), channels = 1, totalSamples = 3, validLength = 10
        )
        assertArrayEquals(floatArrayOf(0.1f, 0.2f, 0.3f), single, 1e-5f)
    }

    @Test
    fun readWavAsPlanarStereoResamples16kMonoTo48kStereo() {
        val samples = FloatArray(1600) { i -> (sin(2.0 * PI * 440.0 * i / 16000.0) * 0.5).toFloat() }
        val tmp = File.createTempFile("moss_ref_", ".wav")
        try {
            WavEncoder.writeWavFile(tmp, samples, sampleRate = 16000)
            val (planar, frames) = MossNanoOnnxBackend.readWavAsPlanarStereo(tmp, targetSampleRate = 48000, maxSeconds = 12)
            assertEquals(4800, frames)
            assertEquals(9600, planar.size)
            // Mono duplicated to L and R
            assertEquals(planar[100], planar[frames + 100], 1e-6f)
            assertTrue(planar.any { kotlin.math.abs(it) > 0.1f })
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun findMissingVariantFilesDetectsMissingExternalDataAndClearsWhenPresent() {
        val dir = java.nio.file.Files.createTempDirectory("moss_repair_test_").toFile()
        try {
            val minimalOnnx = byteArrayOf(
                0x08, 0x08,             // ir_version = 8
                0x3A, 0x10,             // graph (field 7, len 16)
                0x12, 0x0E,             // GraphProto.name (field 2, len 14)
                'm'.code.toByte(), 'i'.code.toByte(), 'n'.code.toByte(), 'i'.code.toByte(),
                'm'.code.toByte(), 'a'.code.toByte(), 'l'.code.toByte(), '_'.code.toByte(),
                'g'.code.toByte(), 'r'.code.toByte(), 'a'.code.toByte(), 'p'.code.toByte(),
                'h'.code.toByte(), '1'.code.toByte()
            )
            val variant = QuantizationOption(
                tier = "INT8",
                sizeBytes = 1000L,
                estimatedRamMb = 500,
                files = listOf(
                    DownloadFileSpec("a.onnx", minimalOnnx.size.toLong()),
                    DownloadFileSpec("b.data", 10L, targetSubPath = "codec/b.data")
                )
            )
            File(dir, "a.onnx").writeBytes(minimalOnnx)

            val missingBefore = ModelDownloadManager.findMissingVariantFiles(dir.absolutePath, variant)
            assertEquals(listOf("codec/b.data"), missingBefore)

            val bFile = File(dir, "codec/b.data")
            bFile.parentFile?.mkdirs()
            bFile.writeBytes(ByteArray(10) { 1 })

            val missingAfter = ModelDownloadManager.findMissingVariantFiles(dir.absolutePath, variant)
            assertTrue(missingAfter.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun buildSyntheticSentencePieceModel(pieces: List<Triple<String, Float, Int>>): ByteArray {
        val out = ByteArrayOutputStream()
        for ((text, score, type) in pieces) {
            val inner = ByteArrayOutputStream()
            val utf8 = text.toByteArray(Charsets.UTF_8)
            writeVarint(inner, (1L shl 3) or 2L)
            writeVarint(inner, utf8.size.toLong())
            inner.write(utf8)

            writeVarint(inner, (2L shl 3) or 5L)
            val floatBytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(score).array()
            inner.write(floatBytes)

            writeVarint(inner, (3L shl 3) or 0L)
            writeVarint(inner, type.toLong())

            val entry = inner.toByteArray()
            writeVarint(out, (1L shl 3) or 2L)
            writeVarint(out, entry.size.toLong())
            out.write(entry)
        }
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
