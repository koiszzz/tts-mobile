package com.voicebox.tts.data.hub

import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap

data class OnnxInspectionResult(
    val valid: Boolean,
    val irVersion: Long,
    val externalDataLocations: Set<String>,
    val errorReason: String? = null
)

/**
 * Low-memory seeking protobuf inspector for `.onnx` files.
 *
 * Parses `ModelProto` -> `GraphProto` -> `TensorProto.external_data` (and nested
 * subgraph attributes) using [RandomAccessFile] seeks so even 500 MB+ ONNX files
 * allocate < 64 KB RAM and never trigger OOM on mobile devices.
 */
object OnnxExternalDataInspector {

    private const val MAX_SUBGRAPH_DEPTH = 4
    private const val MAX_STUB_CHECK_BYTES = 256
    private const val MIN_VALID_ONNX_BYTES = 16L

    private data class CachedEntry(
        val fileLength: Long,
        val lastModified: Long,
        val result: OnnxInspectionResult
    )

    private val cache = ConcurrentHashMap<String, CachedEntry>()

    fun clearCache() {
        cache.clear()
    }

    /**
     * Checks whether a downloaded binary/weight file is actually a Git LFS pointer,
     * HTML error page, or JSON error stub. Returns a human-readable error reason, or `null` if clean.
     */
    fun isWeightStubOrHtml(file: File): String? {
        if (!file.exists()) return "文件不存在"
        val size = file.length()
        if (size <= 0L) return "文件为空"

        val readLen = size.coerceAtMost(MAX_STUB_CHECK_BYTES.toLong()).toInt()
        val head = ByteArray(readLen)
        val actual = runCatching {
            RandomAccessFile(file, "r").use { raf ->
                raf.read(head, 0, readLen)
            }
        }.getOrElse { return "无法读取文件头: ${it.message}" }
        if (actual <= 0) return "文件为空"

        val ascii = String(head, 0, actual, Charsets.ISO_8859_1).trimStart()
        val lower = ascii.lowercase()

        if (lower.startsWith("version https://git-lfs.github.com/spec/v1")) {
            return "检测到 Git LFS 指针占位文件而非真实权重"
        }
        if (size < 512L * 1024L) {
            if (lower.startsWith("<!doctype") || lower.startsWith("<html") || lower.startsWith("<head")) {
                return "检测到 HTML 错误页面而非模型权重"
            }
            if (lower.startsWith("{\"error\"") || lower.startsWith("{\"message\"")) {
                return "检测到接口错误 JSON 而非模型权重"
            }
        }
        return null
    }

    fun inspect(file: File): OnnxInspectionResult {
        if (!file.exists() || !file.isFile) {
            return OnnxInspectionResult(false, 0L, emptySet(), "文件不存在")
        }
        val length = file.length()
        val lastMod = file.lastModified()
        val key = file.absolutePath
        cache[key]?.let { cached ->
            if (cached.fileLength == length && cached.lastModified == lastMod) {
                return cached.result
            }
        }

        val result = inspectInternal(file, length)
        cache[key] = CachedEntry(length, lastMod, result)
        return result
    }

    private fun inspectInternal(file: File, length: Long): OnnxInspectionResult {
        if (length < MIN_VALID_ONNX_BYTES) {
            return OnnxInspectionResult(false, 0L, emptySet(), "文件过小或为空 ($length B)")
        }
        isWeightStubOrHtml(file)?.let { stubErr ->
            return OnnxInspectionResult(false, 0L, emptySet(), stubErr)
        }

        return try {
            RandomAccessFile(file, "r").use { raf ->
                val reader = SeekingProtoReader(raf, length)
                var irVersion = 0L
                val locations = linkedSetOf<String>()
                var sawGraph = false

                while (reader.position < length) {
                    val tag = reader.readVarint()
                    val fieldNumber = (tag ushr 3).toInt()
                    val wireType = (tag and 0x7L).toInt()
                    if (fieldNumber <= 0) {
                        error("非法 protobuf 字段号: $fieldNumber")
                    }
                    when {
                        fieldNumber == 1 && wireType == 0 -> {
                            irVersion = reader.readVarint()
                        }
                        fieldNumber == 7 && wireType == 2 -> {
                            sawGraph = true
                            val subLen = reader.readLengthDelimitedSize(length)
                            val subEnd = reader.position + subLen
                            parseGraphProto(reader, subEnd, locations, depth = 0)
                            reader.seek(subEnd)
                        }
                        else -> reader.skipField(wireType, length)
                    }
                }

                if (!sawGraph) {
                    OnnxInspectionResult(
                        valid = false,
                        irVersion = irVersion,
                        externalDataLocations = emptySet(),
                        errorReason = "ONNX 缺少 GraphProto 主图结构"
                    )
                } else {
                    OnnxInspectionResult(
                        valid = true,
                        irVersion = irVersion,
                        externalDataLocations = locations
                    )
                }
            }
        } catch (t: Throwable) {
            OnnxInspectionResult(
                valid = false,
                irVersion = 0L,
                externalDataLocations = emptySet(),
                errorReason = "ONNX 结构损坏或下载不完整: ${t.message}"
            )
        }
    }

