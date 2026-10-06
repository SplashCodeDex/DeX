package com.dexstudios.dex.core.designsystem.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.time.TimeSource

/**
 * Spring configuration for [DampedDragPhysics].
 *
 * Two separate value springs exist on purpose, and conflating them is what makes most
 * drag-to-scrub controls feel wrong:
 *
 * - [followDampingRatio] / [followStiffness] drive [DampedDragPhysics.updateValue], the
 *   per-frame path taken while a pointer is down. It is stiff and near-critically damped
 *   so the thumb tracks the cursor 1:1. Any overshoot here reads as the control fighting
 *   the hand.
 * - [settleDampingRatio] / [settleStiffness] drive [DampedDragPhysics.settleTo], the path
 *   taken on release and on external state changes. It is deliberately under-damped so
 *   the value sails past its target and springs back — the "tiny overshoot" of the
 *   DeX motion language.
 *
 * [pressDampingRatio] and [releaseDampingRatio] govern the scale/press-compression channel,
 * which must settle faster and bouncier than the value channel or the press feels dead.
 *
 * The optics — blur, lens, rim, wash, all read through [pressProgress] — are a *separate*
 * channel with their own spring ([opticsPressStiffness] / [opticsPressDampingRatio]). Sharing
 * the deformation's soft bouncy spring is what makes a press read as a delayed bubble: the
 * scale may overshoot because that feels physical, but a radius or an alpha ramping under an
 * under-damped spring just looks late. The reference catalog runs this channel at 1000/1.0.
 *
 * The press swell is deliberately *anisotropic and time-skewed* rather than a single isotropic
 * scale, ported from the house `bubbleFluidity` press channel. Scaling both axes in lockstep
 * is what makes a control read as an inflating balloon; leading one axis and lagging the other
 * by a few milliseconds is what makes it read as a soft body being pushed. See
 * [pressAxisStiffnessRatio], [pressAxisStiffnessRatioY] and [pressAxisLagMillis].
 *
 * [verticalPullFactor] adds a lean toward vertical finger travel. It defaults to 0 so a
 * consumer that owns a horizontal axis (a toggle scrubbing along a track, a slider) does not
 * silently gain a second competing axis; set it explicitly where the lean is wanted.
 *
 * [minPressMillis] is the floor a press is held before it is allowed to release, ported from
 * `bubbleFluidity`. Without it the bounce of a quick tap is over before it is legible, so tap
 * speed would silently change the feel of the control.
 *
 * [dragGateEnabled] decides whether a drag must clear `touchSlop` before the value moves. The
 * gate is right for a binary control, where a click that wobbles a pixel should still be a
 * click. It is wrong for a travelling indicator on a long axis: the dead zone is felt as the
 * control refusing to move, and a scrub across many slots multiplies that dead distance by the
 * axis length. Set false there and the value tracks from the first frame.
 */
