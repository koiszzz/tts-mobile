package com.voicebox.tts.service

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import com.voicebox.tts.MainActivity
import com.voicebox.tts.VoiceBoxApplication

class CheckVoiceDataActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as VoiceBoxApplication
        val hasInstalled = app.container.hubRepository.installedModels.value.isNotEmpty()
        val available = ArrayList(listOf("zho-CHN", "eng-USA", "jpn-JPN", "kor-KOR"))
        val unavailable = ArrayList<String>()

        val resultIntent = Intent().apply {
            putStringArrayListExtra(TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES, if (hasInstalled) available else arrayListOf("zho-CHN", "eng-USA"))
            putStringArrayListExtra(TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES, unavailable)
        }
        setResult(TextToSpeech.Engine.CHECK_VOICE_DATA_PASS, resultIntent)
        finish()
    }
}

class InstallVoiceDataActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                putExtra("navigate_to", "models")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        )
        finish()
    }
}

class GetSampleTextActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val lang = intent?.getStringExtra("language").orEmpty().lowercase()
        val sample = if (lang.startsWith("en")) {
            "Hello! This is VoiceBox TTS running completely offline on your phone."
        } else {
            "你好，欢迎使用声匣 TTS。当前语音正在手机本地离线合成。"
        }
        val resultIntent = Intent().apply {
            putExtra(TextToSpeech.Engine.EXTRA_SAMPLE_TEXT, sample)
        }
        setResult(RESULT_OK, resultIntent)
        finish()
    }
}
