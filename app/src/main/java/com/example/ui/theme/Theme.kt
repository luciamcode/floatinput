package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
    primary = CobaltPrimaryDark,
    onPrimary = CobaltOnPrimaryDark,
    primaryContainer = CobaltContainerDark,
    onPrimaryContainer = CobaltOnContainerDark,
    secondary = CoralSecondaryDark,
    onSecondary = CoralOnSecondaryDark,
    secondaryContainer = CoralContainerDark,
    onSecondaryContainer = CoralOnContainerDark,
    tertiary = SlateTertiaryDark,
    onTertiary = SlateOnTertiaryDark,
    tertiaryContainer = SlateTertiaryContainerDark,
    onTertiaryContainer = SlateOnTertiaryContainerDark,
    background = CarbonBackgroundDark,
    onBackground = MistOnSurfaceDark,
    surface = CarbonSurfaceDark,
    onSurface = MistOnSurfaceDark,
    surfaceVariant = CarbonSurfaceVariantDark,
    onSurfaceVariant = MistMutedDark,
    outline = HairlineOutlineDark,
    outlineVariant = HairlineOutlineDark
)

private val LightColorScheme = lightColorScheme(
    primary = IndigoInkPrimary,
    onPrimary = IndigoInkOnPrimary,
    primaryContainer = IndigoInkContainer,
    onPrimaryContainer = IndigoInkOnContainer,
    secondary = CoralAccentSecondary,
    onSecondary = CoralAccentOnSecondary,
    secondaryContainer = CoralAccentContainer,
    onSecondaryContainer = CoralAccentOnContainer,
    tertiary = SlateTertiary,
    onTertiary = SlateOnTertiary,
    tertiaryContainer = SlateTertiaryContainer,
    onTertiaryContainer = SlateOnTertiaryContainer,
    background = PaperBackgroundLight,
    onBackground = InkOnSurfaceLight,
    surface = PaperSurfaceLight,
    onSurface = InkOnSurfaceLight,
    surfaceVariant = PaperSurfaceVariantLight,
    onSurfaceVariant = InkMutedLight,
    outline = HairlineOutlineLight,
    outlineVariant = HairlineOutlineLight
)

val FloatInputShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun FloatInputTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = FloatInputTypography,
        shapes = FloatInputShapes,
        content = content
    )
}
