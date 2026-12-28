package com.example.ui.screens

import android.content.Intent
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.SettingsVoice
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.preferences.UserSettings
import com.example.engine.translate.SUPPORTED_TRANSLATION_LANGUAGES
import com.example.ui.VoxDubUiState
import com.example.ui.components.SubtitleStyleControls
import com.example.ui.i18n.LocalAppStrings

@Composable
fun SettingsScreen(
    state: VoxDubUiState,
    onUpdateSettings: ((UserSettings) -> UserSettings) -> Unit,
    onDownloadLanguagePack: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val s = LocalAppStrings.current
    val settings = state.settings

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 760.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Text(s.settingsTitle, style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onBackground)
            }

            // Interface Language (English LTR / Arabic RTL)
            item {
                SettingsGroupCard(title = s.uiLanguageGroup, icon = {
                    Icon(Icons.Rounded.Language, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }) {
                    Text(s.uiLanguageSubtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = settings.appLanguage != "ar",
                            onClick = { onUpdateSettings { it.copy(appLanguage = "en") } },
                            shape = SegmentedButtonDefaults.itemShape(0, 2),
                            modifier = Modifier.testTag("ui_lang_en_button"),
                        ) { Text("English (LTR)") }
                        SegmentedButton(
                            selected = settings.appLanguage == "ar",
                            onClick = { onUpdateSettings { it.copy(appLanguage = "ar") } },
                            shape = SegmentedButtonDefaults.itemShape(1, 2),
                            modifier = Modifier.testTag("ui_lang_ar_button"),
                        ) { Text("العربية (RTL)") }
                    }
                }
            }

            // EN / JA -> AR Translation Packs (Prioritized!)
            item {
                SettingsGroupCard(title = s.translationPacksGroup, icon = {
                    Icon(Icons.Rounded.Translate, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }) {
                    Text(s.quickPairsLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = settings.translateSourceLang == "en" && settings.translateTargetLang == "ar",
                            onClick = { onUpdateSettings { it.copy(translateSourceLang = "en", translateTargetLang = "ar", autoTranslateSubtitles = true) } },
                            label = { Text("EN → AR", maxLines = 1) },
                        )
                        FilterChip(
                            selected = settings.translateSourceLang == "ja" && settings.translateTargetLang == "ar",
                            onClick = { onUpdateSettings { it.copy(translateSourceLang = "ja", translateTargetLang = "ar", autoTranslateSubtitles = true, ocrScript = "ja") } },
                            label = { Text("JA → AR", maxLines = 1) },
                        )
                        FilterChip(
                            selected = settings.translateSourceLang == "ar" && settings.translateTargetLang == "ar",
                            onClick = { onUpdateSettings { it.copy(translateSourceLang = "ar", translateTargetLang = "ar") } },
                            label = { Text(s.directDubPair, maxLines = 1) },
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        LanguageSelectorButton(s.sourceLabel, settings.translateSourceLang, { code -> onUpdateSettings { it.copy(translateSourceLang = code) } }, Modifier.weight(1f))
                        LanguageSelectorButton(s.targetLabel, settings.translateTargetLang, { code -> onUpdateSettings { it.copy(translateTargetLang = code) } }, Modifier.weight(1f))
                    }
                    val sameLang = settings.translateSourceLang.equals(settings.translateTargetLang, ignoreCase = true)
                    if (sameLang) {
                        Text(s.sameLangNote, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                    }
                    SwitchRow(
                        title = s.translateSubsTitle,
                        subtitle = s.translateSubsDesc,
                        checked = settings.autoTranslateSubtitles && !sameLang,
                        onCheckedChange = { onUpdateSettings { st -> st.copy(autoTranslateSubtitles = it) } },
                        testTag = "setting_auto_translate",
                    )
                    Text(s.downloadPacksHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val featuredPacks = listOf("ar", "en", "ja", settings.translateSourceLang, settings.translateTargetLang).distinct()
                    featuredPacks.forEach { code ->
                        val lang = SUPPORTED_TRANSLATION_LANGUAGES.firstOrNull { it.code == code } ?: return@forEach
                        val isReady = state.translatorState.downloadedLanguages.contains(code)
                        val isDownloading = state.translatorState.downloadingLanguages.contains(code)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column {
                                Text("${lang.name} (${lang.nativeName})", style = MaterialTheme.typography.bodyMedium)
                                Text(if (isReady) s.cachedOffline else s.notDownloaded, style = MaterialTheme.typography.labelSmall, color = if (isReady) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (isReady) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = s.cachedOffline, tint = MaterialTheme.colorScheme.secondary)
                            } else {
                                FilledTonalButton(onClick = { onDownloadLanguagePack(code) }, enabled = !isDownloading, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                                    if (isDownloading) CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                    else Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(if (isDownloading) s.savingBtn else s.saveBtn)
                                }
                            }
                        }
                    }
                }
            }

            // Audio Mixing & Exact Cue Sync
            item {
                SettingsGroupCard(title = s.audioGroup, icon = {
                    Icon(Icons.AutoMirrored.Rounded.VolumeDown, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }) {
                    SwitchRow(s.duckAudioTitle, s.duckAudioDesc, settings.duckOriginalAudio, { onUpdateSettings { st -> st.copy(duckOriginalAudio = it) } }, "setting_duck_audio")
                    if (settings.duckOriginalAudio) {
                        Column(modifier = Modifier.padding(horizontal = 4.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(s.bgAudioLevel, style = MaterialTheme.typography.bodySmall)
                                Text("${settings.duckVolumePercent}%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                            Slider(value = settings.duckVolumePercent.toFloat(), onValueChange = { onUpdateSettings { st -> st.copy(duckVolumePercent = it.toInt()) } }, valueRange = 0f..60f)
                        }
                    }
                    SwitchRow(s.fitRateTitle, s.fitRateDesc, settings.fitSpeechRateToCue, { onUpdateSettings { st -> st.copy(fitSpeechRateToCue = it) } }, "setting_fit_rate")
                    SwitchRow(s.showOverlayTitle, s.showOverlayDesc, settings.showSubtitlesOverlay, { onUpdateSettings { st -> st.copy(showSubtitlesOverlay = it) } }, "setting_show_overlay")
                }
            }

            // Subtitle Appearance (Size, Text Color, Background Color, Opacity)
            item {
                SettingsGroupCard(title = s.subtitleStyleGroup, icon = {
                    Icon(Icons.Rounded.Subtitles, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }) {
                    SubtitleStyleControls(
                        settings = settings,
                        onUpdateSettings = onUpdateSettings,
                        showPreview = true,
                    )
                }
            }

            // Arabic & Offline TTS
            item {
                SettingsGroupCard(title = s.arabicOfflineGroup, icon = {
                    Icon(Icons.Rounded.Subtitles, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                }) {
                    SwitchRow(s.preserveHarakatTitle, s.preserveHarakatDesc, settings.preserveArabicHarakat, { onUpdateSettings { st -> st.copy(preserveArabicHarakat = it) } }, "setting_preserve_harakat")
                    SwitchRow(s.strictOfflineTitle, s.strictOfflineDesc, settings.offlineVoicesOnly, { onUpdateSettings { st -> st.copy(offlineVoicesOnly = it) } }, "setting_offline_only")
                    OutlinedButton(
                        onClick = { runCatching { context.startActivity(Intent("com.android.settings.TTS_SETTINGS")) } },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.SettingsVoice, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(s.manageArabicVoices)
                    }
                }
            }

            // OCR & Appearance
            item {
                SettingsGroupCard(title = s.ocrThemeGroup, icon = {
                    Icon(Icons.Rounded.DarkMode, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                }) {
                    Column {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(s.ocrIntervalTitle, style = MaterialTheme.typography.bodySmall)
                            Text("${settings.ocrIntervalMs} ms", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                        }
                        Slider(value = settings.ocrIntervalMs.toFloat(), onValueChange = { onUpdateSettings { st -> st.copy(ocrIntervalMs = it.toInt()) } }, valueRange = 450f..2200f)
                    }
                    SwitchRow(s.darkThemeTitle, s.darkThemeDesc, settings.darkTheme, { onUpdateSettings { st -> st.copy(darkTheme = it) } }, "setting_dark_theme")
                }
            }
            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun SettingsGroupCard(title: String, icon: @Composable () -> Unit, content: @Composable () -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                icon()
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
            content()
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, testTag: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.testTag(testTag))
    }
}

@Composable
private fun LanguageSelectorButton(label: String, selectedCode: String, onSelected: (String) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val selectedLang = SUPPORTED_TRANSLATION_LANGUAGES.firstOrNull { it.code == selectedCode }
    Box(modifier = modifier) {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)) {
            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(selectedLang?.name ?: selectedCode, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            SUPPORTED_TRANSLATION_LANGUAGES.forEach { lang ->
                DropdownMenuItem(text = { Text("${lang.name} • ${lang.nativeName}") }, onClick = { onSelected(lang.code); open = false })
            }
        }
    }
}
