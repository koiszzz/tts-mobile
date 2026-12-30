package com.voicebox.tts.engine

import java.text.Normalizer

/**
 * Pure-Kotlin port of uezo/maid-k2-3481-tiny-voca's `runtime/k2_zh.py` Mandarin frontend
 * plus a practical English IPA G2P approximation aligned with `en/onnx/config.json`.
 */
object TinyVocaFrontend {

    private const val BOS = "<bos>"
    private const val EOS = "<eos>"
    private const val SP = "<sp>"
    private const val UNK = "<unk>"

    private val INITIALS_SINGLE = setOf(
        "b", "p", "m", "f", "d", "t", "n", "l", "g", "k", "h", "j", "q", "x", "r", "z", "c", "s"
    )
    private val INITIALS_DOUBLE = listOf("zh", "ch", "sh")
    private val UMLAUT_INITIALS = setOf("j", "q", "x")

    private val FINALS = setOf(
        "a", "o", "e", "ai", "ei", "ao", "ou", "an", "en", "ang", "eng", "ong", "er",
        "i", "ia", "ie", "iao", "iu", "ian", "in", "iang", "ing", "iong",
        "u", "ua", "uo", "uai", "ui", "uan", "un", "uang", "ueng",
        "v", "ve", "van", "vn"
    )

    private val YW_MAP = mapOf(
        "yi" to ("" to "i"), "ya" to ("" to "ia"), "ye" to ("" to "ie"),
        "yao" to ("" to "iao"), "you" to ("" to "iu"), "yan" to ("" to "ian"),
        "yin" to ("" to "in"), "yang" to ("" to "iang"), "ying" to ("" to "ing"),
        "yong" to ("" to "iong"), "yo" to ("" to "o"),
        "yu" to ("" to "v"), "yue" to ("" to "ve"), "yuan" to ("" to "van"), "yun" to ("" to "vn"),
        "wu" to ("" to "u"), "wa" to ("" to "ua"), "wo" to ("" to "uo"),
        "wai" to ("" to "uai"), "wei" to ("" to "ui"), "wan" to ("" to "uan"),
        "wen" to ("" to "un"), "wang" to ("" to "uang"), "weng" to ("" to "ueng")
    )

    private val FINAL_ALIASES = mapOf(
        "iou" to "iu", "uei" to "ui", "uen" to "un",
        "ü" to "v", "üe" to "ve", "üan" to "van", "ün" to "vn"
    )

    private val PUNCT_CHARS = setOf(',', '.', '?', '!', ';', ':', '"', '\'', '(', ')', '—', '…')
    private val QUOTE_FOLD = mapOf(
        '‘' to '\'', '’' to '\'', '‚' to '\'', '‛' to '\'', '`' to '\'', '´' to '\'',
        '“' to '"', '”' to '"', '„' to '"', '‟' to '"', '«' to '"', '»' to '"',
        '–' to '—', '―' to '—', '－' to '—', '〜' to '—',
        '［' to '(', '｛' to '(', '【' to '(', '《' to '(', '「' to '(', '『' to '(',
        '］' to ')', '｝' to ')', '】' to ')', '》' to ')', '」' to ')', '』' to ')'
    )
    private val PUNCT_FOLD = mapOf(
        '，' to ',', '。' to '.', '！' to '!', '？' to '?', '；' to ';', '：' to ':',
        '、' to ',', '．' to '.', '·' to '—', '～' to '—', '　' to ' '
    )

    private val TONE_MARKS = mapOf(
        'ā' to ('a' to 1), 'á' to ('a' to 2), 'ǎ' to ('a' to 3), 'à' to ('a' to 4),
        'ē' to ('e' to 1), 'é' to ('e' to 2), 'ě' to ('e' to 3), 'è' to ('e' to 4),
        'ī' to ('i' to 1), 'í' to ('i' to 2), 'ǐ' to ('i' to 3), 'ì' to ('i' to 4),
        'ō' to ('o' to 1), 'ó' to ('o' to 2), 'ǒ' to ('o' to 3), 'ò' to ('o' to 4),
        'ū' to ('u' to 1), 'ú' to ('u' to 2), 'ǔ' to ('u' to 3), 'ù' to ('u' to 4),
        'ǖ' to ('v' to 1), 'ǘ' to ('v' to 2), 'ǚ' to ('v' to 3), 'ǜ' to ('v' to 4),
        'ü' to ('v' to 0),
        'ń' to ('n' to 2), 'ň' to ('n' to 3), 'ǹ' to ('n' to 4),
        'ḿ' to ('m' to 2)
    )

