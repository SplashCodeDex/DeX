package com.dexstudios.dex.core.designsystem.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import com.dexstudios.dex.core.designsystem.components.island.DynamicFluidityConfig
import com.dexstudios.dex.core.designsystem.components.island.releaseDampingRatioFor
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Applies a "bubble fluidity" physics effect using a unified [DynamicFluidityConfig].
 *
 * Encapsulates anisotropic parallax axis scaling (horizontal leading stretch + vertical viscoelastic lag),
 * directional touch pull tracking, and jelly shear elasticity.
 *
 * @param config The unified fluidity physics configuration.
 * @param onPhysicsUpdated Callback receiving live physics values (scale, translationX, translationY).
 * @param onPressedChanged Callback notified when physical touch press state changes.
 */
fun Modifier.bubbleFluidity(
    config: DynamicFluidityConfig = DynamicFluidityConfig.Default,
    onPhysicsUpdated: ((scale: Float, tx: Float, ty: Float) -> Unit)? = null,
    onPressedChanged: ((Boolean) -> Unit)? = null,
): Modifier {
    if (!config.enabled) return this
    return this then BubbleFluidityElement(
        targetScale = config.pressScale,
        pullFactor = config.pullFactor,
        elasticity = config.elasticity,
        scalePressSpeed = config.scalePressSpeed,
        scalePressDamping = config.scalePressDamping,
        scaleSettleSpeed = config.scaleSettleSpeed,
        onPhysicsUpdated = onPhysicsUpdated,
        onPressedChanged = onPressedChanged,
    )
}

/**
 * Applies a "bubble fluidity" physics effect.
 * When touched, the component scales down (squishes) or outward (swells).
 * When swiped/dragged, the component slightly pulls towards the pointer.
 * When released, it bounces back with natural jelly elasticity.
 *
 * @param targetScale The scale to squish down to or swell out to on press.
 * @param pullFactor How much the bubble pulls towards the pointer (0.0 to 1.0).
 * @param elasticity Degree of jelly elasticity (0.0f = rigid to 1.0f = hyper-jelly wobble).
 * @param scalePressSpeed Stiffness speed for press parallax scaling (default: 288f).
 * @param scalePressDamping Damping ratio for press parallax scaling smoothness (default: 0.35f).
 * @param scaleSettleSpeed Stiffness speed for press scale release-to-settle spring back to 1.0f (default: 300f).
 * @param onPhysicsUpdated Callback receiving live physics values (scale, translationX, translationY).
 * @param onPressedChanged Callback notified when physical touch press state changes.
 */
fun Modifier.bubbleFluidity(
    targetScale: Float = DynamicFluidityConfig.Default.pressScale,
    pullFactor: Float = DynamicFluidityConfig.Default.pullFactor,
    elasticity: Float = DynamicFluidityConfig.Default.elasticity,
    scalePressSpeed: Float = DynamicFluidityConfig.Default.scalePressSpeed,
    scalePressDamping: Float = DynamicFluidityConfig.Default.scalePressDamping,
    scaleSettleSpeed: Float = DynamicFluidityConfig.Default.scaleSettleSpeed,
    onPhysicsUpdated: ((scale: Float, tx: Float, ty: Float) -> Unit)? = null,
    onPressedChanged: ((Boolean) -> Unit)? = null,
): Modifier = this then BubbleFluidityElement(
    targetScale,
    pullFactor,
    elasticity,
    scalePressSpeed,
    scalePressDamping,
    scaleSettleSpeed,
    onPhysicsUpdated,
    onPressedChanged,
)

