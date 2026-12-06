package com.ytmrs.mobile.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

@Composable
fun YtmTheme(
    themeMode: String,
    accentHex: String,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
    val accent = remember(accentHex) {
        runCatching { Color(android.graphics.Color.parseColor(accentHex)) }.getOrDefault(YtmRed)
    }
    val scheme = if (dark) darkScheme(accent) else lightScheme(accent)
    val view = LocalView.current

    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }

    MaterialTheme(
        colorScheme = scheme,
        typography = YtmTypography,
        content = content,
    )
}

private fun darkScheme(accent: Color) = darkColorScheme(
    primary = accent,
    onPrimary = if (accent.luminance() > 0.55f) Color.Black else Color.White,
    primaryContainer = lerp(DarkSurface, accent, 0.22f),
    onPrimaryContainer = DarkOnBackground,
    secondary = lerp(DarkOnBackground, accent, 0.35f),
    onSecondary = DarkBackground,
    secondaryContainer = lerp(DarkSurfaceVariant, accent, 0.12f),
    onSecondaryContainer = DarkOnBackground,
    tertiary = accent,
    onTertiary = if (accent.luminance() > 0.55f) Color.Black else Color.White,
    background = DarkBackground,
    onBackground = DarkOnBackground,
    surface = DarkSurface,
    onSurface = DarkOnBackground,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceContainer = DarkSurface,
    surfaceContainerHigh = DarkSurfaceVariant,
    surfaceContainerHighest = lerp(DarkSurfaceVariant, DarkOnBackground, 0.08f),
    outline = DarkOutline,
    outlineVariant = lerp(DarkOutline, DarkBackground, 0.45f),
    error = Color(0xFFFF6B6B),
    onError = Color.Black,
)

private fun lightScheme(accent: Color) = lightColorScheme(
    primary = accent,
    onPrimary = if (accent.luminance() > 0.55f) Color.Black else Color.White,
    primaryContainer = lerp(LightSurface, accent, 0.18f),
    onPrimaryContainer = LightOnBackground,
    secondary = lerp(LightOnBackground, accent, 0.4f),
    onSecondary = Color.White,
    secondaryContainer = lerp(LightSurfaceVariant, accent, 0.12f),
    onSecondaryContainer = LightOnBackground,
    tertiary = accent,
    onTertiary = if (accent.luminance() > 0.55f) Color.Black else Color.White,
    background = LightBackground,
    onBackground = LightOnBackground,
    surface = LightSurface,
    onSurface = LightOnBackground,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    surfaceContainer = LightSurface,
    surfaceContainerHigh = LightSurfaceVariant,
    surfaceContainerHighest = lerp(LightSurfaceVariant, LightOnBackground, 0.08f),
    outline = LightOutline,
    outlineVariant = lerp(LightOutline, LightBackground, 0.4f),
    error = Color(0xFFB3261E),
    onError = Color.White,
)
