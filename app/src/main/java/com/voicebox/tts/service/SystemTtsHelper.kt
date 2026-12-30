package com.voicebox.tts.service

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.speech.tts.TextToSpeech
import java.util.Locale

class SystemTtsHelper(private val context: Context) {

    private var testTts: TextToSpeech? = null

    fun isVoiceBoxDefaultEngine(): Boolean {
        val currentDefault = runCatching {
            Settings.Secure.getString(context.contentResolver, "tts_default_synth")
        }.getOrNull()
        return currentDefault == context.packageName
    }

    fun getCurrentDefaultEnginePackage(): String {
        return runCatching {
            Settings.Secure.getString(context.contentResolver, "tts_default_synth")
        }.getOrNull().orEmpty()
    }

    fun openSystemTtsSettings() {
        val intent = Intent("com.android.settings.TTS_SETTINGS").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.getOrElse {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
        }
    }

    fun testSystemSpeech(
        sampleText: String = "你好，声匣系统语音通道已连接成功，所有支持朗读的应用均可直接调用。",
        onResult: (ok: Boolean, message: String) -> Unit
    ) {
        release()
        testTts = TextToSpeech(context, { status ->
            if (status == TextToSpeech.SUCCESS) {
                val engine = testTts
                engine?.language = Locale.SIMPLIFIED_CHINESE
                val speakCode = engine?.speak(sampleText, TextToSpeech.QUEUE_FLUSH, null, "voicebox_test")
                if (speakCode == TextToSpeech.SUCCESS) {
                    onResult(true, "已向系统 TTS 通道发送测试语音")
                } else {
                    onResult(false, "系统 TTS 调用失败，请确认已下载本地模型")
                }
            } else {
                onResult(false, "初始化系统 TTS 失败，请先在系统设置中勾选「声匣 TTS」")
            }
        }, context.packageName)
    }

    fun release() {
        runCatching {
            testTts?.stop()
            testTts?.shutdown()
        }
        testTts = null
    }
}