    private fun parseGraphProto(
        reader: SeekingProtoReader,
        end: Long,
        locations: MutableSet<String>,
        depth: Int
    ) {
        if (depth > MAX_SUBGRAPH_DEPTH) {
            reader.seek(end)
            return
        }
        while (reader.position < end) {
            val tag = reader.readVarint()
            val fieldNumber = (tag ushr 3).toInt()
            val wireType = (tag and 0x7L).toInt()
            if (fieldNumber <= 0) error("GraphProto 非法字段号: $fieldNumber")

            when {
                fieldNumber == 5 && wireType == 2 -> {
                    // repeated TensorProto initializer
                    val len = reader.readLengthDelimitedSize(end)
                    val subEnd = reader.position + len
                    parseTensorProto(reader, subEnd, locations)
                    reader.seek(subEnd)
                }
                fieldNumber == 15 && wireType == 2 -> {
                    // repeated SparseTensorProto sparse_initializer
                    val len = reader.readLengthDelimitedSize(end)
                    val subEnd = reader.position + len
                    parseSparseTensorProto(reader, subEnd, locations)
                    reader.seek(subEnd)
                }
                fieldNumber == 1 && wireType == 2 -> {
                    // repeated NodeProto node -> inspect nested subgraph attributes
                    val len = reader.readLengthDelimitedSize(end)
                    val subEnd = reader.position + len
                    if (depth < MAX_SUBGRAPH_DEPTH) {
                        parseNodeProto(reader, subEnd, locations, depth)
                    }
                    reader.seek(subEnd)
                }
                else -> reader.skipField(wireType, end)
            }
        }
    }

    private fun parseSparseTensorProto(
        reader: SeekingProtoReader,
        end: Long,
        locations: MutableSet<String>
    ) {
        while (reader.position < end) {
            val tag = reader.readVarint()
            val fieldNumber = (tag ushr 3).toInt()
            val wireType = (tag and 0x7L).toInt()
            when {
                (fieldNumber == 1 || fieldNumber == 2) && wireType == 2 -> {
                    val len = reader.readLengthDelimitedSize(end)
                    val subEnd = reader.position + len
                    parseTensorProto(reader, subEnd, locations)
                    reader.seek(subEnd)
                }
                else -> reader.skipField(wireType, end)
            }
        }
    }

    private fun parseNodeProto(
        reader: SeekingProtoReader,
        end: Long,
        locations: MutableSet<String>,
        depth: Int
    ) {
        while (reader.position < end) {
            val tag = reader.readVarint()
            val fieldNumber = (tag ushr 3).toInt()
            val wireType = (tag and 0x7L).toInt()
            when {
                fieldNumber == 5 && wireType == 2 -> {
                    // repeated AttributeProto attribute
                    val len = reader.readLengthDelimitedSize(end)
                    val subEnd = reader.position + len
                    parseAttributeProto(reader, subEnd, locations, depth)
                    reader.seek(subEnd)
                }
                else -> reader.skipField(wireType, end)
            }
        }
    }

    private fun parseAttributeProto(
        reader: SeekingProtoReader,
        end: Long,
        locations: MutableSet<String>,
        depth: Int
    ) {
        while (reader.position < end) {
            val tag = reader.readVarint()
            val fieldNumber = (tag ushr 3).toInt()
            val wireType = (tag and 0x7L).toInt()
            when {
                (fieldNumber == 5 || fieldNumber == 10) && wireType == 2 -> {
                    // g (5) or graphs (10): GraphProto
                    val len = reader.readLengthDelimitedSize(end)
                    val subEnd = reader.position + len
                    parseGraphProto(reader, subEnd, locations, depth + 1)
                    reader.seek(subEnd)
                }
                else -> reader.skipField(wireType, end)
            }
        }
    }

