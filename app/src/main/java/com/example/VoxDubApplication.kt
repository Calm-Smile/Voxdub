package com.example

import android.app.Application
import com.example.data.db.VoxDubDatabase
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.VoxDubRepository
import com.example.engine.audio.AudioPitchProfiler
import com.example.engine.audio.TtsDubEngine
import com.example.engine.audio.VideoAudioExtractor
import com.example.engine.ai.GeminiMediaEngine
import com.example.engine.ocr.HardcodedSubtitleReader
import com.example.engine.ocr.VideoSubtitleScanner
import com.example.engine.translate.OfflineVoiceTranslator

class AppContainer(application: Application) {
    val database by lazy { VoxDubDatabase.getInstance(application) }
    val preferences by lazy { UserPreferencesRepository(application) }
    val pitchProfiler by lazy { AudioPitchProfiler(application) }
    val videoAudioExtractor by lazy { VideoAudioExtractor(application, pitchProfiler) }
    val repository by lazy { VoxDubRepository(application, database.dao(), pitchProfiler) }
    val ttsEngine by lazy { TtsDubEngine(application) }
    val ocrReader by lazy { HardcodedSubtitleReader() }
    val videoSubtitleScanner by lazy { VideoSubtitleScanner(application) }
    val geminiMediaEngine by lazy { GeminiMediaEngine(application) }
    val voiceTranslator by lazy { OfflineVoiceTranslator(application) }
}

class VoxDubApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