    private val DIGITS = "零一二三四五六七八九"
    private val SMALL_UNITS = arrayOf("", "十", "百", "千")
    private val BIG_UNITS = arrayOf("", "万", "亿")

    data class ZhSyllable(
        val initial: String,
        val final: String,
        val tone: Int,
        val char: Char
    )

    data class PhonemizeResult(
        val tokenIds: LongArray,
        val stress: LongArray
    )

    fun toneMarkedToTone3(raw: String): String {
        val first = raw.substringBefore(",").trim().lowercase()
        if (first.isEmpty()) return ""
        var tone = 5
        val sb = StringBuilder(first.length + 1)
        for (ch in first) {
            val mapped = TONE_MARKS[ch]
            if (mapped != null) {
                sb.append(mapped.first)
                if (mapped.second in 1..4) tone = mapped.second
            } else {
                sb.append(ch)
            }
        }
        val body = sb.toString()
        if (body.last().isDigit()) return body
        return "$body$tone"
    }

    fun intToChinese(value: Long): String {
        if (value == 0L) return DIGITS[0].toString()
        if (value < 0L) return "负" + intToChinese(-value)
        val groups = mutableListOf<Int>()
        var rest = value
        while (rest > 0L) {
            groups += (rest % 10000L).toInt()
            rest /= 10000L
        }
        val parts = mutableListOf<String>()
        for (power in groups.lastIndex downTo 0) {
            val group = groups[power]
            if (group == 0) continue
            val sb = StringBuilder()
            var zero = false
            for (index in 3 downTo 0) {
                val div = when (index) {
                    3 -> 1000
                    2 -> 100
                    1 -> 10
                    else -> 1
                }
                val digit = (group / div) % 10
                if (digit == 0) {
                    if (sb.isNotEmpty()) zero = true
                    continue
                }
                if (zero) {
                    sb.append(DIGITS[0])
                    zero = false
                }
                sb.append(DIGITS[digit]).append(SMALL_UNITS[index])
            }
            parts += sb.toString() + BIG_UNITS[power.coerceAtMost(BIG_UNITS.lastIndex)]
        }
        val joined = if (parts.size > 1 && groups[0] != 0 && groups.last() < 1000) {
            parts.joinToString(DIGITS[0].toString())
        } else {
            parts.joinToString("")
        }
        return if (joined.startsWith("一十")) joined.substring(1) else joined
    }

    private fun digitByDigit(digits: String): String =
        digits.map { d -> if (d in '0'..'9') DIGITS[d - '0'] else d }.joinToString("")

    private fun readDecimal(number: String): String {
        val parts = number.split(".", limit = 2)
        val whole = parts[0].toLongOrNull()?.let { intToChinese(it) } ?: DIGITS[0].toString()
        return if (parts.size == 2 && parts[1].isNotEmpty()) {
            "${whole}点${digitByDigit(parts[1])}"
        } else whole
    }

    fun normalizeZhText(text: String): String {
        var s = Normalizer.normalize(text, Normalizer.Form.NFKC)
        val sb = StringBuilder(s.length)
        for (ch in s) {
            sb.append(PUNCT_FOLD[ch] ?: QUOTE_FOLD[ch] ?: ch)
        }
        s = sb.toString()
        s = Regex("\\.{3,}").replace(s, "…")
        s = Regex("-{2,}|\\s-\\s").replace(s, "—")
        s = Regex("(\\d+(?:\\.\\d+)?)\\s*%").replace(s) { m -> "百分之" + readDecimal(m.groupValues[1]) }
        s = Regex("(\\d{4})\\s*年").replace(s) { m -> digitByDigit(m.groupValues[1]) + "年" }
        s = Regex("\\d+\\.\\d+").replace(s) { m -> readDecimal(m.value) }
        s = Regex("\\d{7,}").replace(s) { m -> digitByDigit(m.value) }
        s = Regex("\\d+").replace(s) { m -> m.value.toLongOrNull()?.let { intToChinese(it) } ?: digitByDigit(m.value) }
        return Regex("\\s+").replace(s, " ").trim()
    }

