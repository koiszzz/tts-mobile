package com.voicebox.tts

import com.voicebox.tts.engine.TextChunker
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingPrefetchPipelineTest {

    @Test
    fun fastStartChunkingKeepsFirstChunkShortForLowTtfa() {
        val novel = "推开沉重的木门，清晨的微风带着松针与泥土的清香扑面而来。远处的山谷还笼罩在一层薄薄的晨雾之中，阳光透过树梢洒下斑驳的金色光影，整座林间小屋仿佛在静静呼吸。"
        val chunks = TextChunker.splitForFastStartStreaming(novel, firstChunkMaxChars = 28, nextChunkMaxChars = 75)
        assertTrue("Expected multiple chunks", chunks.size >= 2)
        assertTrue("First chunk should be <= 28 chars, got ${chunks.first().length}: ${chunks.first()}", chunks.first().length <= 28)
        assertEquals(novel, chunks.joinToString(""))
    }

    @Test
    fun prefetchPipelineProducesNextChunksAheadOfConsumer() = runTest {
        val inputs = listOf("第一段", "第二段", "第三段", "第四段")
        val events = mutableListOf<String>()

        TextChunker.runPrefetchPipeline(
            chunks = inputs,
            bufferCapacity = 3,
            producer = { chunk, idx ->
                delay(10)
                events += "P$idx"
                "audio:$chunk"
            },
            consumer = { item, idx ->
                events += "C$idx"
                assertEquals("audio:${inputs[idx]}", item)
                delay(35)
                true
            }
        )

        // Producer should have prefetched ahead before consumer finished everything
        val firstConsume = events.indexOf("C0")
        val secondProduce = events.indexOf("P1")
        val lastConsume = events.indexOf("C3")
        assertTrue("Expected producer prefetching ahead: $events", firstConsume >= 0 && secondProduce < lastConsume)
        assertEquals(4, events.count { it.startsWith("C") })
    }
}