@Immutable
data class DampedDragConfig(
    val restScale: Float = 1f,
    val pressedScale: Float = 1.5f,
    val followDampingRatio: Float = 0.90f,
    val followStiffness: Float = 1100f,
    val settleDampingRatio: Float = 0.48f,
    val settleStiffness: Float = 320f,
    val pressDampingRatio: Float = 0.62f,
    val pressStiffness: Float = 520f,
    val releaseDampingRatio: Float = 0.44f,
    val releaseStiffness: Float = 340f,
    val opticsPressStiffness: Float = 1000f,
    val opticsPressDampingRatio: Float = 1f,
    val pressAxisStiffnessRatio: Float = 1.10f,
    val pressAxisStiffnessRatioY: Float = 0.85f,
    val pressAxisLagFactor: Float = 600f,
    val releaseAxisDelayMillis: Long = 8L,
    val minPressMillis: Long = 70L,
    val verticalPullFactor: Float = 0f,
    val pullDampingRatio: Float = 0.78f,
    val pullStiffness: Float = 400f,
    val elasticity: Float = 0f,
    val rubberBandRadiusPx: Float = 0f,
    val stretchDampingRatio: Float = Spring.DampingRatioNoBouncy,
    val stretchStiffness: Float = Spring.StiffnessMedium,
    val visibilityThreshold: Float = 0.001f,
    val commitThreshold: Float = 0.5f,
    val dragGateEnabled: Boolean = true,
) {
    /**
     * How long the vertical axis waits before catching up to the horizontal one on press.
     *
     * The same relationship `bubbleFluidity` uses: a stiffer press answers in less time, so
     * the lag shortens as [pressStiffness] rises. Clamped to 6-35ms because below that the
     * skew is invisible and above it the axis separation reads as a bug rather than a body.
     * A non-positive [pressAxisLagFactor] opts out entirely — both axes start the same frame,
     * which is what a small travelling target (a 40dp pebble) needs: the clamp's 6ms floor
     * already exceeds what a thumb reads, and the reference starts both axes together.
     */
    fun pressAxisLagMillis(): Long {
        if (pressAxisLagFactor <= 0f) return 0L
        return (16f * (pressAxisLagFactor / pressStiffness)).toLong().coerceIn(6L, 35L)
    }

    /**
     * Stiff, near-critically damped spec used to track a live drag.
     *
     * Typed to [Float] rather than generic because every channel in [DampedDragPhysics] is a
     * normalised float, and `spring`'s `visibilityThreshold` is itself generic — a generic
     * spec here could only be built by giving up the threshold.
     */
    fun followSpec(): SpringSpec<Float> = spring(
        dampingRatio = followDampingRatio,
        stiffness = followStiffness,
        visibilityThreshold = visibilityThreshold,
    )

    /** Under-damped spec used to spring to a committed state. */
    fun settleSpec(): SpringSpec<Float> = spring(
        dampingRatio = settleDampingRatio,
        stiffness = settleStiffness,
        visibilityThreshold = visibilityThreshold,
    )

    /**
     * Spec for swelling to [pressedScale] on press.
     *
     * [stiffnessMultiplier] is how the two axes diverge: the leader runs above
     * [pressStiffness], the follower below it.
     */
    fun pressSpec(stiffnessMultiplier: Float = 1f): SpringSpec<Float> = spring(
        dampingRatio = pressDampingRatio,
        stiffness = pressStiffness * stiffnessMultiplier,
    )

    /**
     * Spec driving the optics channel — [pressProgress] itself — in both directions.
     *
     * Stiffer and critically damped where [pressSpec] is soft and bouncy: the deformation may
     * overshoot (that is what makes it feel physical), but blur, lens and rim alphas ramping
     * under an under-damped spring read as a delayed bubble rather than an opening lens.
     */
    fun opticsPressSpec(): SpringSpec<Float> = spring(
        dampingRatio = opticsPressDampingRatio,
        stiffness = opticsPressStiffness,
    )

    /** Springy spec for collapsing back to [restScale] on release. */
    fun releaseSpec(): SpringSpec<Float> = spring(
        dampingRatio = releaseDampingRatio,
        stiffness = releaseStiffness,
    )

    /** Spec chasing the pointer for the vertical lean. */
    fun pullSpec(): SpringSpec<Float> = spring(
        dampingRatio = pullDampingRatio,
        stiffness = pullStiffness,
    )

    /**
     * Spec chasing the rubber-band stretch target.
     *
     * Separate from [pullSpec] so a surface can be tuned to chase a finger fast while still
     * settling a stretch out slowly — the stretch is the part the eye reads as "jelly".
     */
    fun stretchSpec(): SpringSpec<Float> = spring(
        dampingRatio = stretchDampingRatio,
        stiffness = stretchStiffness,
    )
}

/**
 * A damped, draggable value with an independent press-compression channel.
 *
 * The value is *commanded* (the target, set by drag or by a state change) and *rendered*
 * (the spring-damped [value] the draw layer reads). Every consumer therefore reads one
 * number — [value] — and never has to reconcile two sources of truth per frame.
 *
 * The gesture distinguishes tap from drag using `touchSlop` rather than "did the pointer
 * move by any non-zero amount", so a click that carries a pixel or two of jitter is still
 * a click. Pre-slop travel is replayed to the consumer on the frame the threshold is
 * crossed, so nothing is lost and the thumb never lags behind the cursor.
 *
 * The callbacks are pure decisions, never mutators: this class owns the value and only ever
 * writes it after asking. That is what lets a consumer be written inline in the same
 * `rememberDampedDragPhysics` call that constructs it, instead of capturing a `val` that is
 * not initialised yet — the classic Kotlin forward-reference trap in drag-driven controls.
 */
