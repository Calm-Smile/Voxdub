package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.db.VideoProjectEntity
import com.example.ui.VoxDubUiState
import com.example.ui.components.OfflineBadge
import com.example.ui.components.formatShortTime
import com.example.ui.i18n.LocalAppStrings

@Composable
fun LibraryScreen(
    state: VoxDubUiState,
    onImportVideo: () -> Unit,
    onAttachSubtitle: (Long) -> Unit,
    onOpenProject: (Long) -> Unit,
    onDeleteProject: (Long) -> Unit,
    onLoadArabicDemo: () -> Unit,
    onSearchChange: (String) -> Unit,
    onDismissBanner: () -> Unit,
    onToggleUiLanguage: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val s = LocalAppStrings.current
    val filtered = state.projects.filter { p ->
        state.searchQuery.isBlank() || p.title.contains(state.searchQuery, ignoreCase = true)
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 760.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                LibraryHeroBanner(
                    onImportVideo = onImportVideo,
                    onLoadArabicDemo = onLoadArabicDemo,
                    onToggleUiLanguage = onToggleUiLanguage,
                )
            }

            if (state.statusBanner != null) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(state.statusBanner, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.weight(1f))
                            IconButton(onClick = onDismissBanner) {
                                Icon(Icons.Rounded.Close, contentDescription = s.clearSearch, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickStatPill(s.statVideos, "${state.projects.size}", MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                    QuickStatPill(s.statOfflineVoices, "${state.ttsState.voices.count { it.isOffline }}", MaterialTheme.colorScheme.secondary, Modifier.weight(1f))
                    QuickStatPill(
                        label = s.statArabicPacks,
                        value = if (state.ttsState.hasOfflineArabicVoice) s.ready else s.setup,
                        color = if (state.ttsState.hasOfflineArabicVoice) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (state.projects.isNotEmpty()) {
                item {
                    OutlinedTextField(
                        value = state.searchQuery,
                        onValueChange = onSearchChange,
                        modifier = Modifier.fillMaxWidth().testTag("library_search_input"),
                        placeholder = { Text(s.searchPlaceholder) },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = s.searchPlaceholder) },
                        trailingIcon = if (state.searchQuery.isNotEmpty()) {
                            {
                                IconButton(onClick = { onSearchChange("") }) {
                                    Icon(Icons.Rounded.Close, contentDescription = s.clearSearch)
                                }
                            }
                        } else null,
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        ),
                    )
                }
            }

            if (filtered.isEmpty()) {
                item { EmptyLibraryCard(onImportVideo, onLoadArabicDemo) }
            } else {
                item {
                    Text(s.recentSessions, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(top = 4.dp))
                }
                items(filtered, key = { it.id }) { project ->
                    VideoProjectCard(
                        project = project,
                        isSelected = state.activeProject?.id == project.id,
                        onOpen = { onOpenProject(project.id) },
                        onAttachSubtitle = { onAttachSubtitle(project.id) },
                        onDelete = { onDeleteProject(project.id) },
                    )
                }
            }
            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun LibraryHeroBanner(
    onImportVideo: () -> Unit,
    onLoadArabicDemo: () -> Unit,
    onToggleUiLanguage: () -> Unit,
) {
    val s = LocalAppStrings.current
    val previewPainter = if (LocalInspectionMode.current) painterResource(R.drawable.img_library_hero) else null

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large),
    ) {
        AsyncImage(
            model = R.drawable.img_library_hero,
            contentDescription = s.heroTitle,
            placeholder = previewPainter,
            error = previewPainter,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().height(220.dp),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .background(
                    Brush.horizontalGradient(
                        if (s.isArabic) listOf(Color(0x400B0F15), Color(0xC80B0F15), Color(0xF00B0F15))
                        else listOf(Color(0xF00B0F15), Color(0xC80B0F15), Color(0x400B0F15))
                    )
                )
        )
        Column(
            modifier = Modifier.fillMaxWidth().height(220.dp).padding(18.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OfflineBadge()
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color(0xCC1E293B),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onToggleUiLanguage)
                        .testTag("toggle_ui_language_hero"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(Icons.Rounded.Language, contentDescription = s.uiLanguageTitle, tint = Color(0xFFF5B041), modifier = Modifier.size(16.dp))
                        Text(s.switchLangLabel, style = MaterialTheme.typography.labelMedium, color = Color(0xFFF8FAFC))
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(s.heroTitle, style = MaterialTheme.typography.headlineLarge, color = Color(0xFFF8FAFC))
                Text(s.heroSubtitle, style = MaterialTheme.typography.bodySmall, color = Color(0xFFCBD5E1), maxLines = 2, modifier = Modifier.fillMaxWidth(0.90f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onImportVideo,
                    modifier = Modifier.testTag("import_video_button"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Icon(Icons.Rounded.VideoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(s.openVideo)
                }
                FilledTonalButton(
                    onClick = onLoadArabicDemo,
                    modifier = Modifier.testTag("load_arabic_demo_button"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = Color(0xCC1E293B), contentColor = Color(0xFFF8FAFC)),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(s.arabicDemo)
                }
            }
        }
    }
}

@Composable
private fun QuickStatPill(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 1.dp) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(value, style = MaterialTheme.typography.titleLarge, color = color, maxLines = 1)
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun EmptyLibraryCard(onImportVideo: () -> Unit, onLoadArabicDemo: () -> Unit) {
    val s = LocalAppStrings.current
    val previewPainter = if (LocalInspectionMode.current) painterResource(R.drawable.img_player_standby) else null

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large),
    ) {
        Column(modifier = Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AsyncImage(
                model = R.drawable.img_player_standby,
                contentDescription = s.emptyLibraryTitle,
                placeholder = previewPainter,
                error = previewPainter,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth(0.75f).aspectRatio(4f / 3f).clip(MaterialTheme.shapes.medium),
            )
            Text(s.emptyLibraryTitle, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(s.emptyLibraryDesc, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onImportVideo, modifier = Modifier.testTag("empty_import_video_button")) { Text(s.openVideo) }
                OutlinedButton(onClick = onLoadArabicDemo, modifier = Modifier.testTag("empty_demo_button")) { Text(s.tryArabicScript) }
            }
        }
    }
}

@Composable
private fun VideoProjectCard(
    project: VideoProjectEntity,
    isSelected: Boolean,
    onOpen: () -> Unit,
    onAttachSubtitle: () -> Unit,
    onDelete: () -> Unit,
) {
    val s = LocalAppStrings.current
    val progress = if (project.durationMs > 0L) (project.lastPositionMs.toFloat() / project.durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .border(if (isSelected) 1.5.dp else 1.dp, if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
            .clickable(onClick = onOpen)
            .testTag("video_project_card_${project.id}"),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    modifier = Modifier.size(54.dp).clip(RoundedCornerShape(14.dp)).background(
                        if (project.hasHarakat) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (project.isDemoScript) Icons.Rounded.RecordVoiceOver else Icons.Rounded.PlayArrow,
                        contentDescription = s.playAndDub,
                        tint = if (project.hasHarakat) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(project.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        MetaTag(if (project.cueCount > 0) "${project.cueCount} ${s.cuesSuffix}" else s.noSubs, project.cueCount > 0)
                        if (project.speakerCount > 0) MetaTag("${project.speakerCount} ${s.speakersSuffix}", false)
                        if (project.hasHarakat) MetaTag("تشكيل", true)
                        if (project.pitchAnalyzed) MetaTag(s.pitchMatched, true)
                    }
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = s.removeProject, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                }
            }

            if (project.durationMs > 0L) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${s.resumeLabel} ${formatShortTime(project.lastPositionMs)} / ${formatShortTime(project.durationMs)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(project.subtitleFormat ?: if (project.isDemoScript) "SCRIPT" else "OCR / LIVE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onOpen, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(s.playAndDub)
                }
                OutlinedButton(onClick = onAttachSubtitle, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                    Icon(Icons.Rounded.Subtitles, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (project.cueCount > 0) s.replaceSubs else s.attachSubs)
                }
            }
        }
    }
}

@Composable
private fun MetaTag(text: String, accent: Boolean) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (accent) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f) else MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = if (accent) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
    }
}
