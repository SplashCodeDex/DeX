package com.dexstudios.dex.core.designsystem.components

import androidx.compose.animation.core.Animatable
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
    val pressAxisStiffnessRatio: Float = 1.10f,
    val pressAxisStiffnessRatioY: Float = 0.85f,
    val pressAxisLagFactor: Float = 600f,
    val releaseAxisDelayMillis: Long = 8L,
    val minPressMillis: Long = 70L,
    val verticalPullFactor: Float = 0f,
    val pullDampingRatio: Float = 0.78f,
    val pullStiffness: Float = 400f,
    val visibilityThreshold: Float = 0.001f,
) {
    /**
     * How long the vertical axis waits before catching up to the horizontal one on press.
     *
     * The same relationship `bubbleFluidity` uses: a stiffer press answers in less time, so
     * the lag shortens as [pressStiffness] rises. Clamped to 6-35ms because below that the
     * skew is invisible and above it the axis separation reads as a bug rather than a body.
     */
    fun pressAxisLagMillis(): Long = (16f * (pressAxisLagFactor / pressStiffness)).toLong().coerceIn(6L, 35L)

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

    private var valueJob: Job? = null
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
     * Attaches the press/drag gesture. Returns [Modifier] unchanged when [enabled] is false,
     * so a disabled control consumes no pointer input at all.
     */
    val modifier: Modifier = if (!enabled) {
        Modifier
    } else {
        Modifier.pointerInput(this) {
            val touchSlop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val pressMark = TimeSource.Monotonic.markNow()
                onDragStarted()

                pressJob?.cancel()
                pressJob = animationScope.launch {
                    pressAnimatable.animateTo(1f, config.pressSpec())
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
                        delay(config.pressAxisLagMillis())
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
                        val lean = (change.position.y - down.position.y) * config.verticalPullFactor
                        pullJob?.cancel()
                        pullJob = animationScope.launch {
                            pullYAnimatable.animateTo(lean, config.pullSpec())
                        }
                    }

                    if (!didDrag && abs(unconsumedX) > touchSlop) {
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
                    pressAnimatable.animateTo(0f, config.releaseSpec(), initialVelocity = pressAnimatable.velocity)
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

                val settled = onDragStopped(didDrag, targetValue)
                if (didDrag || settled != targetValue) settleTo(settled)
            }
        }
    }

    /** Commands a new target and tracks it with the stiff follow spring. Call while dragging. */
    fun updateValue(newValue: Float) {
        val clamped = newValue.coerceIn(valueRange.start, valueRange.endInclusive)
        if (clamped == targetValue) return
        targetValue = clamped
        valueJob?.cancel()
        valueJob = animationScope.launch {
            valueAnimatable.animateTo(
                targetValue = clamped,
                animationSpec = config.followSpec(),
                initialVelocity = valueAnimatable.velocity,
            )
        }
    }

    /** Commands a new target and springs to it with the bouncy settle spring. */
    fun settleTo(newValue: Float) {
        val clamped = newValue.coerceIn(valueRange.start, valueRange.endInclusive)
        targetValue = clamped
        valueJob?.cancel()
        valueJob = animationScope.launch {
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
        if (draggedTarget >= 0.5f) 1f else 0f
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
