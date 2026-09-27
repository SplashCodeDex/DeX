package com.dexstudios.dex.core.designsystem.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// ============================================================================
// Component colour tokens.
//
// Rule this file exists to enforce: NO `Color(0x...)` literal inside a composable
// body. If a component needs a colour, it is declared here (component-scoped) or
// in Color.kt (brand-scoped) and referenced by name. That way every colour in
// the product is greppable from two files, and a palette pass touches two files
// instead of hunting through components.
//
// Every value here is carried over EXACTLY as it was at the call site. Moving a
// colour into a token must never change how the product looks — retuning is a
// deliberate follow-up, alongside the full brand palette.
// ============================================================================

/**
 * Colours for [com.dexstudios.dex.core.designsystem.components.FluidSegmentedPicker].
 *
 * The track and the selected pill are deliberately a few percent lighter than the
 * page behind them, so the selection reads without relying on an elevation shadow.
 */
object FluidSegmentedPickerTokens {
    /** Track fill behind the options. */
    object Track {
        val Light = Color(0xFFE4E7F0)
        val Dark = Color(0xFF22242A)
    }

    /** Hairline around the track. */
    object TrackBorder {
        val Light = Color(0xFFD0D4E0)
        val Dark = Color(0xFF33363F)
    }

    /** Fill of the selected option's pill. */
    object ActivePill {
        val Light = Color(0xFFFFFFFF)
        val Dark = Color(0xFF363942)
    }

    /** Hairline around the selected option's pill. */
    object ActivePillBorder {
        val Light = Color(0xFFCBD0DC)
        val Dark = Color(0xFF4A4E5A)
    }
}

/**
 * Colours, dimensions and optical constants for
 * [com.dexstudios.dex.core.designsystem.components.glass.LiquidToggle].
 *
 * The green is the one chromatic accent in a monochrome product: a switch is the
 * single clearest signal that something is ON, so it is allowed to break the
 * greyscale. It is a token rather than a literal so that decision stays explicit.
 *
 * The unchecked track is deliberately *translucent* rather than an opaque grey. The
 * toggle is a glass control whose thumb refracts the track behind it, so an opaque
 * track would flatten the one effect the component exists to produce. Alpha is held
 * separately from the colour so a tint pass can move the hue without touching opacity.
 */
object LiquidToggleTokens {
    /** Track fill and thumb tint when checked. */
    object Accent {
        val Light = Color(0xFF34C759)
        val Dark = Color(0xFF30D158)
    }

    /** Track fill when unchecked, before [TrackAlpha] is applied. */
    object Track {
        val Light = Color(0xFF787878)
        val Dark = Color(0xFF787880)
    }

    /**
     * Opacity of the unchecked track. It is heavier in dark mode so the control still
     * reads as a boundary against a dark page.
     */
    object TrackAlpha {
        val Light = 0.2f
        val Dark = 0.36f
    }

    /** Hairline around the track. */
    object Border {
        val Light = Color(0xFFB8BCC6)
        val Dark = Color(0xFF4F535C)
    }

    /** Applied to the whole control while disabled. */
    const val DisabledAlpha = 0.4f

    // --- Geometry -------------------------------------------------------------
    // The thumb is exactly `TrackHeight - 2 * ThumbPadding` tall and its travel is
    // `TrackWidth - ThumbWidth - 2 * ThumbPadding`, so at both extremes it sits a
    // uniform ThumbPadding from the track edge with no separate magic offset.

    val TrackWidth = 64.dp
    val TrackHeight = 28.dp
    val ThumbWidth = 40.dp
    val ThumbHeight = 24.dp
    val ThumbPadding = 2.dp

    /** Hairline drawn around the track. */
    val BorderWidth = 1.dp

    // --- Optics ---------------------------------------------------------------

    /**
     * How much of the track the thumb refracts at rest (0f) versus under full press (1f).
     * At rest the thumb samples almost nothing of the track, so it reads as solid glass;
     * pressing "opens" the lens and the squashed track floods in underneath.
     */
    object TrackSampleScale {
        val RestX = 2f / 3f
        val RestY = 0f
        val PressedX = 0.75f
        val PressedY = 0.75f
    }

    /**
     * The thumb carries no specular rim at rest; pressing fades one in. Divided down
     * because a full-width rim on a 40x24 capsule reads as an outline, not a highlight.
     */
    const val PressHighlightWidthDivisor = 1.5f

    /**
     * Velocity-driven squash and stretch. A fast flick along the track elongates the
     * thumb against the direction of travel, the way a struck gel band does.
     */
    object VelocityDeform {
        const val Normalizer = 50f
        const val StretchX = 0.75f
        const val SquashY = 0.25f
        const val MaxDeform = 0.2f
    }
}

// Note: the spotlight's beam tint is intentionally NOT duplicated here. It already
// lives in `SpotlightPhysics.DefaultTint`, beside the other beam constants it
// belongs with, and it has no caller outside that object — hoisting it here would
// only create a second definition of the same colour, which is the thing this
// file exists to prevent.
