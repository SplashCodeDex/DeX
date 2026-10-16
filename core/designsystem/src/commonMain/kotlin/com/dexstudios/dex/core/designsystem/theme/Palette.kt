package com.dexstudios.dex.core.designsystem.theme

import androidx.compose.ui.graphics.Color

// ============================================================================
// DeX Palette — THE absolute source of truth for every colour in the product.
//
// Exactly six seeds. Every hex in desktop + mobile MUST resolve to one of these.
// Nothing else in the repo is allowed to declare a Color(0x...) literal.
//
//   Black     #000000   pure black
//   Ink       #1D1D1F   near-black (Apple primary text / dark surface)
//   Charcoal  #434344   dark gray
//   Gray      #6E6E73   mid gray (secondary text / muted)
//   Mist      #F5F5F7   light gray (page background / light surface)
//   Accent    #0071E3   Apple blue (the only chromatic seed)
//
// HOW TO ADD A COLOUR
// Add it here first, name it, then map it in Color.kt / Theme.kt. Never inline
// a literal at a call site. Never redeclare a seed in DeXColors / ComponentTokens /
// FileTypeColors / XAML / CSS.
//
// PURGE RULE
// A hex that is not one of these six is rejected. The picker (palette HTML)
// is the only place new seeds get chosen; after export they land HERE and only
// here.
// ============================================================================

/** Pure black — deepest surface, scrims, absolute ink. */
val PaletteBlack = Color(0xFF000000)

/** Apple ink — primary text on light, dark surface base. */
val PaletteInk = Color(0xFF1D1D1F)

/** Charcoal — elevated dark surface, strong muted. */
val PaletteCharcoal = Color(0xFF434344)

/** Mid gray — secondary text, borders, disabled. */
val PaletteGray = Color(0xFF6E6E73)

/** Mist — page background and light surface. */
val PaletteMist = Color(0xFFF5F5F7)

/** Accent blue — the single chromatic seed (Apple link/CTA blue). */
val PaletteAccent = Color(0xFF0071E3)

/**
 * Snapshot of the truth set. Handy for tests, tooling, and the palette picker
 * round-trip. Keep in sync with the six vals above — they are the same bytes.
 */
object DeXPalette {
    val black = PaletteBlack
    val ink = PaletteInk
    val charcoal = PaletteCharcoal
    val gray = PaletteGray
    val mist = PaletteMist
    val accent = PaletteAccent

    /** Every seed, in display order. */
    val all: List<Color> = listOf(black, ink, charcoal, gray, mist, accent)
}
