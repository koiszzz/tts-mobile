package com.voicebox.tts

import android.app.Application

class VoiceBoxApplication : Application() {
    lateinit var container: VoiceBoxContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = VoiceBoxContainer(this)
    }
}
