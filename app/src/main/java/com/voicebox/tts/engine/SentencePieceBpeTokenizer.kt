package com.voicebox.tts.engine

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer

/**
 * Pure-Kotlin SentencePiece BPE tokenizer that parses a standard `.model`
 * (SentencePiece `ModelProto`) directly with zero native/protobuf dependencies.
 */
class SentencePieceBpeTokenizer private constructor(
    private val vocab: Map<String, Int>,
    private val mergeScores: Map<String, Float>,
    private val byteIds: IntArray,
    private val unkId: Int
) {

    fun encode(text: String): IntArray {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
        val collapsed = WHITESPACE_REGEX.replace(normalized, " ").trim()
        if (collapsed.isEmpty()) return IntArray(0)

        val escaped = "\u2581" + collapsed.replace(' ', '\u2581')
        val symbols = splitCodePoints(escaped)

        while (symbols.size >= 2) {
            var bestScore = Float.NEGATIVE_INFINITY
            var bestIndex = -1
            for (i in 0 until symbols.size - 1) {
                val merged = symbols[i] + symbols[i + 1]
                val score = mergeScores[merged]
                if (score != null && score > bestScore) {
                    bestScore = score
                    bestIndex = i
                }
            }
            if (bestIndex < 0) break
            symbols[bestIndex] = symbols[bestIndex] + symbols[bestIndex + 1]
            symbols.removeAt(bestIndex + 1)
        }

        val ids = ArrayList<Int>(symbols.size)
        for (sym in symbols) {
            val id = vocab[sym]
            if (id != null) {
                ids.add(id)
            } else {
                val bytes = sym.toByteArray(Charsets.UTF_8)
                for (b in bytes) {
                    val byteId = byteIds[b.toInt() and 0xFF]
                    ids.add(if (byteId >= 0) byteId else unkId)
                }
            }
        }
        return ids.toIntArray()
    }

    private fun splitCodePoints(s: String): MutableList<String> {
        val out = ArrayList<String>(s.length)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            out.add(String(Character.toChars(cp)))
            i += Character.charCount(cp)
        }
        return out
    }

    companion object {
        private val WHITESPACE_REGEX = Regex("[ \t\r\n]+")

        private const val PIECE_TYPE_NORMAL = 1
        private const val PIECE_TYPE_UNKNOWN = 2
        private const val PIECE_TYPE_USER_DEFINED = 4
        private const val PIECE_TYPE_BYTE = 6

        fun load(file: File): SentencePieceBpeTokenizer = parse(file.readBytes())

        fun parse(bytes: ByteArray): SentencePieceBpeTokenizer {
            val vocab = HashMap<String, Int>(16384)
            val mergeScores = HashMap<String, Float>(16384)
            val byteIds = IntArray(256) { -1 }
            var unkId = 0

            var offset = 0
            var pieceIndex = 0
            val len = bytes.size

            while (offset < len) {
                val (tag, afterTag) = readVarint(bytes, offset, len)
                offset = afterTag
                val fieldNumber = (tag ushr 3).toInt()
                val wireType = (tag and 0x7L).toInt()

                if (fieldNumber == 1 && wireType == 2) {
                    val (msgLen, msgStart) = readVarint(bytes, offset, len)
                    val msgEnd = msgStart + msgLen.toInt()
                    offset = msgEnd

                    var pieceText = ""
                    var score = 0f
                    var type = PIECE_TYPE_NORMAL

                    var pOff = msgStart
                    while (pOff < msgEnd) {
                        val (pTag, afterPTag) = readVarint(bytes, pOff, msgEnd)
                        pOff = afterPTag
                        val pField = (pTag ushr 3).toInt()
                        val pWire = (pTag and 0x7L).toInt()
                        when {
                            pField == 1 && pWire == 2 -> {
                                val (sLen, sStart) = readVarint(bytes, pOff, msgEnd)
                                val sEnd = sStart + sLen.toInt()
                                pieceText = String(bytes, sStart, sLen.toInt(), Charsets.UTF_8)
                                pOff = sEnd
                            }
                            pField == 2 && pWire == 5 -> {
                                score = ByteBuffer.wrap(bytes, pOff, 4)
                                    .order(ByteOrder.LITTLE_ENDIAN)
                                    .float
                                pOff += 4
                            }
                            pField == 3 && pWire == 0 -> {
                                val (tVal, afterT) = readVarint(bytes, pOff, msgEnd)
                                type = tVal.toInt()
                                pOff = afterT
                            }
                            else -> {
                                pOff = skipField(bytes, pOff, msgEnd, pWire)
                            }
                        }
                    }

                    when (type) {
                        PIECE_TYPE_NORMAL -> {
                            vocab[pieceText] = pieceIndex
                            mergeScores[pieceText] = score
                        }
                        PIECE_TYPE_USER_DEFINED -> {
                            vocab[pieceText] = pieceIndex
                        }
                        PIECE_TYPE_UNKNOWN -> {
                            unkId = pieceIndex
                            vocab[pieceText] = pieceIndex
                        }
                        PIECE_TYPE_BYTE -> {
                            if (pieceText.length == 6 && pieceText.startsWith("<0x") && pieceText.endsWith(">")) {
                                val hex = pieceText.substring(3, 5).toIntOrNull(16)
                                if (hex != null && hex in 0..255) {
                                    byteIds[hex] = pieceIndex
                                }
                            }
                        }
                        else -> {
                            // CONTROL / UNUSED pieces are not directly matched during plain text encoding
                        }
                    }
                    pieceIndex++
                } else {
                    offset = skipField(bytes, offset, len, wireType)
                }
            }

            return SentencePieceBpeTokenizer(
                vocab = vocab,
                mergeScores = mergeScores,
                byteIds = byteIds,
                unkId = unkId
            )
        }

        private fun readVarint(buf: ByteArray, start: Int, limit: Int): Pair<Long, Int> {
            var result = 0L
            var shift = 0
            var i = start
            while (i < limit) {
                val b = buf[i].toLong() and 0xFFL
                i++
                result = result or ((b and 0x7FL) shl shift)
                if ((b and 0x80L) == 0L) return result to i
                shift += 7
                if (shift >= 64) error("Malformed protobuf varint")
            }
            error("Truncated protobuf varint")
        }

        private fun skipField(buf: ByteArray, start: Int, limit: Int, wireType: Int): Int {
            return when (wireType) {
                0 -> readVarint(buf, start, limit).second
                1 -> (start + 8).also { if (it > limit) error("Truncated 64-bit protobuf field") }
                2 -> {
                    val (l, afterLen) = readVarint(buf, start, limit)
                    (afterLen + l.toInt()).also { if (it > limit) error("Truncated length-delimited protobuf field") }
                }
                5 -> (start + 4).also { if (it > limit) error("Truncated 32-bit protobuf field") }
                else -> error("Unsupported protobuf wire type: $wireType")
            }
        }
    }
}
