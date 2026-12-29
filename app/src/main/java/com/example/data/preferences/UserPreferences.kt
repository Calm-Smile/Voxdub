package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "voxdub_settings")

data class UserSettings(
    val darkTheme: Boolean = true,
    val appLanguage: String = "en", // "en" or "ar" (full RTL Arabic UI)
    val preserveArabicHarakat: Boolean = true,
    val offlineVoicesOnly: Boolean = true,
    val duckOriginalAudio: Boolean = true,
    val duckVolumePercent: Int = 18,
    val fitSpeechRateToCue: Boolean = true,
    val showSubtitlesOverlay: Boolean = false,
    val subtitleFontSizeSp: Float = 20f,
    val subtitleTextColorHex: String = "#FFFFFF",
    val subtitleBgColorHex: String = "#0B0F15",
    val subtitleBgOpacity: Float = 0.78f,
    val subtitleOffsetMs: Int = 0, // negative = earlier, positive = later (-60000..+60000ms)
    val videoScaleMode: String = "fit", // "fit", "crop", "stretch"
    val ocrIntervalMs: Int = 900,
    val ocrCropTopFraction: Float = 0.72f,
    val ocrCropBottomFraction: Float = 0.96f,
    val ocrScript: String = "auto", // "auto", "en", "ja", "ar"
    val translateSourceLang: String = "en",
    val translateTargetLang: String = "ar",
    val autoTranslateSubtitles: Boolean = true,
)

class UserPreferencesRepository(private val context: Context) {
    private object Keys {
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val APP_LANGUAGE = stringPreferencesKey("app_language")
        val PRESERVE_HARAKAT = booleanPreferencesKey("preserve_harakat")
        val OFFLINE_ONLY = booleanPreferencesKey("offline_voices_only")
        val DUCK_AUDIO = booleanPreferencesKey("duck_original_audio")
        val DUCK_VOLUME = intPreferencesKey("duck_volume_percent")
        val FIT_RATE = booleanPreferencesKey("fit_speech_rate_to_cue")
        val SHOW_OVERLAY = booleanPreferencesKey("show_subtitles_overlay")
        val SUBTITLE_FONT_SIZE = floatPreferencesKey("subtitle_font_size_sp")
        val SUBTITLE_TEXT_COLOR = stringPreferencesKey("subtitle_text_color_hex")
        val SUBTITLE_BG_COLOR = stringPreferencesKey("subtitle_bg_color_hex")
        val SUBTITLE_BG_OPACITY = floatPreferencesKey("subtitle_bg_opacity")
        val SUBTITLE_OFFSET_MS = intPreferencesKey("subtitle_offset_ms")
        val VIDEO_SCALE_MODE = stringPreferencesKey("video_scale_mode")
        val OCR_INTERVAL = intPreferencesKey("ocr_interval_ms")
        val OCR_TOP = floatPreferencesKey("ocr_crop_top")
        val OCR_BOTTOM = floatPreferencesKey("ocr_crop_bottom")
        val OCR_SCRIPT = stringPreferencesKey("ocr_script")
        val SRC_LANG = stringPreferencesKey("translate_source_lang")
        val TGT_LANG = stringPreferencesKey("translate_target_lang")
        val AUTO_TRANSLATE_SUBS = booleanPreferencesKey("auto_translate_subtitles")
    }

