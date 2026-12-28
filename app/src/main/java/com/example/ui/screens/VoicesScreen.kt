package com.example.ui.screens

import android.content.Intent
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
import androidx.compose.ui.res.stringResource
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
import com.example.ui.theme.ArabicSubtitleStyle
import java.util.Locale

@Composable
fun VoicesScreen(
    state: VoxDubUiState,
    onUpdateSpeaker: (SpeakerProfileEntity) -> Unit,
    onApplyPreset: (SpeakerProfileEntity, TonePreset) -> Unit,
    onPreviewSpeaker: (SpeakerProfileEntity, String) -> Unit,
    onPreviewText: (String, Float, Float, String?, Boolean) -> Unit,
    onRefreshVoices: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val defaultArabic = stringResource(R.string.sample_arabic_script)
    var arabicTestText by remember { mutableStateOf(defaultArabic) }
    var filterArabicOnly by remember { mutableStateOf(false) }

    val availableVoices = remember(state.ttsState.voices, state.settings.offlineVoicesOnly, filterArabicOnly) {
        state.ttsState.voices.filter { v ->
            (!state.settings.offlineVoicesOnly || v.isOffline) && (!filterArabicOnly || v.isArabic)
        }
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                VoiceLabBanner(
                    engineName = state.ttsState.activeEngineLabel,
                    hasOfflineArabic = state.ttsState.hasOfflineArabicVoice,
                    offlineVoiceCount = state.ttsState.voices.count { it.isOffline },
                    onRefreshVoices = onRefreshVoices,
                    onOpenTtsSettings = {
                        runCatching {
                            context.startActivity(Intent("com.android.settings.TTS_SETTINGS"))
                        }
                    },
                )
            }

            // Native Arabic Harakat Audition Studio
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text("Arabic Harakat (تشكيل) Lab", style = MaterialTheme.typography.titleMedium)
                        }
                        Text(
                            text = "Compare pronunciation with full diacritics intact vs. stripped to verify your offline Arabic TTS voice quality.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                            OutlinedTextField(
                                value = arabicTestText,
                                onValueChange = { arabicTestText = it },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("arabic_harakat_input"),
                                textStyle = ArabicSubtitleStyle.copy(color = MaterialTheme.colorScheme.onSurface),
                                label = { Text("نَصّ التَّجْرِبَة (With Harakat)") },
                                maxLines = 3,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val harakatCount = ArabicTextUtils.countHarakatMarks(arabicTestText)
                            Text(
                                text = "$harakatCount harakat marks detected",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { onPreviewText(arabicTestText, 1.0f, 1.0f, null, false) },
                                    modifier = Modifier.testTag("preview_stripped_arabic"),
                                ) {
                                    Text("No Harakat")
                                }
                                Button(
                                    onClick = { onPreviewText(arabicTestText, 1.0f, 1.0f, null, true) },
                                    modifier = Modifier.testTag("preview_with_harakat"),
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("With Harakat")
                                }
                            }
                        }
                    }
                }
            }

            // Speaker Voice Casting Cards for active project
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (state.activeProject != null) "Cast • ${state.activeProject.title}" else "Detected Speakers",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${state.activeSpeakers.size} profiles",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (state.activeSpeakers.isEmpty()) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Attach a subtitle file (or open the Arabic Demo) to automatically detect speakers and customize their pitch, speaking speed, tone preset, and offline TTS voice.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            } else {
                items(state.activeSpeakers, key = { it.id }) { speaker ->
                    val sampleLine = state.activeCues.firstOrNull { it.speakerLabel == speaker.label }?.text
                        ?: if (state.activeProject?.languageCode == "ar") arabicTestText
                        else "Hello, this is ${speaker.label} speaking with matched pitch and tone."
                    SpeakerCastCard(
                        speaker = speaker,
                        voices = availableVoices,
                        onUpdate = onUpdateSpeaker,
                        onApplyPreset = { preset -> onApplyPreset(speaker, preset) },
                        onPreview = { onPreviewSpeaker(speaker, sampleLine) },
                    )
                }
            }

            // Installed Native TTS Voices Browser
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Installed Native Voices", style = MaterialTheme.typography.titleMedium)
                    FilterChip(
                        selected = filterArabicOnly,
                        onClick = { filterArabicOnly = !filterArabicOnly },
                        label = { Text("Arabic (ar)") },
                        modifier = Modifier.testTag("filter_arabic_voices_chip"),
                    )
                }
            }

            if (availableVoices.isEmpty()) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = if (filterArabicOnly) "No offline Arabic voice pack installed yet"
                                else "No matching voices detected",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = "Open Android System TTS settings to download offline Arabic or multilingual voices directly from your device's speech engine.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedButton(
                                onClick = {
                                    runCatching { context.startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
                                },
                            ) {
                                Icon(Icons.Rounded.SettingsVoice, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Open TTS Settings")
                            }
                        }
                    }
                }
            } else {
                items(availableVoices.take(24), key = { it.name }) { voice ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = voice.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${voice.localeTag} • ${voice.name}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            FilledTonalButton(
                                onClick = {
                                    val sample = if (voice.isArabic) arabicTestText else "Testing offline voice quality in VoxDub."
                                    onPreviewText(sample, 1.0f, 1.0f, voice.name, state.settings.preserveArabicHarakat)
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Icon(Icons.Rounded.Hearing, contentDescription = "Audition voice", modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Hear")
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
    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_voice_lab_banner)
    } else null

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large),
    ) {
        AsyncImage(
            model = R.drawable.img_voice_lab_banner,
            contentDescription = "Voice synthesis studio",
            placeholder = previewPainter,
            error = previewPainter,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(Color(0xF00B0F15), Color(0xAA0B0F15), Color(0x300B0F15))
                    )
                )
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("Voice Studio", style = MaterialTheme.typography.headlineMedium, color = Color(0xFFF8FAFC))
                    Text(
                        "Engine: $engineName • $offlineVoiceCount offline voices",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFCBD5E1),
                    )
                }
                IconButton(onClick = onRefreshVoices) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh voices", tint = Color(0xFFF8FAFC))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (hasOfflineArabic) Color(0xCC0E3331) else Color(0xCC3A290D),
                ) {
                    Text(
                        text = if (hasOfflineArabic) "Arabic Offline Ready" else "Download Arabic Voice Pack",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (hasOfflineArabic) Color(0xFF99F6E4) else Color(0xFFFFE0A6),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
                if (!hasOfflineArabic) {
                    FilledTonalButton(
                        onClick = onOpenTtsSettings,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("Install Packs", style = MaterialTheme.typography.labelMedium)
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
    val accent = parseSpeakerColor(speaker.colorHex, MaterialTheme.colorScheme.secondary)
    var voiceMenuOpen by remember { mutableStateOf(false) }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SpeakerPill(label = speaker.label, color = accent, pitchHz = speaker.estimatedPitchHz)
                    Text(
                        text = "${speaker.cueCount} lines",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilledTonalButton(
                    onClick = onPreview,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("preview_speaker_${speaker.id}"),
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Test")
                }
            }

            // Tone preset chips
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TonePreset.entries.forEach { preset ->
                    FilterChip(
                        selected = speaker.tonePreset == preset.name,
                        onClick = { onApplyPreset(preset) },
                        label = { Text(preset.displayName, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }

            // Pitch & Speed sliders
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Pitch Match", style = MaterialTheme.typography.labelMedium)
                    Text(
                        String.format(Locale.US, "%.2fx", speaker.pitchMultiplier),
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                    )
                }
                Slider(
                    value = speaker.pitchMultiplier,
                    onValueChange = { onUpdate(speaker.copy(pitchMultiplier = it)) },
                    valueRange = 0.65f..1.45f,
                )
            }

            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Speech Rate", style = MaterialTheme.typography.labelMedium)
                    Text(
                        String.format(Locale.US, "%.2fx", speaker.rateMultiplier),
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                    )
                }
                Slider(
                    value = speaker.rateMultiplier,
                    onValueChange = { onUpdate(speaker.copy(rateMultiplier = it)) },
                    valueRange = 0.70f..1.45f,
                )
            }

            // Assigned voice picker
            Box {
                val chosenLabel = voices.firstOrNull { it.name == speaker.voiceName }?.displayName
                    ?: "Auto-pick best offline voice"
                OutlinedButton(
                    onClick = { voiceMenuOpen = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Icon(Icons.Rounded.SettingsVoice, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(chosenLabel, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
                DropdownMenu(
                    expanded = voiceMenuOpen,
                    onDismissRequest = { voiceMenuOpen = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("Auto-pick best offline voice") },
                        onClick = {
                            onUpdate(speaker.copy(voiceName = null, localeTag = null))
                            voiceMenuOpen = false
                        },
                    )
                    voices.take(16).forEach { v ->
                        DropdownMenuItem(
                            text = { Text(v.displayName) },
                            onClick = {
                                onUpdate(speaker.copy(voiceName = v.name, localeTag = v.localeTag))
                                voiceMenuOpen = false
                            },
                        )
                    }
                }
            }
        }
    }
}
