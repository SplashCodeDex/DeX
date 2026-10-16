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
data class AppleTint(val default: Color, val accessible: Color) {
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
    // --- Hues ----------------------------------------------------------------
    val mint: AppleTint,
    val teal: AppleTint,
    val cyan: AppleTint,
    val blue: AppleTint,
    val indigo: AppleTint,
    val purple: AppleTint,
    val pink: AppleTint,
    val brown: AppleTint,
    val red: AppleTint,
    val orange: AppleTint,
    val yellow: AppleTint,
    val green: AppleTint,
    // --- Neutrals (systemGray…systemGray6) -----------------------------------
    val systemGray: AppleTint,
    val systemGray2: AppleTint,
    val systemGray3: AppleTint,
    val systemGray4: AppleTint,
    val systemGray5: AppleTint,
    val systemGray6: AppleTint,
)

// ----------------------------------------------------------------------------
// Light-mode module
// ----------------------------------------------------------------------------
val AppleLightPalette = ApplePalette(
    mint = AppleTint(default = Color(0xFF00C7BE), accessible = Color(0xFF0C817B)),
    teal = AppleTint(default = Color(0xFF30B0C7), accessible = Color(0xFF008299)),
    cyan = AppleTint(default = Color(0xFF32ADE6), accessible = Color(0xFF0071A4)),
    blue = AppleTint(default = Color(0xFF007AFF), accessible = Color(0xFF0040DD)),
    indigo = AppleTint(default = Color(0xFF5856D6), accessible = Color(0xFF3634A3)),
    purple = AppleTint(default = Color(0xFFAF52DE), accessible = Color(0xFF8944AB)),
    pink = AppleTint(default = Color(0xFFFF2D55), accessible = Color(0xFFD30F45)),
    brown = AppleTint(default = Color(0xFFA5845E), accessible = Color(0xFF7F6545)),
    red = AppleTint(default = Color(0xFFFF3B30), accessible = Color(0xFFD70015)),
    orange = AppleTint(default = Color(0xFFFF9500), accessible = Color(0xFFC93400)),
    yellow = AppleTint(default = Color(0xFFFFCC00), accessible = Color(0xFFB25000)),
    green = AppleTint(default = Color(0xFF34C759), accessible = Color(0xFF248A3D)),
    systemGray = AppleTint(default = Color(0xFF8E8E93), accessible = Color(0xFF6C6C70)),
    systemGray2 = AppleTint(default = Color(0xFFAEAEB2), accessible = Color(0xFF8E8E93)),
    systemGray3 = AppleTint(default = Color(0xFFC7C7CC), accessible = Color(0xFFAEAEB2)),
    systemGray4 = AppleTint(default = Color(0xFFD1D1D6), accessible = Color(0xFFBCBCC0)),
    systemGray5 = AppleTint(default = Color(0xFFE5E5EA), accessible = Color(0xFFD8D8DC)),
    systemGray6 = AppleTint(default = Color(0xFFF2F2F7), accessible = Color(0xFFEBEBF0)),
)

// ----------------------------------------------------------------------------
// Dark-mode module
// ----------------------------------------------------------------------------
val AppleDarkPalette = ApplePalette(
    mint = AppleTint(default = Color(0xFF66D4CF), accessible = Color(0xFF66D4CF)),
    teal = AppleTint(default = Color(0xFF40C8E0), accessible = Color(0xFF5DE6FF)),
    cyan = AppleTint(default = Color(0xFF64D2FF), accessible = Color(0xFF70D7FF)),
    blue = AppleTint(default = Color(0xFF0A84FF), accessible = Color(0xFF409CFF)),
    indigo = AppleTint(default = Color(0xFF5E5CE6), accessible = Color(0xFF7D7AFF)),
    purple = AppleTint(default = Color(0xFFBF5AF2), accessible = Color(0xFFDA8FFF)),
    pink = AppleTint(default = Color(0xFFFF3760), accessible = Color(0xFFFF6482)),
    brown = AppleTint(default = Color(0xFFAC8E68), accessible = Color(0xFFB59469)),
    red = AppleTint(default = Color(0xFFFF453A), accessible = Color(0xFFFF6961)),
    orange = AppleTint(default = Color(0xFFFF9F0A), accessible = Color(0xFFFFB340)),
    yellow = AppleTint(default = Color(0xFFFFD60A), accessible = Color(0xFFFFD426)),
    green = AppleTint(default = Color(0xFF30D158), accessible = Color(0xFF30DB5B)),
    systemGray = AppleTint(default = Color(0xFF8E8E93), accessible = Color(0xFFAEAEB2)),
    systemGray2 = AppleTint(default = Color(0xFF636366), accessible = Color(0xFF7C7C80)),
    systemGray3 = AppleTint(default = Color(0xFF48484A), accessible = Color(0xFF545456)),
    systemGray4 = AppleTint(default = Color(0xFF3A3A3C), accessible = Color(0xFF444446)),
    systemGray5 = AppleTint(default = Color(0xFF2C2C2E), accessible = Color(0xFF363638)),
    systemGray6 = AppleTint(default = Color(0xFF1C1C1E), accessible = Color(0xFF242426)),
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
