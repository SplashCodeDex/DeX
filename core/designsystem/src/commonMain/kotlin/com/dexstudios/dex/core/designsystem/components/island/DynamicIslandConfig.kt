package com.dexstudios.dex.core.designsystem.components.island

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.dexstudios.dex.core.designsystem.components.glass.LiquidGlassConfig
import com.dexstudios.dex.core.designsystem.components.glass.LiquidGlassShadowProperties
import com.dexstudios.dex.core.designsystem.theme.PaletteBlack
import com.dexstudios.dex.core.designsystem.theme.PaletteCharcoal
import com.dexstudios.dex.core.designsystem.theme.PaletteGray
import com.dexstudios.dex.core.designsystem.theme.PaletteInk
import com.dexstudios.dex.core.designsystem.theme.PaletteMist

/**
 * Bounds and layout dimensions configuration for dynamic morphing surfaces.
 *
 * Carries the per-tier bounds for the full [DynamicPillStage] ladder, so one config describes a
 * pill through every stage rather than only a collapsed/expanded pair.
 *
 * @param collapsedWidth Width when collapsed at rest.
 * @param collapsedHeight Height when collapsed at rest.
 * @param compactWidth Width at the regulated [DynamicPillStage.Compact] stage. Defaults to [collapsedWidth].
 * @param compactHeight Height at the regulated [DynamicPillStage.Compact] stage. Defaults to [collapsedHeight].
 * @param expandedWidth Width at [DynamicPillStage.Expanded]. Use [Dp.Unspecified] to stretch dynamically to container width.
 * @param expandedHeight Height at [DynamicPillStage.Expanded].
 * @param fullIslandWidth Width at [DynamicPillStage.FullIsland]. Use [Dp.Unspecified] to stretch to container width.
 * @param fullIslandHeight Height at [DynamicPillStage.FullIsland].
 */
data class DynamicDimensions(
    val collapsedWidth: Dp = 56.dp,
    val collapsedHeight: Dp = 56.dp,
    val compactWidth: Dp = collapsedWidth,
    val compactHeight: Dp = collapsedHeight,
    val expandedWidth: Dp = 260.dp,
    val expandedHeight: Dp = 56.dp,
    val fullIslandWidth: Dp = Dp.Unspecified,
    val fullIslandHeight: Dp = 140.dp,
) {
    companion object {
        /** Default dimensions for stadium pill buttons. */
        val PillDefault = DynamicDimensions(
            collapsedWidth = 56.dp,
            collapsedHeight = 56.dp,
            compactWidth = 56.dp,
            compactHeight = 56.dp,
            expandedWidth = 260.dp,
            expandedHeight = 56.dp,
        )

        /** Default dimensions for dynamic island card surfaces. */
        val IslandDefault = DynamicDimensions(
            collapsedWidth = 56.dp,
            collapsedHeight = 56.dp,
            compactWidth = 56.dp,
            compactHeight = 56.dp,
            expandedWidth = Dp.Unspecified,
            expandedHeight = 160.dp,
        )

        /** Default dimensions for compact action pills (e.g. History, Devices, collapsed active mode navbar). */
        val CompactPill = DynamicDimensions(
            collapsedWidth = 56.dp,
            collapsedHeight = 56.dp,
            compactWidth = 56.dp,
            compactHeight = 56.dp,
            expandedWidth = 130.dp,
            expandedHeight = 56.dp,
        )

        /** Default dimensions for profile identity stadium pill. */
        val ProfilePill = DynamicDimensions(
            collapsedWidth = 56.dp,
            collapsedHeight = 56.dp,
            compactWidth = 56.dp,
            compactHeight = 56.dp,
            expandedWidth = 210.dp,
            expandedHeight = 56.dp,
        )

        /** Full island resting card surface (e.g. Profile stage 2). */
        val FullIsland = DynamicDimensions(
            collapsedWidth = 56.dp,
            collapsedHeight = 56.dp,
            compactWidth = 56.dp,
            compactHeight = 56.dp,
            expandedWidth = Dp.Unspecified,
            expandedHeight = 140.dp,
        )

        /** Expanded island card surface during active file transfers. */
        val TransferIsland = DynamicDimensions(
            collapsedWidth = 56.dp,
            collapsedHeight = 56.dp,
            compactWidth = 56.dp,
            compactHeight = 56.dp,
            expandedWidth = Dp.Unspecified,
            expandedHeight = 180.dp,
        )

        /** Default dimensions for the selected items counter action pill (collapsed to zero at rest). */
        val SelectionCounterPill = DynamicDimensions(
            collapsedWidth = 0.dp,
            collapsedHeight = 56.dp,
            compactWidth = 56.dp,
            compactHeight = 56.dp,
            expandedWidth = 180.dp,
            expandedHeight = 56.dp,
        )
    }
}

