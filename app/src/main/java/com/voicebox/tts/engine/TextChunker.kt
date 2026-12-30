package com.voicebox.tts.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

object TextChunker {

    private val SENTENCE_DELIMITERS = setOf('。', '！', '？', '；', '!', '?', ';', '\n', '…')
    private val CLAUSE_DELIMITERS = setOf('，', ',', '、', '：', ':')

    fun splitForStreaming(text: String, maxCharsPerChunk: Int = 80): List<String> {
        val normalized = text.trim()
        if (normalized.isEmpty()) return emptyList()
        if (normalized.length <= maxCharsPerChunk) return listOf(normalized)

        val chunks = mutableListOf<String>()
        val current = StringBuilder()

        for (ch in normalized) {
            current.append(ch)
            val atDelimiter = ch in SENTENCE_DELIMITERS
            val softBreak = (ch == '，' || ch == ',' || ch == ' ') && current.length >= (maxCharsPerChunk * 0.75).toInt()
            val hardBreak = current.length >= maxCharsPerChunk

            if (atDelimiter || softBreak || hardBreak) {
                val piece = current.toString().trim()
                if (piece.isNotEmpty()) chunks += piece
                current.clear()
            }
        }
        val tail = current.toString().trim()
        if (tail.isNotEmpty()) chunks += tail
        return chunks
    }

    /**
     * Asymmetric fast-start chunking for novel reading:
     * - First chunk breaks eagerly on the first clause/sentence (>= 8 chars, capped at `firstChunkMaxChars`)
     *   to minimize Time-To-First-Audio.
     * - Following chunks keep natural sentence lengths (`nextChunkMaxChars`) for smooth prosody.
     */
    fun splitForFastStartStreaming(
        text: String,
        firstChunkMaxChars: Int = 28,
        nextChunkMaxChars: Int = 75
    ): List<String> {
        val normalized = text.trim()
        if (normalized.isEmpty()) return emptyList()
        if (normalized.length <= firstChunkMaxChars) return listOf(normalized)

        val chunks = mutableListOf<String>()
        val current = StringBuilder()

        for (ch in normalized) {
            current.append(ch)
            val isFirst = chunks.isEmpty()
            val limit = if (isFirst) firstChunkMaxChars else nextChunkMaxChars
            val atSentence = ch in SENTENCE_DELIMITERS
            val atClause = ch in CLAUSE_DELIMITERS &&
                ((isFirst && current.length >= 8) || (!isFirst && current.length >= (limit * 0.65).toInt()))
            val atSpace = ch == ' ' && current.length >= (limit * 0.8).toInt()
            val hardBreak = current.length >= limit

            if (atSentence || atClause || atSpace || hardBreak) {
                val piece = current.toString().trim()
                if (piece.isNotEmpty()) chunks += piece
                current.clear()
            }
        }
        val tail = current.toString().trim()
        if (tail.isNotEmpty()) chunks += tail
        return chunks
    }

    /**
     * Bounded producer-consumer prefetch pipeline:
     * Synthesizes up to `bufferCapacity` chunks ahead while the consumer plays/streams concurrently,
     * eliminating inter-segment gaps during novel reading.
     */
    suspend fun <T> runPrefetchPipeline(
        chunks: List<String>,
        bufferCapacity: Int = 4,
        producer: suspend (chunk: String, index: Int) -> T,
        consumer: suspend (item: T, index: Int) -> Boolean
    ) = coroutineScope {
        if (chunks.isEmpty()) return@coroutineScope
        val channel = Channel<Pair<Int, T>>(capacity = bufferCapacity.coerceAtLeast(1))
        val producerJob = launch(Dispatchers.Default) {
            try {
                for ((idx, chunk) in chunks.withIndex()) {
                    val produced = producer(chunk, idx)
                    channel.send(idx to produced)
                }
            } finally {
                channel.close()
            }
        }
        try {
            for ((idx, item) in channel) {
                val keepGoing = consumer(item, idx)
                if (!keepGoing) {
                    producerJob.cancel()
                    break
                }
            }
        } finally {
            producerJob.cancel()
        }
    }

    fun detectLanguageGroup(text: String): String {
        val sample = text.trim()
        if (sample.isEmpty()) return "zh"
        var cjkCount = 0
        var latinCount = 0
        var otherCount = 0
        for (ch in sample) {
            when {
                ch.code in 0x4E00..0x9FFF || ch.code in 0x3400..0x4DBF -> cjkCount++
                ch in 'a'..'z' || ch in 'A'..'Z' -> latinCount++
                ch.isLetter() -> otherCount++
            }
        }
        return when {
            cjkCount > 0 && cjkCount * 2 >= latinCount -> "zh"
            latinCount > 0 && otherCount == 0 -> "en"
            otherCount > 0 -> "other"
            else -> "zh"
        }
    }
}
