package com.dexstudios.dex.core.designsystem.theme

import androidx.compose.ui.graphics.Color

// ============================================================================
// Brand seeds mapped onto Material roles. Every value resolves to Palette.kt.
// ============================================================================

// --- Light ----------------------------------------------------------------
val LightBackground = PaletteMist
val LightSurface = PaletteWhite
val LightSurfaceVariant = PaletteMist

val LightPrimary = PaletteAccent
val LightOnPrimary = PaletteWhite
val LightSecondary = PaletteCharcoal
val LightOnSecondary = PaletteWhite
val LightTertiary = PaletteGray
val LightOnTertiary = PaletteWhite

val LightText = PaletteInk
val LightSecondaryText = PaletteGray

val LightError = PaletteRedDark

// --- Dark -----------------------------------------------------------------
val DarkBackground = PaletteBlack
val DarkSurface = PaletteInk
val DarkSurfaceVariant = PaletteCharcoal

val DarkPrimary = PaletteAccent
val DarkOnPrimary = PaletteWhite
val DarkSecondary = PaletteGray
val DarkOnSecondary = PaletteBlack
val DarkTertiary = PaletteCharcoal
val DarkOnTertiary = PaletteWhite

val DarkText = PaletteMist
val DarkSecondaryText = PaletteGray

val DarkError = PaletteRedDark

// --- Smoke plumes (background haze) ---------------------------------------
val SmokePurple = FileAudioColor.copy(alpha = 0.35f)
val SmokeViolet = FileAudioColor.copy(alpha = 0.35f)
val SmokePink = PaletteRedDark.copy(alpha = 0.35f)
