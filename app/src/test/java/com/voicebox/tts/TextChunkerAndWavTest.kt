package com.voicebox.tts

import com.voicebox.tts.engine.TextChunker
import com.voicebox.tts.engine.WavEncoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class TextChunkerAndWavTest {

    @Test
    fun splitsLongChineseTextWithoutLosingContent() {
        val text = "欢迎使用声匣。这是一个运行在手机端侧的离线语音合成引擎，支持分句流式合成以降低首字延迟！同时还支持局域网内共享服务。"
        val chunks = TextChunker.splitForStreaming(text, maxCharsPerChunk = 25)
        assertTrue("Should split into multiple chunks", chunks.size >= 3)
        assertEquals(text, chunks.joinToString(""))
    }

    @Test
    fun detectsLanguageGroupAccurately() {
        assertEquals("zh", TextChunker.detectLanguageGroup("你好，欢迎使用声匣 TTS"))
        assertEquals("en", TextChunker.detectLanguageGroup("Hello, this is offline mobile speech synthesis!"))
    }

    @Test
    fun encodesValid44ByteRiffWaveHeader() {
        val samples = FloatArray(2400) { i -> kotlin.math.sin(i * 0.05).toFloat() * 0.5f }
        val wav = WavEncoder.encodeWav(samples, sampleRate = 24000, channels = 1)
        assertEquals(44 + samples.size * 2, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))

        val bb = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(36 + samples.size * 2, bb.getInt(4))
        assertEquals(24000, bb.getInt(24))
        assertEquals(samples.size * 2, bb.getInt(40))
    }

    @Test
    fun computesNormalizedWaveformPeaks() {
        val peaks = WavEncoder.computeWaveformPeaks(FloatArray(160) { 0.8f }, barCount = 16)
        assertEquals(16, peaks.size)
        assertTrue(peaks.all { it in 0.18f..1.0f })
    }
}
