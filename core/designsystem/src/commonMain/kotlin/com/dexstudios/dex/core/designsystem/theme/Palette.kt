package com.dexstudios.dex.core.designsystem.theme

import androidx.compose.ui.graphics.Color

// ============================================================================
// DeX Palette — THE absolute source of truth for every colour in the product.
//
// Exactly these seeds. Any colour in desktop + mobile MUST be one of these
// bytes or a deliberate alpha of one of them. Near-duplicates are rejected:
// retune the seed here, do not invent a twin at a call site.
//
//   Black       0xFF000000
//   Ink         0xFF1D1D1F
//   Charcoal    0xFF434344
//   Gray        0xFF6E6E73
//   Mist        0xFFF5F5F7
//   Accent      0xFF0071E3   brand primary
//   Orange      0xFFFF9500
//   White       0xFFFFFFFF   (exported as systemGray5)
//   RedDark     0xFFFF453A
//   FileAudio   0xFFA78BFA
//   FileFolder  0xFF10B981
//
// HOW TO ADD A COLOUR
// Add it here first, name it, then map roles in Color.kt / Theme.kt. Never
// inline a literal at a call site. The palette picker is the only place new
// seeds get chosen; after export they land HERE and only here.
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

/** Brand accent (Apple website blue). The only primary chromatic seed. */
val PaletteAccent = Color(0xFF0071E3)

/** Warning / orange semantic + orange file types. */
val PaletteOrange = Color(0xFFFF9500)

/** White (exported name: systemGray5) — on-dark text, light surfaces. */
val PaletteWhite = Color(0xFFFFFFFF)

/** Dark red — error / destructive + document file types. */
val PaletteRedDark = Color(0xFFFF453A)

/** File-type audio badge. */
val FileAudioColor = Color(0xFFA78BFA)

/** File-type folder badge. */
val FileFolderColor = Color(0xFF10B981)

/**
 * Snapshot of the truth set for tests, tooling, and the palette picker
 * round-trip. Keep in sync with the vals above — same bytes.
 */
object DeXPalette {
    val black = PaletteBlack
    val ink = PaletteInk
    val charcoal = PaletteCharcoal
    val gray = PaletteGray
    val mist = PaletteMist
    val accent = PaletteAccent
    val orange = PaletteOrange
    val white = PaletteWhite
    val redDark = PaletteRedDark
    val fileAudio = FileAudioColor
    val fileFolder = FileFolderColor

    /** Every seed, in display order. */
    val all: List<Color> = listOf(
        black, ink, charcoal, gray, mist, accent,
        orange, white, redDark, fileAudio, fileFolder,
    )
}
