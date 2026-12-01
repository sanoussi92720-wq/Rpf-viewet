package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val S18ShowroomColorScheme = darkColorScheme(
    primary = ChampagneGold,
    onPrimary = ObsidianBg,
    primaryContainer = ChampagneGoldDark,
    onPrimaryContainer = ChampagneGold,
    secondary = TitaniumSilver,
    onSecondary = ObsidianBg,
    secondaryContainer = ElevatedCarbon,
    onSecondaryContainer = PlatinumText,
    tertiary = RossoCrimson,
    onTertiary = PlatinumText,
    tertiaryContainer = RossoCrimsonDark,
    onTertiaryContainer = PlatinumText,
    background = ObsidianBg,
    onBackground = PlatinumText,
    surface = CharcoalSurface,
    onSurface = PlatinumText,
    surfaceVariant = CarbonCard,
    onSurfaceVariant = SteelText,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = CharcoalSurface,
    surfaceContainer = CarbonCard,
    surfaceContainerHigh = ElevatedCarbon,
    surfaceContainerHighest = BrushedTitaniumBorder,
    outline = BrushedTitaniumBorder,
    outlineVariant = MutedSlateText,
    error = RossoCrimson,
    onError = PlatinumText,
    errorContainer = RossoCrimsonDark,
    onErrorContainer = PlatinumText
)

val S18Shapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun S18CarGalleryTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = S18ShowroomColorScheme,
        typography = S18Typography,
        shapes = S18Shapes,
        content = content
    )
}
