package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.view.TextureView
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.ClosedCaptionDisabled
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Forward5
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import coil.compose.AsyncImage
import com.example.R
import com.example.data.preferences.UserSettings
import com.example.engine.subtitle.ArabicTextUtils
import com.example.engine.translate.SUPPORTED_TRANSLATION_LANGUAGES
import com.example.ui.PlaybackMode
import com.example.ui.VoxDubUiState
import com.example.ui.components.SpeakerPill
import com.example.ui.components.SubtitleCueCard
import com.example.ui.components.SubtitleStyleControls
import com.example.ui.components.VoiceWaveformVisualizer
import com.example.ui.components.formatShortTime
import com.example.ui.components.formatTimecode
import com.example.ui.components.parseSpeakerColor
import com.example.ui.components.parseSubtitleColor
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.theme.ArabicSubtitleStyle
import kotlinx.coroutines.delay
import java.util.Locale

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    state: VoxDubUiState,
    onImportVideo: () -> Unit,
    onAttachSubtitle: (Long) -> Unit,
    onExportSubtitle: (com.example.data.db.VideoProjectEntity) -> Unit = {},
    onLoadArabicDemo: () -> Unit,
    onModeChange: (PlaybackMode) -> Unit,
    onPositionTick: (Long, Boolean) -> Unit,
    onPersistPosition: (Long, Long, Long) -> Unit,
    onSeekPerformed: () -> Unit,
    onPaused: () -> Unit,
    onToggleOverlay: () -> Unit,
    onToggleOcr: (Boolean) -> Unit,
    onOcrBitmap: (Bitmap, Boolean) -> Unit,
    onScanFullVideo: () -> Unit = {},
    onCancelFullVideoScan: () -> Unit = {},
    onCropBandChange: (Float, Float) -> Unit,
    onOcrScriptChange: (String) -> Unit = {},
    onSelectPair: (String, String) -> Unit = { _, _ -> },
    onStripAndConvertAudio: () -> Unit,
    onCancelStripAudio: () -> Unit = {},
    onSetSubtitleOffset: (Int) -> Unit = {},
    onStartVoiceTranslate: () -> Unit,
    onStopVoiceTranslate: () -> Unit,
    onAnalyzePitch: () -> Unit,
    isFullscreen: Boolean = false,
    onFullscreenChange: (Boolean) -> Unit = {},
    onUpdateSettings: ((UserSettings) -> UserSettings) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val s = LocalAppStrings.current
    val project = state.activeProject
    val hasRealVideo = project != null && project.uriString.isNotBlank()

    var isPlaying by remember(project?.id) { mutableStateOf(false) }
    var positionMs by remember(project?.id) { mutableLongStateOf(project?.lastPositionMs ?: 0L) }
    var durationMs by remember(project?.id) { mutableLongStateOf(project?.durationMs ?: 0L) }
    var videoWidth by remember(project?.id) { mutableIntStateOf(0) }
    var videoHeight by remember(project?.id) { mutableIntStateOf(0) }
    var videoPixelRatio by remember(project?.id) { mutableFloatStateOf(1f) }
    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }
    var showStyleSheet by remember { mutableStateOf(false) }
    var showFullscreenControls by remember { mutableStateOf(true) }
    // null = auto based on video aspect ratio; true = forced landscape; false = forced portrait
    var manualLandscapeOverride by remember { mutableStateOf<Boolean?>(null) }

    // Keep screen awake while video or demo script is playing
    DisposableEffect(isPlaying, view) {
        view.keepScreenOn = isPlaying
        onDispose {
            view.keepScreenOn = false
        }
    }

    BackHandler(enabled = isFullscreen) {
        onFullscreenChange(false)
    }

    // Auto-orient fullscreen based on real video aspect ratio, with manual Rotate override
    val isVideoLandscape = remember(videoWidth, videoHeight, videoPixelRatio) {
        if (videoWidth > 0 && videoHeight > 0) {
            (videoWidth * videoPixelRatio) >= videoHeight
        } else {
            true
        }
    }

    DisposableEffect(isFullscreen, manualLandscapeOverride, isVideoLandscape) {
        val activity = context.findActivity()
        val window = activity?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, view)
            if (isFullscreen) {
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
                val wantLandscape = manualLandscapeOverride ?: isVideoLandscape
                activity.requestedOrientation = if (wantLandscape) {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                }
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                manualLandscapeOverride = null
            }
        }
        onDispose {
            if (isFullscreen && window != null) {
                WindowCompat.getInsetsController(window, view).show(WindowInsetsCompat.Type.systemBars())
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onStartVoiceTranslate()
    }

    val exoPlayer = remember(context) {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_OFF
        }
    }

    LaunchedEffect(project?.id, project?.uriString) {
        if (project != null && project.uriString.isNotBlank()) {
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

    DisposableEffect(exoPlayer, project?.id) {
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

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    videoWidth = videoSize.width
                    videoHeight = videoSize.height
                    videoPixelRatio = videoSize.pixelWidthHeightRatio.takeIf { it > 0f } ?: 1f
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            project?.let { onPersistPosition(it.id, positionMs, durationMs) }
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Exact subtitle position tick loop (every 100ms)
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

    val captureHighResFrame: () -> Bitmap? = {
        val tv = textureViewRef
        if (tv != null && tv.isAvailable && tv.width > 0 && tv.height > 0) {
            val maxW = 1280
            val scale = if (tv.width > maxW) maxW.toFloat() / tv.width else 1f
            val targetW = (tv.width * scale).toInt().coerceAtLeast(64)
            val targetH = (tv.height * scale).toInt().coerceAtLeast(64)
            runCatching { tv.getBitmap(targetW, targetH) }.getOrNull()
        } else null
    }

    // Continuous full-resolution OCR capture loop when scanning is enabled
    LaunchedEffect(state.ocrActive, state.playbackMode, state.settings.ocrIntervalMs, hasRealVideo) {
        while (state.ocrActive && state.playbackMode == PlaybackMode.SCREEN_OCR && hasRealVideo) {
            captureHighResFrame()?.let { bmp -> onOcrBitmap(bmp, false) }
            delay(state.settings.ocrIntervalMs.toLong().coerceAtLeast(450L))
        }
    }

    val speakerColors = remember(state.activeSpeakers) {
        state.activeSpeakers.associateBy { it.label }
    }
    val syncedPosMs = (positionMs - state.settings.subtitleOffsetMs.toLong()).coerceAtLeast(0L)
    val activeCue = remember(state.activeCues, syncedPosMs) {
        state.activeCues.firstOrNull { syncedPosMs >= it.startMs && syncedPosMs < it.endMs }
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

    // User-customizable subtitle overlay style colors
    val subTextColor = remember(state.settings.subtitleTextColorHex) {
        parseSubtitleColor(state.settings.subtitleTextColorHex, Color.White)
    }
    val subBgColor = remember(state.settings.subtitleBgColorHex, state.settings.subtitleBgOpacity) {
        parseSubtitleColor(state.settings.subtitleBgColorHex, Color(0xFF0B0F15))
            .copy(alpha = state.settings.subtitleBgOpacity.coerceIn(0f, 1f))
    }

    val renderStyledSubtitle: @Composable (com.example.data.db.SubtitleCueEntity, Modifier) -> Unit = { cue, subMod ->
        val dir = if (cue.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
        Surface(
            color = subBgColor,
            shape = RoundedCornerShape(10.dp),
            modifier = subMod,
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides dir) {
                Text(
                    text = if (state.settings.preserveArabicHarakat) cue.text
                    else ArabicTextUtils.stripHarakat(cue.text),
                    style = ArabicSubtitleStyle.copy(
                        fontSize = state.settings.subtitleFontSizeSp.sp,
                        lineHeight = (state.settings.subtitleFontSizeSp * 1.48f).sp,
                        shadow = if (state.settings.subtitleBgOpacity < 0.35f) {
                            Shadow(color = Color.Black, offset = Offset(0f, 2f), blurRadius = 6f)
                        } else null,
                    ),
                    color = subTextColor,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }

    val videoViewportContent: @Composable (Modifier) -> Unit = { viewportModifier ->
        BoxWithConstraints(
            modifier = viewportModifier
                .background(Color(0xFF070A0F))
                .clipToBounds()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = isFullscreen,
                ) {
                    showFullscreenControls = !showFullscreenControls
                },
        ) {
            val containerWidth = maxWidth
            val viewportHeight = maxHeight

            if (hasRealVideo) {
                // Compute exact TextureView dimensions for Fit / Crop / Stretch
                val videoAspect = if (videoWidth > 0 && videoHeight > 0) {
                    ((videoWidth * videoPixelRatio) / videoHeight.toFloat()).coerceIn(0.25f, 4.0f)
                } else {
                    16f / 9f
                }
                val containerAspect = if (viewportHeight.value > 0f) {
                    containerWidth.value / viewportHeight.value
                } else {
                    16f / 9f
                }
                val videoModifier = when (state.settings.videoScaleMode) {
                    "stretch" -> Modifier.fillMaxSize()
                    "crop" -> if (containerAspect > videoAspect) {
                        Modifier.width(containerWidth).height(containerWidth / videoAspect)
                    } else {
                        Modifier.height(viewportHeight).width(viewportHeight * videoAspect)
                    }
                    else -> // "fit"
                        if (containerAspect > videoAspect) {
                            Modifier.height(viewportHeight).width(viewportHeight * videoAspect)
                        } else {
                            Modifier.width(containerWidth).height(containerWidth / videoAspect)
                        }
                }
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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
                        modifier = videoModifier,
                    )
                }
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
                        .background(Brush.verticalGradient(listOf(Color(0x88070A0F), Color(0xCC070A0F)))),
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
                            modifier = Modifier.width(180.dp).height(34.dp),
                        )
                        Text(
                            text = project?.title.orEmpty(),
                            style = MaterialTheme.typography.titleMedium,
                            color = Color(0xFFF8FAFC),
                        )
                        if (activeCue != null) {
                            renderStyledSubtitle(activeCue, Modifier.padding(horizontal = 8.dp))
                        } else {
                            Text(
                                text = s.tapPlayDemoHint,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFCBD5E1),
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }

            // Top viewport HUD (always shown in normal mode; slow fade in/out in fullscreen)
            AnimatedVisibility(
                visible = !isFullscreen || showFullscreenControls,
                enter = fadeIn(animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing)),
                exit = fadeOut(animationSpec = tween(durationMillis = 720, easing = FastOutSlowInEasing)),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (isFullscreen) Brush.verticalGradient(listOf(Color(0xCC070A0F), Color.Transparent))
                            else Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
                        )
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.ttsState.isSpeaking) {
                        Surface(shape = RoundedCornerShape(50), color = Color(0xCC0B0F15)) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.VolumeDown,
                                    contentDescription = "Audio ducked",
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = "${state.ttsState.lastSpeakerLabel} ${s.speakingSuffix}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFF8FAFC),
                                )
                            }
                        }
                    } else if (isFullscreen && project != null) {
                        Text(
                            text = project.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = Color(0xFFF8FAFC),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = { showStyleSheet = true },
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = Color(0xB30B0F15),
                                contentColor = Color(0xFFCBD5E1),
                            ),
                            modifier = Modifier.testTag("subtitle_style_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = s.subtitleStyleTitle,
                                modifier = Modifier.size(20.dp),
                            )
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
                        if (hasRealVideo) {
                            val nextScale = when (state.settings.videoScaleMode) {
                                "fit" -> "crop"
                                "crop" -> "stretch"
                                else -> "fit"
                            }
                            val scaleLabel = when (state.settings.videoScaleMode) {
                                "crop" -> s.scaleCrop
                                "stretch" -> s.scaleStretch
                                else -> s.scaleFit
                            }
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = Color(0xB30B0F15),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clickable { onUpdateSettings { it.copy(videoScaleMode = nextScale) } }
                                    .testTag("cycle_scale_mode_button"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AspectRatio,
                                        contentDescription = scaleLabel,
                                        tint = Color(0xFFF8FAFC),
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(scaleLabel, style = MaterialTheme.typography.labelSmall, color = Color(0xFFF8FAFC))
                                }
                            }
                        }
                        if (isFullscreen) {
                            IconButton(
                                onClick = {
                                    val currentlyLandscape = manualLandscapeOverride ?: isVideoLandscape
                                    manualLandscapeOverride = !currentlyLandscape
                                },
                                colors = IconButtonDefaults.iconButtonColors(
                                    containerColor = Color(0xB30B0F15),
                                    contentColor = if (manualLandscapeOverride != null) MaterialTheme.colorScheme.secondary else Color(0xFFCBD5E1),
                                ),
                                modifier = Modifier.testTag("rotate_fullscreen_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ScreenRotation,
                                    contentDescription = s.rotateScreen,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                showFullscreenControls = true
                                onFullscreenChange(!isFullscreen)
                            },
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = Color(0xB30B0F15),
                                contentColor = Color(0xFFF8FAFC),
                            ),
                            modifier = Modifier.testTag("toggle_fullscreen_button"),
                        ) {
                            Icon(
                                imageVector = if (isFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                                contentDescription = if (isFullscreen) s.fullscreenExit else s.fullscreenEnter,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }

            // Exact-geometry Screen OCR crop band matching bitmap pixel fractions 1:1
            if (state.playbackMode == PlaybackMode.SCREEN_OCR) {
                val topFrac = state.settings.ocrCropTopFraction.coerceIn(0.05f, 0.90f)
                val bottomFrac = state.settings.ocrCropBottomFraction.coerceIn(topFrac + 0.08f, 1.0f)
                val bandTop = viewportHeight * topFrac
                val bandHeight = (viewportHeight * (bottomFrac - topFrac)).coerceAtLeast(24.dp)
                Surface(
                    color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .offset(y = bandTop)
                        .height(bandHeight)
                        .padding(horizontal = 4.dp)
                        .border(1.5.dp, MaterialTheme.colorScheme.secondary, RoundedCornerShape(6.dp)),
                ) {
                    Box(contentAlignment = Alignment.TopEnd, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) {
                        Text(
                            text = if (state.ocrActive) "${s.ocrScanningPrefix} (${state.ocrFramesScanned})" else s.ocrCropBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                }
            }

            // Live styled subtitle overlay (Subtitle Dub cues OR live Screen OCR captions)
            val ocrDisplayText = if (state.playbackMode == PlaybackMode.SCREEN_OCR) {
                state.lastOcrTranslatedText.ifBlank { state.lastOcrText }
            } else ""
            if (hasRealVideo && state.settings.showSubtitlesOverlay && activeCue != null && state.playbackMode != PlaybackMode.SCREEN_OCR) {
                val subtitleBottomPad by animateDpAsState(
                    targetValue = if (isFullscreen && showFullscreenControls) 92.dp else 14.dp,
                    animationSpec = tween(durationMillis = 600, easing = FastOutSlowInEasing),
                    label = "fullscreen_subtitle_bottom_pad",
                )
                renderStyledSubtitle(
                    activeCue,
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(
                            horizontal = 16.dp,
                            vertical = subtitleBottomPad,
                        ),
                )
            } else if (hasRealVideo && state.playbackMode == PlaybackMode.SCREEN_OCR && ocrDisplayText.isNotBlank()) {
                val isRtlOcr = ArabicTextUtils.isMostlyRtl(ocrDisplayText)
                Surface(
                    color = subBgColor,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    CompositionLocalProvider(LocalLayoutDirection provides if (isRtlOcr) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                        Text(
                            text = if (state.settings.preserveArabicHarakat) ocrDisplayText else ArabicTextUtils.stripHarakat(ocrDisplayText),
                            style = ArabicSubtitleStyle.copy(
                                fontSize = state.settings.subtitleFontSizeSp.sp,
                                lineHeight = (state.settings.subtitleFontSizeSp * 1.48f).sp,
                            ),
                            color = subTextColor,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            // Fullscreen bottom transport controls overlay (slow pure fade in/out)
            if (isFullscreen) {
                AnimatedVisibility(
                    visible = showFullscreenControls,
                    enter = fadeIn(animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing)),
                    exit = fadeOut(animationSpec = tween(durationMillis = 720, easing = FastOutSlowInEasing)),
                    modifier = Modifier.align(Alignment.BottomCenter),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xD9070A0F))))
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Slider(
                            value = positionMs.toFloat().coerceIn(0f, durationMs.coerceAtLeast(1L).toFloat()),
                            onValueChange = { seekTo(it.toLong()) },
                            valueRange = 0f..durationMs.coerceAtLeast(1L).toFloat(),
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = Color(0x66FFFFFF),
                            ),
                            modifier = Modifier.testTag("fullscreen_video_scrubber"),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(formatTimecode(positionMs), style = MaterialTheme.typography.labelSmall, color = Color(0xFFF8FAFC))
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                IconButton(onClick = { seekTo(positionMs - 5_000L) }) {
                                    Icon(Icons.Rounded.Replay5, contentDescription = s.back5s, tint = Color(0xFFF8FAFC))
                                }
                                FilledIconButton(
                                    onClick = togglePlay,
                                    shape = CircleShape,
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary,
                                    ),
                                    modifier = Modifier.size(50.dp).testTag("fullscreen_play_pause_button"),
                                ) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = if (isPlaying) s.pause else s.play,
                                        modifier = Modifier.size(28.dp),
                                    )
                                }
                                IconButton(onClick = { seekTo(positionMs + 5_000L) }) {
                                    Icon(Icons.Rounded.Forward5, contentDescription = s.forward5s, tint = Color(0xFFF8FAFC))
                                }
                            }
                            Text(formatShortTime(durationMs), style = MaterialTheme.typography.labelSmall, color = Color(0xFFF8FAFC))
                        }
                    }
                }
            }
        }
    }

    if (showStyleSheet) {
        ModalBottomSheet(
            onDismissRequest = { showStyleSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(s.subtitleStyleTitle, style = MaterialTheme.typography.titleLarge)
                // Manual Subtitle Sync Offset inside live sheet
                SubtitleSyncOffsetRow(
                    offsetMs = state.settings.subtitleOffsetMs,
                    onOffsetChange = { newOffset ->
                        val clamped = newOffset.coerceIn(-60_000, 60_000)
                        onSetSubtitleOffset(clamped)
                    },
                )
                SubtitleStyleControls(
                    settings = state.settings,
                    onUpdateSettings = onUpdateSettings,
                    showPreview = true,
                )
            }
        }
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = if (isFullscreen) Alignment.Center else Alignment.TopCenter) {
        if (project == null) {
            NoVideoSelectedState(
                onImportVideo = onImportVideo,
                onLoadArabicDemo = onLoadArabicDemo,
            )
        } else if (isFullscreen) {
            videoViewportContent(Modifier.fillMaxSize())
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 820.dp)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                videoViewportContent(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(MaterialTheme.shapes.large)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
                )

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
                            Text(formatTimecode(positionMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                IconButton(onClick = { seekTo(positionMs - 5_000L) }, modifier = Modifier.testTag("rewind_5s_button")) {
                                    Icon(Icons.Rounded.Replay5, contentDescription = s.back5s)
                                }
                                FilledIconButton(
                                    onClick = togglePlay,
                                    shape = CircleShape,
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary,
                                    ),
                                    modifier = Modifier.size(52.dp).testTag("play_pause_button"),
                                ) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = if (isPlaying) s.pause else s.play,
                                        modifier = Modifier.size(28.dp),
                                    )
                                }
                                IconButton(onClick = { seekTo(positionMs + 5_000L) }, modifier = Modifier.testTag("forward_5s_button")) {
                                    Icon(Icons.Rounded.Forward5, contentDescription = s.forward5s)
                                }
                            }
                            Text(formatShortTime(durationMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                // Engine Mode Switcher
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    PlaybackMode.entries.forEachIndexed { idx, mode ->
                        val modeLabel = when (mode) {
                            PlaybackMode.SUBTITLE_DUB -> s.modeSubtitleDub
                            PlaybackMode.SCREEN_OCR -> s.modeScreenOcr
                            PlaybackMode.VOICE_TRANSLATE -> s.modeVoiceTranslate
                        }
                        SegmentedButton(
                            selected = state.playbackMode == mode,
                            onClick = { onModeChange(mode) },
                            shape = SegmentedButtonDefaults.itemShape(idx, PlaybackMode.entries.size),
                            modifier = Modifier.testTag("mode_tab_${mode.name.lowercase()}"),
                        ) {
                            Text(modeLabel, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                when (state.playbackMode) {
                    PlaybackMode.SUBTITLE_DUB -> {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { onAttachSubtitle(project.id) },
                                modifier = Modifier.weight(1f).testTag("player_attach_subtitle_button"),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Icon(Icons.Rounded.Subtitles, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (state.activeCues.isEmpty()) s.attachSrtVttAss else s.changeSubs, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            FilledTonalButton(
                                onClick = onAnalyzePitch,
                                enabled = hasRealVideo && state.activeCues.isNotEmpty() && !state.isAnalyzingPitch,
                                modifier = Modifier.weight(1f).testTag("analyze_pitch_button"),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                if (state.isAnalyzingPitch) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Rounded.AutoGraph, contentDescription = null, modifier = Modifier.size(17.dp))
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (state.isAnalyzingPitch) s.profiling else s.matchPitchYin, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }

                        // Export generated/loaded subtitles as UTF-8 SRT + Manual Sync Offset Control
                        if (state.activeCues.isNotEmpty()) {
                            OutlinedButton(
                                onClick = { onExportSubtitle(project) },
                                modifier = Modifier.fillMaxWidth().testTag("export_subtitle_srt_button"),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("${s.exportSrtBtn} (${state.activeCues.size})", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            SubtitleSyncOffsetRow(
                                offsetMs = state.settings.subtitleOffsetMs,
                                onOffsetChange = { newOffset ->
                                    val clamped = newOffset.coerceIn(-60_000, 60_000)
                                    onSetSubtitleOffset(clamped)
                                },
                            )
                        }

                        if (state.activeCues.isEmpty()) {
                            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(s.noSubtitleAttached, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = s.noSubtitleAttachedDesc,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        } else {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(bottom = 12.dp),
                            ) {
                                items(state.activeCues, key = { it.id }) { cue ->
                                    val spColor = parseSpeakerColor(speakerColors[cue.speakerLabel]?.colorHex.orEmpty(), MaterialTheme.colorScheme.secondary)
                                    SubtitleCueCard(
                                        cue = cue,
                                        speakerColor = spColor,
                                        isActive = cue.id == activeCue?.id,
                                        preserveHarakat = state.settings.preserveArabicHarakat,
                                        offsetMs = state.settings.subtitleOffsetMs,
                                        untranscribedHint = s.untranscribedCueHint,
                                        onClick = { seekTo((cue.startMs + state.settings.subtitleOffsetMs).coerceAtLeast(0L)) },
                                    )
                                }
                            }
                        }
                    }

                    PlaybackMode.SCREEN_OCR -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(bottom = 12.dp),
                        ) {
                            // Primary: Pre-scan the entire video into local Room subtitles for smooth real-time Arabic dubbing
                            item {
                                Surface(
                                    shape = MaterialTheme.shapes.large,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), MaterialTheme.shapes.large),
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Icon(Icons.Rounded.Subtitles, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(s.fullVideoScanTitle, style = MaterialTheme.typography.titleMedium)
                                                Text(
                                                    text = s.fullVideoScanDesc,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }

                                        // OCR Script Selector (Auto / English / Japanese / Arabic)
                                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                            val scriptOptions = listOf(
                                                "auto" to if (s.isArabic) "تلقائي" else "Auto",
                                                "en" to "EN",
                                                "ja" to "日本語",
                                                "ar" to "عربي",
                                            )
                                            scriptOptions.forEachIndexed { idx, (code, label) ->
                                                SegmentedButton(
                                                    selected = state.settings.ocrScript == code,
                                                    onClick = { onOcrScriptChange(code) },
                                                    shape = SegmentedButtonDefaults.itemShape(idx, scriptOptions.size),
                                                    modifier = Modifier.testTag("ocr_script_$code"),
                                                ) {
                                                    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                            }
                                        }

                                        Text("${s.topEdge} (${(state.settings.ocrCropTopFraction * 100).toInt()}%)", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Slider(
                                            value = state.settings.ocrCropTopFraction,
                                            onValueChange = { top ->
                                                val bottom = state.settings.ocrCropBottomFraction.coerceAtLeast(top + 0.10f).coerceAtMost(1.0f)
                                                onCropBandChange(top, bottom)
                                            },
                                            valueRange = 0.25f..0.88f,
                                        )
                                        Text("${s.bottomEdge} (${(state.settings.ocrCropBottomFraction * 100).toInt()}%)", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Slider(
                                            value = state.settings.ocrCropBottomFraction,
                                            onValueChange = { bottom ->
                                                val top = state.settings.ocrCropTopFraction.coerceAtMost(bottom - 0.10f).coerceAtLeast(0.10f)
                                                onCropBandChange(top, bottom)
                                            },
                                            valueRange = 0.40f..1.0f,
                                        )

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Button(
                                                onClick = onScanFullVideo,
                                                enabled = hasRealVideo && !state.isScanningVideoOcr,
                                                modifier = Modifier.weight(1f).testTag("scan_full_video_ocr_button"),
                                            ) {
                                                if (state.isScanningVideoOcr) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(16.dp),
                                                        strokeWidth = 2.dp,
                                                        color = MaterialTheme.colorScheme.onPrimary,
                                                    )
                                                    Spacer(modifier = Modifier.width(8.dp))
                                                    Text(
                                                        text = "${(state.videoOcrProgress * 100).toInt()}%",
                                                        maxLines = 1,
                                                    )
                                                } else {
                                                    Icon(Icons.Rounded.Subtitles, contentDescription = null, modifier = Modifier.size(18.dp))
                                                    Spacer(modifier = Modifier.width(8.dp))
                                                    Text(s.fullVideoScanBtn, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                            }
                                            if (state.isScanningVideoOcr) {
                                                OutlinedButton(
                                                    onClick = onCancelFullVideoScan,
                                                    modifier = Modifier.testTag("cancel_full_video_ocr_button"),
                                                ) {
                                                    Text(s.cancelLabel, maxLines = 1)
                                                }
                                            }
                                        }

                                        if (state.isScanningVideoOcr) {
                                            LinearProgressIndicator(
                                                progress = { state.videoOcrProgress.coerceIn(0f, 1f) },
                                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                                            )
                                        }
                                        if (!state.videoOcrProgressText.isNullOrBlank()) {
                                            Text(
                                                text = state.videoOcrProgressText,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (state.isScanningVideoOcr) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                                            )
                                        }
                                    }
                                }
                            }

                            // Secondary: Test crop band with Scan Now or run live frame-by-frame OCR
                            item {
                                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                Icon(Icons.Rounded.CenterFocusStrong, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                                                Text(s.liveOcrSecondaryTitle, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                OutlinedButton(
                                                    onClick = { captureHighResFrame()?.let { bmp -> onOcrBitmap(bmp, true) } },
                                                    enabled = hasRealVideo && !state.isScanningVideoOcr,
                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                                    modifier = Modifier.testTag("ocr_scan_now_button"),
                                                ) {
                                                    Text(s.scanNow)
                                                }
                                                FilledTonalButton(
                                                    onClick = { onToggleOcr(!state.ocrActive) },
                                                    enabled = hasRealVideo && !state.isScanningVideoOcr,
                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                                    modifier = Modifier.testTag("toggle_ocr_scan_button"),
                                                ) {
                                                    Text(if (state.ocrActive) s.stop else s.autoScan)
                                                }
                                            }
                                        }

                                        if (state.ocrStatusNote != null) {
                                            Text(state.ocrStatusNote, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                                        }
                                        if (state.lastOcrText.isNotBlank()) {
                                            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f), modifier = Modifier.fillMaxWidth()) {
                                                Column(modifier = Modifier.padding(10.dp)) {
                                                    Text(s.detectedCaption, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                                                    val srcRtl = ArabicTextUtils.isMostlyRtl(state.lastOcrText)
                                                    CompositionLocalProvider(LocalLayoutDirection provides if (srcRtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                                                        Text(state.lastOcrText, style = if (srcRtl) ArabicSubtitleStyle else MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth())
                                                    }
                                                    if (state.lastOcrTranslatedText.isNotBlank()) {
                                                        Spacer(modifier = Modifier.height(4.dp))
                                                        val transRtl = ArabicTextUtils.isMostlyRtl(state.lastOcrTranslatedText)
                                                        CompositionLocalProvider(LocalLayoutDirection provides if (transRtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                                                            Text(state.lastOcrTranslatedText, style = if (transRtl) ArabicSubtitleStyle else MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.fillMaxWidth())
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f), modifier = Modifier.fillMaxWidth()) {
                                            Text(
                                                text = s.ocrHintNote,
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
                        val isSameLang = state.settings.translateSourceLang.equals(state.settings.translateTargetLang, ignoreCase = true)

                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(bottom = 12.dp),
                        ) {
                            // Primary: Strip Audio Directly From Video File -> Segment -> Pitch Cluster -> Convert/Translate
                            item {
                                Surface(
                                    shape = MaterialTheme.shapes.large,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), MaterialTheme.shapes.large),
                                ) {
                                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(s.stripConvertTitle, style = MaterialTheme.typography.titleMedium)
                                                Text(
                                                    text = if (isSameLang) "$srcName • ${s.directSameLangLabel}" else "$srcName → $tgtName • ${s.pitchMatched}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                        // Quick Language Pair Chips (EN -> AR, JA -> AR, AR -> AR)
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            FilterChip(
                                                selected = state.settings.translateSourceLang == "en" && state.settings.translateTargetLang == "ar",
                                                onClick = { onSelectPair("en", "ar") },
                                                label = { Text("EN → AR", maxLines = 1) },
                                                modifier = Modifier.testTag("quick_pair_en_ar"),
                                            )
                                            FilterChip(
                                                selected = state.settings.translateSourceLang == "ja" && state.settings.translateTargetLang == "ar",
                                                onClick = {
                                                    onSelectPair("ja", "ar")
                                                    onOcrScriptChange("ja")
                                                },
                                                label = { Text("JA → AR", maxLines = 1) },
                                                modifier = Modifier.testTag("quick_pair_ja_ar"),
                                            )
                                            FilterChip(
                                                selected = state.settings.translateSourceLang == "ar" && state.settings.translateTargetLang == "ar",
                                                onClick = {
                                                    onSelectPair("ar", "ar")
                                                    onOcrScriptChange("ar")
                                                },
                                                label = { Text(s.directDubPair, maxLines = 1) },
                                                modifier = Modifier.testTag("quick_pair_ar_ar"),
                                            )
                                        }
                                        Text(
                                            text = s.stripConvertDesc,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Button(
                                                onClick = onStripAndConvertAudio,
                                                enabled = hasRealVideo && !state.translatorState.isStrippingAudio,
                                                modifier = Modifier.weight(1f).testTag("strip_video_audio_button"),
                                            ) {
                                                if (state.translatorState.isStrippingAudio) {
                                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                                    Spacer(modifier = Modifier.width(8.dp))
                                                    Text(state.translatorState.stripProgressText ?: s.profiling, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                } else {
                                                    Icon(Icons.Rounded.AutoGraph, contentDescription = null, modifier = Modifier.size(18.dp))
                                                    Spacer(modifier = Modifier.width(8.dp))
                                                    Text(if (isSameLang) s.stripDirectBtn else s.stripTranslateBtn, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                            }
                                            if (state.translatorState.isStrippingAudio) {
                                                OutlinedButton(
                                                    onClick = onCancelStripAudio,
                                                    modifier = Modifier.testTag("cancel_strip_audio_button"),
                                                ) {
                                                    Text(s.cancelLabel, maxLines = 1)
                                                }
                                            }
                                        }
                                        if (state.translatorState.stripProgressText != null && !state.translatorState.isStrippingAudio) {
                                            Text(state.translatorState.stripProgressText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                                        }
                                    }
                                }
                            }

                            // Secondary: Live Mic Mode (with clear error reporting)
                            item {
                                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                Icon(Icons.Rounded.Translate, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                                                Column {
                                                    Text(s.liveMicTitle, style = MaterialTheme.typography.titleMedium)
                                                    Text(
                                                        text = if (isSameLang) "$srcName • ${s.directSameLangLabel}" else "$srcName → $tgtName",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                }
                                            }
                                            FilledTonalButton(
                                                onClick = {
                                                    if (state.translatorState.isListening) {
                                                        onStopVoiceTranslate()
                                                    } else {
                                                        val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                                        if (hasPerm) onStartVoiceTranslate() else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                                    }
                                                },
                                                modifier = Modifier.testTag("toggle_voice_translate_button"),
                                            ) {
                                                Icon(if (state.translatorState.isListening) Icons.Rounded.MicOff else Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(if (state.translatorState.isListening) s.stop else s.listen)
                                            }
                                        }
                                        VoiceWaveformVisualizer(
                                            isActive = state.translatorState.isListening,
                                            color = MaterialTheme.colorScheme.secondary,
                                            energyBoost = (state.translatorState.liveRmsDb / 15f).coerceIn(0f, 0.4f),
                                            modifier = Modifier.fillMaxWidth().height(30.dp),
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            SpeakerPill("${s.pitchLabel} ${String.format(Locale.US, "%.2fx", state.translatorState.estimatedPitchMultiplier)}", MaterialTheme.colorScheme.primary)
                                            SpeakerPill("${s.cadenceLabel} ${String.format(Locale.US, "%.2fx", state.translatorState.estimatedRateMultiplier)}", MaterialTheme.colorScheme.secondary)
                                        }
                                        AnimatedVisibility(visible = state.translatorState.liveSourceText.isNotBlank()) {
                                            Column {
                                                Text(s.heardSpeech, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                val rtl = ArabicTextUtils.isMostlyRtl(state.translatorState.liveSourceText)
                                                CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                                                    Text(state.translatorState.liveSourceText, style = if (rtl) ArabicSubtitleStyle else MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth())
                                                }
                                            }
                                        }
                                        AnimatedVisibility(visible = state.translatorState.liveTranslatedText.isNotBlank()) {
                                            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f), modifier = Modifier.fillMaxWidth()) {
                                                Column(modifier = Modifier.padding(10.dp)) {
                                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                        Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                                        Text(s.spokenOutput, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                                    }
                                                    val isRtl = ArabicTextUtils.isMostlyRtl(state.translatorState.liveTranslatedText)
                                                    CompositionLocalProvider(LocalLayoutDirection provides if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                                                        Text(state.translatorState.liveTranslatedText, style = if (isRtl) ArabicSubtitleStyle else MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth())
                                                    }
                                                }
                                            }
                                        }
                                        if (state.translatorState.statusMessage != null) {
                                            Text(state.translatorState.statusMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
}

@Composable
private fun NoVideoSelectedState(
    onImportVideo: () -> Unit,
    onLoadArabicDemo: () -> Unit,
) {
    val s = LocalAppStrings.current
    val previewPainter = if (LocalInspectionMode.current) painterResource(R.drawable.img_player_standby) else null
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AsyncImage(
            model = R.drawable.img_player_standby,
            contentDescription = s.noVideoOpen,
            placeholder = previewPainter,
            error = previewPainter,
            contentScale = ContentScale.Crop,
            modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth().aspectRatio(4f / 3f).clip(MaterialTheme.shapes.large),
        )
        Spacer(modifier = Modifier.height(18.dp))
        Text(s.noVideoOpen, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = s.noVideoOpenDesc,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onImportVideo, modifier = Modifier.testTag("player_empty_open_video")) {
                Icon(Icons.Rounded.VideoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(s.openVideo)
            }
            OutlinedButton(onClick = onLoadArabicDemo, modifier = Modifier.testTag("player_empty_demo")) {
                Text(s.arabicDemo)
            }
        }
    }
}

@Composable
private fun SubtitleSyncOffsetRow(
    offsetMs: Int,
    onOffsetChange: (Int) -> Unit,
) {
    val s = LocalAppStrings.current
    val formattedOffset = remember(offsetMs) {
        val seconds = offsetMs / 1000f
        when {
            offsetMs > 0 -> String.format(Locale.US, "+%.1fs", seconds)
            offsetMs < 0 -> String.format(Locale.US, "%.1fs", seconds)
            else -> "0.0s"
        }
    }
    val directionHint = when {
        offsetMs < 0 -> s.syncEarlierHint
        offsetMs > 0 -> s.syncLaterHint
        else -> s.syncExactHint
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = s.syncOffsetLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = directionHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = formattedOffset,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (offsetMs == 0) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier.testTag("subtitle_offset_value"),
                    )
                    if (offsetMs != 0) {
                        TextButton(
                            onClick = { onOffsetChange(0) },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("subtitle_offset_reset"),
                        ) {
                            Text(s.resetLabel, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                listOf(
                    -5000 to "-5s",
                    -500 to "-0.5s",
                    -100 to "-0.1s",
                    100 to "+0.1s",
                    500 to "+0.5s",
                    5000 to "+5s",
                ).forEach { (delta, label) ->
                    FilledTonalButton(
                        onClick = { onOffsetChange((offsetMs + delta).coerceIn(-60_000, 60_000)) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("subtitle_offset_${if (delta < 0) "m" else "p"}${kotlin.math.abs(delta)}"),
                    ) {
                        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