@Stable
class DampedDragPhysics internal constructor(
    private val animationScope: CoroutineScope,
    initialValue: Float,
    private val valueRange: ClosedFloatingPointRange<Float>,
    private val config: DampedDragConfig,
    private val enabled: Boolean,
    private val onDragStarted: () -> Unit,
    private val onDragStopped: (didDrag: Boolean, draggedTarget: Float) -> Float,
    private val onDragTarget: (currentTarget: Float, dragAmount: Offset) -> Float,
) {
    private val valueAnimatable = Animatable(initialValue)
    private val pressAnimatable = Animatable(0f)
    private val scaleXAnimatable = Animatable(config.restScale)
    private val scaleYAnimatable = Animatable(config.restScale)
    private val pullYAnimatable = Animatable(0f)
    private val stretchXAnimatable = Animatable(0f)
    private val stretchYAnimatable = Animatable(0f)

    private var pressJob: Job? = null
    private var scaleJob: Job? = null
    private var pullJob: Job? = null

    /** The commanded value. Moves instantly with the pointer; [value] lags it by a spring. */
    var targetValue: Float = initialValue.coerceIn(valueRange.start, valueRange.endInclusive)
        private set

    /** The spring-damped value the draw layer should render. */
    val value: Float get() = valueAnimatable.value

    /** Current velocity of [value], for velocity-driven squash and stretch. */
    val velocity: Float get() = valueAnimatable.velocity

    /** 0f at rest, 1f fully pressed. Drives optical compression of the surface. */
    val pressProgress: Float get() = pressAnimatable.value

    /**
     * [pressProgress] clamped to `0f..1f`, for anything that feeds it into a shader parameter.
     *
     * The press spring is deliberately under-damped so the *deformation* overshoots, which is
     * what makes a press feel physical. That same overshoot must not reach the optics: a press
     * driving `blur(8dp * (1 - progress))` past 1.0 yields a negative blur radius, and a lens
     * or rim alpha driven past 1.0 is just as invalid. Deformation may overshoot; a radius or an
     * alpha may not. Consumers that only scale a shape can keep reading [pressProgress] raw.
     */
    val opticalPressProgress: Float get() = pressAnimatable.value.coerceIn(0f, 1f)

    val scaleX: Float get() = scaleXAnimatable.value
    val scaleY: Float get() = scaleYAnimatable.value

    /**
     * Vertical lean, in pixels, chasing vertical finger travel while pressed.
     *
     * Always 0 when [DampedDragConfig.verticalPullFactor] is 0, so a consumer that owns a
     * horizontal axis pays nothing for it.
     */
    val translationY: Float get() = pullYAnimatable.value

    /**
     * Jelly stretch from rubbing, as a *multiplier offset*: apply as `scale * (1 + stretch)`.
     *
     * Driven by [DampedDragConfig.elasticity]; both are 0 unless a consumer opted in and
     * supplied a [DampedDragConfig.rubberBandRadiusPx], so a control that does not want the
     * channel pays nothing for it.
     */
    val stretchX: Float get() = stretchXAnimatable.value
    val stretchY: Float get() = stretchYAnimatable.value

    /**
     * Attaches the press/drag gesture. Returns [Modifier] unchanged when [enabled] is false,
     * so a disabled control consumes no pointer input at all.
     */
    val modifier: Modifier = if (!enabled) {
        Modifier
    } else {
        Modifier.pointerInput(this) {
            val touchSlop = viewConfiguration.touchSlop
            val rubberBandRadiusPx = config.rubberBandRadiusPx
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val pressMark = TimeSource.Monotonic.markNow()
                onDragStarted()

                pressJob?.cancel()
                pressJob = animationScope.launch {
                    pressAnimatable.animateTo(1f, config.opticsPressSpec())
                }
                // X leads at a firmer stiffness; Y answers late and softer. Scaling both
                // axes together would read as an inflating balloon rather than a pressed body.
                scaleJob?.cancel()
                scaleJob = animationScope.launch {
                    launch {
                        scaleXAnimatable.animateTo(
                            config.pressedScale,
                            config.pressSpec(config.pressAxisStiffnessRatio),
                        )
                    }
                    launch {
                        val axisLag = config.pressAxisLagMillis()
                        if (axisLag > 0L) delay(axisLag)
                        scaleYAnimatable.animateTo(
                            config.pressedScale,
                            config.pressSpec(config.pressAxisStiffnessRatioY),
                        )
                    }
                }

                var didDrag = false
                var unconsumedX = 0f

                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break

                    val deltaX = change.positionChange().x
                    unconsumedX += deltaX

                    if (config.verticalPullFactor > 0f) {
                        // Measured from the touch-down point, not the surface centre: a
                        // small target pressed near an edge should not start out leaning,
                        // only respond to travel the finger actually makes.
                        //
                        // Deliberately NOT cancelling the previous chase. `Animatable` already
                        // cancels the in-flight animation through its own MutatorMutex, and
                        // that takeover carries the running velocity into the new one. Killing
                        // the job instead restarts the spring from rest with zero velocity on
                        // every frame, so it can never build momentum and the lean visibly
                        // trails the finger.
                        val lean = (change.position.y - down.position.y) * config.verticalPullFactor
                        animationScope.launch {
                            pullYAnimatable.animateTo(lean, config.pullSpec())
                        }
                    }

                    if (config.elasticity > 0f && rubberBandRadiusPx > 0f) {
                        // Jelly elasticity, from the same house response `bubbleFluidity`
                        // uses. Origin is the touch-down point rather than the surface
                        // centre, because a control that scrubs along an axis has a different
                        // correct origin than a button that is simply pressed.
                        val target = rubberBandStretch(
                            offsetX = change.position.x - down.position.x,
                            offsetY = change.position.y - down.position.y,
                            radiusPx = rubberBandRadiusPx,
                            elasticity = config.elasticity,
                        )
                        if (target != RubberBandStretch.Unstretched) {
                            animationScope.launch {
                                launch { stretchXAnimatable.animateTo(target.x, config.stretchSpec()) }
                                launch { stretchYAnimatable.animateTo(target.y, config.stretchSpec()) }
                            }
                        }
                    }

                    if (!didDrag && !config.dragGateEnabled) {
                        // Ungated: the value tracks from the first pixel of travel, the way a
                        // travelling indicator must. The frame still counts as a drag for
                        // commit purposes, so release rounds to the nearest slot.
                        didDrag = true
                        change.consume()
                        updateValue(onDragTarget(targetValue, Offset(unconsumedX, 0f)))
                        unconsumedX = 0f
                    } else if (!didDrag && abs(unconsumedX) > touchSlop) {
                        // Replay the pre-slop travel in full so the thumb lands under the
                        // cursor on the very frame the drag is recognised.
                        didDrag = true
                        change.consume()
                        updateValue(onDragTarget(targetValue, Offset(unconsumedX, 0f)))
                        unconsumedX = 0f
                    } else if (didDrag) {
                        change.consume()
                        updateValue(onDragTarget(targetValue, Offset(deltaX, 0f)))
                    }
                }

                // Ported from the house `bubbleFluidity` release. A control that is mostly
                // tapped (a toggle, a checkbox) would otherwise release before the bounce is
                // even legible, so a fast tap and a long hold would feel completely different.
                // Holding the press to a floor makes the bounce readable at any tap length.
                //
                // The swell and the optics are released together, not separately: a consumer
                // driving blur/lens/highlight from `pressProgress` would otherwise clear its
                // glass while the bead was still visibly swollen.
                val elapsedMs = pressMark.elapsedNow().inWholeMilliseconds
                val remainingImpulseMs = (config.minPressMillis - elapsedMs).coerceAtLeast(0L)
                val releaseVelocityX = scaleXAnimatable.velocity
                val releaseVelocityY = scaleYAnimatable.velocity

                pressJob?.cancel()
                pressJob = animationScope.launch {
                    if (remainingImpulseMs > 0L) delay(remainingImpulseMs)
                    pressAnimatable.animateTo(0f, config.opticsPressSpec(), initialVelocity = pressAnimatable.velocity)
                }
                scaleJob?.cancel()
                scaleJob = animationScope.launch {
                    if (remainingImpulseMs > 0L) delay(remainingImpulseMs)
                    // Releasing with the swell's own velocity is what makes the rebound
                    // continue the motion instead of restarting from a dead stop.
                    launch {
                        scaleXAnimatable.animateTo(
                            config.restScale,
                            config.releaseSpec(),
                            initialVelocity = releaseVelocityX,
                        )
                    }
                    launch {
                        delay(config.releaseAxisDelayMillis)
                        scaleYAnimatable.animateTo(
                            config.restScale,
                            config.releaseSpec(),
                            initialVelocity = releaseVelocityY,
                        )
                    }
                }
                pullJob?.cancel()
                pullJob = animationScope.launch {
                    pullYAnimatable.animateTo(0f, config.releaseSpec())
                }
                animationScope.launch {
                    launch { stretchXAnimatable.animateTo(0f, config.stretchSpec()) }
                    launch { stretchYAnimatable.animateTo(0f, config.stretchSpec()) }
                }

                val settled = onDragStopped(didDrag, targetValue)
                if (didDrag || settled != targetValue) settleTo(settled)
            }
        }
    }

    /**
     * Commands a new target and tracks it with the stiff follow spring. Call while dragging.
     *
     * Deliberately does *not* cancel the previous chase: `Animatable`'s MutatorMutex cancels the
     * in-flight animation the moment this one takes over, and that takeover carries the running
     * velocity. Cancelling first would open a dispatch gap with no animation running — a frozen
     * frame per pointer event, which a drag feels as stutter.
     */
    fun updateValue(newValue: Float) {
        val clamped = newValue.coerceIn(valueRange.start, valueRange.endInclusive)
        if (clamped == targetValue) return
        targetValue = clamped
        animationScope.launch {
            valueAnimatable.animateTo(
                targetValue = clamped,
                animationSpec = config.followSpec(),
                initialVelocity = valueAnimatable.velocity,
            )
        }
    }

    /**
     * Commands a new target and springs to it with the bouncy settle spring. Takes over a live
     * follow the same way [updateValue] takes over a chase — through the MutatorMutex, not
     * through an explicit cancel, so the momentum rides into the settle.
     */
    fun settleTo(newValue: Float) {
        val clamped = newValue.coerceIn(valueRange.start, valueRange.endInclusive)
        targetValue = clamped
        animationScope.launch {
            valueAnimatable.animateTo(
                targetValue = clamped,
                animationSpec = config.settleSpec(),
                initialVelocity = valueAnimatable.velocity,
            )
        }
    }
}

