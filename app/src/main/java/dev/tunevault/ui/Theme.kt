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
