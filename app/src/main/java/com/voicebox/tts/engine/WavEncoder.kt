package com.voicebox.tts.engine

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

object WavEncoder {

    fun floatToPcm16Bytes(samples: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) {
            val clamped = s.coerceIn(-1.0f, 1.0f)
            val pcm = (clamped * 32767.0f).roundToInt().toShort()
            buffer.putShort(pcm)
        }
        return buffer.array()
    }

    fun encodeWav(samples: FloatArray, sampleRate: Int, channels: Int = 1): ByteArray {
        val pcmData = floatToPcm16Bytes(samples)
        return encodePcm16Wav(pcmData, sampleRate, channels)
    }

    fun encodePcm16Wav(pcmData: ByteArray, sampleRate: Int, channels: Int = 1): ByteArray {
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val dataSize = pcmData.size
        val chunkSize = 36 + dataSize

        val out = ByteArrayOutputStream(44 + dataSize)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(chunkSize)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16) // PCM subchunk size
        header.putShort(1.toShort()) // AudioFormat PCM = 1
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort(blockAlign.toShort())
        header.putShort(bitsPerSample.toShort())
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize)
        out.write(header.array())
        out.write(pcmData)
        return out.toByteArray()
    }

    fun computeWaveformPeaks(samples: FloatArray, barCount: Int = 20): List<Float> {
        if (samples.isEmpty() || barCount <= 0) return List(barCount.coerceAtLeast(1)) { 0.25f }
        val step = max(1, samples.size / barCount)
        val raw = MutableList(barCount) { idx ->
            val start = idx * step
            val end = ((idx + 1) * step).coerceAtMost(samples.size)
            var peak = 0f
            for (i in start until end) {
                val a = abs(samples[i])
                if (a > peak) peak = a
            }
            peak
        }
        val maxPeak = raw.maxOrNull()?.takeIf { it > 0.001f } ?: 1f
        return raw.map { (it / maxPeak).coerceIn(0.18f, 1.0f) }
    }

    fun writeWavFile(file: File, samples: FloatArray, sampleRate: Int): File {
        file.parentFile?.mkdirs()
        file.writeBytes(encodeWav(samples, sampleRate))
        return file
    }

    fun formatDuration(durationMs: Long): String {
        val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds)
    }
}
