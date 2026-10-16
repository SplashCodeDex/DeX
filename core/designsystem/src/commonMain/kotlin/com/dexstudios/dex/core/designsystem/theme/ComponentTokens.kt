package com.dexstudios.dex.core.designsystem.theme

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.dexstudios.dex.core.designsystem.components.DampedDragConfig
import com.dexstudios.dex.core.designsystem.components.glass.LiquidPebbleDefaults
import com.dexstudios.dex.core.designsystem.components.spotlight.SpotlightConfig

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
}

/**
 * Colours, dimensions and optical constants for the liquid glass tab bar.
 *
 * Every value the bar needs is named here so no `Color(0x...)` or bare number lives in a
 * composable body, and so a surface retune is one edit rather than a sweep.
 *
 * The travelling highlighter's optics are deliberately *not* here: it is a
 * `LiquidPebble` — the switch thumb's own surface at bar size — so its lens, depth, drop
 * shadow, inner shadow, wash and deform live with every other pebble's, in `LiquidGlassPresets`
 * and [LiquidPebbleTokens]. Only what is genuinely the *bar's* stays below.
 */
object LiquidTabsTokens {
    /** Board height. The reference tab bar's proportions: 64dp tall, 4dp inset. */
    val BoardHeight = 64.dp

    /** Inset on each side, applied to the board, the sampled tabs and the highlighter. */
    val HorizontalPadding = 4.dp

    /** Board surface fill, drawn under the glass. */
    object Container {
        val Light = Color(0xFFFAFAFA).copy(alpha = 0.4f)
        val Dark = Color(0xFF121212).copy(alpha = 0.4f)
    }

    /** Board blur and lens depth. */
    val BoardBlur = 8.dp
    val BoardLens = 24.dp

    /**
     * How far the board swells under press, as an absolute length divided by the board's own
     * width — so the swell is a constant *proportion* of the surface rather than a fixed scale.
     */
    val BoardSwell = 16.dp

    /** Pulled travel beyond either end before the elastic band saturates. */
    val Overdrag = 4.dp

    /**
     * Accent that colours the tab content the highlighter refracts. It is applied only to the
     * invisible sampled copy of the tabs, so pressing the highlighter reveals the slot in accent
     * while the resting bar stays neutral.
     */
    object Accent {
        val Light = Color(0xFF0088FF)
        val Dark = Color(0xFF0091FF)
    }

    /** Resting colour of tab icons and labels — the highlighter itself marks the selection. */
    object Content {
        val Light = Color.Black
        val Dark = Color.White
    }

    /** Spring returning the elastic band to rest on release. */
    val OverdragReturnSpec: AnimationSpec<Float> = spring(dampingRatio = 1f, stiffness = 300f)

    /**
     * Physics for the bar's travelling highlighter, derived from [LiquidPebbleDefaults.dragConfig]
     * by copy rather than restated: the anticipated swell and its axis lead/lag, the press,
     * release and settle springs and the beam are the switch thumb's own, so the two surfaces
     * cannot drift apart. Only the facts that are genuinely the bar's are overridden —
     *
     * `dragGateEnabled = false` is the load-bearing one: without the slop gate the indicator
     * tracks from the first pixel of travel, which is what a bar scrubbed across several slots
     * needs. The vertical lean and the jelly band are off because this axis is horizontal and
     * long — a rubber band would stretch the indicator while it is simultaneously snapping to a
     * slot. The tap flip is turned off at the call site for the same reason: a tap on this bar
     * belongs to its slots, not to a switch's two-slot flip.
     */
    val dragConfig: DampedDragConfig
        get() = LiquidPebbleDefaults.dragConfig.copy(
            dragGateEnabled = false,
            verticalPullFactor = 0f,
            elasticity = 0f,
        )

    /** Beam that follows the highlighter across the board and the sampled tabs. */
    val interactiveHighlight = SpotlightConfig(
        intensity = 0.16f,
        radius = 0.7f,
        falloff = 1.9f,
        followPointer = false,
    )
}

/**
 * Optics shared by every moving glass surface in the product: the switch thumb and the
 * navigation indicator are the same object at different sizes and slot counts.
 *
 * These are pebble properties, not toggle properties, so they live apart from
 * [LiquidToggleTokens] — a navbar indicator must be able to read them without also reading a
 * track palette it has no use for.
 */
object LiquidPebbleTokens {
    /**
     * How much of the layer beneath the pebble it refracts at rest (0f) versus under full press
     * (1f). At rest the pebble samples almost nothing of it, so the pebble reads as solid glass;
     * pressing "opens" the lens and the squashed layer floods in underneath.
     */
    object LayerSampleScale {
        val RestX = 2f / 3f
        val RestY = 0f
        val PressedX = 0.75f
        val PressedY = 0.75f
    }

    /**
     * The pebble carries no specular rim at rest; pressing fades one in. Divided down because a
     * full-width rim on a small capsule reads as an outline, not a highlight.
     */
    const val PressHighlightWidthDivisor = 1.5f

    /**
     * Velocity-driven squash and stretch. A fast flick along the track elongates the pebble
     * against the direction of travel, the way a struck gel band does.
     */
    object VelocityDeform {
        const val Normalizer = 50f
        const val StretchX = 0.75f
        const val SquashY = 0.25f
        const val MaxDeform = 0.2f
    }
}

/**
 * Colours, dimensions and optical constants for
 * [com.dexstudios.dex.core.designsystem.components.glass.LiquidToggle].
 *
 * The green is the ON signal and is deliberately NOT the blue primary: a switch
 * means "enabled", not "selected", so it keeps its own hue (the palette's green,
 * `DeXColors.kt`). It is a token rather than a literal so that decision stays
 * explicit.
 *
 * The unchecked track is deliberately *translucent* rather than an opaque grey. The
 * toggle is a glass control whose pebble refracts the track behind it, so an opaque
 * track would flatten the one effect the component exists to produce. Alpha is held
 * separately from the colour so a tint pass can move the hue without touching opacity.
 */
object LiquidToggleTokens {
    /** Track fill and thumb tint when checked — the shared palette's system green (`DeXColors.kt`). */
    object Accent {
        val Light = AppleLightPalette.green.default
        val Dark = AppleDarkPalette.green.default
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

    /** Opacity the rim takes on once the track is fully checked and tinted with the accent. */
    const val BorderAccentAlpha = 0.5f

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
}

// Note: the spotlight's beam tint is intentionally NOT duplicated here. It already
// lives in `SpotlightPhysics.DefaultTint`, beside the other beam constants it
// belongs with, and it has no caller outside that object — hoisting it here would
// only create a second definition of the same colour, which is the thing this
// file exists to prevent.
