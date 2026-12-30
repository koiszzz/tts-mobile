package com.voicebox.tts.engine

import org.json.JSONObject
import java.io.File

/**
 * Pure-Kotlin Qwen2 / GPT-2 byte-level BPE tokenizer supporting vocab.json + merges.txt
 * and special tokens (<|im_start|>, <|im_end|>, etc.) with zero native dependencies.
 */
class Qwen2BpeTokenizer(
    private val vocab: Map<String, Long>,
    private val bpeRanks: Map<Pair<String, String>, Int>,
    private val specialTokens: Map<String, Long>
) {
    private val byteEncoder: Map<Int, Char> = buildByteToUnicodeMap()
    private val specialRegex: Regex? = specialTokens.keys
        .filter { it.isNotEmpty() }
        .sortedByDescending { it.length }
        .takeIf { it.isNotEmpty() }
        ?.joinToString("|") { Regex.escape(it) }
        ?.let { Regex(it) }

    private val bpeCache = HashMap<String, List<String>>(256)

    fun encode(text: String): LongArray {
        val ids = mutableListOf<Long>()
        if (specialRegex == null) {
            encodeSegment(text, ids)
        } else {
            var cursor = 0
            for (match in specialRegex.findAll(text)) {
                if (match.range.first > cursor) {
                    encodeSegment(text.substring(cursor, match.range.first), ids)
                }
                specialTokens[match.value]?.let { ids += it }
                cursor = match.range.last + 1
            }
            if (cursor < text.length) {
                encodeSegment(text.substring(cursor), ids)
            }
        }
        return ids.toLongArray()
    }

    private fun encodeSegment(segment: String, out: MutableList<Long>) {
        if (segment.isEmpty()) return
        // Byte-level pre-tokenization chunked cleanly on newlines/spaces/punctuation runs
        val preTokens = PRE_TOKEN_REGEX.findAll(segment).map { it.value }
        for (piece in preTokens) {
            val bytes = piece.toByteArray(Charsets.UTF_8)
            val sb = StringBuilder(bytes.size)
            for (b in bytes) {
                sb.append(byteEncoder[b.toInt() and 0xFF] ?: '?')
            }
            val bpeTokens = applyBpe(sb.toString())
            for (tok in bpeTokens) {
                vocab[tok]?.let { out += it }
            }
        }
    }

    private fun applyBpe(token: String): List<String> {
        bpeCache[token]?.let { return it }
        if (token.length <= 1) return listOf(token)

        var word = token.map { it.toString() }
        while (word.size >= 2) {
            var bestPair: Pair<String, String>? = null
            var bestRank = Int.MAX_VALUE
            for (i in 0 until word.size - 1) {
                val pair = word[i] to word[i + 1]
                val rank = bpeRanks[pair]
                if (rank != null && rank < bestRank) {
                    bestRank = rank
                    bestPair = pair
                }
            }
            val target = bestPair ?: break
            val merged = mutableListOf<String>()
            var i = 0
            while (i < word.size) {
                if (i < word.size - 1 && word[i] == target.first && word[i + 1] == target.second) {
                    merged += target.first + target.second
                    i += 2
                } else {
                    merged += word[i]
                    i += 1
                }
            }
            word = merged
        }
        if (bpeCache.size < 2048) bpeCache[token] = word
        return word
    }

    companion object {
        private val PRE_TOKEN_REGEX = Regex(
            """'(?:[sSmMdDtT]|re|ve|ll)|[^\r\n\p{L}\p{N}]?\p{L}+|\p{N}| ?[^\s\p{L}\p{N}]+[\r\n]*|\s*[\r\n]+|\s+"""
        )

        private val DEFAULT_SPECIAL_TOKENS = mapOf(
            "<|endoftext|>" to 151643L,
            "<|im_start|>" to 151644L,
            "<|im_end|>" to 151645L,
            "<tts_pad>" to 151671L,
            "<tts_text_bos>" to 151672L,
            "<tts_text_eod>" to 151673L,
            "<tts_text_bos_single>" to 151674L,
            "<|audio_pad|>" to 151675L
        )

        fun loadFromDirectory(dir: File): Qwen2BpeTokenizer {
            val vocabFile = listOf(File(dir, "vocab.json"), File(dir, "tokenizer/vocab.json")).firstOrNull { it.exists() }
            val mergesFile = listOf(File(dir, "merges.txt"), File(dir, "tokenizer/merges.txt")).firstOrNull { it.exists() }
            val specialFile = listOf(
                File(dir, "special_tokens.json"),
                File(dir, "tokenizer/special_tokens.json")
            ).firstOrNull { it.exists() }

            val vocab = mutableMapOf<String, Long>()
            val ranks = mutableMapOf<Pair<String, String>, Int>()
            val specials = DEFAULT_SPECIAL_TOKENS.toMutableMap()

            if (vocabFile != null) {
                val obj = JSONObject(vocabFile.readText(Charsets.UTF_8))
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    vocab[k] = obj.getLong(k)
                }
            }
            if (mergesFile != null) {
                var rank = 0
                mergesFile.forEachLine(Charsets.UTF_8) { line ->
                    if (line.isBlank() || line.startsWith("#")) return@forEachLine
                    val parts = line.split(" ")
                    if (parts.size == 2) {
                        ranks[parts[0] to parts[1]] = rank++
                    }
                }
            }
            if (specialFile != null) {
                val obj = JSONObject(specialFile.readText(Charsets.UTF_8))
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    specials[k] = obj.getLong(k)
                }
            }

            // Fallback: read tokenizer.json added_tokens/model if vocab.json was missing
            if (vocab.isEmpty()) {
                val tokJsonFile = File(dir, "tokenizer.json")
                if (tokJsonFile.exists()) {
                    val root = JSONObject(tokJsonFile.readText(Charsets.UTF_8))
                    val model = root.optJSONObject("model")
                    val vocabObj = model?.optJSONObject("vocab")
                    if (vocabObj != null) {
                        val keys = vocabObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            vocab[k] = vocabObj.getLong(k)
                        }
                    }
                    val mergesArr = model?.optJSONArray("merges")
                    if (mergesArr != null) {
                        for (i in 0 until mergesArr.length()) {
                            val entry = mergesArr.opt(i)
                            when (entry) {
                                is String -> {
                                    val parts = entry.split(" ")
                                    if (parts.size == 2) ranks[parts[0] to parts[1]] = i
                                }
                            }
                        }
                    }
                    val added = root.optJSONArray("added_tokens")
                    if (added != null) {
                        for (i in 0 until added.length()) {
                            val obj = added.optJSONObject(i) ?: continue
                            val content = obj.optString("content")
                            val id = obj.optLong("id", -1L)
                            if (content.isNotEmpty() && id >= 0L) specials[content] = id
                        }
                    }
                }
            }
            return Qwen2BpeTokenizer(vocab, ranks, specials)
        }

        private fun buildByteToUnicodeMap(): Map<Int, Char> {
            val bs = mutableListOf<Int>()
            for (b in '!'.code..'~'.code) bs += b
            for (b in '¡'.code..'¬'.code) bs += b
            for (b in '®'.code..'ÿ'.code) bs += b
            val cs = bs.toMutableList()
            var n = 0
            for (b in 0..255) {
                if (b !in bs) {
                    bs += b
                    cs += 256 + n
                    n++
                }
            }
            val map = HashMap<Int, Char>(256)
            for (i in bs.indices) {
                map[bs[i]] = cs[i].toChar()
            }
            return map
        }
    }
}