/**
 * 3-tier spatial regulation stage for Dynamic Pill Buttons (Apple Dynamic Island pattern).
 *
 * - [Collapsed]: Resting state (e.g. 0.dp hidden at rest, or 56.dp circular icon).
 * - [Compact]: Regulated auxiliary state (56.dp circular capsule with icon + badge when sibling has focus).
 * - [Expanded]: Full interactive stadium pill (160.dp - 260.dp with full actions and dismiss button).
 * - [FullIsland]: Full-width card surface for rich content (e.g. profile identity, active transfer).
 */
enum class DynamicPillStage {
    Collapsed,
    Compact,
    Expanded,
    FullIsland,
    ;

    val isExpanded: Boolean get() = this == Expanded || this == FullIsland
    val isVisible: Boolean get() = this != Collapsed
}

/**
 * Organic spring kinematics configuration for bounds morphing (expansion and collapse).
 *
 * Encapsulates direction-aware dual damping:
 * - [expandDampingRatio]: Target damping ratio when opening (overshoot spring).
 * - [collapseDampingRatio]: Target damping ratio when closing (cleaner settle).
 * - [stiffness]: Response speed and elastic force.
 * - [springSpec]: Optional explicit animation spec override.
 */
data class DynamicMotionConfig(val expandDampingRatio: Float = 0.50f, val collapseDampingRatio: Float = 0.56f, val stiffness: Float = 170f, val springSpec: AnimationSpec<Dp>? = null) {
    /** Resolves active direction-aware spring specification based on [isExpanded]. */
    fun resolveSpringSpec(isExpanded: Boolean): AnimationSpec<Dp> = springSpec ?: spring(
        dampingRatio = if (isExpanded) expandDampingRatio else collapseDampingRatio,
        stiffness = stiffness,
    )

    /** Direction-aware generic spring spec for any type (Float, Dp, Color, Int, etc.). */
    fun <T> springSpec(isExpanded: Boolean): AnimationSpec<T> = spring(
        dampingRatio = if (isExpanded) expandDampingRatio else collapseDampingRatio,
        stiffness = stiffness,
    )

    /** Standard expand spring spec. */
    fun <T> expandSpec(): AnimationSpec<T> = spring(
        dampingRatio = expandDampingRatio,
        stiffness = stiffness,
    )

    /** Standard collapse spring spec. */
    fun <T> collapseSpec(): AnimationSpec<T> = spring(
        dampingRatio = collapseDampingRatio,
        stiffness = stiffness,
    )

    companion object {
        /** CodeDeX signature fluid overshoot kinematics defaults. */
        val Default = DynamicMotionConfig()

        /** Playful high-bouncy kinematics for expressive micro-interactions. */
        val Bouncy = DynamicMotionConfig(
            expandDampingRatio = 0.50f,
            collapseDampingRatio = 0.65f,
            stiffness = 350f,
        )

        /** Snappy responsive kinematics with minimal overshoot for productivity surfaces. */
        val Snappy = DynamicMotionConfig(
            expandDampingRatio = 0.75f,
            collapseDampingRatio = 0.85f,
            stiffness = 600f,
        )
    }
}

/**
 * Tactile touch, press deformation, and drag-tracking physics configuration.
 *
 * @param enabled Whether bubble fluidity physics are enabled.
 * @param pressScale Squish (< 1.0f) or swell (> 1.0f) scale multiplier on press.
 * @param pullFactor Finger/mouse drag displacement tracking factor.
 * @param elasticity Jelly stretch rebound and harmonic oscillation factor.
 * @param scalePressSpeed Response speed of touch-down scaling.
 * @param scalePressDamping Smoothness and damping of touch-down parallax scaling.
 * @param scaleSettleSpeed Release-to-settle spring speed while drag pull oscillation stays locked.
 */
data class DynamicFluidityConfig(
    val enabled: Boolean = true,
    val pressScale: Float = 1.08f,
    val pullFactor: Float = PULL_FACTOR,
    val elasticity: Float = 0.13f,
    val scalePressSpeed: Float = 288f,
    val scalePressDamping: Float = 0.35f,
    val scaleSettleSpeed: Float = 300f,
) {
    /**
     * Release damping ratio for this fluidity, extracted so every surface rebounds the same way.
     * See [releaseDampingRatioFor].
     */
    fun releaseDampingRatio(): Float = releaseDampingRatioFor(elasticity)
    companion object {
        /**
         * Centralized master drag pull displacement factor for all buttons, pills, cards,
         * and interactive surfaces across both Desktop and Mobile.
         *
         * Modifying this single value updates touch/pointer drag tracking globally across
         * all inheriting components.
         */
        const val PULL_FACTOR: Float = 0.08f

        /** Authentic tactile fluidity defaults. */
        val Default = DynamicFluidityConfig()

        /** Subtle, minimal tactile deformation. */
        val Subtle = DynamicFluidityConfig(
            pressScale = 0.95f,
            pullFactor = PULL_FACTOR,
            elasticity = 0.30f,
        )

        /** Highly expressive fluid jelly kinematics. */
        val HighBouncy = DynamicFluidityConfig(
            pressScale = 0.85f,
            pullFactor = 0.25f,
            elasticity = 0.75f,
        )

        /** Completely disabled bubble fluidity. */
        val Disabled = DynamicFluidityConfig(enabled = false)
    }
}

