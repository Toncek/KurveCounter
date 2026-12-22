package com.motogeek.telemetry.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf

val LocalMotoTheme = staticCompositionLocalOf {
    MotoThemePalette.forType(MotoThemeType.UNIVERSAL)
}

@Composable
fun MotoGeekTelemetryTheme(
    motoThemeType: MotoThemeType = MotoThemeType.UNIVERSAL,
    content: @Composable () -> Unit
) {
    val palette = remember(motoThemeType) { MotoThemePalette.forType(motoThemeType) }
    val colorScheme = remember(palette) {
        darkColorScheme(
            primary = palette.primary,
            secondary = palette.secondary,
            background = palette.background,
            surface = palette.surface,
            surfaceVariant = palette.surfaceElevated,
            error = palette.danger,
            tertiary = palette.tertiary,
            onPrimary = palette.onPrimary,
            onSecondary = palette.onSecondary,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            onSurfaceVariant = palette.textMuted,
            outline = palette.border
        )
    }

    CompositionLocalProvider(LocalMotoTheme provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
