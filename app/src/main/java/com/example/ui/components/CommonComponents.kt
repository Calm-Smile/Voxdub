package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.data.db.SubtitleCueEntity
import com.example.ui.theme.ArabicSubtitleStyle
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

fun formatTimecode(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val totalSeconds = safe / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    val millis = safe % 1000L
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d.%01d", hours, minutes, seconds, millis / 100)
    } else {
        String.format(Locale.US, "%02d:%02d.%01d", minutes, seconds, millis / 100)
    }
}

fun formatShortTime(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val totalSeconds = safe / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

fun parseSpeakerColor(hex: String, fallback: Color): Color {
    return runCatching {
        Color(android.graphics.Color.parseColor(hex))
    }.getOrDefault(fallback)
}

@Composable
fun OfflineBadge(modifier: Modifier = Modifier) {
    val s = com.example.ui.i18n.LocalAppStrings.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.WifiOff,
                contentDescription = s.offlineBadge,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = s.offlineBadge,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
fun VoiceWaveformVisualizer(
    isActive: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
    barCount: Int = 18,
    energyBoost: Float = 0f,
) {
    val transition = rememberInfiniteTransition(label = "waveform")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "wave_phase",
    )

    Canvas(modifier = modifier) {
        val gap = 4.dp.toPx()
        val barWidth = ((size.width - gap * (barCount - 1)) / barCount).coerceAtLeast(2.dp.toPx())
        val centerY = size.height / 2f
        val minBar = 4.dp.toPx()

        for (i in 0 until barCount) {
            val wave = if (isActive) {
                val base = 0.45f + 0.50f * ((sin(phase + i * 0.58f) + 1f) / 2f)
                (base + energyBoost.coerceIn(0f, 0.4f)).coerceIn(0.2f, 1.0f)
            } else {
                0.18f + 0.12f * ((sin(i * 0.9f) + 1f) / 2f)
            }
            val barH = (size.height * wave).coerceAtLeast(minBar)
            drawRoundRect(
                color = if (isActive) color else color.copy(alpha = 0.35f),
                topLeft = Offset(x = i * (barWidth + gap), y = centerY - barH / 2f),
                size = Size(width = barWidth, height = barH),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}

@Composable
fun SpeakerPill(
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
    pitchHz: Float? = null,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.16f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (pitchHz != null) {
                Text(
                    text = "${pitchHz.toInt()}Hz",
                    style = MaterialTheme.typography.labelSmall,
                    color = color.copy(alpha = 0.85f),
                )
            }
        }
    }
}

@Composable
fun SubtitleCueCard(
    cue: SubtitleCueEntity,
    speakerColor: Color,
    isActive: Boolean,
    preserveHarakat: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    offsetMs: Int = 0,
    untranscribedHint: String = "No speech recognized — tap to edit",
) {
    val containerColor = if (isActive) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    val borderColor = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val direction = if (cue.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .border(width = if (isActive) 1.5.dp else 1.dp, color = borderColor, shape = MaterialTheme.shapes.medium)
            .clickable(onClick = onClick),
        color = containerColor,
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpeakerPill(
                    label = cue.speakerLabel,
                    color = speakerColor,
                    pitchHz = cue.detectedPitchHz,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (isActive) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = "Speaking now",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    val displayStart = (cue.startMs + offsetMs).coerceAtLeast(0L)
                    val displayEnd = (cue.endMs + offsetMs).coerceAtLeast(displayStart)
                    Text(
                        text = "${formatTimecode(displayStart)} → ${formatTimecode(displayEnd)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            isActive -> MaterialTheme.colorScheme.primary
                            offsetMs != 0 -> MaterialTheme.colorScheme.secondary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            if (cue.text.isBlank()) {
                Text(
                    text = untranscribedHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    Text(
                        text = if (preserveHarakat) cue.text else com.example.engine.subtitle.ArabicTextUtils.stripHarakat(cue.text),
                        style = if (cue.isRtl) ArabicSubtitleStyle else MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (cue.hasHarakat) {
                val s = com.example.ui.i18n.LocalAppStrings.current
                Spacer(modifier = Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Text(
                            text = if (preserveHarakat) s.harakatOnBadge else s.harakatHiddenBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${((cue.endMs - cue.startMs) / 1000f).let { String.format(Locale.US, "%.1fs", it) }} ${s.windowSuffix}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
