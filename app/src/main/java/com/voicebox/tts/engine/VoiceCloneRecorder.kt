package com.voicebox.tts.engine

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

class VoiceCloneRecorder(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var recordJob: Job? = null
    @Volatile private var recording = false

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    val referenceDir: File
        get() = File(context.filesDir, "voice_refs").apply { mkdirs() }

    @SuppressLint("MissingPermission")
    fun startRecording(
        maxDurationMs: Long = 5000L,
        onSaved: (File) -> Unit,
        onError: (String) -> Unit
    ) {
        if (recording) return
        recording = true
        _isRecording.value = true

        recordJob = scope.launch {
            val sampleRate = 16000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
            }.getOrElse {
                recording = false
                _isRecording.value = false
                onError("无法初始化麦克风录音，请检查权限")
                return@launch
            }

            val pcmOut = ByteArrayOutputStream()
            val start = System.currentTimeMillis()
            try {
                recorder.startRecording()
                val buf = ByteArray(minBuf)
                while (recording && (System.currentTimeMillis() - start) < maxDurationMs) {
                    val read = recorder.read(buf, 0, buf.size)
                    if (read > 0) pcmOut.write(buf, 0, read)
                }
            } catch (t: Throwable) {
                onError("录音中断: ${t.message}")
            } finally {
                recording = false
                _isRecording.value = false
                runCatching { recorder.stop(); recorder.release() }
            }

            val pcmBytes = pcmOut.toByteArray()
            if (pcmBytes.size > 1600) {
                val outFile = File(referenceDir, "ref_recorded.wav")
                outFile.writeBytes(WavEncoder.encodePcm16Wav(pcmBytes, sampleRate))
                onSaved(outFile)
            } else {
                onError("录音时间过短，请至少录制 1 秒清晰人声")
            }
        }
    }

    fun stopRecording() {
        recording = false
    }

    suspend fun importReferenceUri(uri: Uri): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dest = File(referenceDir, "ref_imported_${System.currentTimeMillis()}.wav")
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            } ?: error("无法读取所选音频文件")
            dest
        }
    }
}
