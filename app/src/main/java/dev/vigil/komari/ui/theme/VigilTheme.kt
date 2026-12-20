package dev.vigil.komari.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color

private val VigilShapes = Shapes(
    extraSmall = RoundedCornerShape(VigilMetrics.CornerRadius),
    small = RoundedCornerShape(VigilMetrics.CornerRadius),
    medium = RoundedCornerShape(VigilMetrics.CornerRadius),
    large = RoundedCornerShape(VigilMetrics.CornerRadius),
    extraLarge = RoundedCornerShape(VigilMetrics.CornerRadius),
)

@Composable
fun VigilTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val colors = when (themeMode) {
        ThemeMode.LIGHT -> LightVigilColors
        ThemeMode.DARK -> DarkVigilColors
        ThemeMode.OLED -> OledVigilColors
        ThemeMode.SYSTEM -> if (systemDark) DarkVigilColors else LightVigilColors
    }

    val materialScheme = if (colors.isDark) {
        darkColorScheme(
            primary = colors.accent,
            onPrimary = colors.onAccent,
            primaryContainer = colors.accentTint,
            onPrimaryContainer = colors.accent,
            secondary = colors.inkMuted,
            onSecondary = colors.bg,
            secondaryContainer = colors.surfaceTonal,
            onSecondaryContainer = colors.ink,
            background = colors.bg,
            onBackground = colors.ink,
            surface = colors.surface,
            onSurface = colors.ink,
            surfaceVariant = colors.surfaceTonal,
            onSurfaceVariant = colors.inkMuted,
            surfaceTint = Color.Transparent,
            surfaceContainerLowest = colors.bg,
            surfaceContainerLow = colors.surface,
            surfaceContainer = colors.surface,
            surfaceContainerHigh = colors.surfaceRaised,
            surfaceContainerHighest = colors.surfaceRaised,
            outline = colors.line,
            outlineVariant = colors.line,
            error = colors.crit,
            onError = colors.bg,
            errorContainer = colors.critTint,
            onErrorContainer = colors.crit,
        )
    } else {
        lightColorScheme(
            primary = colors.accent,
            onPrimary = colors.onAccent,
            primaryContainer = colors.accentTint,
            onPrimaryContainer = colors.accent,
            secondary = colors.inkMuted,
            onSecondary = colors.surface,
            secondaryContainer = colors.surfaceTonal,
            onSecondaryContainer = colors.ink,
            background = colors.bg,
            onBackground = colors.ink,
            surface = colors.surface,
            onSurface = colors.ink,
            surfaceVariant = colors.surfaceTonal,
            onSurfaceVariant = colors.inkMuted,
            surfaceTint = Color.Transparent,
            surfaceContainerLowest = colors.surface,
            surfaceContainerLow = colors.surfaceRaised,
            surfaceContainer = colors.surface,
            surfaceContainerHigh = colors.surfaceTonal,
            surfaceContainerHighest = colors.bg,
            outline = colors.line,
            outlineVariant = colors.line,
            error = colors.crit,
            onError = colors.surface,
            errorContainer = colors.critTint,
            onErrorContainer = colors.crit,
        )
    }

    CompositionLocalProvider(LocalVigilColors provides colors) {
        MaterialTheme(
            colorScheme = materialScheme,
            typography = VigilTypography,
            shapes = VigilShapes,
            content = content,
        )
    }
}

object VigilThemeTokens {
    val colors: VigilColors
        @Composable
        @ReadOnlyComposable
        get() = LocalVigilColors.current
}
