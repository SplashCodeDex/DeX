package com.dexstudios.dex.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

// ============================================================================
// DeX Theme — THE single theme for the whole product.
//
// `core:designsystem` owns the only `DeXTheme` and the only Material color
// schemes in the repository. Both entry points wrap their whole UI in it:
//   - Android  : DeX/app ... MainActivity.setContent { DeXTheme { ... } }
//   - Desktop  : composeApp ... main.kt, both the main and overlay windows
//
// A second DeXTheme (or a second `darkColorScheme`/`lightColorScheme` call)
// anywhere else is a regression, not a variant. If a surface needs a colour
// this file does not map, add a seed in Color.kt and map it here.
//
// Note: there is deliberately no `dynamicColor` (Material You) support. DeX
// enforces its own palette (neutral large areas + Apple accents from DeXColors.kt)
// — letting the OS wallpaper tint the UI
// would defeat the whole design system — and Material's dynamic schemes are
// Android-only, so honouring the flag here was never possible anyway. The old
// Android-side DeXTheme carried a `dynamicColor` argument that no caller ever
// passed and that could not have worked from commonMain; it is gone.
// ============================================================================

// Containers are their hue at low alpha — the pattern `errorContainer` already used —
// with the palette's accessible variant as ink, so container text keeps contrast
// without inventing a second family of hexes. Background/surface/text stay neutral:
// large areas are never chromatic.
val DarkColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkPrimary.copy(alpha = 0.18f),
    onPrimaryContainer = AppleDarkPalette.blue.accessible,
    secondary = DarkSecondary,
    onSecondary = DarkOnSecondary,
    secondaryContainer = DarkSecondary.copy(alpha = 0.18f),
    onSecondaryContainer = AppleDarkPalette.indigo.accessible,
    tertiary = DarkTertiary,
    onTertiary = DarkOnTertiary,
    tertiaryContainer = DarkTertiary.copy(alpha = 0.18f),
    onTertiaryContainer = AppleDarkPalette.purple.accessible,
    background = DarkBackground,
    onBackground = DarkText,
    surface = DarkSurface,
    onSurface = DarkText,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkSecondaryText,
    surfaceTint = DarkPrimary,
    outline = PaletteWhite.copy(alpha = 0.55f),
    outlineVariant = DarkSurfaceVariant,
    inverseSurface = PaletteWhite,
    inverseOnSurface = DarkBackground,
    inversePrimary = AppleLightPalette.blue.default,
    surfaceDim = DarkBackground,
    surfaceBright = DarkSurfaceVariant,
    surfaceContainerLowest = DarkBackground,
    surfaceContainerLow = DarkSurface,
    surfaceContainer = DarkSurface,
    surfaceContainerHigh = DarkSurfaceVariant,
    surfaceContainerHighest = DarkSurfaceVariant,
    error = DarkError,
    onError = PaletteBlack,
    errorContainer = DarkError.copy(alpha = 0.2f),
    onErrorContainer = DarkError,
    scrim = PaletteBlack,
)

val LightColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = LightOnPrimary,
    primaryContainer = LightPrimary.copy(alpha = 0.14f),
    onPrimaryContainer = AppleLightPalette.blue.accessible,
    secondary = LightSecondary,
    onSecondary = LightOnSecondary,
    secondaryContainer = LightSecondary.copy(alpha = 0.14f),
    onSecondaryContainer = AppleLightPalette.indigo.accessible,
    tertiary = LightTertiary,
    onTertiary = LightOnTertiary,
    tertiaryContainer = LightTertiary.copy(alpha = 0.14f),
    onTertiaryContainer = AppleLightPalette.purple.accessible,
    background = LightBackground,
    onBackground = LightText,
    surface = LightSurface,
    onSurface = LightText,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightSecondaryText,
    surfaceTint = LightPrimary,
    outline = LightSecondaryText.copy(alpha = 0.55f),
    outlineVariant = LightSecondaryText.copy(alpha = 0.28f),
    inverseSurface = DarkSurface,
    inverseOnSurface = DarkText,
    inversePrimary = AppleDarkPalette.blue.default,
    surfaceDim = LightBackground,
    surfaceBright = LightSurface,
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = LightSurface,
    surfaceContainer = LightSurface,
    surfaceContainerHigh = LightSurface,
    surfaceContainerHighest = LightSurface,
    error = LightError,
    onError = PaletteWhite,
    errorContainer = LightError.copy(alpha = 0.15f),
    onErrorContainer = PaletteRedDark,
    scrim = PaletteBlack,
)

/**
 * Ripple tuning shared by both platforms.
 *
 * DeX is a glass UI, so a stock Material ripple reads as a grey smear across
 * every surface. These alphas are deliberately near-invisible; only the pressed
 * state is allowed to register at all.
 */
@OptIn(ExperimentalMaterial3Api::class)
private fun subtleRipple(darkTheme: Boolean): RippleConfiguration = RippleConfiguration(
    // Android parity: raw black ripples in light, white in dark.
    color = if (darkTheme) PaletteWhite else PaletteBlack,
    rippleAlpha = RippleAlpha(
        draggedAlpha = 0.02f,
        focusedAlpha = 0.02f,
        hoveredAlpha = 0.02f,
        pressedAlpha = 0.05f, // Exceptionally subtle, mostly for glass
    ),
)

/**
 * Whether the current theme is dark, resolved the same way by every component in the module.
 *
 * The desktop app wraps its tree in [DeXTheme], so its scheme is one of ours and the answer is
 * a direct comparison. The Android app supplies its own Material scheme instead, and a bare
 * `background == DarkBackground` test there is silently false forever — which renders every
 * dark-aware component permanently in its light palette rather than failing loudly. That is
 * exactly the class of bug a shared accessor exists to prevent, so hosts that do not opt into
 * [DeXTheme] fall back to the system setting instead.
 *
 * Comparing against both scheme backgrounds rather than a luminance midpoint keeps the decision
 * exact for the surfaces this product actually ships.
 */
@Composable
fun isDeXDarkTheme(): Boolean {
    val background = MaterialTheme.colorScheme.background
    return when (background) {
        DarkBackground -> true
        LightBackground -> false
        else -> isSystemInDarkTheme()
    }
}

/**
 * Wraps [content] in the one and only DeX theme: colour scheme, typography,
 * shapes and ripple tuning, resolved once and shared by Android and Desktop.
 *
 * @param darkTheme whether to resolve the dark scheme. Defaults to the system setting.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeXTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = Shapes,
    ) {
        CompositionLocalProvider(
            LocalRippleConfiguration provides subtleRipple(darkTheme),
            content = content,
        )
    }
}
