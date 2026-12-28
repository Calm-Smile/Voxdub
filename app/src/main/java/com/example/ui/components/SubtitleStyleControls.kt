package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.preferences.UserSettings
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.theme.ArabicSubtitleStyle

data class SubtitleColorSwatch(val hex: String, val labelEn: String, val labelAr: String)

val SubtitleTextColorSwatches = listOf(
    SubtitleColorSwatch("#FFFFFF", "White", "أبيض"),
    SubtitleColorSwatch("#FFE0A6", "Warm Gold", "ذهبي دافئ"),
    SubtitleColorSwatch("#FDE047", "Cinema Yellow", "أصفر سينمائي"),
    SubtitleColorSwatch("#93C5FD", "Sky Blue", "أزرق فاتح"),
    SubtitleColorSwatch("#86EFAC", "Mint Green", "أخضر هادئ"),
    SubtitleColorSwatch("#FCA5A5", "Soft Coral", "مرجاني"),
)

val SubtitleBgColorSwatches = listOf(
    SubtitleColorSwatch("#0B0F15", "Obsidian", "داكن"),
    SubtitleColorSwatch("#000000", "Black", "أسود"),
    SubtitleColorSwatch("#1E293B", "Slate", "رمادي أزرق"),
    SubtitleColorSwatch("#3B2F0B", "Warm Amber", "كهرماني"),
    SubtitleColorSwatch("#0F2A1D", "Forest", "أخضر داكن"),
    SubtitleColorSwatch("#1E1B4B", "Indigo", "نيلي"),
)

fun parseSubtitleColor(hex: String, fallback: Color): Color = runCatching {
    Color(android.graphics.Color.parseColor(hex))
}.getOrDefault(fallback)

@Composable
fun SubtitleStyleControls(
    settings: UserSettings,
    onUpdateSettings: ((UserSettings) -> UserSettings) -> Unit,
    modifier: Modifier = Modifier,
    showPreview: Boolean = true,
) {
    val s = LocalAppStrings.current
    val textColor = parseSubtitleColor(settings.subtitleTextColorHex, Color.White)
    val bgBaseColor = parseSubtitleColor(settings.subtitleBgColorHex, Color(0xFF0B0F15))
    val bgColor = bgBaseColor.copy(alpha = settings.subtitleBgOpacity.coerceIn(0f, 1f))

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (showPreview) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF182233))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 18.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    color = bgColor,
                    shape = RoundedCornerShape(10.dp),
                ) {
                    val sampleText = if (s.isArabic) {
                        "مَرْحَبًا بِكُمْ — مُعَايَنَةُ خَطِّ التَّرْجَمَةِ"
                    } else {
                        "مَرْحَبًا بِكُمْ • Sample Subtitle"
                    }
                    val dir = if (s.isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
                    CompositionLocalProvider(LocalLayoutDirection provides dir) {
                        Text(
                            text = sampleText,
                            style = ArabicSubtitleStyle.copy(
                                fontSize = settings.subtitleFontSizeSp.sp,
                                lineHeight = (settings.subtitleFontSizeSp * 1.48f).sp,
                                shadow = if (settings.subtitleBgOpacity < 0.35f) {
                                    Shadow(color = Color.Black, offset = Offset(0f, 2f), blurRadius = 6f)
                                } else null,
                            ),
                            color = textColor,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        // Font Size
        Column {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(s.subtitleSizeLabel, style = MaterialTheme.typography.bodySmall)
                Text("${settings.subtitleFontSizeSp.toInt()} sp", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            Slider(
                value = settings.subtitleFontSizeSp,
                onValueChange = { size -> onUpdateSettings { it.copy(subtitleFontSizeSp = size) } },
                valueRange = 14f..36f,
                modifier = Modifier.testTag("subtitle_size_slider"),
            )
        }

        // Text Color Swatches
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(s.subtitleTextColorLabel, style = MaterialTheme.typography.bodySmall)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SubtitleTextColorSwatches.forEach { swatch ->
                    val color = parseSubtitleColor(swatch.hex, Color.White)
                    val selected = settings.subtitleTextColorHex.equals(swatch.hex, ignoreCase = true)
                    ColorSwatchButton(
                        color = color,
                        selected = selected,
                        contentDescription = if (s.isArabic) swatch.labelAr else swatch.labelEn,
                        checkTint = Color(0xFF0B0F15),
                        testTag = "sub_text_color_${swatch.hex.removePrefix("#")}",
                        onClick = { onUpdateSettings { it.copy(subtitleTextColorHex = swatch.hex) } },
                    )
                }
            }
        }

        // Background Color Swatches
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(s.subtitleBgColorLabel, style = MaterialTheme.typography.bodySmall)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SubtitleBgColorSwatches.forEach { swatch ->
                    val color = parseSubtitleColor(swatch.hex, Color(0xFF0B0F15))
                    val selected = settings.subtitleBgColorHex.equals(swatch.hex, ignoreCase = true)
                    ColorSwatchButton(
                        color = color,
                        selected = selected,
                        contentDescription = if (s.isArabic) swatch.labelAr else swatch.labelEn,
                        checkTint = Color.White,
                        testTag = "sub_bg_color_${swatch.hex.removePrefix("#")}",
                        onClick = { onUpdateSettings { it.copy(subtitleBgColorHex = swatch.hex) } },
                    )
                }
            }
        }

        // Background Opacity
        Column {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(s.subtitleBgOpacityLabel, style = MaterialTheme.typography.bodySmall)
                Text("${(settings.subtitleBgOpacity * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
            }
            Slider(
                value = settings.subtitleBgOpacity,
                onValueChange = { op -> onUpdateSettings { it.copy(subtitleBgOpacity = op) } },
                valueRange = 0f..1f,
                modifier = Modifier.testTag("subtitle_opacity_slider"),
            )
        }
    }
}

@Composable
private fun ColorSwatchButton(
    color: Color,
    selected: Boolean,
    contentDescription: String,
    checkTint: Color,
    testTag: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(color)
                .border(
                    width = if (selected) 2.5.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = contentDescription,
                    tint = checkTint,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
