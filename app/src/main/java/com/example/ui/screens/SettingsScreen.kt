package com.example.ui.screens

import android.content.Intent
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.SettingsVoice
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.preferences.UserSettings
import com.example.engine.translate.SUPPORTED_TRANSLATION_LANGUAGES
import com.example.ui.VoxDubUiState

@Composable
fun SettingsScreen(
    state: VoxDubUiState,
    onUpdateSettings: ((UserSettings) -> UserSettings) -> Unit,
    onDownloadLanguagePack: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val settings = state.settings

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Text(
                    text = "Studio Settings",
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }

            // Audio Mixing & Exact Cue Sync
            item {
                SettingsGroupCard(title = "Audio & Cue Sync", icon = {
                    Icon(Icons.AutoMirrored.Rounded.VolumeDown, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }) {
                    SwitchRow(
                        title = "Duck Original Video Audio",
                        subtitle = "Lowers movie audio automatically while dubbed voice speaks.",
                        checked = settings.duckOriginalAudio,
                        onCheckedChange = { onUpdateSettings { s -> s.copy(duckOriginalAudio = it) } },
                        testTag = "setting_duck_audio",
                    )
                    if (settings.duckOriginalAudio) {
                        Column(modifier = Modifier.padding(horizontal = 4.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Background Audio Level", style = MaterialTheme.typography.bodySmall)
                                Text(
                                    "${settings.duckVolumePercent}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Slider(
                                value = settings.duckVolumePercent.toFloat(),
                                onValueChange = { onUpdateSettings { s -> s.copy(duckVolumePercent = it.toInt()) } },
                                valueRange = 0f..60f,
                            )
                        }
                    }
                    SwitchRow(
                        title = "Fit Speech Rate to Cue Window",
                        subtitle = "Speeds up long lines gently so speech finishes before the cue ends.",
                        checked = settings.fitSpeechRateToCue,
                        onCheckedChange = { onUpdateSettings { s -> s.copy(fitSpeechRateToCue = it) } },
                        testTag = "setting_fit_rate",
                    )
                    SwitchRow(
                        title = "Show Subtitles On Video",
                        subtitle = "Off by default so voice replaces reading on screen.",
                        checked = settings.showSubtitlesOverlay,
                        onCheckedChange = { onUpdateSettings { s -> s.copy(showSubtitlesOverlay = it) } },
                        testTag = "setting_show_overlay",
                    )
                }
            }

            // Arabic & Offline TTS
            item {
                SettingsGroupCard(title = "Arabic & Offline Speech", icon = {
                    Icon(Icons.Rounded.Subtitles, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                }) {
                    SwitchRow(
                        title = stringResource(R.string.arabic_harakat_title),
                        subtitle = stringResource(R.string.arabic_harakat_desc),
                        checked = settings.preserveArabicHarakat,
                        onCheckedChange = { onUpdateSettings { s -> s.copy(preserveArabicHarakat = it) } },
                        testTag = "setting_preserve_harakat",
                    )
                    SwitchRow(
                        title = "Strict Offline Voices Only",
                        subtitle = "Prevents TTS from using network-dependent voices.",
                        checked = settings.offlineVoicesOnly,
                        onCheckedChange = { onUpdateSettings { s -> s.copy(offlineVoicesOnly = it) } },
                        testTag = "setting_offline_only",
                    )
                    OutlinedButton(
                        onClick = {
                            runCatching { context.startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.SettingsVoice, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Manage System Offline Arabic Voices")
                    }
                }
            }

            // Offline Translation Language Packs
            item {
                SettingsGroupCard(title = "Voice Translation Packs", icon = {
                    Icon(Icons.Rounded.Translate, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        LanguageSelectorButton(
                            label = "Source",
                            selectedCode = settings.translateSourceLang,
                            onSelected = { code -> onUpdateSettings { s -> s.copy(translateSourceLang = code) } },
                            modifier = Modifier.weight(1f),
                        )
                        LanguageSelectorButton(
                            label = "Target",
                            selectedCode = settings.translateTargetLang,
                            onSelected = { code -> onUpdateSettings { s -> s.copy(translateTargetLang = code) } },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    val sameLang = settings.translateSourceLang.equals(settings.translateTargetLang, ignoreCase = true)
                    if (sameLang) {
                        Text(
                            text = "Same language selected — VoxDub will convert subtitles/audio directly to voice without translation.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    SwitchRow(
                        title = "Translate Subtitles & OCR",
                        subtitle = "Off or same-language keeps original text; enable with two different languages to translate offline before speaking.",
                        checked = settings.autoTranslateSubtitles && !sameLang,
                        onCheckedChange = { onUpdateSettings { s -> s.copy(autoTranslateSubtitles = it) } },
                        testTag = "setting_auto_translate",
                    )
                    Text(
                        text = "Download compact on-device packs once so translation works completely offline:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val featuredPacks = listOf(settings.translateSourceLang, settings.translateTargetLang, "ar", "en", "es", "fr").distinct()
                    featuredPacks.forEach { code ->
                        val lang = SUPPORTED_TRANSLATION_LANGUAGES.firstOrNull { it.code == code } ?: return@forEach
                        val isReady = state.translatorState.downloadedLanguages.contains(code)
                        val isDownloading = state.translatorState.downloadingLanguages.contains(code)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text("${lang.name} (${lang.nativeName})", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = if (isReady) "Cached offline" else "Not downloaded",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isReady) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (isReady) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = "Ready offline",
                                    tint = MaterialTheme.colorScheme.secondary,
                                )
                            } else {
                                FilledTonalButton(
                                    onClick = { onDownloadLanguagePack(code) },
                                    enabled = !isDownloading,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    if (isDownloading) {
                                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    }
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(if (isDownloading) "Saving…" else "Save")
                                }
                            }
                        }
                    }
                }
            }

            // OCR Interval & Theme
            item {
                SettingsGroupCard(title = "OCR & Appearance", icon = {
                    Icon(Icons.Rounded.DarkMode, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                }) {
                    Column {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Hardcoded Subtitle Scan Interval", style = MaterialTheme.typography.bodySmall)
                            Text(
                                "${settings.ocrIntervalMs} ms",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                        Slider(
                            value = settings.ocrIntervalMs.toFloat(),
                            onValueChange = { onUpdateSettings { s -> s.copy(ocrIntervalMs = it.toInt()) } },
                            valueRange = 450f..2200f,
                        )
                    }
                    SwitchRow(
                        title = "Cinema Dark Theme",
                        subtitle = "Obsidian studio palette optimized for video playback.",
                        checked = settings.darkTheme,
                        onCheckedChange = { onUpdateSettings { s -> s.copy(darkTheme = it) } },
                        testTag = "setting_dark_theme",
                    )
                }
            }
            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun SettingsGroupCard(
    title: String,
    icon: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large),
    ) {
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
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
private fun LanguageSelectorButton(
    label: String,
    selectedCode: String,
    onSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    val selectedLang = SUPPORTED_TRANSLATION_LANGUAGES.firstOrNull { it.code == selectedCode }
    Box(modifier = modifier) {
        OutlinedButton(
            onClick = { open = true },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(selectedLang?.name ?: selectedCode, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            SUPPORTED_TRANSLATION_LANGUAGES.forEach { lang ->
                DropdownMenuItem(
                    text = { Text("${lang.name} • ${lang.nativeName}") },
                    onClick = {
                        onSelected(lang.code)
                        open = false
                    },
                )
            }
        }
    }
}