/**
 * Creates and remembers a [DampedDragPhysics] bound to the composition's coroutine scope.
 *
 * @param initialValue the value before the first interaction; also the resting value.
 * @param valueRange clamps both commanded and rendered values, so a consumer can work in
 *   normalised 0f..1f space without repeating bounds checks.
 * @param config the four spring channels. See [DampedDragConfig].
 * @param enabled when false the gesture is inert. Toggling it rebuilds the instance, so a
 *   control that becomes disabled also snaps back to its true state instead of stranding a
 *   half-dragged thumb.
 * @param onDragStarted fired once when a pointer goes down on the control.
 * @param onDragTarget maps the current target plus this frame's drag to the next target. The
 *   result is clamped into `valueRange` before use, so the consumer can stay unclamped.
 * @param onDragStopped decides the committed target on release — snap a drag past the
 *   midpoint, or flip on a tap — and returns it. Side effects such as firing a state change
 *   belong here.
 *
 * The callbacks are captured once, when the instance is built, so a consumer that needs to
 * read live state from inside them must capture a [androidx.compose.runtime.State] and read
 * it on each call. Unwrapping with `by` at the call site would snapshot the value instead and
 * hand the gesture a stale read.
 */
@Composable
fun rememberDampedDragPhysics(
    initialValue: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    config: DampedDragConfig = DampedDragConfig(),
    enabled: Boolean = true,
    onDragStarted: () -> Unit = {},
    onDragStopped: (didDrag: Boolean, draggedTarget: Float) -> Float = { _, draggedTarget ->
        if (draggedTarget >= config.commitThreshold) 1f else 0f
    },
    onDragTarget: (currentTarget: Float, dragAmount: Offset) -> Float = { currentTarget, _ ->
        currentTarget
    },
): DampedDragPhysics {
    val animationScope = rememberCoroutineScope()
    // `initialValue` is deliberately NOT a key. Keying it would rebuild the instance on
    // every state change, which is exactly backwards: the instance exists to animate
    // across that change, and a rebuild would snap to the new value and discard the spring
    // mid-flight. Consumers drive post-construction changes through settleTo/updateValue.
    return remember(animationScope, valueRange, config, enabled) {
        DampedDragPhysics(
            animationScope = animationScope,
            initialValue = initialValue,
            valueRange = valueRange,
            config = config,
            enabled = enabled,
            onDragStarted = onDragStarted,
            onDragStopped = onDragStopped,
            onDragTarget = onDragTarget,
        )
    }
}
