package com.dexstudios.dex.core.designsystem.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// ============================================================================
// Apple system colours — the opt-in accent palette, shared by Android and Desktop.
//
// WHY THIS FILE EXISTS
// Color.kt owns the neutral large-area seeds (page background, surfaces, text);
// the chromatic roles — primary, secondary, tertiary and the semantic specials —
// are sourced from THIS file where Theme.kt maps them. The Apple system colours
// are that accent language, and every hue ships as FOUR numbers — a light-mode
// value, a dark-mode value, and a higher-contrast "accessible" variant of each.
// A flat table of 72 hex literals
// invites call sites to grab the wrong one (a dark value in light UI, or the
// default tint where contrast demands the accessible one), so this file
// modularises them the way they are actually consumed: by mode, then by
// contrast requirement.
//
// HOW IT IS ORGANISED
//   AppleTint          = one colour in one mode: AppleTint.default plus its
//                        higher-contrast AppleTint.accessible variant.
//   ApplePalette       = a complete set of tints (the shape of one theme mode).
//   AppleLightPalette  = the light-mode module.
//   AppleDarkPalette   = the dark-mode module.
// Each hex literal appears exactly once, in the module that owns it.
//
// HOW TO RESOLVE IT
//   applePalette()              — composable; follows the current theme via
//                                 isDeXDarkTheme(), so hosts that do not wrap in
//                                 DeXTheme (ShareOverlayWindow, ShareTargetActivity)
//                                 still fall back to the system setting.
//   applePalette(darkTheme)     — plain; for non-composable contexts such as
//                                 token defaults or window-creation code.
//   AppleLightPalette / AppleDarkPalette — raw, for code that already knows its mode.
// Call-site example:
//   val accent = applePalette().blue.default
//   val onAccent = applePalette().blue.resolve(useAccessible = true)
//
// RULES (same law as Color.kt and ComponentTokens.kt)
// - These values are declared ONLY here. Never inline `Color(0x...)` at a call site.
// - To retune a colour, edit the tint in the mode module below — one edit retunes
//   both platforms at once.
// - Prefer `.default`; reach for `.accessible` only where the higher-contrast
//   variant is required (small text, thin strokes, colour-on-colour pairings).
//
// NOTE ON EXISTING TOKENS
// Two tokens already source their values from here: `LightError`/`DarkError`
// in Color.kt are this palette's red, and `LiquidToggleTokens.Accent` in
// ComponentTokens.kt is this palette's green — same hexes as before, with the
// literal declared once instead of twice.
// ============================================================================

/**
 * One Apple system colour in a single theme mode.
 *
 * @param default the standard tint for this mode.
 * @param accessible the higher-contrast variant for this mode, for text and thin
 *   strokes that must stay legible against the surface.
 */
data class AppleTint(val default: Color, val accessible: Color = default) {
    /**
     * Picks which variant to draw with.
     *
     * @param useAccessible true to return the higher-contrast [accessible] variant,
     *   false (the default) for the standard [default] tint.
     */
    fun resolve(useAccessible: Boolean = false): Color = if (useAccessible) accessible else default
}

/**
 * A complete Apple accent palette for one theme mode.
 *
 * Light and dark each get their own instance ([AppleLightPalette],
 * [AppleDarkPalette]); consumers never pick a hex, they pick a tint from the
 * palette their mode resolves to.
 */
data class ApplePalette(
    // Only hues with real call-site access. Unused tints (mint/teal/cyan/pink/
    // brown/yellow/systemGray…systemGray5) were removed — reintroduce via the
    // palette picker if a role needs them again.
    val blue: AppleTint,
    val indigo: AppleTint,
    val purple: AppleTint,
    val red: AppleTint,
    val orange: AppleTint,
    val green: AppleTint,
    val systemGray6: AppleTint,
)

// ----------------------------------------------------------------------------
// Light-mode module
// ----------------------------------------------------------------------------
val AppleLightPalette = ApplePalette(
    blue = AppleTint(default = Color(0xFF007AFF), accessible = Color(0xFF0040DD)),
    indigo = AppleTint(default = Color(0xFF5856D6), accessible = Color(0xFF3634A3)),
    purple = AppleTint(default = Color(0xFFAF52DE), accessible = Color(0xFF8944AB)),
    red = AppleTint(default = Color(0xFFFF3B30)),
    orange = AppleTint(default = Color(0xFFFF9500)),
    green = AppleTint(default = Color(0xFF34C759)),
    systemGray6 = AppleTint(default = Color(0xFFF2F2F7)),
)

// ----------------------------------------------------------------------------
// Dark-mode module
// ----------------------------------------------------------------------------
val AppleDarkPalette = ApplePalette(
    blue = AppleTint(default = Color(0xFF0A84FF), accessible = Color(0xFF409CFF)),
    indigo = AppleTint(default = Color(0xFF5E5CE6), accessible = Color(0xFF7D7AFF)),
    purple = AppleTint(default = Color(0xFFBF5AF2), accessible = Color(0xFFDA8FFF)),
    red = AppleTint(default = Color(0xFFFF453A)),
    orange = AppleTint(default = Color(0xFFFF9F0A)),
    green = AppleTint(default = Color(0xFF30D158)),
    systemGray6 = AppleTint(default = Color(0xFF1C1C1E)),
)

/**
 * The Apple accent palette for a known theme mode.
 *
 * For non-composable contexts (token defaults, window creation). Composable code
 * should prefer the zero-argument [applePalette] overload, which tracks the theme.
 *
 * @param darkTheme true for [AppleDarkPalette], false for [AppleLightPalette].
 */
fun applePalette(darkTheme: Boolean): ApplePalette = if (darkTheme) AppleDarkPalette else AppleLightPalette

/**
 * The Apple accent palette for the theme currently on screen.
 *
 * Resolves through [isDeXDarkTheme], so it honours the desktop app's persisted
 * Light/Dark override and falls back to the system setting for hosts that render
 * a bare `MaterialTheme` instead of [DeXTheme].
 */
@Composable
fun applePalette(): ApplePalette = applePalette(isDeXDarkTheme())
