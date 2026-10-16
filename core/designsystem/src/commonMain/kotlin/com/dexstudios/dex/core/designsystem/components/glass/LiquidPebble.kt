package com.dexstudios.dex.core.designsystem.components.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.dexstudios.dex.core.designsystem.components.DampedDragConfig
import com.dexstudios.dex.core.designsystem.components.DampedDragPhysics
import com.dexstudios.dex.core.designsystem.components.island.DynamicFluidityConfig
import com.dexstudios.dex.core.designsystem.components.island.DynamicMotionConfig
import com.dexstudios.dex.core.designsystem.components.rememberDampedDragPhysics
import com.dexstudios.dex.core.designsystem.components.spotlight.SpotlightConfig
import com.dexstudios.dex.core.designsystem.components.spotlight.spotlight
import com.dexstudios.dex.core.designsystem.theme.LiquidPebbleTokens
import com.dexstudios.dex.core.designsystem.theme.PaletteMist
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.backdrops.rememberBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.shadow.InnerShadow
import kotlin.math.roundToInt

/**
 * House physics and photometry defaults for [LiquidPebble].
 *
 * Grouped so a surface can adopt the whole feel of the pebble with one reference, the way
 * [com.dexstudios.dex.core.designsystem.components.island.DynamicPillDefaults] does.
 */
object LiquidPebbleDefaults {
    /**
     * [DampedDragConfig] with every speed tied to the house motion language rather than
     * restated.
     *
     * The press and release stiffnesses are [DynamicFluidityConfig]'s `scalePressSpeed` and
     * `scaleSettleSpeed` — the same numbers `bubbleFluidity` uses, so a pebble press takes
     * exactly as long to swell and settle as every other fluid surface in the app. The settle
     * damping ratio is [DynamicMotionConfig]'s `expandDampingRatio`, and the release damping is
     * derived from elasticity so a springier surface rebounds harder.
     *
     * `settleStiffness` is the one spring left standing alone: [DynamicMotionConfig] carries
     * `stiffness = 170f`, which is tuned for a 260dp island expanding on a `Dp` axis and would
     * make a short-travel pebble float.
     *
     * [DampedDragConfig.pressAxisLagFactor] is zeroed: `bubbleFluidity`'s viscoelastic axis
     * lag reads as body on a large surface, but on a 40x24dp pebble the clamp's 6-33ms of
     * dead time on the short axis is just input latency — the reference starts both axes the
     * same frame. The optics channel keeps [DampedDragConfig]'s own stiff critically-damped
     * spring rather than the house numbers; the wash and lens must open as fast as the finger
     * lands.
     */
    val dragConfig = DampedDragConfig(
        settleDampingRatio = DynamicMotionConfig.Default.expandDampingRatio,
        releaseDampingRatio = DynamicFluidityConfig.Default.releaseDampingRatio(),
        pressStiffness = DynamicFluidityConfig.Default.scalePressSpeed,
        releaseStiffness = DynamicFluidityConfig.Default.scaleSettleSpeed,
        verticalPullFactor = DynamicFluidityConfig.PULL_FACTOR,
        elasticity = DynamicFluidityConfig.Default.elasticity,
        pressAxisLagFactor = 0f,
    )

    /**
     * Beam for the pebble.
     *
     * [SpotlightConfig.Narrow] rather than [SpotlightConfig.Default], because a small target
     * cannot carry a 0.70-radius pool at 0.24 intensity without washing out the very refraction
     * the beam exists to reveal.
     */
    val spotlight = SpotlightConfig.Narrow

    /** Default pebble size — the switch thumb's capsule. */
    val Size = DpSize(40.dp, 24.dp)
}