private data class BubbleFluidityElement(
    val targetScale: Float,
    val pullFactor: Float,
    val elasticity: Float,
    val scalePressSpeed: Float,
    val scalePressDamping: Float,
    val scaleSettleSpeed: Float,
    val onPhysicsUpdated: ((Float, Float, Float) -> Unit)?,
    val onPressedChanged: ((Boolean) -> Unit)? = null,
) : ModifierNodeElement<BubbleFluidityNode>() {
    override fun create(): BubbleFluidityNode = BubbleFluidityNode(
        targetScale,
        pullFactor,
        elasticity,
        scalePressSpeed,
        scalePressDamping,
        scaleSettleSpeed,
        onPhysicsUpdated,
        onPressedChanged,
    )

    override fun update(node: BubbleFluidityNode) {
        node.targetScale = targetScale
        node.pullFactor = pullFactor
        node.elasticity = elasticity
        node.scalePressSpeed = scalePressSpeed
        node.scalePressDamping = scalePressDamping
        node.scaleSettleSpeed = scaleSettleSpeed
        node.onPhysicsUpdated = onPhysicsUpdated
        node.onPressedChanged = onPressedChanged
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "bubbleFluidity"
        properties["targetScale"] = targetScale
        properties["pullFactor"] = pullFactor
        properties["elasticity"] = elasticity
        properties["scalePressSpeed"] = scalePressSpeed
        properties["scalePressDamping"] = scalePressDamping
        properties["scaleSettleSpeed"] = scaleSettleSpeed
    }
}

/**
 * Per-axis rubber-band stretch produced by [rubberBandStretch].
 *
 * Applied as a multiplier offset — `scale * (1 + stretch)` — so it composes with a press swell
 * instead of replacing it.
 */
@Immutable
data class RubberBandStretch(val x: Float, val y: Float) {
    companion object {
        /** The neutral result, used to skip work when there is nothing to stretch. */
        val Unstretched = RubberBandStretch(0f, 0f)
    }
}

/** Smallest squared offset that still yields a meaningful direction; below this the rub is noise. */
private const val MIN_STRETCH_DIST_SQ = 0.001f

/** Drag distance, as a multiple of [rubberBandStretch]'s radius, past which stretch saturates. */
private const val MAX_STRETCH_DISTANCE = 1.5f

/** Gain from normalised drag distance to stretch magnitude. */
private const val STRETCH_GAIN = 0.26f

/**
 * How much of the perpendicular axis' stretch bleeds into the leading axis, so a diagonal rub
 * rounds the corner instead of collapsing onto one axis.
 */
private const val CROSS_AXIS_COUPLING = 0.35f

/**
 * The single definition of the house jelly response: rub a surface and it stretches along the
 * direction of travel, on both axes at once, so a diagonal drag stretches diagonally rather than
 * snapping to whichever axis happens to be larger.
 *
 * Resolved through `cos2`/`sin2` of the drag angle with a [CROSS_AXIS_COUPLING] bleed, which is
 * what turns a pair of axis values into a coherent elliptical pull.
 *
 * The caller decides what [offsetX] and [offsetY] mean — `bubbleFluidity` measures from the
 * surface centre, a gesture-driven control from its touch-down point. Only the response curve is
 * shared; the origin convention stays local, because a control that scrubs horizontally has a
 * different correct origin than a button that is pressed.
 *
 * @param radiusPx normalisation radius, normally half the shorter side of the surface.
 * @param elasticity 0 disables the channel entirely.
 */
internal fun rubberBandStretch(offsetX: Float, offsetY: Float, radiusPx: Float, elasticity: Float): RubberBandStretch {
    if (elasticity <= 0f || radiusPx <= 0f) return RubberBandStretch.Unstretched
    val distSq = offsetX * offsetX + offsetY * offsetY
    if (distSq <= MIN_STRETCH_DIST_SQ) return RubberBandStretch.Unstretched
    val dist = kotlin.math.sqrt(distSq)
    val normDist = (dist / radiusPx).coerceIn(0f, MAX_STRETCH_DISTANCE)
    val totalStretch = normDist * elasticity.coerceIn(0f, 1f) * STRETCH_GAIN
    val cos2 = (offsetX * offsetX) / distSq
    val sin2 = (offsetY * offsetY) / distSq
    return RubberBandStretch(
        x = (totalStretch * cos2) - (totalStretch * sin2 * CROSS_AXIS_COUPLING),
        y = (totalStretch * sin2) - (totalStretch * cos2 * CROSS_AXIS_COUPLING),
    )
}

