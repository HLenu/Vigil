package dev.vigil.komari.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

enum class ThemeMode(val key: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    OLED("oled");

    companion object {
        fun fromKey(key: String?): ThemeMode = entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

@Immutable
data class VigilColors(
    val isDark: Boolean,
    val isOled: Boolean,
    val bg: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val surfaceTonal: Color,
    val ink: Color,
    val inkMuted: Color,
    val line: Color,
    val accent: Color,
    val onAccent: Color,
    val accentTint: Color,
    val downlink: Color,
    val uplink: Color,
    val warn: Color,
    val warnTint: Color,
    val crit: Color,
    val critTint: Color,
    val recovered: Color,
    val recoveredTint: Color,
    val normalBar: Color,
    val noDataHatch: Color,
    val bandFill: Color,
)

val LightVigilColors = VigilColors(
    isDark = false,
    isOled = false,
    bg = Color(0xFFE6EBF2),
    surface = Color(0xFFFFFFFF),
    surfaceRaised = Color(0xFFF8FAFC),
    surfaceTonal = Color(0xFFEEF2F7),
    ink = Color(0xFF0F172A),
    inkMuted = Color(0xFF475569),
    line = Color(0xFFC6D0DC),
    accent = Color(0xFF0369A1),
    onAccent = Color(0xFFFFFFFF),
    accentTint = Color(0xFFDCEFFD),
    downlink = Color(0xFF0F766E),
    uplink = Color(0xFF1D4ED8),
    warn = Color(0xFF92400E),
    warnTint = Color(0xFFFEF3C7),
    crit = Color(0xFFB91C1C),
    critTint = Color(0xFFFEE2E2),
    recovered = Color(0xFF1D4ED8),
    recoveredTint = Color(0xFFDBEAFE),
    normalBar = Color(0xFF94A3B8),
    noDataHatch = Color(0xFFAAB6C5),
    bandFill = Color(0x2B0369A1),
)

val DarkVigilColors = VigilColors(
    isDark = true,
    isOled = false,
    bg = Color(0xFF0E1114),
    surface = Color(0xFF161B20),
    surfaceRaised = Color(0xFF1E242B),
    surfaceTonal = Color(0xFF1E242B),
    ink = Color(0xFFECEFF4),
    inkMuted = Color(0xFF8C96A3),
    line = Color(0xFF242B33),
    accent = Color(0xFF38BDF8),
    onAccent = Color(0xFF051824),
    accentTint = Color(0x1F38BDF8),
    downlink = Color(0xFF2DD4BF),
    uplink = Color(0xFF60A5FA),
    warn = Color(0xFFE5A536),
    warnTint = Color(0x20E5A536),
    crit = Color(0xFFF0544F),
    critTint = Color(0x1FF0544F),
    recovered = Color(0xFF60A5FA),
    recoveredTint = Color(0x2060A5FA),
    normalBar = Color(0xFF333B46),
    noDataHatch = Color(0xFF2A313A),
    bandFill = Color(0x2438BDF8),
)

val OledVigilColors = DarkVigilColors.copy(
    isOled = true,
    bg = Color(0xFF000000),
    surface = Color(0xFF0B0E11),
    surfaceRaised = Color(0xFF14191F),
    surfaceTonal = Color(0xFF14191F),
    line = Color(0xFF1D232B),
    normalBar = Color(0xFF2C333D),
    noDataHatch = Color(0xFF232931),
)

object VigilMetrics {
    val CornerRadius = 10.dp
    val ChipRadius = 8.dp
    val FloatingBarRadius = 26.dp
    val TouchMin = 48.dp
    val RowCompact = 56.dp
    val RowExpanded = 68.dp
    val Hairline = 1.dp
    val PagePadding = 16.dp
}

val LocalVigilColors = staticCompositionLocalOf { DarkVigilColors }
