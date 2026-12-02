package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val S18MinimalColorScheme = darkColorScheme(
    primary = SoftAccent,
    onPrimary = GraphiteBg,
    primaryContainer = SoftAccentContainer,
    onPrimaryContainer = InkPrimary,
    secondary = SecondarySlate,
    onSecondary = GraphiteBg,
    secondaryContainer = SoftElevated,
    onSecondaryContainer = InkPrimary,
    tertiary = MutedOk,
    onTertiary = GraphiteBg,
    tertiaryContainer = MutedOkContainer,
    onTertiaryContainer = InkPrimary,
    background = GraphiteBg,
    onBackground = InkPrimary,
    surface = SlateSurface,
    onSurface = InkPrimary,
    surfaceVariant = MatteCard,
    onSurfaceVariant = InkSecondary,
    surfaceContainerLowest = GraphiteBg,
    surfaceContainerLow = SlateSurface,
    surfaceContainer = MatteCard,
    surfaceContainerHigh = SoftElevated,
    surfaceContainerHighest = HairlineBorder,
    outline = HairlineBorder,
    outlineVariant = InkMuted,
    error = MutedError,
    onError = GraphiteBg,
    errorContainer = MutedErrorContainer,
    onErrorContainer = InkPrimary
)

val S18Shapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun S18CarGalleryTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = S18MinimalColorScheme,
        typography = S18Typography,
        shapes = S18Shapes,
        content = content
    )
}
