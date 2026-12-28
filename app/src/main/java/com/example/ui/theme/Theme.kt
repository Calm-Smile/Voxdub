package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp

private val VoxDubDarkColorScheme = darkColorScheme(
    primary = AmberGold,
    onPrimary = ObsidianBg,
    primaryContainer = AmberContainerDark,
    onPrimaryContainer = OnAmberContainerDark,
    secondary = VocalTeal,
    onSecondary = ObsidianBg,
    secondaryContainer = TealContainerDark,
    onSecondaryContainer = OnTealContainerDark,
    tertiary = CoralAlert,
    onTertiary = ObsidianBg,
    tertiaryContainer = CoralContainerDark,
    onTertiaryContainer = CoralAlert,
    background = ObsidianBg,
    onBackground = IvoryText,
    surface = ObsidianSurface,
    onSurface = IvoryText,
    surfaceVariant = ObsidianSurfaceHigh,
    onSurfaceVariant = MutedSlateText,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianSurfaceHigh,
    surfaceContainerHigh = ObsidianSurfaceHighest,
    surfaceContainerHighest = ObsidianSurfaceHighest,
    outline = ObsidianOutline,
    outlineVariant = ObsidianOutlineVariant,
    error = CoralAlert,
    onError = ObsidianBg,
)

private val VoxDubLightColorScheme = lightColorScheme(
    primary = LightAmber,
    onPrimary = LightSurface,
    primaryContainer = LightAmberContainer,
    onPrimaryContainer = LightOnAmberContainer,
    secondary = LightTeal,
    onSecondary = LightSurface,
    secondaryContainer = LightTealContainer,
    onSecondaryContainer = LightOnTealContainer,
    tertiary = CoralAlert,
    onTertiary = LightSurface,
    background = LightBg,
    onBackground = DeepSlateInk,
    surface = LightSurface,
    onSurface = DeepSlateInk,
    surfaceVariant = LightSurfaceHigh,
    onSurfaceVariant = LightMutedText,
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = LightBg,
    surfaceContainer = LightSurfaceHigh,
    surfaceContainerHigh = LightSurfaceHighest,
    surfaceContainerHighest = LightSurfaceHighest,
    outline = LightOutline,
    outlineVariant = LightOutlineVariant,
)

val VoxDubShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp),
)

@Composable
fun VoxDubTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) VoxDubDarkColorScheme else VoxDubLightColorScheme,
        typography = VoxDubTypography,
        shapes = VoxDubShapes,
    ) {
        CompositionLocalProvider(
            LocalTextStyle provides VoxDubTypography.bodyLarge,
            content = content,
        )
    }
}
