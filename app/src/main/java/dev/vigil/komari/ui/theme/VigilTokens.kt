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
    val bg: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val ink: Color,
    val inkMuted: Color,
    val line: Color,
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
    bg = Color(0xFFF6F5F2),
    surface = Color(0xFFFFFFFF),
    surfaceRaised = Color(0xFFEFEDE8),
    ink = Color(0xFF1C1D1F),
    inkMuted = Color(0xFF6B6E73),
    line = Color(0xFFE3E1DC),
    warn = Color(0xFFC27C00),
    warnTint = Color(0x1AC27C00),
    crit = Color(0xFFC8381F),
    critTint = Color(0x16C8381F),
    recovered = Color(0xFF3B5BDB),
    recoveredTint = Color(0x163B5BDB),
    normalBar = Color(0xFFC8C5BC),
    noDataHatch = Color(0xFFD5D2CB),
    bandFill = Color(0x221C1D1F),
)

val DarkVigilColors = VigilColors(
    isDark = true,
    bg = Color(0xFF121315),
    surface = Color(0xFF1A1C1F),
    surfaceRaised = Color(0xFF22252A),
    ink = Color(0xFFE8E6E1),
    inkMuted = Color(0xFF8E9196),
    line = Color(0xFF2A2D31),
    warn = Color(0xFFE0A030),
    warnTint = Color(0x20E0A030),
    crit = Color(0xFFF0583F),
    critTint = Color(0x20F0583F),
    recovered = Color(0xFF7A94F5),
    recoveredTint = Color(0x207A94F5),
    normalBar = Color(0xFF3F434A),
    noDataHatch = Color(0xFF2D3136),
    bandFill = Color(0x2CE8E6E1),
)

val OledVigilColors = DarkVigilColors.copy(
    bg = Color(0xFF000000),
    surface = Color(0xFF0A0B0D),
    surfaceRaised = Color(0xFF141619),
    line = Color(0xFF1F2226),
    normalBar = Color(0xFF34383F),
    noDataHatch = Color(0xFF24272B),
)

object VigilMetrics {
    val CornerRadius = 6.dp
    val TouchMin = 48.dp
    val RowCompact = 56.dp
    val RowExpanded = 72.dp
    val Hairline = 1.dp
    val PagePadding = 16.dp
}

val LocalVigilColors = staticCompositionLocalOf { LightVigilColors }