/**
 * Release damping ratio for a fluid surface with the given [elasticity], the single source for
 * how every bubble surface rebounds.
 *
 * Elasticity is a proxy for how much life a surface holds, so a springier surface gets a
 * bouncier release. Clamped to 0.28-0.85: below that it never settles, above that it reads as a
 * fault rather than a bounce. Takes a raw [Float] rather than a [DynamicFluidityConfig] because
 * the modifier nodes unpack the config into scalars and need the same formula.
 */
internal fun releaseDampingRatioFor(elasticity: Float): Float = (Spring.DampingRatioHighBouncy - (0.20f * (elasticity.coerceIn(0f, 1f) - 0.55f))).coerceIn(0.28f, 0.85f)

/**
 * Physics configuration for the expanded state of dynamic islands and pills.
 *
 * @param enabled Master toggle: if false, the expanded surface is completely exempt from bubble fluidity.
 * @param pressScale Press squish/swell scale when expanded (null = inherit collapsed [pressScale]).
 * @param pullFactor Drag pull tracking factor when expanded (null = inherit collapsed [pullFactor]).
 * @param elasticity Jelly stretch elasticity when expanded (null = inherit collapsed [elasticity]).
 * @param scalePressSpeed Press parallax response speed when expanded.
 * @param scalePressDamping Press parallax smoothness / damping when expanded.
 * @param scaleSettleSpeed Release-to-settle spring speed when expanded.
 */
data class ExpandedBubbleFluidityConfig(
    val enabled: Boolean = true,
    val pressScale: Float? = null,
    val pullFactor: Float? = null,
    val elasticity: Float? = null,
    val scalePressSpeed: Float? = null,
    val scalePressDamping: Float? = null,
    val scaleSettleSpeed: Float? = null,
) {
    companion object {
        /** Completely exempt from all expanded bubble fluidity. */
        val Exempt = ExpandedBubbleFluidityConfig(
            enabled = false,
            pressScale = 1.0f,
            pullFactor = 0.0f,
            elasticity = 0.0f,
        )

        /** Inherits all collapsed bubble fluidity properties. */
        val Inherit = ExpandedBubbleFluidityConfig(
            enabled = true,
            pressScale = null,
            pullFactor = null,
            elasticity = null,
        )
    }
}

/**
 * Grouped shadow configuration containing both unexpanded and expanded shadow variants.
 */
data class DynamicShadowVariants(
    val unexpanded: LiquidGlassShadowProperties = LiquidGlassShadowProperties.Unexpanded,
    val expanded: LiquidGlassShadowProperties = LiquidGlassShadowProperties.Expanded,
) {
    companion object {
        val Default = DynamicShadowVariants()
        val SearchIsland = DynamicShadowVariants(
            unexpanded = LiquidGlassShadowProperties.Unexpanded,
            expanded = LiquidGlassShadowProperties.ExpandedSearch,
        )
        val None = DynamicShadowVariants(LiquidGlassShadowProperties.None, LiquidGlassShadowProperties.None)
    }
}

/**
 * Surface color and tint configuration for dynamic morphing buttons across resting and expanded states.
 */
data class DynamicColorVariants(val restingColor: Color = PaletteInk, val restingAlpha: Float = 0.85f, val expandedColor: Color = PaletteInk, val expandedAlpha: Float = 0.88f) {
    companion object {
        val Default = DynamicColorVariants()
        val Midnight = DynamicColorVariants(
            restingColor = PaletteBlack,
            restingAlpha = 0.95f,
            expandedColor = PaletteBlack,
            expandedAlpha = 0.92f,
        )
        val Slate = DynamicColorVariants(
            restingColor = PaletteInk,
            restingAlpha = 0.85f,
            expandedColor = PaletteInk,
            expandedAlpha = 0.88f,
        )
        val FrostedWhite = DynamicColorVariants(
            restingColor = PaletteMist,
            restingAlpha = 0.70f,
            expandedColor = PaletteMist,
            expandedAlpha = 0.85f,
        )
        val Indigo = DynamicColorVariants(
            restingColor = PaletteGray,
            restingAlpha = 0.85f,
            expandedColor = PaletteCharcoal,
            expandedAlpha = 0.90f,
        )
        val Emerald = DynamicColorVariants(
            restingColor = PaletteInk,
            restingAlpha = 0.85f,
            expandedColor = PaletteCharcoal,
            expandedAlpha = 0.90f,
        )
    }
}