    fun splitPinyin(syllable: String): Triple<String, String, Int>? {
        var body = syllable.trim().lowercase().replace('ü', 'v')
        if (body.isEmpty()) return null
        var tone = 5
        if (body.last().isDigit()) {
            tone = body.last() - '0'
            body = body.dropLast(1)
        }
        if (tone !in 1..5) return null

        val yw = YW_MAP[body]
        val initial: String
        var final: String
        if (yw != null) {
            initial = yw.first
            final = yw.second
        } else {
            val dbl = INITIALS_DOUBLE.firstOrNull { body.startsWith(it) }
            initial = dbl ?: body.take(1).takeIf { it in INITIALS_SINGLE }.orEmpty()
            final = body.removePrefix(initial)
            if (initial in UMLAUT_INITIALS && final.startsWith("u")) {
                final = "v" + final.substring(1)
            }
        }
        final = FINAL_ALIASES[final] ?: final
        if (final !in FINALS) return null
        return Triple(initial, final, tone)
    }

    fun applySandhi(syllables: List<ZhSyllable?>): List<ZhSyllable?> {
        val result = syllables.toMutableList()
        val count = result.size
        for (i in 0 until count) {
            val item = result[i] ?: continue
            val next = if (i + 1 < count) result[i + 1] else null
            if (item.char == '不' && item.tone == 4 && next != null && next.tone == 4) {
                result[i] = item.copy(tone = 2)
            } else if (item.char == '一' && item.tone == 1 && next != null) {
                result[i] = when (next.tone) {
                    4 -> item.copy(tone = 2)
                    1, 2, 3 -> item.copy(tone = 4)
                    else -> item
                }
            }
        }
        for (i in 0 until count - 1) {
            val first = result[i]
            val second = result[i + 1]
            if (first != null && second != null && first.tone == 3 && second.tone == 3) {
                result[i] = first.copy(tone = 2)
            }
        }
        return result
    }

    fun isCjkChar(ch: Char): Boolean {
        val c = ch.code
        return c in 0x3400..0x4DBF || c in 0x4E00..0x9FFF || c in 0xF900..0xFAFF
    }

    fun phonemizeZh(
        text: String,
        pinyinMap: Map<Int, String>,
        symbolToId: Map<String, Long>
    ): PhonemizeResult {
        val normalized = normalizeZhText(text)
        val bos = symbolToId[BOS] ?: 1L
        val eos = symbolToId[EOS] ?: 2L
        val unk = symbolToId[UNK] ?: 4L

        val symbols = mutableListOf(BOS)
        val buffer = mutableListOf<Char>()

        fun flushPhrase() {
            if (buffer.isEmpty()) return
            val rawSyllables = buffer.map { ch ->
                val rawPy = pinyinMap[ch.code] ?: return@map null
                val tone3 = toneMarkedToTone3(rawPy)
                val parts = splitPinyin(tone3) ?: return@map null
                ZhSyllable(parts.first, parts.second, parts.third, ch)
            }
            val sandhied = applySandhi(rawSyllables)
            for (syl in sandhied) {
                if (syl == null) continue
                if (syl.initial.isNotEmpty() && symbolToId.containsKey(syl.initial)) {
                    symbols += syl.initial
                }
                val ft = "${syl.final}${syl.tone}"
                symbols += if (symbolToId.containsKey(ft)) ft else UNK
            }
            buffer.clear()
        }

        for (ch in normalized) {
            when {
                ch in PUNCT_CHARS -> {
                    flushPhrase()
                    val mark = ch.toString()
                    if (symbols.last() != mark && symbolToId.containsKey(mark)) {
                        symbols += mark
                    }
                }
                isCjkChar(ch) -> buffer += ch
                ch.isWhitespace() -> flushPhrase()
                else -> Unit
            }
        }
        flushPhrase()
        symbols += EOS

        val ids = LongArray(symbols.size) { i -> symbolToId[symbols[i]] ?: unk }
        val stress = LongArray(symbols.size) { 0L }
        return PhonemizeResult(tokenIds = ids, stress = stress)
    }

