package com.voicebox.tts.engine

import java.io.File

/**
 * Pure-Kotlin English IPA phonemizer for `sherpa-onnx 2.0+` models that no longer bundle
 * GPL `espeak-ng` (such as `Kitten TTS`), producing Unicode codepoints compatible with
 * `GenerationConfig.phonemeCodepoints`.
 */
object EnglishIpaPhonemizer {

    private val ASCII_ALNUM_REGEX = Regex("[A-Za-z0-9]")
    private val TOKEN_REGEX = Regex("[A-Za-z']+|[0-9]+|[,.!?;:—…]")
    private val PUNCT_MAP = mapOf(
        "," to ",",
        "." to ".",
        "!" to "!",
        "?" to "?",
        ";" to ";",
        ":" to ":",
        "—" to "—",
        "…" to "…"
    )

    private val NUMBER_WORDS = mapOf(
        "0" to "zero", "1" to "one", "2" to "two", "3" to "three", "4" to "four",
        "5" to "five", "6" to "six", "7" to "seven", "8" to "eight", "9" to "nine",
        "10" to "ten", "11" to "eleven", "12" to "twelve", "13" to "thirteen",
        "14" to "fourteen", "15" to "fifteen", "16" to "sixteen", "17" to "seventeen",
        "18" to "eighteen", "19" to "nineteen", "20" to "twenty", "30" to "thirty",
        "40" to "forty", "50" to "fifty", "60" to "sixty", "70" to "seventy",
        "80" to "eighty", "90" to "ninety"
    )

