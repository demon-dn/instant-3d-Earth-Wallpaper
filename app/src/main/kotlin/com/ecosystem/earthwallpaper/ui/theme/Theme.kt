package com.ecosystem.earthwallpaper.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** One UI 8 geometry: large section cards, inner plates and the gap between sections. */
val SettingsCardShape = RoundedCornerShape(26.dp)
val SettingsPlateShape = RoundedCornerShape(16.dp)
val SettingsSectionGap = 14.dp

private val EarthGraphiteDarkColorScheme = darkColorScheme(
    primary = AmberPrimary,
    onPrimary = AmberOnPrimary,
    primaryContainer = AmberPrimaryContainer,
    onPrimaryContainer = AmberOnPrimaryContainer,
    inversePrimary = DeepAmberPrimary,
    secondary = AtmosphereSecondary,
    onSecondary = AtmosphereOnSecondary,
    secondaryContainer = AtmosphereSecondaryContainer,
    onSecondaryContainer = AtmosphereOnSecondaryContainer,
    tertiary = FreshTertiary,
    onTertiary = FreshOnTertiary,
    tertiaryContainer = FreshTertiaryContainer,
    onTertiaryContainer = FreshOnTertiaryContainer,
    background = GraphiteBackground,
    onBackground = GraphiteOnSurface,
    surface = GraphiteSurface,
    onSurface = GraphiteOnSurface,
    surfaceVariant = GraphiteContainerHigh,
    onSurfaceVariant = GraphiteOnSurfaceVariant,
    surfaceTint = AmberPrimary,
    inverseSurface = GraphiteOnSurface,
    inverseOnSurface = GraphiteSurface,
    error = DarkError,
    onError = DarkOnError,
    errorContainer = DarkErrorContainer,
    onErrorContainer = DarkOnErrorContainer,
    outline = GraphiteOutline,
    outlineVariant = GraphiteOutlineVariant,
    scrim = Color.Black,
    surfaceBright = GraphiteSurfaceBright,
    surfaceDim = GraphiteBackground,
    surfaceContainerLowest = GraphiteContainerLowest,
    surfaceContainerLow = GraphiteContainerLow,
    surfaceContainer = GraphiteSurface,
    surfaceContainerHigh = GraphiteContainerHigh,
    surfaceContainerHighest = GraphiteContainerHighest,
)

private val EarthAlabasterLightColorScheme = lightColorScheme(
    primary = DeepAmberPrimary,
    onPrimary = DeepAmberOnPrimary,
    primaryContainer = DeepAmberContainer,
    onPrimaryContainer = DeepAmberOnContainer,
    inversePrimary = AmberPrimary,
    secondary = LightSecondary,
    onSecondary = Color.White,
    secondaryContainer = LightSecondaryContainer,
    onSecondaryContainer = LightOnSecondaryContainer,
    tertiary = LightTertiary,
    onTertiary = Color.White,
    tertiaryContainer = LightTertiaryContainer,
    onTertiaryContainer = LightOnTertiaryContainer,
    background = AlabasterBackground,
    onBackground = AlabasterOnSurface,
    surface = AlabasterSurface,
    onSurface = AlabasterOnSurface,
    surfaceVariant = AlabasterContainerHigh,
    onSurfaceVariant = AlabasterOnSurfaceVariant,
    surfaceTint = DeepAmberPrimary,
    inverseSurface = GraphiteSurface,
    inverseOnSurface = GraphiteOnSurface,
    error = LightError,
    onError = Color.White,
    errorContainer = LightErrorContainer,
    onErrorContainer = LightOnErrorContainer,
    outline = AlabasterOutline,
    outlineVariant = AlabasterOutlineVariant,
    scrim = Color.Black,
    surfaceBright = AlabasterSurface,
    surfaceDim = AlabasterContainerHighest,
    surfaceContainerLowest = AlabasterSurface,
    surfaceContainerLow = AlabasterContainerLow,
    surfaceContainer = AlabasterSurface,
    surfaceContainerHigh = AlabasterContainerHigh,
    surfaceContainerHighest = AlabasterContainerHighest,
)

@Composable
fun EarthWallpaperTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> EarthGraphiteDarkColorScheme
        else -> EarthAlabasterLightColorScheme
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = EarthTypography,
        content = content,
    )
}
