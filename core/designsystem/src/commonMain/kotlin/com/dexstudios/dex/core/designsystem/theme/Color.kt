package com.dexstudios.dex.core.designsystem.theme

import androidx.compose.ui.graphics.Color

// ============================================================================
// DeX Palette — THE single source of truth for every colour in the product.
//
// One file, one owner, both platforms. `core:designsystem` is the only module
// that declares a palette; the Android app (DeX/app) and the desktop app
// (composeApp) both consume these seeds and must never redeclare a colour of
// their own. If you need a colour that is not here, ADD IT HERE — do not
// inline a literal at the call site.
//
// WHY THIS FILE IS THE SEED LAYER
// The values below are raw brand seeds. They are not consumed directly by most
// UI code: they are mapped onto the ~30 Material 3 semantic roles (primary,
// surfaceContainerHigh, outline, error, …) exactly once, in Theme.kt. Mapping
// there rather than here keeps "what a role looks like" in a single readable
// place, so a palette change is a one-file edit that retints both platforms at
// once instead of a hunt through composables.
//
// ADDING A BRAND COLOUR
// Put the raw seed in the matching section below, then map it to the roles that
// should carry it in Theme.kt. Leave a short comment saying what it is for.
// ============================================================================

// ----------------------------------------------------------------------------
// Brand seeds — Light mode
// ----------------------------------------------------------------------------
val LightBackground = Color(0xFFDAD9DD)
val LightSurface = Color(0xFFFFFFFF)

/**
 * Neutral fill for resting interactive surfaces: the resting buttons, the search
 * pill, and every `*Container` role. This is the value that previously differed
 * between the two platforms (desktop held a periwinkle `0xFFF1F4FF`, Android a
 * neutral `0xFFE0E2EC`) and was flagged as unresolved drift. Resolved to the
 * neutral, and there is now only this declaration.
 */
val LightSurfaceVariant = Color(0xFFE0E2EC)

/** DeX primary is pure black: the product is monochrome, and accents are opt-in. */
val LightPrimary = Color(0xFF000000)
val LightOnPrimary = Color(0xFFFFFFFF)
val LightText = Color(0xFF1A1C1E)
val LightSecondaryText = Color(0xFF44474E)

// Error red is the shared palette's system red (`DeXColors.kt`) — declared once, sourced here.
val LightError = AppleLightPalette.red.default

// ----------------------------------------------------------------------------
// Brand seeds — Dark mode
// ----------------------------------------------------------------------------
val DarkBackground = Color(0xFF111318)
val DarkSurface = Color(0xFF1E1E20)
val DarkSurfaceVariant = Color(0xFF2F3033)
val DarkPrimary = Color(0xFFFFFFFF)
val DarkOnPrimary = Color(0xFF000000)
val DarkText = Color(0xFFE3E2E6)
val DarkSecondaryText = Color(0xFFC4C6CF)
val DarkError = AppleDarkPalette.red.default

// ----------------------------------------------------------------------------
// Ambient smoke plumes — the background haze behind the glass surfaces.
// Shared with AmbientSmokeBackground; not a Material role.
// ----------------------------------------------------------------------------
val SmokePurple = Color(0xC6FF8BEA)
val SmokeViolet = Color(0xFFA226FF)
val SmokePink = Color(0xFF673AB7)
