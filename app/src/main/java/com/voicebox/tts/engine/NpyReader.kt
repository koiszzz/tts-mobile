package com.voicebox.tts.engine

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

data class NpyHeader(
    val descr: String,
    val shape: IntArray,
    val dataOffset: Long,
    val fortranOrder: Boolean
) {
    val elementSize: Int
        get() = when {
            descr.endsWith("f4") || descr.endsWith("i4") || descr.endsWith("u4") -> 4
            descr.endsWith("u2") || descr.endsWith("i2") || descr.endsWith("f2") -> 2
            descr.endsWith("f8") || descr.endsWith("i8") || descr.endsWith("u8") -> 8
            else -> error("Unsupported numpy dtype: $descr")
        }

    val isBf16Uint16: Boolean
        get() = descr.endsWith("u2")

    val totalElements: Long
        get() = shape.fold(1L) { acc, dim -> acc * dim.toLong() }
}

object NpyReader {

    fun parseHeader(bytes: ByteArray): NpyHeader {
        require(bytes.size >= 10) { "NPY header too short" }
        require(bytes[0] == 0x93.toByte() && String(bytes, 1, 5, Charsets.US_ASCII) == "NUMPY") {
            "Invalid NPY magic header"
        }
        val major = bytes[6].toInt() and 0xFF
        val headerLen: Int
        val headerStart: Int
        if (major == 1) {
            headerLen = ByteBuffer.wrap(bytes, 8, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
            headerStart = 10
        } else {
            headerLen = ByteBuffer.wrap(bytes, 8, 4).order(ByteOrder.LITTLE_ENDIAN).int
            headerStart = 12
        }
        val headerText = String(bytes, headerStart, headerLen, Charsets.US_ASCII)
        val descr = Regex("'descr'\\s*:\\s*'([^']+)'").find(headerText)?.groupValues?.get(1)
            ?: error("Missing descr in NPY header: $headerText")
        val fortran = headerText.contains("'fortran_order': True")
        val shapeStr = Regex("'shape'\\s*:\\s*\\(([^)]*)\\)").find(headerText)?.groupValues?.get(1).orEmpty()
        val shape = shapeStr.split(",")
            .mapNotNull { it.trim().takeIf(String::isNotEmpty)?.toIntOrNull() }
            .toIntArray()
        return NpyHeader(
            descr = descr,
            shape = shape,
            dataOffset = (headerStart + headerLen).toLong(),
            fortranOrder = fortran
        )
    }

    fun readHeader(file: File): NpyHeader {
        RandomAccessFile(file, "r").use { raf ->
            val prefix = ByteArray(16)
            raf.readFully(prefix, 0, minOf(16, raf.length().toInt()))
            val major = prefix[6].toInt() and 0xFF
            val headerLen = if (major == 1) {
                ByteBuffer.wrap(prefix, 8, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
            } else {
                ByteBuffer.wrap(prefix, 8, 4).order(ByteOrder.LITTLE_ENDIAN).int
            }
            val totalHeader = (if (major == 1) 10 else 12) + headerLen
            val buf = ByteArray(totalHeader)
            raf.seek(0L)
            raf.readFully(buf)
            return parseHeader(buf)
        }
    }

    fun decodeFloatArray(raw: ByteArray, offset: Int, count: Int, header: NpyHeader): FloatArray {
        val bb = ByteBuffer.wrap(raw, offset, count * header.elementSize).order(ByteOrder.LITTLE_ENDIAN)
        val out = FloatArray(count)
        when {
            header.descr.endsWith("f4") -> {
                for (i in 0 until count) out[i] = bb.float
            }
            header.isBf16Uint16 -> {
                for (i in 0 until count) {
                    val u16 = bb.short.toInt() and 0xFFFF
                    out[i] = Float.fromBits(u16 shl 16)
                }
            }
            else -> error("Cannot decode dtype ${header.descr} to FloatArray")
        }
        return out
    }

    fun readFloatArray(file: File): Pair<IntArray, FloatArray> {
        val bytes = file.readBytes()
        val header = parseHeader(bytes)
        val count = header.totalElements.toInt()
        return header.shape to decodeFloatArray(bytes, header.dataOffset.toInt(), count, header)
    }

    fun readNpzFloatArrays(npzFile: File): Map<String, Pair<IntArray, FloatArray>> {
        val result = mutableMapOf<String, Pair<IntArray, FloatArray>>()
        ZipFile(npzFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (!entry.name.endsWith(".npy")) continue
                val key = entry.name.removeSuffix(".npy")
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                val header = parseHeader(bytes)
                val count = header.totalElements.toInt()
                result[key] = header.shape to decodeFloatArray(bytes, header.dataOffset.toInt(), count, header)
            }
        }
        return result
    }
}

/**
 * Memory-efficient random-access reader for huge `.npy` embedding tables (e.g., 622 MB text_embed_bf16.npy)
 * using RandomAccessFile seeks so Android never loads the full table into JVM heap.
 */
class NpyRowReader(file: File) : Closeable {
    private val raf = RandomAccessFile(file, "r")
    val header: NpyHeader = NpyReader.readHeader(file)
    private val elemSize = header.elementSize

    fun readRowFloat(rowIndex: Int): FloatArray {
        require(header.shape.size >= 2) { "Expected >=2D array, got ${header.shape.contentToString()}" }
        val cols = header.shape[1]
        val byteLen = cols * elemSize
        val pos = header.dataOffset + rowIndex.toLong() * byteLen.toLong()
        val buf = ByteArray(byteLen)
        synchronized(this) {
            raf.seek(pos)
            raf.readFully(buf)
        }
        return NpyReader.decodeFloatArray(buf, 0, cols, header)
    }

    fun read3dRowFloat(dim0: Int, dim1: Int): FloatArray {
        require(header.shape.size >= 3) { "Expected >=3D array, got ${header.shape.contentToString()}" }
        val d1 = header.shape[1]
        val d2 = header.shape[2]
        val byteLen = d2 * elemSize
        val linearRow = dim0.toLong() * d1.toLong() + dim1.toLong()
        val pos = header.dataOffset + linearRow * byteLen.toLong()
        val buf = ByteArray(byteLen)
        synchronized(this) {
            raf.seek(pos)
            raf.readFully(buf)
        }
        return NpyReader.decodeFloatArray(buf, 0, d2, header)
    }

    override fun close() {
        runCatching { raf.close() }
    }
}
