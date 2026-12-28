package com.example.ui.screens

import android.content.Intent
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SettingsVoice
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.db.SpeakerProfileEntity
import com.example.engine.audio.TtsVoiceInfo
import com.example.engine.subtitle.ArabicTextUtils
import com.example.engine.subtitle.TonePreset
import com.example.ui.VoxDubUiState
import com.example.ui.components.SpeakerPill
import com.example.ui.components.parseSpeakerColor
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.theme.ArabicSubtitleStyle
import java.util.Locale

private data class ArabicVoiceStyle(
    val id: String,
    val labelEn: String,
    val labelAr: String,
    val pitch: Float,
    val rate: Float,
    val prefersFemale: Boolean,
)

private val ArabicCharacterPresets = listOf(
    ArabicVoiceStyle("msa_anchor", "News Anchor", "مذيع أخبار فصيح", 0.96f, 1.00f, false),
    ArabicVoiceStyle("deep_story", "Deep Storyteller", "راوي قصص عميق", 0.84f, 0.92f, false),
    ArabicVoiceStyle("warm_woman", "Warm Woman", "صوت نسائي دافئ", 1.12f, 0.98f, true),
    ArabicVoiceStyle("bright_youth", "Bright Youth", "شاب حيوي", 1.08f, 1.06f, true),
    ArabicVoiceStyle("calm_scholar", "Calm Scholar", "صوت هادئ ووقور", 0.90f, 0.89f, false),
    ArabicVoiceStyle("anime_hero", "Anime / Drama", "أداء درامي / أنمي", 1.04f, 1.09f, false),
    ArabicVoiceStyle("gentle_narrator", "Gentle Narrator", "راوية هادئة", 1.16f, 0.94f, true),
    ArabicVoiceStyle("soft_whisper", "Soft & Low", "ناعم ومنخفض", 0.93f, 0.86f, false),
)

