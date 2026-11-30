package dev.tunevault.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * TuneVault's palette. The chrome is monochrome (labels at Apple-style opacities over true black or
 * white); colour comes from album art, plus one amber accent used sparingly.
 */
data class TvColors(
    val dark: Boolean,
    val bg: Color,
    val grouped: Color,
    val elevated: Color,
    val label: Color,
    val secondary: Color,
    val tertiary: Color,
    val separator: Color,
    val glass: Color,
    val glassEdge: Color,
    val selection: Color,
    val accent: Color,
    val onAccent: Color,
)

val DarkTv = TvColors(
    dark = true,
    bg = Color(0xFF000000),
    grouped = Color(0xFF1C1C1E),
    elevated = Color(0xFF2C2C2E),
    label = Color(0xFFFFFFFF),
    secondary = Color(0xA8EBEBF5), // ~66%: comfortably above 4.5:1 on black
    tertiary = Color(0x4DEBEBF5),
    separator = Color(0xA6545458),
    glass = Color(0xEB2A2A2E),
    glassEdge = Color(0x29FFFFFF),
    selection = Color(0x1FFFFFFF),
    accent = Color(0xFF1ED45E),
    onAccent = Color(0xFF000000),
)

val LightTv = TvColors(
    dark = false,
    bg = Color(0xFFFFFFFF),
    grouped = Color(0xFFF2F2F7),
    elevated = Color(0xFFFFFFFF),
    label = Color(0xFF000000),
    secondary = Color(0xB83C3C43), // ~72%: above 4.5:1 on white
    tertiary = Color(0x4D3C3C43),
    separator = Color(0x4A3C3C43),
    glass = Color(0xF2F9F9FB),
    glassEdge = Color(0x17000000),
    selection = Color(0x10000000),
    accent = Color(0xFF0B8A3E), // deeper green so small text still passes contrast on white
    onAccent = Color(0xFFFFFFFF),
)

val LocalTv = staticCompositionLocalOf { DarkTv }

/** Shortcut: `Tv.label`, `Tv.accent`… inside composables. */
val Tv: TvColors @Composable get() = LocalTv.current

// Kept for older call sites.
val Accent = DarkTv.accent
val Background = DarkTv.bg

private fun scheme(t: TvColors) = if (t.dark) darkColorScheme(
    primary = t.accent, onPrimary = t.onAccent,
    primaryContainer = Color(0xFF0F3D22), onPrimaryContainer = Color(0xFFB8F5CC),
    secondaryContainer = Color(0xFF14291C), onSecondaryContainer = Color(0xFFB8F5CC),
    background = t.bg, onBackground = t.label,
    surface = t.bg, onSurface = t.label,
    surfaceVariant = t.grouped, onSurfaceVariant = Color(0xFFA2A2A8),
    surfaceContainerLowest = t.bg, surfaceContainerLow = Color(0xFF121214),
    surfaceContainer = t.grouped, surfaceContainerHigh = t.elevated, surfaceContainerHighest = Color(0xFF3A3A3C),
    outline = Color(0xFF545458), outlineVariant = Color(0xFF2C2C2E),
    error = Color(0xFFFF6961),
) else lightColorScheme(
    primary = t.accent, onPrimary = t.onAccent,
    primaryContainer = Color(0xFFFFE3CC), onPrimaryContainer = Color(0xFF4A2300),
    secondaryContainer = Color(0xFFFFEDE0), onSecondaryContainer = Color(0xFF4A2300),
    background = t.bg, onBackground = t.label,
    surface = t.bg, onSurface = t.label,
    surfaceVariant = t.grouped, onSurfaceVariant = Color(0xFF6C6C72),
    surfaceContainerLowest = t.bg, surfaceContainerLow = Color(0xFFF7F7FA),
    surfaceContainer = t.grouped, surfaceContainerHigh = Color(0xFFE9E9EE), surfaceContainerHighest = Color(0xFFDCDCE2),
    outline = Color(0xFFC6C6C8), outlineVariant = Color(0xFFE5E5EA),
    error = Color(0xFFD70015),
)

private val base = Typography()
private val typography = base.copy(
    // Large titles: tight leading and negative tracking; body near zero tracking.
    displaySmall = TextStyle(fontSize = 34.sp, lineHeight = 41.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.75).sp),
    headlineMedium = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleSmall = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.2).sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = (-0.1).sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
    labelSmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.4.sp),
)

@Composable
fun TuneVaultTheme(content: @Composable () -> Unit) {
    val t = if (isSystemInDarkTheme()) DarkTv else LightTv
    CompositionLocalProvider(LocalTv provides t) {
        MaterialTheme(colorScheme = scheme(t), typography = typography, content = content)
    }
}
