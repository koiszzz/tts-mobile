package com.voicebox.tts.engine

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class PlaybackUiState(
    val isPlaying: Boolean = false,
    val progress: Float = 0f,
    val durationMs: Long = 0L,
    val waveformPeaks: List<Float> = listOf(
        0.35f, 0.72f, 0.48f, 0.90f, 0.60f, 1.0f, 0.52f, 0.76f,
        0.38f, 0.64f, 0.88f, 0.45f, 0.74f, 0.36f, 0.62f, 0.50f
    ),
    val hasAudio: Boolean = false
)

class AudioPlaybackController {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var playJob: Job? = null
    private var audioTrack: AudioTrack? = null
    private var lastAudio: SynthesizedAudio? = null

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    fun getLastAudio(): SynthesizedAudio? = lastAudio

    fun play(audio: SynthesizedAudio) {
        stop()
        lastAudio = audio
        val peaks = WavEncoder.computeWaveformPeaks(audio.samples, barCount = 16)
        _state.value = PlaybackUiState(
            isPlaying = true,
            progress = 0f,
            durationMs = audio.durationMs,
            waveformPeaks = peaks,
            hasAudio = audio.samples.isNotEmpty()
        )

        playJob = scope.launch {
            val track = createTrack(audio.sampleRate)
            audioTrack = track
            try {
                track.play()
                val pcm = WavEncoder.floatToPcm16Bytes(audio.samples)
                writePcm(track, pcm) { p ->
                    _state.value = _state.value.copy(progress = p, isPlaying = true)
                }
            } finally {
                runCatching { track.stop(); track.release() }
                audioTrack = null
                _state.value = _state.value.copy(isPlaying = false, progress = 1f)
            }
        }
    }

    /**
     * Streams long novel text using a single AudioTrack + bounded producer-consumer prefetch queue (capacity 4).
     * Playback begins immediately after chunk #0 finishes while chunks #1..#4 are synthesized ahead of time.
     */
    fun playStreaming(
        chunks: List<String>,
        synthesizeChunk: suspend (chunk: String) -> Result<SynthesizedAudio>,
        onFirstAudioReady: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        stop()
        if (chunks.isEmpty()) return
        _state.value = _state.value.copy(isPlaying = true, progress = 0f, hasAudio = false)

        playJob = scope.launch {
            var track: AudioTrack? = null
            var activeRate = 0
            val collected = mutableListOf<FloatArray>()
            var totalDurationMs = 0L
            var firstReady = false
            var errorReported = false

            try {
                TextChunker.runPrefetchPipeline(
                    chunks = chunks,
                    bufferCapacity = 4,
                    producer = { chunk, _ -> synthesizeChunk(chunk) },
                    consumer = { result, index ->
                        val audio = result.getOrElse { err ->
                            errorReported = true
                            onError(err.message ?: "合成失败")
                            return@runPrefetchPipeline false
                        }
                        if (audio.samples.isEmpty()) return@runPrefetchPipeline true
                        collected += audio.samples
                        totalDurationMs += audio.durationMs

                        if (!firstReady) {
                            firstReady = true
                            onFirstAudioReady()
                        }
                        if (track == null || activeRate != audio.sampleRate) {
                            runCatching { track?.stop(); track?.release() }
                            activeRate = audio.sampleRate
                            track = createTrack(activeRate).also { it.play() }
                            audioTrack = track
                        }

                        val peaks = WavEncoder.computeWaveformPeaks(audio.samples, barCount = 16)
                        val chunkProgressBase = index.toFloat() / chunks.size.toFloat()
                        val chunkSpan = 1f / chunks.size.toFloat()
                        _state.value = PlaybackUiState(
                            isPlaying = true,
                            progress = chunkProgressBase,
                            durationMs = totalDurationMs,
                            waveformPeaks = peaks,
                            hasAudio = true
                        )

                        val pcm = WavEncoder.floatToPcm16Bytes(audio.samples)
                        writePcm(track!!, pcm) { p ->
                            _state.value = _state.value.copy(
                                progress = (chunkProgressBase + p * chunkSpan).coerceIn(0f, 1f),
                                isPlaying = true
                            )
                        }
                        true
                    }
                )
                if (collected.isNotEmpty() && activeRate > 0) {
                    val total = collected.sumOf { it.size }
                    val merged = FloatArray(total)
                    var pos = 0
                    for (arr in collected) {
                        System.arraycopy(arr, 0, merged, pos, arr.size)
                        pos += arr.size
                    }
                    lastAudio = SynthesizedAudio(merged, activeRate)
                    _state.value = _state.value.copy(
                        durationMs = lastAudio!!.durationMs,
                        waveformPeaks = WavEncoder.computeWaveformPeaks(merged, barCount = 16),
                        hasAudio = true
                    )
                } else if (!errorReported) {
                    onError("模型未生成有效音频，请检查输入语言是否与模型匹配或切换其他模型")
                }
            } finally {
                if (!firstReady) onFirstAudioReady()
                runCatching { track?.stop(); track?.release() }
                audioTrack = null
                _state.value = _state.value.copy(isPlaying = false, progress = if (collected.isNotEmpty()) 1f else 0f)
            }
        }
    }

    fun togglePlayPause() {
        if (_state.value.isPlaying) {
            stop()
        } else {
            lastAudio?.let { play(it) }
        }
    }

    fun stop() {
        playJob?.cancel()
        playJob = null
        runCatching { audioTrack?.pause(); audioTrack?.flush(); audioTrack?.stop(); audioTrack?.release() }
        audioTrack = null
        _state.value = _state.value.copy(isPlaying = false)
    }

    private fun createTrack(sampleRate: Int): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private fun writePcm(track: AudioTrack, pcm: ByteArray, onProgress: (Float) -> Unit) {
        val chunkSize = 4096
        var offset = 0
        while (offset < pcm.size) {
            val count = chunkSize.coerceAtMost(pcm.size - offset)
            val written = track.write(pcm, offset, count)
            if (written <= 0) break
            offset += written
            onProgress((offset.toFloat() / pcm.size.toFloat()).coerceIn(0f, 1f))
        }
    }
}