    private fun readSettings(prefs: Preferences): UserSettings = UserSettings(
        darkTheme = prefs[Keys.DARK_THEME] ?: true,
        appLanguage = prefs[Keys.APP_LANGUAGE] ?: "en",
        preserveArabicHarakat = prefs[Keys.PRESERVE_HARAKAT] ?: true,
        offlineVoicesOnly = prefs[Keys.OFFLINE_ONLY] ?: true,
        duckOriginalAudio = prefs[Keys.DUCK_AUDIO] ?: true,
        duckVolumePercent = prefs[Keys.DUCK_VOLUME] ?: 18,
        fitSpeechRateToCue = prefs[Keys.FIT_RATE] ?: true,
        showSubtitlesOverlay = prefs[Keys.SHOW_OVERLAY] ?: false,
        subtitleFontSizeSp = (prefs[Keys.SUBTITLE_FONT_SIZE] ?: 20f).coerceIn(14f, 36f),
        subtitleTextColorHex = prefs[Keys.SUBTITLE_TEXT_COLOR] ?: "#FFFFFF",
        subtitleBgColorHex = prefs[Keys.SUBTITLE_BG_COLOR] ?: "#0B0F15",
        subtitleBgOpacity = (prefs[Keys.SUBTITLE_BG_OPACITY] ?: 0.78f).coerceIn(0f, 1f),
        subtitleOffsetMs = (prefs[Keys.SUBTITLE_OFFSET_MS] ?: 0).coerceIn(-60_000, 60_000),
        videoScaleMode = prefs[Keys.VIDEO_SCALE_MODE] ?: "fit",
        ocrIntervalMs = prefs[Keys.OCR_INTERVAL] ?: 900,
        ocrCropTopFraction = prefs[Keys.OCR_TOP] ?: 0.72f,
        ocrCropBottomFraction = prefs[Keys.OCR_BOTTOM] ?: 0.96f,
        ocrScript = prefs[Keys.OCR_SCRIPT] ?: "auto",
        translateSourceLang = prefs[Keys.SRC_LANG] ?: "en",
        translateTargetLang = prefs[Keys.TGT_LANG] ?: "ar",
        autoTranslateSubtitles = prefs[Keys.AUTO_TRANSLATE_SUBS] ?: true,
    )

    val settingsFlow: Flow<UserSettings> = context.dataStore.data.map { prefs ->
        readSettings(prefs)
    }

    suspend fun update(transform: (UserSettings) -> UserSettings) {
        context.dataStore.edit { prefs ->
            val updated = transform(readSettings(prefs))
            prefs[Keys.DARK_THEME] = updated.darkTheme
            prefs[Keys.APP_LANGUAGE] = updated.appLanguage
            prefs[Keys.PRESERVE_HARAKAT] = updated.preserveArabicHarakat
            prefs[Keys.OFFLINE_ONLY] = updated.offlineVoicesOnly
            prefs[Keys.DUCK_AUDIO] = updated.duckOriginalAudio
            prefs[Keys.DUCK_VOLUME] = updated.duckVolumePercent.coerceIn(0, 100)
            prefs[Keys.FIT_RATE] = updated.fitSpeechRateToCue
            prefs[Keys.SHOW_OVERLAY] = updated.showSubtitlesOverlay
            prefs[Keys.SUBTITLE_FONT_SIZE] = updated.subtitleFontSizeSp.coerceIn(14f, 36f)
            prefs[Keys.SUBTITLE_TEXT_COLOR] = updated.subtitleTextColorHex
            prefs[Keys.SUBTITLE_BG_COLOR] = updated.subtitleBgColorHex
            prefs[Keys.SUBTITLE_BG_OPACITY] = updated.subtitleBgOpacity.coerceIn(0f, 1f)
            prefs[Keys.SUBTITLE_OFFSET_MS] = updated.subtitleOffsetMs.coerceIn(-60_000, 60_000)
            prefs[Keys.VIDEO_SCALE_MODE] = updated.videoScaleMode
            prefs[Keys.OCR_INTERVAL] = updated.ocrIntervalMs.coerceIn(400, 3000)
            prefs[Keys.OCR_TOP] = updated.ocrCropTopFraction.coerceIn(0.10f, 0.90f)
            prefs[Keys.OCR_BOTTOM] = updated.ocrCropBottomFraction.coerceIn(0.25f, 1.0f)
            prefs[Keys.OCR_SCRIPT] = updated.ocrScript
            prefs[Keys.SRC_LANG] = updated.translateSourceLang
            prefs[Keys.TGT_LANG] = updated.translateTargetLang
            prefs[Keys.AUTO_TRANSLATE_SUBS] = updated.autoTranslateSubtitles
        }
    }
}
