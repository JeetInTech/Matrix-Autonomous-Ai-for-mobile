package com.opendroid.ai.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color

/**
 * OpenDroid color palette — resolved via CompositionLocal so all screens
 * automatically adapt to the active theme (light / dark).
 */
data class OpenDroidColors(
    val background: Color,
    val surface: Color,
    val cardBackground: Color,
    val borderColor: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accentNeonGreen: Color,
    /** Calmer green for large filled button surfaces (neon is for thin marks only). */
    val accentGreenButton: Color,
    val accentPurple: Color,
    val accentCyan: Color,
    val accentRed: Color,
    val accentOrange: Color = Color(0xFFFF9500),
    val isDark: Boolean
)

// ── Dark palette: Mobile Matrix Obsidian & Neural Emerald ─────
val DarkPalette = OpenDroidColors(
    background = Color(0xFF03070A),      // Deep neural obsidian
    surface = Color(0xFF081016),         // Dark slate glass
    cardBackground = Color(0xFF0D1820),  // Elevated cyber card
    borderColor = Color(0xFF193240),     // Matrix cyan-slate hairline
    textPrimary = Color(0xFFEBF7FA),     // Crisp ice white
    textSecondary = Color(0xFF8AA4B5),   // Cool telemetry grey
    accentNeonGreen = Color(0xFF00F5A0), // Signature Matrix mint
    accentGreenButton = Color(0xFF00D98B), // High-contrast emerald CTA
    accentPurple = Color(0xFF38BDF8),    // Electric azure secondary
    accentCyan = Color(0xFF00E5FF),      // Matrix cyan accent
    accentRed = Color(0xFFFF4D6D),       // Clean alert crimson
    accentOrange = Color(0xFFFFA726),
    isDark = true
)

// ── Light palette: Mobile Matrix Frosted Arctic ───────────────
val LightPalette = OpenDroidColors(
    background = Color(0xFFF3F8FA),      // Frosted arctic background
    surface = Color(0xFFFFFFFF),         // Pure white surface
    cardBackground = Color(0xFFFFFFFF),  // Crisp elevated card
    borderColor = Color(0xFFCFE0E8),     // Cool hairline border
    textPrimary = Color(0xFF06131A),     // Deep obsidian ink
    textSecondary = Color(0xFF4F6B7A),   // Slate grey
    accentNeonGreen = Color(0xFF008F5D), // Deep Matrix emerald
    accentGreenButton = Color(0xFF007A4D), // Accessible emerald CTA
    accentPurple = Color(0xFF0284C7),    // Azure secondary
    accentCyan = Color(0xFF0088A8),      // Deep cyan accent
    accentRed = Color(0xFFDC2626),       // Clean alert red
    accentOrange = Color(0xFFD97706),
    isDark = false
)

val LocalOpenDroidColors = compositionLocalOf { DarkPalette }

/** Access the active palette from any @Composable */
object AppTheme {
    val colors: OpenDroidColors
        @Composable
        @ReadOnlyComposable
        get() = LocalOpenDroidColors.current
}

// ── Dynamic Composable top-level aliases ────────────────────
// These allow all existing screens and composables to automatically
// adapt to Light / Dark theme dynamically without hardcoding DarkPalette!

val DarkBackground: Color
    @Composable
    @ReadOnlyComposable
    get() = AppTheme.colors.background

val DarkSurface: Color
    @Composable
    @ReadOnlyComposable
    get() = AppTheme.colors.surface

val CardBackground: Color
    @Composable
    @ReadOnlyComposable
    get() = AppTheme.colors.cardBackground

val BorderColor: Color
    @Composable
    @ReadOnlyComposable
    get() = AppTheme.colors.borderColor

val TextPrimary: Color
    @Composable
    @ReadOnlyComposable
    get() = AppTheme.colors.textPrimary

val TextSecondary: Color
    @Composable
    @ReadOnlyComposable
    get() = AppTheme.colors.textSecondary

val AccentNeonGreen: Color
    @Composable
    @ReadOnlyComposable
    get() = AppTheme.colors.accentNeonGreen

val AccentGreenButton: Color
    @Composable
    @ReadOnlyComposable
    get() = AppTheme.colors.accentGreenButton

val AccentPurple: Color
    @Composable
    @ReadOnlyComposable
    get() = AppTheme.colors.accentPurple

val AccentCyan: Color
    @Composable
    @ReadOnlyComposable
    get() = AppTheme.colors.accentCyan

val AccentRed: Color
    @Composable
    @ReadOnlyComposable
    get() = AppTheme.colors.accentRed

val AccentOrange: Color
    @Composable
    @ReadOnlyComposable
    get() = AppTheme.colors.accentOrange

