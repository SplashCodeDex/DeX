package com.dexstudios.dex.core.designsystem.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// ============================================================================
// DeX accent tokens — every value resolves to Palette.kt (the six seeds).
//
// The Apple multi-hue table has been purged. Hue-shaped names remain so call
// sites keep compiling, but they all point at the truth set:
//   chromatic family -> PaletteAccent
//   neutral family   -> the gray ladder (Ink / Charcoal / Gray / Mist)
//
// To reintroduce a real hue (red, green, …): add it to Palette.kt, then point
// ONE field below at it. Never add a hex here.
// ============================================================================

data class AppleTint(val default: Color, val accessible: Color) {
    fun resolve(useAccessible: Boolean = false): Color = if (useAccessible) accessible else default
}

data class ApplePalette(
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
    val systemGray: AppleTint,
    val systemGray2: AppleTint,
    val systemGray3: AppleTint,
    val systemGray4: AppleTint,
    val systemGray5: AppleTint,
    val systemGray6: AppleTint,
)

private fun chromatic() = AppleTint(default = PaletteAccent, accessible = PaletteAccent)

val AppleLightPalette = ApplePalette(
    mint = chromatic(),
    teal = chromatic(),
    cyan = chromatic(),
    blue = AppleTint(default = PaletteAccent, accessible = PaletteInk),
    indigo = chromatic(),
    purple = chromatic(),
    pink = chromatic(),
    brown = chromatic(),
    // Error stand-in until a red seed is chosen in the picker.
    red = AppleTint(default = PaletteBlack, accessible = PaletteBlack),
    orange = chromatic(),
    yellow = chromatic(),
    green = chromatic(),
    systemGray = AppleTint(default = PaletteGray, accessible = PaletteCharcoal),
    systemGray2 = AppleTint(default = PaletteGray, accessible = PaletteGray),
    systemGray3 = AppleTint(default = PaletteGray, accessible = PaletteCharcoal),
    systemGray4 = AppleTint(default = PaletteGray, accessible = PaletteGray),
    systemGray5 = AppleTint(default = PaletteMist, accessible = PaletteMist),
    systemGray6 = AppleTint(default = PaletteMist, accessible = PaletteMist),
)

val AppleDarkPalette = ApplePalette(
    mint = chromatic(),
    teal = chromatic(),
    cyan = chromatic(),
    blue = AppleTint(default = PaletteAccent, accessible = PaletteAccent),
    indigo = chromatic(),
    purple = chromatic(),
    pink = chromatic(),
    brown = chromatic(),
    red = AppleTint(default = PaletteMist, accessible = PaletteMist),
    orange = chromatic(),
    yellow = chromatic(),
    green = chromatic(),
    systemGray = AppleTint(default = PaletteGray, accessible = PaletteGray),
    systemGray2 = AppleTint(default = PaletteGray, accessible = PaletteGray),
    systemGray3 = AppleTint(default = PaletteCharcoal, accessible = PaletteGray),
    systemGray4 = AppleTint(default = PaletteCharcoal, accessible = PaletteGray),
    systemGray5 = AppleTint(default = PaletteInk, accessible = PaletteCharcoal),
    systemGray6 = AppleTint(default = PaletteInk, accessible = PaletteInk),
)

fun applePalette(darkTheme: Boolean): ApplePalette = if (darkTheme) AppleDarkPalette else AppleLightPalette

@Composable
fun applePalette(): ApplePalette = applePalette(isDeXDarkTheme())