@Composable
fun VoicesScreen(
    state: VoxDubUiState,
    onUpdateSpeaker: (SpeakerProfileEntity) -> Unit,
    onApplyPreset: (SpeakerProfileEntity, TonePreset) -> Unit,
    onPreviewSpeaker: (SpeakerProfileEntity, String) -> Unit,
    onPreviewText: (String, Float, Float, String?, Boolean) -> Unit,
    onRefreshVoices: () -> Unit,
    onAutoAssignDistinctVoices: () -> Unit = {},
    onSwitchEngine: (String) -> Unit = {},
    onToggleOfflineOnly: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val s = LocalAppStrings.current
    var arabicTestText by remember { mutableStateOf(s.sampleArabic) }
    var voiceFilter by remember { mutableStateOf("all") } // "all", "ar", "ja"

    val availableVoices = remember(state.ttsState.voices, state.settings.offlineVoicesOnly, voiceFilter) {
        state.ttsState.voices.filter { v ->
            (!state.settings.offlineVoicesOnly || v.isOffline) &&
                when (voiceFilter) {
                    "ar" -> v.isArabic
                    "ja" -> v.languageCode == "ja"
                    else -> true
                }
        }
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 760.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                VoiceLabBanner(
                    engineName = state.ttsState.activeEngineLabel,
                    hasOfflineArabic = state.ttsState.hasOfflineArabicVoice,
                    offlineVoiceCount = state.ttsState.voices.count { it.isOffline },
                    onRefreshVoices = onRefreshVoices,
                    onOpenTtsSettings = { runCatching { context.startActivity(Intent("com.android.settings.TTS_SETTINGS")) } },
                )
            }

            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text(s.harakatLabTitle, style = MaterialTheme.typography.titleMedium)
                        }
                        Text(s.harakatLabDesc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                            OutlinedTextField(
                                value = arabicTestText,
                                onValueChange = { arabicTestText = it },
                                modifier = Modifier.fillMaxWidth().testTag("arabic_harakat_input"),
                                textStyle = ArabicSubtitleStyle.copy(color = MaterialTheme.colorScheme.onSurface),
                                label = { Text("نَصّ التَّجْرِبَة") },
                                maxLines = 3,
                            )
                        }
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val harakatCount = ArabicTextUtils.countHarakatMarks(arabicTestText)
                            Text(
                                text = "$harakatCount ${s.harakatCountSuffix}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedButton(
                                    onClick = { onPreviewText(arabicTestText, 1.0f, 1.0f, null, false) },
                                    modifier = Modifier.weight(1f).testTag("preview_stripped_arabic"),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                ) {
                                    Text(
                                        text = s.noHarakatBtn,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Button(
                                    onClick = { onPreviewText(arabicTestText, 1.0f, 1.0f, null, true) },
                                    modifier = Modifier.weight(1f).testTag("preview_with_harakat"),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = s.withHarakatBtn,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (state.activeProject != null) "${s.detectedSpeakers} • ${state.activeProject.title}" else s.detectedSpeakers,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text("${state.activeSpeakers.size} ${s.profilesSuffix}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val targetLang = state.activeProject?.languageCode?.ifBlank { state.settings.translateTargetLang }
                        ?: state.settings.translateTargetLang
                    val matchingLangVoicesCount = state.ttsState.voices.count {
                        it.languageCode.equals(targetLang, ignoreCase = true) && (!state.settings.offlineVoicesOnly || it.isOffline)
                    }
                    if (state.activeSpeakers.size >= 2) {
                        FilledTonalButton(
                            onClick = onAutoAssignDistinctVoices,
                            modifier = Modifier.fillMaxWidth().testTag("auto_assign_voices_button"),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.Rounded.SettingsVoice, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(s.autoDistinctVoicesBtn, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = if (matchingLangVoicesCount <= 1 && state.activeSpeakers.size >= 2) {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = if (matchingLangVoicesCount <= 1 && state.activeSpeakers.size >= 2) s.singleVoiceWarning else s.voiceRealismTip,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            if (state.settings.offlineVoicesOnly) {
                                Text(
                                    text = s.enableOnlineHint,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }

            if (state.activeSpeakers.isEmpty()) {
                item {
                    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                        Text(s.noSpeakersHint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
                    }
                }
            } else {
                items(state.activeSpeakers, key = { it.id }) { speaker ->
                    val sampleLine = state.activeCues.firstOrNull { it.speakerLabel == speaker.label }?.text ?: arabicTestText
                    SpeakerCastCard(speaker, availableVoices, onUpdateSpeaker, { onApplyPreset(speaker, it) }, { onPreviewSpeaker(speaker, sampleLine) })
                }
            }

            // TTS Engine Switcher & Arabic Character Presets
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (state.ttsState.availableEngines.size > 1) {
                            Text(s.ttsEngineLabel, style = MaterialTheme.typography.titleSmall)
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                state.ttsState.availableEngines.forEach { eng ->
                                    FilterChip(
                                        selected = state.ttsState.activeEnginePackage == eng.packageName,
                                        onClick = { onSwitchEngine(eng.packageName) },
                                        label = { Text(eng.label, maxLines = 1) },
                                    )
                                }
                            }
                        }
                        Text(s.arabicStylesTitle, style = MaterialTheme.typography.titleSmall)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val arabicVoices = state.ttsState.voices.filter {
                                it.isArabic && (!state.settings.offlineVoicesOnly || it.isOffline)
                            }
                            ArabicCharacterPresets.forEach { preset ->
                                FilledTonalButton(
                                    onClick = {
                                        val pickedVoice = arabicVoices.firstOrNull {
                                            if (preset.prefersFemale) it.genderHint == "female" else it.genderHint == "male"
                                        } ?: arabicVoices.firstOrNull()
                                        onPreviewText(
                                            arabicTestText,
                                            preset.pitch,
                                            preset.rate,
                                            pickedVoice?.name,
                                            state.settings.preserveArabicHarakat,
                                        )
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(if (s.isArabic) preset.labelAr else preset.labelEn, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.installedVoicesTitle, style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(selected = voiceFilter == "all", onClick = { voiceFilter = "all" }, label = { Text("All") })
                        FilterChip(selected = voiceFilter == "ar", onClick = { voiceFilter = "ar" }, label = { Text(s.arabicFilter) }, modifier = Modifier.testTag("filter_arabic_voices_chip"))
                        FilterChip(selected = voiceFilter == "ja", onClick = { voiceFilter = "ja" }, label = { Text(s.japaneseFilter) }, modifier = Modifier.testTag("filter_japanese_voices_chip"))
                        FilterChip(
                            selected = !state.settings.offlineVoicesOnly,
                            onClick = onToggleOfflineOnly,
                            label = { Text(s.showOnlineVoicesToggle, maxLines = 1) },
                            modifier = Modifier.testTag("toggle_online_voices_chip"),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
                                runCatching { context.startActivity(intent) }
                                    .onFailure { runCatching { context.startActivity(Intent("com.android.settings.TTS_SETTINGS")) } }
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Icon(Icons.Rounded.SettingsVoice, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(s.installVoiceDataBtn, maxLines = 1)
                        }
                    }
                }
            }

            if (availableVoices.isEmpty()) {
                item {
                    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (voiceFilter == "ar") s.noArabicVoiceYet else s.noMatchingVoices, style = MaterialTheme.typography.titleSmall)
                            OutlinedButton(onClick = { runCatching { context.startActivity(Intent("com.android.settings.TTS_SETTINGS")) } }) {
                                Icon(Icons.Rounded.SettingsVoice, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(s.openTtsSettings)
                            }
                        }
                    }
                }
            } else {
                items(availableVoices, key = { it.name }) { voice ->
                    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(voice.displayName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${voice.localeTag} • ${voice.name}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            FilledTonalButton(
                                onClick = {
                                    val sample = when {
                                        voice.isArabic -> arabicTestText
                                        voice.languageCode == "ja" -> "こんにちは、これはボクスダブのテストです。"
                                        else -> "Testing offline voice quality in VoxDub."
                                    }
                                    onPreviewText(sample, 1.0f, 1.0f, voice.name, state.settings.preserveArabicHarakat)
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Icon(Icons.Rounded.Hearing, contentDescription = s.hearBtn, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(s.hearBtn)
                            }
                        }
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun VoiceLabBanner(
    engineName: String,
    hasOfflineArabic: Boolean,
    offlineVoiceCount: Int,
    onRefreshVoices: () -> Unit,
    onOpenTtsSettings: () -> Unit,
) {
    val s = LocalAppStrings.current
    val previewPainter = if (LocalInspectionMode.current) painterResource(R.drawable.img_voice_lab_banner) else null

    Box(modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)) {
        AsyncImage(model = R.drawable.img_voice_lab_banner, contentDescription = s.voiceStudioTitle, placeholder = previewPainter, error = previewPainter, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().height(160.dp))
        Box(
            modifier = Modifier.fillMaxWidth().height(160.dp).background(
                Brush.horizontalGradient(
                    if (s.isArabic) listOf(Color(0x300B0F15), Color(0xAA0B0F15), Color(0xF00B0F15))
                    else listOf(Color(0xF00B0F15), Color(0xAA0B0F15), Color(0x300B0F15))
                )
            )
        )
        Column(modifier = Modifier.fillMaxWidth().height(160.dp).padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text(s.voiceStudioTitle, style = MaterialTheme.typography.headlineMedium, color = Color(0xFFF8FAFC))
                    Text("$engineName • $offlineVoiceCount", style = MaterialTheme.typography.bodySmall, color = Color(0xFFCBD5E1))
                }
                IconButton(onClick = onRefreshVoices) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = Color(0xFFF8FAFC))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = RoundedCornerShape(50), color = if (hasOfflineArabic) Color(0xCC0E3331) else Color(0xCC3A290D)) {
                    Text(if (hasOfflineArabic) s.arabicOfflineReady else s.downloadArabicPack, style = MaterialTheme.typography.labelMedium, color = if (hasOfflineArabic) Color(0xFF99F6E4) else Color(0xFFFFE0A6), modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                }
                if (!hasOfflineArabic) {
                    FilledTonalButton(onClick = onOpenTtsSettings, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                        Text(s.installPacks, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun SpeakerCastCard(
    speaker: SpeakerProfileEntity,
    voices: List<TtsVoiceInfo>,
    onUpdate: (SpeakerProfileEntity) -> Unit,
    onApplyPreset: (TonePreset) -> Unit,
    onPreview: () -> Unit,
) {
    val s = LocalAppStrings.current
    val accent = parseSpeakerColor(speaker.colorHex, MaterialTheme.colorScheme.secondary)
    var voiceMenuOpen by remember { mutableStateOf(false) }

    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpeakerPill(label = speaker.label, color = accent, pitchHz = speaker.estimatedPitchHz)
                    Text("${speaker.cueCount} ${s.linesSuffix}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FilledTonalButton(onClick = onPreview, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), modifier = Modifier.testTag("preview_speaker_${speaker.id}")) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(s.testBtn)
                }
            }
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TonePreset.entries.forEach { preset ->
                    FilterChip(selected = speaker.tonePreset == preset.name, onClick = { onApplyPreset(preset) }, label = { Text(preset.displayName, style = MaterialTheme.typography.labelSmall) })
                }
            }
            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(s.pitchMatch, style = MaterialTheme.typography.labelMedium)
                    Text(String.format(Locale.US, "%.2fx", speaker.pitchMultiplier), style = MaterialTheme.typography.labelSmall, color = accent)
                }
                Slider(value = speaker.pitchMultiplier, onValueChange = { onUpdate(speaker.copy(pitchMultiplier = it)) }, valueRange = 0.65f..1.45f)
            }
            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(s.speechRate, style = MaterialTheme.typography.labelMedium)
                    Text(String.format(Locale.US, "%.2fx", speaker.rateMultiplier), style = MaterialTheme.typography.labelSmall, color = accent)
                }
                Slider(value = speaker.rateMultiplier, onValueChange = { onUpdate(speaker.copy(rateMultiplier = it)) }, valueRange = 0.70f..1.45f)
            }
            Box {
                val chosenLabel = voices.firstOrNull { it.name == speaker.voiceName }?.displayName ?: s.autoPickVoice
                OutlinedButton(onClick = { voiceMenuOpen = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)) {
                    Icon(Icons.Rounded.SettingsVoice, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(chosenLabel, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
                DropdownMenu(expanded = voiceMenuOpen, onDismissRequest = { voiceMenuOpen = false }) {
                    DropdownMenuItem(text = { Text(s.autoPickVoice) }, onClick = { onUpdate(speaker.copy(voiceName = null, localeTag = null)); voiceMenuOpen = false })
                    voices.forEach { v ->
                        DropdownMenuItem(text = { Text(v.displayName) }, onClick = { onUpdate(speaker.copy(voiceName = v.name, localeTag = v.localeTag)); voiceMenuOpen = false })
                    }
                }
            }
        }
    }
}
