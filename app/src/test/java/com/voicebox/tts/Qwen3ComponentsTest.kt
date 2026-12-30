package com.voicebox.tts

import com.voicebox.tts.engine.NpyReader
import com.voicebox.tts.engine.NpyRowReader
import com.voicebox.tts.engine.Qwen2BpeTokenizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Qwen3ComponentsTest {

    private fun buildNpyBytes(descr: String, shape: IntArray, payload: ByteArray): ByteArray {
        val shapeText = if (shape.size == 1) "(${shape[0]},)" else shape.joinToString(", ", "(", ")")
        val dict = "{'descr': '$descr', 'fortran_order': False, 'shape': $shapeText, }"
        val rawHeader = dict.toByteArray(Charsets.US_ASCII)
        val paddedLen = ((10 + rawHeader.size + 1 + 15) / 16) * 16 - 10
        val headerBuf = ByteArray(paddedLen) { ' '.code.toByte() }
        System.arraycopy(rawHeader, 0, headerBuf, 0, rawHeader.size)
        headerBuf[paddedLen - 1] = '\n'.code.toByte()

        val out = ByteArrayOutputStream()
        out.write(0x93)
        out.write("NUMPY".toByteArray(Charsets.US_ASCII))
        out.write(1) // major
        out.write(0) // minor
        val lenBb = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(paddedLen.toShort())
        out.write(lenBb.array())
        out.write(headerBuf)
        out.write(payload)
        return out.toByteArray()
    }

    @Test
    fun readsBf16NpyRowsViaRandomAccess() {
        val vals = floatArrayOf(1.0f, 2.0f, 3.0f, 4.0f, -5.0f, 6.0f)
        val bb = ByteBuffer.allocate(vals.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (v in vals) {
            val u16 = (v.toBits() ushr 16) and 0xFFFF
            bb.putShort(u16.toShort())
        }
        val tmp = File.createTempFile("test_bf16_", ".npy")
        try {
            tmp.writeBytes(buildNpyBytes("<u2", intArrayOf(3, 2), bb.array()))
            NpyRowReader(tmp).use { reader ->
                val row1 = reader.readRowFloat(1)
                assertEquals(2, row1.size)
                assertEquals(3.0f, row1[0], 1e-3f)
                assertEquals(4.0f, row1[1], 1e-3f)
                val row2 = reader.readRowFloat(2)
                assertEquals(-5.0f, row2[0], 1e-3f)
                assertEquals(6.0f, row2[1], 1e-3f)
            }
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun readsNpzFloat32Arrays() {
        val bb = ByteBuffer.allocate(4 * 4).order(ByteOrder.LITTLE_ENDIAN)
        listOf(0.5f, -0.5f, 1.25f, 2.5f).forEach { bb.putFloat(it) }
        val npy = buildNpyBytes("<f4", intArrayOf(2, 2), bb.array())

        val npz = File.createTempFile("test_proj_", ".npz")
        try {
            ZipOutputStream(npz.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("fc1_w.npy"))
                zos.write(npy)
                zos.closeEntry()
            }
            val parsed = NpyReader.readNpzFloatArrays(npz)
            assertTrue(parsed.containsKey("fc1_w"))
            val (shape, data) = parsed["fc1_w"]!!
            assertEquals(2, shape[0])
            assertEquals(2, shape[1])
            assertEquals(1.25f, data[2], 1e-5f)
        } finally {
            npz.delete()
        }
    }

    @Test
    fun tokenizesSpecialTokensAndBpeMerges() {
        val tok = Qwen2BpeTokenizer(
            vocab = mapOf("h" to 10L, "i" to 11L, "hi" to 99L, "!" to 50L),
            bpeRanks = mapOf(("h" to "i") to 0),
            specialTokens = mapOf("<|im_start|>" to 151644L, "<|im_end|>" to 151645L)
        )
        val ids = tok.encode("<|im_start|>hi!<|im_end|>")
        assertEquals(151644L, ids[0])
        assertEquals(99L, ids[1])
        assertEquals(50L, ids[2])
        assertEquals(151645L, ids[3])
    }
}
