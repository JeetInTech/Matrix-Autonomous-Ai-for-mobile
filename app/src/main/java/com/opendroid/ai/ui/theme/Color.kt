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

// ── Dark palette: Minimal Monochrome Black & White ────────────
val DarkPalette = OpenDroidColors(
    background = Color(0xFF09090B),      // Deep obsidian black
    surface = Color(0xFF111114),         // Minimal dark surface
    cardBackground = Color(0xFF18181B),  // Subtle charcoal card
    borderColor = Color(0xFF27272A),     // Clean hairline grey
    textPrimary = Color(0xFFFAFAFA),     // Crisp white
    textSecondary = Color(0xFFA1A1AA),   // Neutral silver-grey
    accentNeonGreen = Color(0xFFFFFFFF), // Pure white primary accent
    accentGreenButton = Color(0xFFE4E4E7), // Soft white CTA
    accentPurple = Color(0xFFD4D4D8),    // Neutral light grey
    accentCyan = Color(0xFFB4B4BD),      // Muted silver
    accentRed = Color(0xFFEF4444),       // Clean alert red
    accentOrange = Color(0xFFF59E0B),
    isDark = true
)

// ── Light palette: Minimal Monochrome White & Black ───────────
val LightPalette = OpenDroidColors(
    background = Color(0xFFFFFFFF),      // Pure white background
    surface = Color(0xFFFAFAFA),         // Off-white surface
    cardBackground = Color(0xFFF4F4F5),  // Soft neutral card
    borderColor = Color(0xFFE4E4E7),     // Clean hairline border
    textPrimary = Color(0xFF09090B),     // Deep black ink
    textSecondary = Color(0xFF52525B),   // Neutral slate grey
    accentNeonGreen = Color(0xFF09090B), // Pure black primary accent
    accentGreenButton = Color(0xFF18181B), // Deep black CTA
    accentPurple = Color(0xFF3F3F46),    // Charcoal secondary
    accentCyan = Color(0xFF52525B),      // Muted slate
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