/**
 * Transient optical content blur configuration applied during morphing state transitions.
 *
 * @param enabled Master toggle for transient content blur.
 * @param maxBlur Peak blur radius reached during the state transition.
 * @param blurOnExpand Whether blur is applied when expanding outward.
 * @param blurOnCollapse Whether blur is applied when collapsing inward.
 * @param riseDurationMillis Duration in milliseconds for the blur to reach peak intensity.
 */
data class DynamicContentBlurConfig(val enabled: Boolean = true, val maxBlur: Dp = 8.dp, val blurOnExpand: Boolean = true, val blurOnCollapse: Boolean = true, val riseDurationMillis: Int = 75) {
    /** Standard rise animation spec for transient content blur. */
    val riseAnimationSpec: AnimationSpec<Float>
        get() = tween(durationMillis = riseDurationMillis, easing = FastOutSlowInEasing)

    companion object {
        val Default = DynamicContentBlurConfig()
        val Subtle = DynamicContentBlurConfig(maxBlur = 5.dp, riseDurationMillis = 60)
        val Cinematic = DynamicContentBlurConfig(maxBlur = 14.dp, riseDurationMillis = 90)
        val Disabled = DynamicContentBlurConfig(enabled = false, maxBlur = 0.dp)
    }
}

/**
 * Anchor alignment for dynamic expansion specifying the directional origin of the motion.
 */
enum class ExpansionAnchor {
    Start,
    End,
    Center,
}

/**
 * Organic anticipation and parallax overshoot scaling configuration for buttons and surfaces.
 */
data class DynamicAnticipationConfig(
    val enabled: Boolean = true,
    val nudgeDistance: Dp = 32.dp,
    val squishScale: Float = 1.25f,
    val anticipationDurationMillis: Int = 70,
    val overshootVelocityMultiplier: Float = -20f,
    val nudgeSpeed: Float = 350f,
) {
    companion object {
        /** CodeDeX tuned authentic anticipation, swell, and undershoot defaults. */
        val Default = DynamicAnticipationConfig()

        /** Delicate anticipation with minimal nudge and soft swell. */
        val Subtle = DynamicAnticipationConfig(
            nudgeDistance = 16.dp,
            squishScale = 1.10f,
            anticipationDurationMillis = 60,
            overshootVelocityMultiplier = -12f,
            nudgeSpeed = 300f,
        )

        /** Expressive energetic anticipation with pronounced lunge. */
        val Expressive = DynamicAnticipationConfig(
            nudgeDistance = 35.dp,
            squishScale = 1.30f,
            anticipationDurationMillis = 90,
            overshootVelocityMultiplier = -25f,
            nudgeSpeed = 450f,
        )

        /** Completely disabled anticipation (no nudge or squish on expansion). */
        val Disabled = DynamicAnticipationConfig(enabled = false)
    }
}

/**
 * Configuration for the dynamic edge-aware offset.
 */
data class DynamicButtonExpansionOffsetConfig(val enabled: Boolean = false, val fadeInDurationMillis: Int = 180) {
    companion object {
        val Default = DynamicButtonExpansionOffsetConfig()
        val Enabled = DynamicButtonExpansionOffsetConfig(enabled = true)
        val Disabled = DynamicButtonExpansionOffsetConfig(enabled = false)
    }
}

/**
 * Unified composite configuration for dynamic morphing surfaces.
 */
data class DynamicPillConfig(
    val dimensions: DynamicDimensions = DynamicDimensions.PillDefault,
    val motion: DynamicMotionConfig = DynamicMotionConfig.Default,
    val fluidity: DynamicFluidityConfig = DynamicFluidityConfig.Default,
    val expandedFluidity: ExpandedBubbleFluidityConfig = ExpandedBubbleFluidityConfig.Inherit,
    val shadows: DynamicShadowVariants = DynamicShadowVariants.Default,
    val colors: DynamicColorVariants = DynamicColorVariants.Default,
    val contentBlur: DynamicContentBlurConfig = DynamicContentBlurConfig.Default,
    val anticipation: DynamicAnticipationConfig = DynamicAnticipationConfig.Default,
    val buttonExpansionOffset: DynamicButtonExpansionOffsetConfig = DynamicButtonExpansionOffsetConfig.Default,
    val collapsedGlassConfig: LiquidGlassConfig? = null,
    val expandedGlassConfig: LiquidGlassConfig? = null,
) {
    companion object {
        val Default = DynamicPillConfig()
    }
}
