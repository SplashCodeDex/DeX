package com.dexstudios.dex.core.designsystem.theme

import androidx.compose.ui.graphics.Color

// ============================================================================
// Brand seeds mapped onto Material roles. Every value resolves to Palette.kt.
// No hex literals live in this file — if a role needs a new hue, add the seed
// to Palette.kt first.
// ============================================================================

// --- Light ----------------------------------------------------------------
val LightBackground = PaletteMist
val LightSurface = PaletteMist
val LightSurfaceVariant = PaletteMist

val LightPrimary = PaletteAccent
val LightOnPrimary = PaletteMist
val LightSecondary = PaletteCharcoal
val LightOnSecondary = PaletteMist
val LightTertiary = PaletteGray
val LightOnTertiary = PaletteMist

val LightText = PaletteInk
val LightSecondaryText = PaletteGray

// No red seed in the six-colour truth set yet. Error reads as deepest ink;
// swap to a red seed in Palette.kt once chosen in the picker.
val LightError = PaletteBlack

// --- Dark -----------------------------------------------------------------
val DarkBackground = PaletteBlack
val DarkSurface = PaletteInk
val DarkSurfaceVariant = PaletteCharcoal

val DarkPrimary = PaletteAccent
val DarkOnPrimary = PaletteMist
val DarkSecondary = PaletteGray
val DarkOnSecondary = PaletteBlack
val DarkTertiary = PaletteCharcoal
val DarkOnTertiary = PaletteMist
val DarkText = PaletteMist
val DarkSecondaryText = PaletteGray

val DarkError = PaletteMist

// --- Smoke plumes (background haze) ---------------------------------------
// Collapsed onto the six seeds. Chromatic haze is not in the truth set yet.
val SmokePurple = PaletteCharcoal.copy(alpha = 0.35f)
val SmokeViolet = PaletteGray.copy(alpha = 0.35f)
val SmokePink = PaletteInk.copy(alpha = 0.35f)
