package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.view.TextureView
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.ClosedCaptionDisabled
import androidx.compose.material.icons.rounded.Forward5
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.VolumeDown
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import coil.compose.AsyncImage
import com.example.R
import com.example.engine.subtitle.ArabicTextUtils
import com.example.engine.translate.SUPPORTED_TRANSLATION_LANGUAGES
import com.example.ui.PlaybackMode
import com.example.ui.VoxDubUiState
import com.example.ui.components.SpeakerPill
import com.example.ui.components.SubtitleCueCard
import com.example.ui.components.VoiceWaveformVisualizer
import com.example.ui.components.formatShortTime
import com.example.ui.components.formatTimecode
import com.example.ui.components.parseSpeakerColor
import com.example.ui.theme.ArabicSubtitleStyle
import kotlinx.coroutines.delay

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    state: VoxDubUiState,
    onImportVideo: () -> Unit,
    onAttachSubtitle: (Long) -> Unit,
    onLoadArabicDemo: () -> Unit,
    onModeChange: (PlaybackMode) -> Unit,
    onPositionTick: (Long, Boolean) -> Unit,
    onPersistPosition: (Long, Long, Long) -> Unit,
    onSeekPerformed: () -> Unit,
    onPaused: () -> Unit,
    onToggleOverlay: () -> Unit,
    onToggleOcr: (Boolean) -> Unit,
    onOcrBitmap: (android.graphics.Bitmap) -> Unit,
    onCropBandChange: (Float, Float) -> Unit,
    onStartVoiceTranslate: () -> Unit,
    onStopVoiceTranslate: () -> Unit,
    onAnalyzePitch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val project = state.activeProject
    val hasRealVideo = project != null && project.uriString.isNotBlank()

    var isPlaying by remember(project?.id) { mutableStateOf(false) }
    var positionMs by remember(project?.id) { mutableLongStateOf(project?.lastPositionMs ?: 0L) }
    var durationMs by remember(project?.id) { mutableLongStateOf(project?.durationMs ?: 0L) }
    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onStartVoiceTranslate()
    }

    // Real Media3 ExoPlayer bound to a TextureView so hardcoded subtitle OCR can capture video frames directly
    val exoPlayer = remember(context) {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_OFF
        }
    }

    LaunchedEffect(project?.id, project?.uriString) {
        if (hasRealVideo && project != null) {
            exoPlayer.setMediaItem(MediaItem.fromUri(Uri.parse(project.uriString)))
            exoPlayer.prepare()
            if (project.lastPositionMs > 0L) {
                exoPlayer.seekTo(project.lastPositionMs)
            }
            positionMs = project.lastPositionMs
            durationMs = project.durationMs
            isPlaying = false
        } else {
            exoPlayer.stop()
            exoPlayer.clearMediaItems()
            isPlaying = false
            positionMs = project?.lastPositionMs ?: 0L
            durationMs = project?.durationMs ?: 26_000L
        }
    }

    // Audio ducking: smoothly lower original video volume while dubbed TTS speaks
    LaunchedEffect(state.ttsState.isSpeaking, state.settings.duckOriginalAudio, state.settings.duckVolumePercent, state.playbackMode) {
        if (hasRealVideo) {
            val targetVol = when {
                state.playbackMode == PlaybackMode.VOICE_TRANSLATE && state.translatorState.isListening ->
                    (state.settings.duckVolumePercent / 100f).coerceIn(0.05f, 1.0f)
                state.settings.duckOriginalAudio && state.ttsState.isSpeaking ->
                    (state.settings.duckVolumePercent / 100f).coerceIn(0f, 1.0f)
                else -> 1.0f
            }
            exoPlayer.volume = targetVol
        }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                if (hasRealVideo) {
                    isPlaying = playing
                    if (!playing) {
                        onPaused()
                        project?.let { onPersistPosition(it.id, exoPlayer.currentPosition, exoPlayer.duration.coerceAtLeast(0L)) }
                    }
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY && exoPlayer.duration > 0L) {
                    durationMs = exoPlayer.duration
                    project?.let { onPersistPosition(it.id, exoPlayer.currentPosition, exoPlayer.duration) }
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            project?.let {
                onPersistPosition(it.id, positionMs, durationMs)
            }
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Exact subtitle position tick loop (every 100ms for real video OR simulated Arabic script clock)
    LaunchedEffect(isPlaying, hasRealVideo, project?.id, state.playbackMode) {
        while (isPlaying) {
            if (hasRealVideo) {
                positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                if (exoPlayer.duration > 0L) durationMs = exoPlayer.duration
            } else {
                positionMs += 100L
                val maxDur = durationMs.coerceAtLeast(26_000L)
                if (positionMs >= maxDur) {
                    positionMs = 0L
                    isPlaying = false
                    onPaused()
                    break
                }
            }
            onPositionTick(positionMs, isPlaying)
            delay(100L)
        }
    }

    // Hardcoded Subtitle OCR capture loop from TextureView bitmap
    LaunchedEffect(state.ocrActive, state.playbackMode, isPlaying, state.settings.ocrIntervalMs) {
        while (state.ocrActive && state.playbackMode == PlaybackMode.SCREEN_OCR && hasRealVideo) {
            val tv = textureViewRef
            if (tv != null && tv.isAvailable) {
                val bmp = runCatching { tv.getBitmap(640, 360) }.getOrNull()
                if (bmp != null) {
                    onOcrBitmap(bmp)
                }
            }
            delay(state.settings.ocrIntervalMs.toLong().coerceAtLeast(450L))
        }
    }

    val speakerColors = remember(state.activeSpeakers) {
        state.activeSpeakers.associateBy { it.label }
    }
    val activeCue = remember(state.activeCues, state.ttsState.activeCueId, positionMs) {
        state.activeCues.firstOrNull { it.id == state.ttsState.activeCueId }
            ?: state.activeCues.firstOrNull { positionMs >= it.startMs && positionMs < it.endMs }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(activeCue?.id) {
        val idx = state.activeCues.indexOfFirst { it.id == activeCue?.id }
        if (idx >= 0 && idx < state.activeCues.size) {
            listState.animateScrollToItem(idx.coerceAtLeast(0))
        }
    }

    val seekTo: (Long) -> Unit = { target ->
        val clamped = target.coerceIn(0L, durationMs.coerceAtLeast(1L))
        positionMs = clamped
        if (hasRealVideo) exoPlayer.seekTo(clamped)
        onSeekPerformed()
        project?.let { onPersistPosition(it.id, clamped, durationMs) }
    }

    val togglePlay: () -> Unit = {
        if (hasRealVideo) {
            if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
        } else {
            isPlaying = !isPlaying
            if (!isPlaying) onPaused()
        }
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        if (project == null) {
            NoVideoSelectedState(
                onImportVideo = onImportVideo,
                onLoadArabicDemo = onLoadArabicDemo,
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 820.dp)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Video viewport / Script Stage with optional OCR crop band & optional subtitle overlay
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(MaterialTheme.shapes.large)
                        .background(Color(0xFF070A0F))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large),
                ) {
                    if (hasRealVideo) {
                        AndroidView(
                            factory = { ctx ->
                                TextureView(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    )
                                    exoPlayer.setVideoTextureView(this)
                                    textureViewRef = this
                                }
                            },
                            update = { tv ->
                                textureViewRef = tv
                                exoPlayer.setVideoTextureView(tv)
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        val previewPainter = if (LocalInspectionMode.current) {
                            painterResource(R.drawable.img_player_standby)
                        } else null
                        AsyncImage(
                            model = R.drawable.img_player_standby,
                            contentDescription = "Script voice dubbing stage",
                            placeholder = previewPainter,
                            error = previewPainter,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color(0x88070A0F), Color(0xCC070A0F))
                                    )
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(20.dp),
                            ) {
                                VoiceWaveformVisualizer(
                                    isActive = isPlaying || state.ttsState.isSpeaking,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .width(180.dp)
                                        .height(34.dp),
                                )
                                Text(
                                    text = project.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color(0xFFF8FAFC),
                                )
                                if (activeCue != null) {
                                    val dir = if (activeCue.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                                    CompositionLocalProvider(LocalLayoutDirection provides dir) {
                                        Text(
                                            text = if (state.settings.preserveArabicHarakat) activeCue.text
                                            else ArabicTextUtils.stripHarakat(activeCue.text),
                                            style = if (activeCue.isRtl) ArabicSubtitleStyle else MaterialTheme.typography.bodyLarge,
                                            color = Color(0xFFFFE0A6),
                                            textAlign = TextAlign.Center,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                } else {
                                    Text(
                                        text = "Tap Play to hear multi-speaker Arabic harakat dubbing",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFFCBD5E1),
                                    )
                                }
                            }
                        }
                    }

                    // Top viewport HUD: active speaker & ducking indicator
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (state.ttsState.isSpeaking) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = Color(0xCC0B0F15),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.VolumeDown,
                                        contentDescription = "Audio ducked",
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = "${state.ttsState.lastSpeakerLabel} speaking",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFFF8FAFC),
                                    )
                                }
                            }
                        } else {
                            Spacer(modifier = Modifier.width(1.dp))
                        }

                        IconButton(
                            onClick = onToggleOverlay,
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = Color(0xB30B0F15),
                                contentColor = if (state.settings.showSubtitlesOverlay) MaterialTheme.colorScheme.primary else Color(0xFFCBD5E1),
                            ),
                            modifier = Modifier.testTag("toggle_subtitle_overlay_button"),
                        ) {
                            Icon(
                                imageVector = if (state.settings.showSubtitlesOverlay) Icons.Rounded.ClosedCaption else Icons.Rounded.ClosedCaptionDisabled,
                                contentDescription = "Toggle on-screen captions",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    // Adjustable Screen OCR crop region overlay
                    if (state.playbackMode == PlaybackMode.SCREEN_OCR) {
                        val topFrac = state.settings.ocrCropTopFraction.coerceIn(0.45f, 0.88f)
                        val bottomFrac = state.settings.ocrCropBottomFraction.coerceIn(topFrac + 0.08f, 0.99f)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 14.dp),
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .padding(bottom = ((1f - bottomFrac) * 180).dp)
                                    .height((((bottomFrac - topFrac) * 180).dp).coerceAtLeast(32.dp))
                                    .border(1.5.dp, MaterialTheme.colorScheme.secondary, RoundedCornerShape(8.dp)),
                            ) {
                                Box(contentAlignment = Alignment.TopEnd, modifier = Modifier.padding(4.dp)) {
                                    Text(
                                        text = if (state.ocrActive) "OCR SCANNING" else "OCR CROP BAND",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary,
                                    )
                                }
                            }
                        }
                    }

                    // Optional on-screen subtitle caption (hidden by default since voice replaces subtitles)
                    if (hasRealVideo && state.settings.showSubtitlesOverlay && activeCue != null) {
                        Surface(
                            color = Color(0xCC0B0F15),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(12.dp),
                        ) {
                            val dir = if (activeCue.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                            CompositionLocalProvider(LocalLayoutDirection provides dir) {
                                Text(
                                    text = if (state.settings.preserveArabicHarakat) activeCue.text
                                    else ArabicTextUtils.stripHarakat(activeCue.text),
                                    style = if (activeCue.isRtl) ArabicSubtitleStyle else MaterialTheme.typography.bodyLarge,
                                    color = Color(0xFFF8FAFC),
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }

                // Transport Scrubber + Controls
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Slider(
                            value = positionMs.toFloat().coerceIn(0f, durationMs.coerceAtLeast(1L).toFloat()),
                            onValueChange = { seekTo(it.toLong()) },
                            valueRange = 0f..durationMs.coerceAtLeast(1L).toFloat(),
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                            ),
                            modifier = Modifier.testTag("video_scrubber"),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = formatTimecode(positionMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                IconButton(
                                    onClick = { seekTo(positionMs - 5_000L) },
                                    modifier = Modifier.testTag("rewind_5s_button"),
                                ) {
                                    Icon(Icons.Rounded.Replay5, contentDescription = "Back 5 seconds")
                                }
                                FilledIconButton(
                                    onClick = togglePlay,
                                    shape = CircleShape,
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary,
                                    ),
                                    modifier = Modifier
                                        .size(52.dp)
                                        .testTag("play_pause_button"),
                                ) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = if (isPlaying) "Pause" else "Play",
                                        modifier = Modifier.size(28.dp),
                                    )
                                }
                                IconButton(
                                    onClick = { seekTo(positionMs + 5_000L) },
                                    modifier = Modifier.testTag("forward_5s_button"),
                                ) {
                                    Icon(Icons.Rounded.Forward5, contentDescription = "Forward 5 seconds")
                                }
                            }
                            Text(
                                text = formatShortTime(durationMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // Engine Mode Switcher: Subtitle Dub | Screen OCR | Voice Translate
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    PlaybackMode.entries.forEachIndexed { idx, mode ->
                        SegmentedButton(
                            selected = state.playbackMode == mode,
                            onClick = { onModeChange(mode) },
                            shape = SegmentedButtonDefaults.itemShape(idx, PlaybackMode.entries.size),
                            modifier = Modifier.testTag("mode_tab_${mode.name.lowercase()}"),
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // Mode-specific Workspace
                when (state.playbackMode) {
                    PlaybackMode.SUBTITLE_DUB -> {
                        // Quick Actions: Attach Subs / Analyze Pitch
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = { onAttachSubtitle(project.id) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("player_attach_subtitle_button"),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Icon(Icons.Rounded.Subtitles, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (state.activeCues.isEmpty()) "Attach SRT/VTT/ASS" else "Change Subs", maxLines = 1)
                            }
                            FilledTonalButton(
                                onClick = onAnalyzePitch,
                                enabled = hasRealVideo && state.activeCues.isNotEmpty() && !state.isAnalyzingPitch,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("analyze_pitch_button"),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                if (state.isAnalyzingPitch) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                } else {
                                    Icon(Icons.Rounded.AutoGraph, contentDescription = null, modifier = Modifier.size(17.dp))
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (state.isAnalyzingPitch) "Analyzing…" else "Match Pitch", maxLines = 1)
                            }
                        }

                        if (state.activeCues.isEmpty()) {
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = "No subtitle track attached",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = "Attach an .srt, .vtt, or .ass file for exact start-to-end voice dubbing, or switch to Screen OCR for hardcoded captions or Voice Translate when there are no subtitles at all.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        } else {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(bottom = 12.dp),
                            ) {
                                items(state.activeCues, key = { it.id }) { cue ->
                                    val spColor = parseSpeakerColor(
                                        speakerColors[cue.speakerLabel]?.colorHex.orEmpty(),
                                        MaterialTheme.colorScheme.secondary,
                                    )
                                    SubtitleCueCard(
                                        cue = cue,
                                        speakerColor = spColor,
                                        isActive = cue.id == activeCue?.id,
                                        preserveHarakat = state.settings.preserveArabicHarakat,
                                        onClick = { seekTo(cue.startMs) },
                                    )
                                }
                            }
                        }
                    }

                    PlaybackMode.SCREEN_OCR -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(bottom = 12.dp),
                        ) {
                            item {
                                Surface(
                                    shape = MaterialTheme.shapes.large,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.CenterFocusStrong,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.secondary,
                                                )
                                                Text(
                                                    text = "Hardcoded Subtitle Reader",
                                                    style = MaterialTheme.typography.titleMedium,
                                                )
                                            }
                                            Button(
                                                onClick = { onToggleOcr(!state.ocrActive) },
                                                enabled = hasRealVideo,
                                                modifier = Modifier.testTag("toggle_ocr_scan_button"),
                                            ) {
                                                Text(if (state.ocrActive) "Stop Scan" else "Start Scan")
                                            }
                                        }
                                        Text(
                                            text = "Crop top position (${(state.settings.ocrCropTopFraction * 100).toInt()}%)",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Slider(
                                            value = state.settings.ocrCropTopFraction,
                                            onValueChange = { top ->
                                                onCropBandChange(top, (top + 0.22f).coerceAtMost(0.99f))
                                            },
                                            valueRange = 0.45f..0.84f,
                                        )
                                        if (state.lastOcrText.isNotBlank()) {
                                            Surface(
                                                shape = MaterialTheme.shapes.small,
                                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Column(modifier = Modifier.padding(10.dp)) {
                                                    Text("Latest Detected Caption", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                                                    Text(state.lastOcrText, style = MaterialTheme.typography.bodyLarge)
                                                    if (state.lastOcrTranslatedText.isNotBlank()) {
                                                        Spacer(modifier = Modifier.height(4.dp))
                                                        val transRtl = ArabicTextUtils.isMostlyRtl(state.lastOcrTranslatedText)
                                                        CompositionLocalProvider(
                                                            LocalLayoutDirection provides if (transRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                                                        ) {
                                                            Text(
                                                                text = state.lastOcrTranslatedText,
                                                                style = if (transRtl) ArabicSubtitleStyle else MaterialTheme.typography.bodyLarge,
                                                                color = MaterialTheme.colorScheme.primary,
                                                                modifier = Modifier.fillMaxWidth(),
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        Surface(
                                            shape = MaterialTheme.shapes.small,
                                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text(
                                                text = stringResource(R.string.ocr_limitation_note),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.padding(10.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    PlaybackMode.VOICE_TRANSLATE -> {
                        val srcName = SUPPORTED_TRANSLATION_LANGUAGES.firstOrNull { it.code == state.settings.translateSourceLang }?.name ?: state.settings.translateSourceLang
                        val tgtName = SUPPORTED_TRANSLATION_LANGUAGES.firstOrNull { it.code == state.settings.translateTargetLang }?.name ?: state.settings.translateTargetLang
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(bottom = 12.dp),
                        ) {
                            item {
                                Surface(
                                    shape = MaterialTheme.shapes.large,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Translate,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                )
                                                Column {
                                                    Text("Live Voice Translation", style = MaterialTheme.typography.titleMedium)
                                                    Text(
                                                        "$srcName → $tgtName • Tone Matched",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                }
                                            }
                                            Button(
                                                onClick = {
                                                    if (state.translatorState.isListening) {
                                                        onStopVoiceTranslate()
                                                    } else {
                                                        val hasPerm = ContextCompat.checkSelfPermission(
                                                            context, Manifest.permission.RECORD_AUDIO
                                                        ) == PackageManager.PERMISSION_GRANTED
                                                        if (hasPerm) {
                                                            onStartVoiceTranslate()
                                                        } else {
                                                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                                        }
                                                    }
                                                },
                                                modifier = Modifier.testTag("toggle_voice_translate_button"),
                                            ) {
                                                Icon(
                                                    imageVector = if (state.translatorState.isListening) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(if (state.translatorState.isListening) "Stop" else "Listen")
                                            }
                                        }

                                        VoiceWaveformVisualizer(
                                            isActive = state.translatorState.isListening,
                                            color = MaterialTheme.colorScheme.secondary,
                                            energyBoost = (state.translatorState.liveRmsDb / 15f).coerceIn(0f, 0.4f),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(34.dp),
                                        )

                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            SpeakerPill(
                                                label = "Est. Pitch ${String.format("%.2fx", state.translatorState.estimatedPitchMultiplier)}",
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                            SpeakerPill(
                                                label = "Cadence ${String.format("%.2fx", state.translatorState.estimatedRateMultiplier)}",
                                                color = MaterialTheme.colorScheme.secondary,
                                            )
                                        }

                                        AnimatedVisibility(visible = state.translatorState.liveSourceText.isNotBlank()) {
                                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Text("Heard Speech", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                Text(state.translatorState.liveSourceText, style = MaterialTheme.typography.bodyLarge)
                                            }
                                        }
                                        AnimatedVisibility(visible = state.translatorState.liveTranslatedText.isNotBlank()) {
                                            Surface(
                                                shape = MaterialTheme.shapes.small,
                                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Column(modifier = Modifier.padding(12.dp)) {
                                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                        Icon(Icons.Rounded.VolumeUp, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                                        Text("Dubbed Output", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                                    }
                                                    Spacer(modifier = Modifier.height(4.dp))
                                                    val isRtl = ArabicTextUtils.isMostlyRtl(state.translatorState.liveTranslatedText)
                                                    CompositionLocalProvider(
                                                        LocalLayoutDirection provides if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                                                    ) {
                                                        Text(
                                                            text = state.translatorState.liveTranslatedText,
                                                            style = if (isRtl) ArabicSubtitleStyle else MaterialTheme.typography.bodyLarge,
                                                            modifier = Modifier.fillMaxWidth(),
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        Text(
                                            text = state.translatorState.statusMessage
                                                ?: "Plays translated speech using offline ML Kit packs & native TTS matched to live vocal loudness/cadence. Download language packs in Settings for 100% offline use.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoVideoSelectedState(
    onImportVideo: () -> Unit,
    onLoadArabicDemo: () -> Unit,
) {
    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_player_standby)
    } else null
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AsyncImage(
            model = R.drawable.img_player_standby,
            contentDescription = "Select a video to start dubbing",
            placeholder = previewPainter,
            error = previewPainter,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .widthIn(max = 320.dp)
                .fillMaxWidth()
                .aspectRatio(4f / 3f)
                .clip(MaterialTheme.shapes.large),
        )
        Spacer(modifier = Modifier.height(18.dp))
        Text("No Video Open", style = MaterialTheme.typography.headlineMedium)
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Open a local video from your device or launch the Arabic harakat demo script to hear multi-speaker TTS dubbing.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onImportVideo, modifier = Modifier.testTag("player_empty_open_video")) {
                Icon(Icons.Rounded.VideoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Open Video")
            }
            OutlinedButton(onClick = onLoadArabicDemo, modifier = Modifier.testTag("player_empty_demo")) {
                Text("Arabic Demo")
            }
        }
    }
}
