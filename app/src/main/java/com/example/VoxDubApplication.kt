package com.example

import android.app.Application
import com.example.data.db.VoxDubDatabase
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.VoxDubRepository
import com.example.engine.audio.AudioPitchProfiler
import com.example.engine.audio.TtsDubEngine
import com.example.engine.ocr.HardcodedSubtitleReader
import com.example.engine.translate.OfflineVoiceTranslator

class AppContainer(application: Application) {
    val database = VoxDubDatabase.getInstance(application)
    val preferences = UserPreferencesRepository(application)
    val pitchProfiler = AudioPitchProfiler(application)
    val repository = VoxDubRepository(application, database.dao(), pitchProfiler)
    val ttsEngine = TtsDubEngine(application)
    val ocrReader = HardcodedSubtitleReader()
    val voiceTranslator = OfflineVoiceTranslator(application)
}

class VoxDubApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