private class BubbleFluidityNode(
    var targetScale: Float,
    var pullFactor: Float,
    var elasticity: Float,
    var scalePressSpeed: Float,
    var scalePressDamping: Float,
    var scaleSettleSpeed: Float,
    var onPhysicsUpdated: ((Float, Float, Float) -> Unit)?,
    var onPressedChanged: ((Boolean) -> Unit)?,
) : DelegatingNode(),
    LayoutModifierNode,
    PointerInputModifierNode {

    private val baseScaleX = Animatable(1f)
    private val baseScaleY = Animatable(1f)
    private val stretchX = Animatable(0f)
    private val stretchY = Animatable(0f)
    private val translationX = Animatable(0f)
    private val translationY = Animatable(0f)

    private var size: IntSize = IntSize.Zero
    private var scaleJob: Job? = null

    private val pointerInputNode = delegate(
        SuspendingPointerInputModifierNode {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                onPressedChanged?.invoke(true)
                val pressMark = kotlin.time.TimeSource.Monotonic.markNow()

                val clampedElasticity = elasticity.coerceIn(0f, 1f)

                // On Press: Parallax Axis Scaling
                // X-axis initiates immediately with subtle leading stretch; Y-axis smoothly catches up
                scaleJob?.cancel()
                scaleJob = coroutineScope.launch {
                    val clampedSpeed = scalePressSpeed.coerceAtLeast(100f)
                    val clampedDamping = scalePressDamping.coerceIn(0.20f, 1.20f)
                    val lagMs = (16f * (600f / clampedSpeed)).toLong().coerceIn(6L, 35L)

                    if (targetScale >= 1.0f) {
                        // Swell / Expansion (e.g. 1.0 to 1.08):
                        // X-axis starts immediately (stretching horizontally first)
                        launch {
                            baseScaleX.animateTo(
                                targetValue = targetScale,
                                animationSpec = spring(
                                    dampingRatio = clampedDamping,
                                    stiffness = clampedSpeed * 1.10f,
                                ),
                            )
                        }
                        // Y-axis has a subtle viscoelastic lag, then smoothly catches up
                        launch {
                            delay(lagMs)
                            baseScaleY.animateTo(
                                targetValue = targetScale,
                                animationSpec = spring(
                                    dampingRatio = clampedDamping,
                                    stiffness = clampedSpeed * 0.85f,
                                ),
                            )
                        }
                    } else {
                        // Squish / Compression (e.g. 1.0 to 0.85):
                        val squishDepth = (1.0f - targetScale).coerceAtLeast(0f)
                        val outwardVelocity = squishDepth * (clampedSpeed / 600f) * 2.2f

                        launch {
                            baseScaleX.animateTo(
                                targetValue = targetScale,
                                initialVelocity = outwardVelocity,
                                animationSpec = spring(
                                    dampingRatio = clampedDamping,
                                    stiffness = clampedSpeed * 0.95f,
                                ),
                            )
                        }
                        launch {
                            delay(lagMs)
                            baseScaleY.animateTo(
                                targetValue = targetScale,
                                animationSpec = spring(
                                    dampingRatio = clampedDamping,
                                    stiffness = clampedSpeed * 0.80f,
                                ),
                            )
                        }
                    }
                }

                try {
                    var pointerEvent = awaitPointerEvent()
                    while (pointerEvent.changes.any { it.pressed }) {
                        val change = pointerEvent.changes.first()
                        val position = change.position

                        val offsetX = position.x - size.width / 2f
                        val offsetY = position.y - size.height / 2f

                        // Directional drag pull tracking
                        coroutineScope.launch {
                            translationX.animateTo(
                                targetValue = offsetX * pullFactor,
                                animationSpec = spring(stiffness = Spring.StiffnessMedium),
                            )
                        }
                        coroutineScope.launch {
                            translationY.animateTo(
                                targetValue = offsetY * pullFactor,
                                animationSpec = spring(stiffness = Spring.StiffnessMedium),
                            )
                        }

                        // Jelly Elasticity: When pointer drags/rubs, it stretches along the direction of motion
                        val halfSize = (kotlin.math.min(size.width, size.height) / 2f).coerceAtLeast(1f)
                        val target = rubberBandStretch(offsetX, offsetY, halfSize, elasticity)
                        if (target != RubberBandStretch.Unstretched) {
                            coroutineScope.launch {
                                launch { stretchX.animateTo(target.x, spring(stiffness = Spring.StiffnessMedium)) }
                                launch { stretchY.animateTo(target.y, spring(stiffness = Spring.StiffnessMedium)) }
                            }
                        }

                        pointerEvent = awaitPointerEvent()
                    }
                } finally {
                    onPressedChanged?.invoke(false)
                }

                // On Release: Elastic bounce back preserving velocity
                val currentVelX = baseScaleX.velocity
                val currentVelY = baseScaleY.velocity
                val elapsedMs = pressMark.elapsedNow().inWholeMilliseconds
                val remainingImpulseMs = (70L - elapsedMs).coerceAtLeast(0L)

                scaleJob?.cancel()
                scaleJob = coroutineScope.launch {
                    if (remainingImpulseMs > 0) {
                        delay(remainingImpulseMs)
                    }

                    val releaseDamping = releaseDampingRatioFor(elasticity)
                    val pullStiffness = Spring.StiffnessMedium

                    val scaleBounceSpecX = spring<Float>(
                        dampingRatio = releaseDamping,
                        stiffness = scaleSettleSpeed,
                    )
                    val scaleBounceSpecY = spring<Float>(
                        dampingRatio = releaseDamping,
                        stiffness = scaleSettleSpeed * 0.94f,
                    )
                    val pullBounceSpec = spring<Float>(
                        dampingRatio = releaseDamping,
                        stiffness = pullStiffness,
                    )

                    launch { baseScaleX.animateTo(1f, scaleBounceSpecX, initialVelocity = currentVelX) }
                    launch {
                        delay(8)
                        baseScaleY.animateTo(1f, scaleBounceSpecY, initialVelocity = currentVelY)
                    }
                    launch { stretchX.animateTo(0f, pullBounceSpec) }
                    launch { stretchY.animateTo(0f, pullBounceSpec) }
                    launch { translationX.animateTo(0f, pullBounceSpec) }
                    launch { translationY.animateTo(0f, pullBounceSpec) }
                }
            }
        },
    )

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        size = IntSize(placeable.width, placeable.height)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                val curScaleX = this@BubbleFluidityNode.baseScaleX.value
                val curScaleY = this@BubbleFluidityNode.baseScaleY.value
                val sX = (curScaleX * (1f + this@BubbleFluidityNode.stretchX.value)).coerceIn(0.5f, 2.0f)
                val sY = (curScaleY * (1f + this@BubbleFluidityNode.stretchY.value)).coerceIn(0.5f, 2.0f)
                scaleX = sX
                scaleY = sY
                translationX = this@BubbleFluidityNode.translationX.value
                translationY = this@BubbleFluidityNode.translationY.value
                onPhysicsUpdated?.invoke((curScaleX + curScaleY) / 2f, translationX, translationY)
            }
        }
    }

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        pointerInputNode.onPointerEvent(pointerEvent, pass, bounds)
    }

    override fun onCancelPointerInput() {
        onPressedChanged?.invoke(false)
        scaleJob?.cancel()
        coroutineScope.launch {
            val bounceSpec = spring<Float>(dampingRatio = Spring.DampingRatioHighBouncy, stiffness = Spring.StiffnessMedium)
            launch { baseScaleX.animateTo(1f, bounceSpec) }
            launch { baseScaleY.animateTo(1f, bounceSpec) }
            launch { stretchX.animateTo(0f, bounceSpec) }
            launch { stretchY.animateTo(0f, bounceSpec) }
            launch { translationX.animateTo(0f, bounceSpec) }
            launch { translationY.animateTo(0f, bounceSpec) }
        }
        pointerInputNode.onCancelPointerInput()
    }
}