/**
 * Creates the shared [DampedDragPhysics] a [LiquidPebble] travels on.
 *
 * Hoisted out of the pebble and handed in, rather than created inside it, for one reason: a
 * switch's track lerps its fill with the pebble's own position so the two cannot lead or lag each
 * other. A caller that needs the position has to be holding the same instance the pebble renders
 * from — so the physics is created here, once, and passed to both. Every surface that has to
 * read the value does it from one source, and there is still only one implementation of the
 * optics.
 *
 * @param selectedSlot currently selected slot; drives the value and the commit comparison.
 * @param onSelect invoked with the committed slot index.
 * @param slotPitch distance between slots, which is what a drag of N pixels is divided by.
 * @param pebbleSize the pebble's own dimensions, used to normalise the rubber band. A drag
 *   across the pebble's short side should reach full stretch, whatever that side measures.
 * @param interactive when false the gesture is inert.
 * @param onPressedChanged fired on press down.
 * @param hapticFeedbackType fired only when a commit actually lands on a different slot.
 * @param flipOnTap whether a press with no travel commits the switch's two-slot flip (0 to 1,
 *   1 to 0). A multi-slot bar or picker passes false: its taps belong to its slots, and a flip
 *   would briefly commit the wrong one.
 * @param onDrag fired per travel frame with the raw pixel delta, before the slot value is
 *   updated. Side effects that must track the drag itself — an elastic overdrag band, a parallax
 *   offset — belong here: they ride along and cannot desynchronise from the travel.
 */
@Composable
fun rememberLiquidPebblePhysics(
    selectedSlot: Int,
    onSelect: (Int) -> Unit,
    slotCount: Int,
    slotPitch: Dp,
    modifier: Modifier = Modifier,
    pebbleSize: DpSize = LiquidPebbleDefaults.Size,
    interactive: Boolean = true,
    onPressedChanged: (Boolean) -> Unit = {},
    dragConfig: DampedDragConfig = LiquidPebbleDefaults.dragConfig,
    hapticFeedbackType: HapticFeedbackType? = HapticFeedbackType.TextHandleMove,
    flipOnTap: Boolean = true,
    onDrag: (dragAmount: Offset) -> Unit = {},
): DampedDragPhysics {
    val density = LocalDensity.current
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val slotPitchPx = with(density) { slotPitch.toPx() }
    val lastSlot = (slotCount - 1).coerceAtLeast(0).toFloat()

    val currentSlot = rememberUpdatedState(selectedSlot)
    val latestOnSelect = rememberUpdatedState(onSelect)
    val latestOnPressedChanged = rememberUpdatedState(onPressedChanged)
    val haptic = LocalHapticFeedback.current

    // Half the shorter side, matching how the house `bubbleFluidity` normalises its own stretch.
    // Resolved here rather than inside the pebble so the physics the caller holds is the same one
    // the rubber band reads — the two cannot be configured apart from each other.
    val effectiveDragConfig = remember(density, dragConfig, pebbleSize) {
        dragConfig.copy(
            rubberBandRadiusPx = with(density) { minOf(pebbleSize.width, pebbleSize.height).toPx() / 2f },
        )
    }

    val physics = rememberDampedDragPhysics(
        initialValue = selectedSlot.toFloat(),
        valueRange = 0f..lastSlot,
        config = effectiveDragConfig,
        enabled = interactive,
        onDragStarted = { latestOnPressedChanged.value(true) },
        onDragStopped = { didDrag, draggedTarget ->
            val target = if (didDrag) {
                draggedTarget.roundToInt().coerceIn(0, (lastSlot.roundToInt())).toFloat()
            } else if (flipOnTap) {
                val flipped = if (currentSlot.value == 0) 1 else 0
                if (flipped > lastSlot) currentSlot.value.toFloat() else flipped.toFloat()
            } else {
                currentSlot.value.toFloat()
            }
            val commit = target.roundToInt()
            // Only a commit that actually lands on a different slot clicks. A drag released
            // back where it started has changed nothing and should say so.
            if (commit != currentSlot.value) {
                hapticFeedbackType?.let { haptic.performHapticFeedback(it) }
            }
            latestOnSelect.value(commit)
            target
        },
        onDragTarget = { currentTarget, dragAmount ->
            onDrag(dragAmount)
            val delta = if (slotPitchPx > 0f) dragAmount.x / slotPitchPx else 0f
            if (isLtr) currentTarget + delta else currentTarget - delta
        },
    )

    // External state changes (a restored setting, a command from the other platform) have to
    // travel the same spring as a local commit, so the pebble never looks like it snapped.
    // Guarded because a local commit has already set the target; without it the move would
    // animate twice.
    LaunchedEffect(selectedSlot, physics) {
        val target = selectedSlot.toFloat()
        if (target != physics.targetValue) physics.settleTo(target)
    }

    return physics
}