    // Curated IPA dictionary for common English words, greetings, and TTS test phrases
    private val COMMON_WORDS_IPA = mapOf(
        "a" to "ə", "an" to "æn", "and" to "ænd", "are" to "ɑːɹ", "as" to "æz",
        "at" to "æt", "audio" to "ˈɔːdioʊ", "be" to "biː", "been" to "bɪn",
        "book" to "bʊk", "box" to "bɑːks", "but" to "bʌt", "by" to "baɪ",
        "can" to "kæn", "chapter" to "ˈtʃæptɚ", "clear" to "klɪɹ", "come" to "kʌm",
        "could" to "kʊd", "day" to "deɪ", "device" to "dɪˈvaɪs", "do" to "duː",
        "does" to "dʌz", "done" to "dʌn", "engine" to "ˈɛndʒɪn", "english" to "ˈɪŋɡlɪʃ",
        "fast" to "fæst", "file" to "faɪl", "for" to "fɔːɹ", "free" to "fɹiː",
        "from" to "fɹʌm", "get" to "ɡɛt", "go" to "ɡoʊ", "good" to "ɡʊd",
        "great" to "ɡɹeɪt", "have" to "hæv", "he" to "hiː", "hello" to "həˈloʊ",
        "help" to "hɛlp", "her" to "hɚ", "here" to "hɪɹ", "hi" to "haɪ",
        "how" to "haʊ", "i" to "aɪ", "if" to "ɪf", "in" to "ɪn", "into" to "ˈɪntuː",
        "is" to "ɪz", "it" to "ɪt", "its" to "ɪts", "just" to "dʒʌst",
        "kitten" to "ˈkɪtən", "know" to "noʊ", "language" to "ˈlæŋɡwɪdʒ",
        "like" to "laɪk", "listen" to "ˈlɪsən", "local" to "ˈloʊkəl", "locally" to "ˈloʊkəli",
        "love" to "lʌv", "make" to "meɪk", "me" to "miː", "mobile" to "ˈmoʊbəl",
        "model" to "ˈmɑːdəl", "more" to "mɔːɹ", "morning" to "ˈmɔːɹnɪŋ", "my" to "maɪ",
        "name" to "neɪm", "natural" to "ˈnætʃɚəl", "new" to "nuː", "news" to "nuːz",
        "nice" to "naɪs", "night" to "naɪt", "no" to "noʊ", "not" to "nɑːt",
        "now" to "naʊ", "of" to "ʌv", "off" to "ɔːf", "offline" to "ˈɔːflaɪn",
        "ok" to "oʊˈkeɪ", "okay" to "oʊˈkeɪ", "on" to "ɑːn", "one" to "wʌn",
        "only" to "ˈoʊnli", "open" to "ˈoʊpən", "or" to "ɔːɹ", "our" to "aʊɚ",
        "out" to "aʊt", "over" to "ˈoʊvɚ", "people" to "ˈpiːpəl", "phone" to "foʊn",
        "play" to "pleɪ", "please" to "pliːz", "powered" to "ˈpaʊɚd", "preview" to "ˈpɹiːvjuː",
        "read" to "ɹiːd", "reading" to "ˈɹiːdɪŋ", "ready" to "ˈɹɛdi", "realtime" to "ˈɹiːəltaɪm",
        "run" to "ɹʌn", "running" to "ˈɹʌnɪŋ", "said" to "sɛd", "say" to "seɪ",
        "see" to "siː", "sentence" to "ˈsɛntəns", "service" to "ˈsɝːvɪs", "she" to "ʃiː",
        "should" to "ʃʊd", "simple" to "ˈsɪmpəl", "smooth" to "smuːð", "so" to "soʊ",
        "some" to "sʌm", "sound" to "saʊnd", "speak" to "spiːk", "speech" to "spiːtʃ",
        "speed" to "spiːd", "start" to "stɑːɹt", "stop" to "stɑːp", "story" to "ˈstɔːɹi",
        "synthesis" to "ˈsɪnθəsɪs", "system" to "ˈsɪstəm", "take" to "teɪk",
        "test" to "tɛst", "text" to "tɛkst", "thank" to "θæŋk", "thanks" to "θæŋks",
        "that" to "ðæt", "the" to "ðə", "their" to "ðɛɹ", "them" to "ðɛm",
        "then" to "ðɛn", "there" to "ðɛɹ", "these" to "ðiːz", "they" to "ðeɪ",
        "thing" to "θɪŋ", "think" to "θɪŋk", "this" to "ðɪs", "those" to "ðoʊz",
        "time" to "taɪm", "to" to "tuː", "today" to "təˈdeɪ", "too" to "tuː",
        "tts" to "tiː tiː ɛs", "two" to "tuː", "up" to "ʌp", "us" to "ʌs",
        "use" to "juːz", "using" to "ˈjuːzɪŋ", "very" to "ˈvɛɹi", "voice" to "vɔɪs",
        "voicebox" to "ˈvɔɪsbɑːks", "want" to "wɑːnt", "was" to "wʌz", "way" to "weɪ",
        "we" to "wiː", "welcome" to "ˈwɛlkəm", "well" to "wɛl", "were" to "wɝː",
        "what" to "wʌt", "when" to "wɛn", "where" to "wɛɹ", "which" to "wɪtʃ",
        "who" to "huː", "will" to "wɪl", "with" to "wɪð", "word" to "wɝːd",
        "work" to "wɝːk", "working" to "ˈwɝːkɪŋ", "world" to "wɝːld", "would" to "wʊd",
        "yes" to "jɛs", "you" to "juː", "your" to "jʊɹ",
        "zero" to "ˈzɪɹoʊ", "three" to "θɹiː", "four" to "fɔːɹ", "five" to "faɪv",
        "six" to "sɪks", "seven" to "ˈsɛvən", "eight" to "eɪt", "nine" to "naɪn",
        "ten" to "tɛn", "eleven" to "ɪˈlɛvən", "twelve" to "twɛlv", "thirteen" to "ˌθɝːˈtiːn",
        "fourteen" to "ˌfɔːɹˈtiːn", "fifteen" to "ˌfɪfˈtiːn", "sixteen" to "ˌsɪksˈtiːn",
        "seventeen" to "ˌsɛvənˈtiːn", "eighteen" to "ˌeɪˈtiːn", "nineteen" to "ˌnaɪnˈtiːn",
        "twenty" to "ˈtwɛnti", "thirty" to "ˈθɝːti", "forty" to "ˈfɔːɹti",
        "fifty" to "ˈfɪfti", "sixty" to "ˈsɪksti", "seventy" to "ˈsɛvənti",
        "eighty" to "ˈeɪti", "ninety" to "ˈnaɪnti", "hundred" to "ˈhʌndɹəd",
        "thousand" to "ˈθaʊzənd", "ai" to "eɪ aɪ", "api" to "eɪ piː aɪ", "cpu" to "siː piː juː",
        "npu" to "ɛn piː juː", "gpu" to "dʒiː piː juː", "onnx" to "ɑːn ɛn ɛks",
        "don't" to "doʊnt", "can't" to "kænt", "won't" to "woʊnt", "it's" to "ɪts",
        "i'm" to "aɪm", "you're" to "jʊɹ", "we're" to "wɪɹ", "that's" to "ðæts"
    )