    private fun parseTensorProto(
        reader: SeekingProtoReader,
        end: Long,
        locations: MutableSet<String>
    ) {
        while (reader.position < end) {
            val tag = reader.readVarint()
            val fieldNumber = (tag ushr 3).toInt()
            val wireType = (tag and 0x7L).toInt()
            when {
                fieldNumber == 13 && wireType == 2 -> {
                    // repeated StringStringEntryProto external_data
                    val len = reader.readLengthDelimitedSize(end)
                    val subEnd = reader.position + len
                    val (k, v) = parseStringEntry(reader, subEnd)
                    if (k == "location" && v.isNotBlank()) {
                        locations.add(v.trim())
                    }
                    reader.seek(subEnd)
                }
                else -> reader.skipField(wireType, end)
            }
        }
    }

    private fun parseStringEntry(reader: SeekingProtoReader, end: Long): Pair<String, String> {
        var key = ""
        var value = ""
        while (reader.position < end) {
            val tag = reader.readVarint()
            val fieldNumber = (tag ushr 3).toInt()
            val wireType = (tag and 0x7L).toInt()
            when {
                fieldNumber == 1 && wireType == 2 -> {
                    val len = reader.readLengthDelimitedSize(end)
                    key = reader.readUtf8(len.toInt())
                }
                fieldNumber == 2 && wireType == 2 -> {
                    val len = reader.readLengthDelimitedSize(end)
                    value = reader.readUtf8(len.toInt())
                }
                else -> reader.skipField(wireType, end)
            }
        }
        return key to value
    }

    private class SeekingProtoReader(
        private val raf: RandomAccessFile,
        private val fileLength: Long
    ) {
        private val buf = ByteArray(8192)
        private var bufStart = 0L
        private var bufLen = 0
        var position: Long = 0L
            private set

        private fun readByte(): Int {
            if (position >= fileLength) error("文件意外截断 (pos=$position, len=$fileLength)")
            if (position < bufStart || position >= bufStart + bufLen) {
                refill(position)
            }
            val b = buf[(position - bufStart).toInt()].toInt() and 0xFF
            position++
            return b
        }

        private fun refill(pos: Long) {
            raf.seek(pos)
            val toRead = minOf(buf.size.toLong(), fileLength - pos).toInt()
            val read = raf.read(buf, 0, toRead)
            if (read <= 0) error("读取失败 (pos=$pos)")
            bufStart = pos
            bufLen = read
        }

        fun seek(newPos: Long) {
            if (newPos < 0L || newPos > fileLength) {
                error("字段越界 (target=$newPos, len=$fileLength)")
            }
            position = newPos
        }

        fun readVarint(): Long {
            var result = 0L
            var shift = 0
            while (shift < 64) {
                val b = readByte()
                result = result or ((b.toLong() and 0x7FL) shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
            error("非法 protobuf varint")
        }

        fun readLengthDelimitedSize(limit: Long): Long {
            val len = readVarint()
            if (len < 0L || position + len > limit) {
                error("长度字段越界 (len=$len, pos=$position, limit=$limit)")
            }
            return len
        }

        fun readUtf8(length: Int): String {
            if (length <= 0) return ""
            val bytes = ByteArray(length)
            var copied = 0
            while (copied < length) {
                if (position < bufStart || position >= bufStart + bufLen) {
                    refill(position)
                }
                val offset = (position - bufStart).toInt()
                val chunk = minOf(length - copied, bufLen - offset)
                System.arraycopy(buf, offset, bytes, copied, chunk)
                copied += chunk
                position += chunk
            }
            return String(bytes, Charsets.UTF_8)
        }

        fun skipField(wireType: Int, limit: Long) {
            when (wireType) {
                0 -> readVarint()
                1 -> seek(position + 8L)
                2 -> {
                    val len = readLengthDelimitedSize(limit)
                    seek(position + len)
                }
                5 -> seek(position + 4L)
                else -> error("不支持的 protobuf wireType: $wireType")
            }
        }
    }
}