/**
 * LiquidPebble: the one travelling glass surface in DeX.
 *
 * The switch thumb and the navigation indicator are the same object at different sizes and slot
 * counts. That is deliberate rather than a coincidence of styling: they share this
 * implementation, so the optics below — a single set of numbers — cannot drift between the two
 * platforms, and a change to the pebble's character lands everywhere at once.
 *
 * Everything is one continuous element. The pebble is a single shape that translates, swells,
 * squashes and refracts; it is never swapped, cross-faded or redrawn. Two optical channels run
 * off one press value: the lens opens as the surface is compressed and a rim highlight fades in,
 * while blur sheds at the same time, so a press resolves the glass instead of frosting it.
 *
 * The pebble samples [backdrop] and, when [refractedBackdrop] is supplied, a squashed copy of it
 * as a second backdrop. The second layer is what the switch uses for its own track, so the
 * capsule has something behind it to bend; without it the effect collapses to a flat translucent
 * rectangle.
 *
 * @param physics travel, from [rememberLiquidPebblePhysics]. Shared with whatever else has to
 *   read the pebble's position, so a track fill and the bead stay frame-exact with each other.
 * @param size pebble dimensions.
 * @param startOffset distance from the host's leading edge to the first slot.
 * @param slotPitch distance between adjacent slots.
 * @param backdrop content the glass samples; falls back to [emptyBackdrop].
 * @param refractedBackdrop layer beneath the pebble, sampled through the press-driven lens.
 * @param interactive when false the gesture is inert and the beam never fires.
 * @param role, toggleState, onToggleClick published as switch semantics when all three are
 *   supplied; a navigation indicator leaves them null and lets its tabs carry accessibility.
 */