    private val G2P_RULES = listOf(
        "tion" to "ʃən",
        "sion" to "ʒən",
        "igh" to "aɪ",
        "tch" to "tʃ",
        "ing" to "ɪŋ",
        "ould" to "ʊd",
        "sh" to "ʃ",
        "ch" to "tʃ",
        "th" to "θ",
        "ng" to "ŋ",
        "ph" to "f",
        "ck" to "k",
        "qu" to "kw",
        "wh" to "w",
        "ee" to "iː",
        "ea" to "iː",
        "oo" to "uː",
        "ai" to "eɪ",
        "ay" to "eɪ",
        "ou" to "aʊ",
        "ow" to "oʊ",
        "oi" to "ɔɪ",
        "oy" to "ɔɪ",
        "ar" to "ɑːɹ",
        "or" to "ɔːɹ",
        "er" to "ɚ",
        "ir" to "ɝː",
        "ur" to "ɝː"
    )

    private val SINGLE_LETTER_IPA = mapOf(
        'a' to "æ", 'b' to "b", 'c' to "k", 'd' to "d", 'e' to "ɛ", 'f' to "f",
        'g' to "ɡ", 'h' to "h", 'i' to "ɪ", 'j' to "dʒ", 'k' to "k", 'l' to "l",
        'm' to "m", 'n' to "n", 'o' to "ɑː", 'p' to "p", 'q' to "k", 'r' to "ɹ",
        's' to "s", 't' to "t", 'u' to "ʌ", 'v' to "v", 'w' to "w", 'x' to "ks",
        'y' to "j", 'z' to "z"
    )

    fun containsEnglishText(text: String): Boolean = ASCII_ALNUM_REGEX.containsMatchIn(text)

    fun loadSingleCodepointVocab(tokensFile: File): Set<Int> {
        if (!tokensFile.exists() || !tokensFile.isFile) return emptySet()
        val result = HashSet<Int>(256)
        runCatching {
            tokensFile.forEachLine(Charsets.UTF_8) { rawLine ->
                if (rawLine.isBlank()) {
                    // Handle space token lines like "  16"
                    val trimmed = rawLine.trim()
                    if (trimmed.toIntOrNull() != null && rawLine.startsWith(" ")) {
                        result.add(' '.code)
                    }
                    return@forEachLine
                }
                val parts = rawLine.trim().split(Regex("\\s+"))
                if (parts.size == 1 && rawLine.startsWith(" ") && parts[0].toIntOrNull() != null) {
                    result.add(' '.code)
                } else if (parts.size >= 2) {
                    val sym = parts[0]
                    if (sym.codePointCount(0, sym.length) == 1) {
                        result.add(sym.codePointAt(0))
                    }
                }
            }
        }
        return result
    }