    private val EN_DIGRAPHS = listOf(
        "tch" to listOf("tʃ"),
        "igh" to listOf("aɪ"),
        "sh" to listOf("ʃ"),
        "ch" to listOf("tʃ"),
        "th" to listOf("θ"),
        "ng" to listOf("ŋ"),
        "ph" to listOf("f"),
        "ck" to listOf("k"),
        "qu" to listOf("k", "w"),
        "ee" to listOf("iː"),
        "ea" to listOf("iː"),
        "oo" to listOf("uː"),
        "ai" to listOf("eɪ"),
        "ay" to listOf("eɪ"),
        "ou" to listOf("aʊ"),
        "ow" to listOf("oʊ"),
        "oi" to listOf("ɔɪ"),
        "oy" to listOf("ɔɪ"),
        "ar" to listOf("ɑːɹ"),
        "or" to listOf("ɔːɹ"),
        "er" to listOf("ɚ"),
        "ir" to listOf("ɜː"),
        "ur" to listOf("ɜː")
    )

    private val EN_SINGLE = mapOf(
        'a' to "æ", 'b' to "b", 'c' to "k", 'd' to "d", 'e' to "ɛ", 'f' to "f",
        'g' to "ɡ", 'h' to "h", 'i' to "ɪ", 'j' to "dʒ", 'k' to "k", 'l' to "l",
        'm' to "m", 'n' to "n", 'o' to "ɑː", 'p' to "p", 'q' to "k", 'r' to "ɹ",
        's' to "s", 't' to "t", 'u' to "ʌ", 'v' to "v", 'w' to "w", 'x' to "k",
        'y' to "j", 'z' to "z"
    )

    private val EN_VOWELS = setOf(
        "ə", "ɐ", "ɚ", "ᵻ", "ɪ", "i", "iː", "ɛ", "æ", "ʌ", "ɑː", "ɔ", "ɔː",
        "ʊ", "uː", "ɜː", "eɪ", "aɪ", "ɔɪ", "oʊ", "aʊ", "iə", "oː", "ɑːɹ", "ɔːɹ"
    )

    fun phonemizeEn(text: String, symbolToId: Map<String, Long>): PhonemizeResult {
        val bos = symbolToId[BOS] ?: 1L
        val eos = symbolToId[EOS] ?: 2L
        val sp = symbolToId[SP] ?: 3L
        val unk = symbolToId[UNK] ?: 4L

        val ids = mutableListOf(bos)
        val stress = mutableListOf(0L)
        val clean = text.trim().lowercase().replace(Regex("\\s+"), " ")
        val parts = Regex("[a-z']+|[,.!?;:—…]").findAll(clean).map { it.value }.toList()

        for ((wordIdx, token) in parts.withIndex()) {
            if (token.length == 1 && token[0] in PUNCT_CHARS) {
                ids += symbolToId[token] ?: sp
                stress += 0L
                continue
            }
            if (wordIdx > 0 && ids.last() != sp && ids.last() != bos) {
                ids += sp
                stress += 0L
            }
            var i = 0
            var stressed = false
            while (i < token.length) {
                val match = EN_DIGRAPHS.firstOrNull { token.startsWith(it.first, i) }
                val phones = if (match != null) {
                    i += match.first.length
                    match.second
                } else {
                    val c = token[i++]
                    listOfNotNull(EN_SINGLE[c])
                }
                for (p in phones) {
                    ids += symbolToId[p] ?: unk
                    val isVowel = p in EN_VOWELS
                    val st = if (isVowel && !stressed) {
                        stressed = true
                        1L
                    } else 0L
                    stress += st
                }
            }
        }
        ids += eos
        stress += 0L
        return PhonemizeResult(ids.toLongArray(), stress.toLongArray())
    }
}