@Composable
fun LiquidPebble(
    physics: DampedDragPhysics,
    modifier: Modifier = Modifier,
    size: DpSize = LiquidPebbleDefaults.Size,
    startOffset: Dp = 0.dp,
    slotPitch: Dp = LiquidPebbleDefaults.Size.width,
    backdrop: Backdrop? = LocalBackdrop.current,
    refractedBackdrop: Backdrop? = null,
    config: LiquidGlassConfig = LiquidGlassPresets.Pebble,
    spotlightConfig: SpotlightConfig = LiquidPebbleDefaults.spotlight,
    interactive: Boolean = true,
    role: Role? = null,
    toggleState: ToggleableState? = null,
    onToggleClick: (() -> Unit)? = null,
) {
    val density = LocalDensity.current
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val startOffsetPx = with(density) { startOffset.toPx() }
    val slotPitchPx = with(density) { slotPitch.toPx() }

    val latestOnToggleClick = rememberUpdatedState(onToggleClick)

    // Rounded rather than elliptical: a percent corner resolves against the box's smaller
    // side, so 50% yields exactly half the short edge — a true capsule from one shape, at any
    // size. It stays a CornerBasedShape, which is what the lens effect requires in order to
    // resolve per-corner refraction radii.
    val capsule = remember { RoundedCornerShape(50) }

    // A surface with nothing beneath it still needs a second backdrop to combine, or there is no
    // lens to resolve; an empty layer leaves the pebble sampling the page alone rather than
    // collapsing to nothing.
    val refracted = rememberBackdrop(refractedBackdrop ?: emptyBackdrop()) { drawBackdrop ->
        val progress = physics.opticalPressProgress
        val sample = LiquidPebbleTokens.LayerSampleScale
        scale(
            lerp(sample.RestX, sample.PressedX, progress),
            lerp(sample.RestY, sample.PressedY, progress),
        ) { drawBackdrop() }
    }
    val pebbleBackdrop = rememberCombinedBackdrop(backdrop ?: emptyBackdrop(), refracted)

    Box(
        modifier = modifier
            .size(size)
            .pointerHoverIcon(if (interactive) PointerIcon.Hand else PointerIcon.Default)
            .then(
                if (role != null && toggleState != null && onToggleClick != null) {
                    Modifier.semantics {
                        this.role = role
                        toggleableState = toggleState
                        onClick {
                            latestOnToggleClick.value?.invoke()
                            true
                        }
                    }
                } else {
                    Modifier
                },
            )
            .then(physics.modifier)
            .graphicsLayer {
                val offset = startOffsetPx + physics.value * slotPitchPx
                translationX = if (isLtr) offset else -offset
                translationY = physics.translationY
            }
            .drawBackdrop(
                backdrop = pebbleBackdrop,
                shape = { capsule },
                effects = {
                    val progress = physics.opticalPressProgress
                    blur(config.blurRadiusPx(progress, this))

                    val refractionHeight =
                        config.lensHeight.toPx() * config.refractionScale(progress) +
                            config.pressLensHeightPx(progress, this)
                    val refractionAmount =
                        config.lensAmount.toPx() * config.refractionScale(progress) +
                            config.pressLensAmountPx(progress, this)

                    if (refractionHeight > 0f && refractionAmount > 0f) {
                        lens(
                            refractionHeight = refractionHeight,
                            refractionAmount = refractionAmount,
                            depthEffect = config.depthEffect,
                            chromaticAberration = config.chromaticAberration,
                        )
                    }
                },
                highlight = {
                    val progress = physics.opticalPressProgress
                    val base = config.highlight
                    base.copy(
                        width = base.width / LiquidPebbleTokens.PressHighlightWidthDivisor,
                        blurRadius = base.blurRadius / LiquidPebbleTokens.PressHighlightWidthDivisor,
                        alpha = progress,
                    )
                },
                shadow = { config.dropShadow },
                innerShadow = {
                    val base = config.innerShadow
                    if (base == null || base.alpha <= 0f) {
                        null
                    } else {
                        // Radius, offset and alpha all scale with press, so the rim grows out of
                        // the edge as the surface is compressed. Scaling the offset too is what
                        // keeps it tracking the growing radius instead of detaching.
                        val progress = physics.opticalPressProgress
                        InnerShadow(
                            radius = base.radius * progress,
                            offset = DpOffset(
                                base.offset.x * progress,
                                base.offset.y * progress,
                            ),
                            color = base.color,
                            alpha = base.alpha * progress,
                        )
                    }
                },
                layerBlock = {
                    val deform = LiquidPebbleTokens.VelocityDeform
                    val velocity = physics.velocity / deform.Normalizer
                    val stretch = (velocity * deform.StretchX).coerceIn(-deform.MaxDeform, deform.MaxDeform)
                    val squash = (velocity * deform.SquashY).coerceIn(-deform.MaxDeform, deform.MaxDeform)
                    // Three independent deformations, applied multiplicatively and guarded the
                    // way the house `bubbleFluidity` layer guards: the swell carries the press,
                    // the deform channel the flick, the rubber band the rub. Clamped so a bad
                    // frame can never invert the pebble.
                    scaleX = (physics.scaleX / (1f - stretch)) * (1f + physics.stretchX)
                    scaleY = (physics.scaleY * (1f - squash)) * (1f + physics.stretchY)
                },
                onDrawSurface = {
                    // Opaque white at rest, fully dissolved at full press, so the pebble reads
                    // as a solid bead until the finger turns it to glass. The tint underneath is
                    // additive and grounds the glass once the wash is gone; at rest the wash
                    // hides it entirely.
                    if (config.surfaceTint.isSpecified && config.surfaceTintAlpha > 0f) {
                        drawRect(config.surfaceTint.copy(alpha = config.surfaceTintAlpha))
                    }
                    drawRect(PaletteMist.copy(alpha = 1f - physics.opticalPressProgress))
                },
            )
            .spotlight(
                shape = capsule,
                config = spotlightConfig,
                enabled = interactive,
                // A provider, not a value: the beam is read inside the draw pass, so the press
                // spring repaints the pebble instead of recomposing it every frame.
                pressProgress = { physics.pressProgress },
            ),
    )
}
