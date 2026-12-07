package com.dexstudios.dex.core.designsystem.components.spotlight

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow

/** Samples used to approximate the [SpotlightConfig.falloff] power curve. */
private const val FalloffSamples = 5

/** Centre movement below this is not worth a new animation. */
private const val CHASE_DEAD_ZONE = 0.5f

/**
 * Where an [InteractiveHighlight] should sit, resolved per frame.
 *
 * @param size the surface the light is being drawn on, in pixels.
 * @return the target centre in that surface's local coordinates.
 */
typealias HighlightPosition = (size: IntSize) -> Offset

/**
 * A light pool that chases a position supplied by the caller, rather than the pointer.
 *
 * [Modifier.spotlight] is the right primitive for a control the finger is *on*: its energy is
 * the press deformation and its position is the cursor. This is the other half — a pool whose
 * position belongs to whatever is moving, so a travelling indicator drags a light along behind
 * it. The spring lag between target and arrival is the point; a pool painted exactly under the
 * element reads as a decal glued to it.
 *
 * One instance is shared by every surface the light should appear on, so they all resolve to the
 * same point instead of drifting apart. Draw sites apply [modifier]; the one surface that
 * actually receives input applies [gestureModifier], so a press is observed exactly once no
 * matter how many surfaces are lit.
 *
 * Photometry is [SpotlightConfig] rather than a second vocabulary, so every light in the module
 * is tuned with the same numbers whether it follows a finger or a finger's target.
 */
@Stable
class InteractiveHighlight internal constructor(private val animationScope: CoroutineScope, internal val config: SpotlightConfig, private val position: HighlightPosition) {
    internal val poolX = Animatable(0f)
    internal val poolY = Animatable(0f)
    internal val energy = Animatable(0f)
    private var chaseJob: Job? = null
    private var energyJob: Job? = null
    private var placed = false
    private var pressed = false

    /**
     * Light pool drawn at the chased position. Apply to any number of surfaces; they all resolve
     * to the same point because the state lives on this object, not in the modifier.
     */
    val modifier: Modifier = Modifier.then(InteractiveHighlightElement(this, drawsPool = true))

    /**
     * Press detection for the element the light belongs to.
     *
     * Apply to exactly one surface. The pool is only painted where [modifier] is, but the press
     * must be observed once — reporting it from every lit surface would fire the light's
     * response once per surface.
     */
    val gestureModifier: Modifier = Modifier.then(InteractiveHighlightElement(this, drawsPool = false))

    internal fun chase(size: IntSize) {
        val width = size.width.toFloat()
        val height = size.height.toFloat()
        if (width <= 0f || height <= 0f) return

        val target = position(size)
        val targetX = target.x.coerceIn(0f, width)
        val targetY = target.y.coerceIn(0f, height)

        if (!placed) {
            // Arrival snap. Springing in from a stale position would send the light streaking
            // across the surface on the first frame, which reads as a bug rather than as motion.
            chaseJob?.cancel()
            chaseJob = animationScope.launch {
                launch { poolX.snapTo(targetX) }
                launch { poolY.snapTo(targetY) }
            }
            placed = true
        } else if (hypot(targetX - poolX.value, targetY - poolY.value) > CHASE_DEAD_ZONE) {
            chaseJob?.cancel()
            chaseJob = animationScope.launch {
                launch { poolX.animateTo(targetX, config.pointerSpring) }
                launch { poolY.animateTo(targetY, config.pointerSpring) }
            }
        }
    }

    internal fun reportPress(isPressed: Boolean) {
        if (isPressed == pressed) return
        pressed = isPressed
        val target = if (isPressed) 1f else 0f
        energyJob?.cancel()
        energyJob = animationScope.launch { energy.animateTo(target, config.pointerSpring) }
    }

    internal fun drawPool(scope: ContentDrawScope): Unit = with(scope) {
        val lit = energy.value.coerceIn(0f, 1f) * config.intensity
        if (lit <= 0.001f) return
        if (!placed) return
        val radius = config.radius * max(size.width, size.height)
        if (radius <= 0f) return

        val center = Offset(poolX.value, poolY.value)
        val peak = lit.coerceIn(0f, 1f)
        val exponent = config.falloff.coerceAtLeast(0.1f)
        val stops = Array(FalloffSamples) { index ->
            val position = index / (FalloffSamples - 1f)
            position to config.tint.copy(alpha = (peak * (1f - position).pow(exponent)).coerceIn(0f, 1f))
        }

        drawCircle(
            brush = Brush.radialGradient(colorStops = stops, center = center, radius = radius),
            radius = radius,
            center = center,
            blendMode = BlendMode.Plus,
        )
    }
}

/**
 * Creates and remembers an [InteractiveHighlight].
 *
 * @param position resolves the pool's target centre each frame, in the local coordinates of the
 *   surface it is drawn on. Closes over whatever is moving — an indicator's current value, a
 *   panel offset — so the light follows without this component needing to know the motion model.
 * @param config photometry, shared with [Modifier.spotlight].
 */
@Composable
fun rememberInteractiveHighlight(position: HighlightPosition, config: SpotlightConfig = SpotlightConfig.Default): InteractiveHighlight {
    val scope = rememberCoroutineScope()
    return remember(scope, config, position) { InteractiveHighlight(scope, config, position) }
}

private data class InteractiveHighlightElement(val highlight: InteractiveHighlight, val drawsPool: Boolean) : ModifierNodeElement<InteractiveHighlightNode>() {
    override fun create(): InteractiveHighlightNode = InteractiveHighlightNode(highlight, drawsPool)

    override fun update(node: InteractiveHighlightNode) {
        node.highlight = highlight
        node.drawsPool = drawsPool
        if (drawsPool) {
            node.invalidateDraw()
        }
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "interactiveHighlight"
        properties["drawsPool"] = drawsPool
        properties["intensity"] = highlight.config.intensity
    }
}

private class InteractiveHighlightNode(var highlight: InteractiveHighlight, var drawsPool: Boolean) :
    DelegatingNode(),
    DrawModifierNode,
    PointerInputModifierNode {

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        // Only the gesture surface reacts. A pool is painted on several surfaces at once, and
        // each one observing the press would report it once per surface.
        if (drawsPool || pass != PointerEventPass.Initial) return
        when (pointerEvent.type) {
            PointerEventType.Press -> highlight.reportPress(true)
            PointerEventType.Release -> highlight.reportPress(false)
            PointerEventType.Exit -> if (pointerEvent.changes.none { it.pressed }) highlight.reportPress(false)
            else -> Unit
        }
    }

    override fun onCancelPointerInput() {
        highlight.reportPress(false)
    }

    override fun ContentDrawScope.draw() {
        if (drawsPool) {
            highlight.chase(IntSize(size.width.toInt(), size.height.toInt()))
            highlight.drawPool(this)
        }
        drawContent()
    }
}