    fun textToIpa(text: String): String {
        val folded = text
            .replace('’', '\'')
            .replace('‘', '\'')
            .replace('，', ',')
            .replace('。', '.')
            .replace('！', '!')
            .replace('？', '?')
            .replace('；', ';')
            .replace('：', ':')
            .trim()
        if (folded.isEmpty()) return ""

        val out = StringBuilder()
        val matches = TOKEN_REGEX.findAll(folded)
        for (m in matches) {
            val tok = m.value
            val punct = PUNCT_MAP[tok]
            if (punct != null) {
                out.append(punct)
                continue
            }
            if (out.isNotEmpty() && out.last() != ' ') {
                out.append(' ')
            }
            val lower = tok.lowercase()
            val ipa = if (lower.all { it.isDigit() }) {
                numberToIpa(lower)
            } else {
                COMMON_WORDS_IPA[lower] ?: ruleBasedWordToIpa(lower)
            }
            out.append(ipa)
        }
        return out.toString().trim()
    }

    fun textToCodepoints(text: String, validCodepoints: Set<Int>): IntArray {
        val ipa = textToIpa(text)
        if (ipa.isEmpty()) return IntArray(0)

        val useLigatureTsh = validCodepoints.contains(0x02A7) // ʧ
        val useLigatureDzh = validCodepoints.contains(0x02A4) // ʤ
        val useScriptG = validCodepoints.contains(0x0261)     // ɡ

        val list = ArrayList<Int>(ipa.length)
        var i = 0
        while (i < ipa.length) {
            if (useLigatureTsh && ipa.startsWith("tʃ", i)) {
                list.add(0x02A7)
                i += 2
                continue
            }
            if (useLigatureDzh && ipa.startsWith("dʒ", i)) {
                list.add(0x02A4)
                i += 2
                continue
            }
            var cp = ipa.codePointAt(i)
            i += Character.charCount(cp)
            if (useScriptG && cp == 'g'.code) cp = 0x0261
            if (validCodepoints.isEmpty() || validCodepoints.contains(cp)) {
                list.add(cp)
            }
        }
        return list.toIntArray()
    }

    private fun numberToIpa(digits: String): String {
        NUMBER_WORDS[digits]?.let { word ->
            return COMMON_WORDS_IPA[word] ?: ruleBasedWordToIpa(word)
        }
        val num = digits.toIntOrNull()
        if (num != null && num in 21..99) {
            val tens = ((num / 10) * 10).toString()
            val ones = (num % 10).toString()
            val tWord = NUMBER_WORDS[tens]
            val oWord = NUMBER_WORDS[ones]
            if (tWord != null && oWord != null) {
                return "${COMMON_WORDS_IPA[tWord]} ${COMMON_WORDS_IPA[oWord]}"
            }
        }
        return digits.mapNotNull { ch ->
            NUMBER_WORDS[ch.toString()]?.let { COMMON_WORDS_IPA[it] }
        }.joinToString(" ")
    }

    private fun ruleBasedWordToIpa(word: String): String {
        val sb = StringBuilder(word.length * 2)
        val clean = if (word.length > 3 && word.endsWith('e') &&
            word[word.length - 2] !in "aeiouy" &&
            !word.endsWith("le")
        ) {
            word.dropLast(1)
        } else {
            word
        }
        var i = 0
        while (i < clean.length) {
            if (clean[i] == '\'') {
                i++
                continue
            }
            // Skip consecutive identical consonants
            if (i + 1 < clean.length && clean[i] == clean[i + 1] && clean[i] !in "aeiouy") {
                i++
                continue
            }
            val matched = G2P_RULES.firstOrNull { clean.startsWith(it.first, i) }
            if (matched != null) {
                sb.append(matched.second)
                i += matched.first.length
            } else {
                val c = clean[i++]
                SINGLE_LETTER_IPA[c]?.let { sb.append(it) }
            }
        }
        return sb.toString()
    }
}
