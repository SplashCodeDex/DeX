package com.dexstudios.dex.core.designsystem.components.spotlight

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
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
import com.dexstudios.dex.core.designsystem.theme.PaletteWhite
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.pow

/**
 * Photometric and kinematic tokens for the cursor-tracking spotlight.
 *
 * The spotlight is treated as illumination rather than decoration: the pool composites with
 * [BlendMode.Plus] so it adds light energy to whatever surface it lands on. That is what lets a
 * single token set read correctly on both the near-white light-theme surfaces and the
 * near-black dark-theme surfaces without a per-theme fork.
 */
object SpotlightPhysics {
    /** Peak light energy, in tint units, at full press. */
    const val DefaultIntensity = 0.24f

    /** Pool radius expressed as a fraction of the surface's longest side. */
    const val DefaultRadius = 0.70f

    /**
     * Power-curve exponent shaping the pool. Values above 1 tighten the highlight toward the
     * pointer and deepen the falloff, reading as a focused beam; 1 is a plain linear cone, and
     * below 1 washes the whole surface evenly.
     */
    const val DefaultFalloff = 1.9f

    /** Beam colour. White adds neutral light, so surfaces keep their own hue underneath. */
    val DefaultTint = PaletteWhite

    /**
     * Pointer-tracking spring. Stiff and mildly under-damped, so the beam trails the cursor by
     * a perceptible few frames — that lag is what reads as a physical light source rather than
     * a decal glued to the mouse.
     */
    val DefaultPointerSpring: AnimationSpec<Float> = spring(dampingRatio = 0.78f, stiffness = 900f)
}

/**
 * Photometric configuration for [spotlight].
 *
 * @param intensity Peak light energy, reached at full press.
 * @param radius Pool radius as a fraction of the surface's longest side.
 * @param falloff Power-curve exponent; see [SpotlightPhysics.DefaultFalloff].
 * @param tint Beam colour.
 * @param followPointer When false the pool stays pinned to the surface centre and only its
 *   energy changes — useful on small targets, where tracking adds noise instead of life.
 * @param pointerSpring Spring used to chase the pointer between move events.
 */
@Immutable
data class SpotlightConfig(
    val intensity: Float = SpotlightPhysics.DefaultIntensity,
    val radius: Float = SpotlightPhysics.DefaultRadius,
    val falloff: Float = SpotlightPhysics.DefaultFalloff,
    val tint: Color = SpotlightPhysics.DefaultTint,
    val followPointer: Boolean = true,
    val pointerSpring: AnimationSpec<Float> = SpotlightPhysics.DefaultPointerSpring,
) {
    companion object {
        /**
         * House default: a restrained beam that lights the surface under the pointer without
         * announcing itself. Deliberately quiet — most buttons in the app are small and sit in
         * dense rows, where a wide or hot pool competes with the content instead of aiding it.
         * Reach for [Broad] or [Focused] only where a single control should visibly dominate.
         */
        val Default = SpotlightConfig()

        /** Wider, hotter wash for large surfaces that can carry a broader pool. */
        val Broad = SpotlightConfig(intensity = 0.34f, radius = 0.85f, falloff = 1.7f)

        /** Tighter, hottest pool for primary calls to action. */
        val Focused = SpotlightConfig(intensity = 0.46f, radius = 0.62f, falloff = 2.4f)

        /**
         * Dimm, tighter beam for small targets — a switch thumb, a chip, a tab.
         *
         * A [Default] pool is sized against a surface big enough to host it; on a 40x24dp
         * control the same radius and intensity flood the target and bury the refraction the
         * beam exists to reveal. Tracking is off because on a target that is itself moving,
         * a pool chasing the pointer is jitter rather than life.
         */
        val Narrow = SpotlightConfig(intensity = 0.20f, radius = 0.55f, falloff = 2.1f, followPointer = false)
    }
}

/**
 * Lights a surface with a pool that strikes under the pointer while the surface is pressed and
 * decays with the press.
 *
 * This is a draw modifier, not a layout modifier, and it is deliberately self-contained: the
 * energy comes from the caller's press progress and the position from the pointer event stream,
 * which already carries both, so call sites need no extra interaction plumbing.
 *
 * Position in the chain matters, because it decides what the beam lands on and what stays
 * legible above it. Apply it after `clip`/`background` and before `clickable`:
 *
 * ```
 * Modifier
 *     .clip(shape)
 *     .background(surface)
 *     .spotlight(shape)              // beam lands on `surface`, confined by `shape`
 *     .kyantRim(shape)               // rim stays above the beam
 *     .clickable(...)
 * ```
 *
 * The beam is **press-driven, not hover-driven**: it is dark until the surface is pressed, then
 * strikes with the press deformation and decays with it. The energy is not a separate animation
 * — it is read straight from [pressProgress] — so the light and the tactile squish are literally
 * the same signal rather than two effects racing each other. That also makes it pointer-agnostic
 * in the way that matters: a press is the one input every device has, including touch, where
 * hover never arrives.
 *
 * The pool is composited before the node delegates to its own content, so icons and labels stay
 * crisp on top of the light, and additively, so it reads as light rather than paint.
 *
 * @param shape Outline the beam is confined to; must match the shape used for the surface clip.
 * @param config Photometric configuration.
 * @param enabled When false the beam is never applied.
 * @param pressProgress Provider for the current press deformation, 0..1. This *is* the beam's
 *   energy. Evaluated inside the draw pass rather than while the host composes, so a press
 *   spring can drive the light without recomposing the surface it lands on.
 */
fun Modifier.spotlight(shape: Shape, config: SpotlightConfig = SpotlightConfig.Default, enabled: Boolean = true, pressProgress: () -> Float = { 0f }): Modifier {
    if (!enabled) return this
    return this then SpotlightElement(shape, config, pressProgress)
}

private data class SpotlightElement(val shape: Shape, val config: SpotlightConfig, val pressProgress: () -> Float) : ModifierNodeElement<SpotlightNode>() {
    override fun create(): SpotlightNode = SpotlightNode(shape, config, pressProgress)

    override fun update(node: SpotlightNode) {
        val configChanged = node.config != config
        node.shape = shape
        node.config = config
        node.pressProgress = pressProgress
        if (configChanged) {
            // Photometry changed: drop the placed pool so a stale chase target is not inherited
            // from the previous radius.
            node.forgetPool()
        }
        // Fires only when the host recomposes for some other reason: a host that reads its press
        // spring at draw time never rebuilds this element, and the node's own draw invokes the
        // provider — and with it the snapshot state behind it — every frame without recomposing.
        node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "spotlight"
        properties["shape"] = shape
        properties["config"] = config
    }
}

/** Number of samples used to approximate the [SpotlightConfig.falloff] power curve. */
private const val FalloffSamples = 5

private class SpotlightNode(var shape: Shape, var config: SpotlightConfig, var pressProgress: () -> Float) :
    DelegatingNode(),
    DrawModifierNode,
    PointerInputModifierNode {

    private val poolX = Animatable(0f)
    private val poolY = Animatable(0f)

    /** False until the first pointer position arrives, so the pool can rest on the centre. */
    private var isPoolPlaced = false

    fun forgetPool() {
        isPoolPlaced = false
    }

    private fun placePool(position: Offset?) {
        if (position == null) return
        val chase = config.followPointer && isPoolPlaced
        isPoolPlaced = true
        val targetX = position.x
        val targetY = position.y
        val spec = config.pointerSpring
        coroutineScope.launch {
            if (chase) {
                launch { poolX.animateTo(targetX, spec) }
                launch { poolY.animateTo(targetY, spec) }
            } else {
                // Arrival snap: springing in from a stale position would fly the beam across the
                // surface on every fresh hover, which reads as a bug rather than as motion.
                poolX.snapTo(targetX)
                poolY.snapTo(targetY)
            }
        }
    }

    /**
     * The pointer is observed only to place the pool, not to gate it. `Enter`/`Move` are
     * observed on [PointerEventPass.Initial] and nothing is ever consumed, so click semantics and
     * drag tracking downstream are untouched. A press-driven beam must survive its host having no
     * usable hover at all, so this node is deliberately not in the energy path.
     */
    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass != PointerEventPass.Initial) return
        when (pointerEvent.type) {
            PointerEventType.Enter -> placePool(pointerEvent.changes.firstOrNull()?.position)
            PointerEventType.Move -> placePool(pointerEvent.changes.firstOrNull()?.position)
            else -> Unit
        }
    }

    override fun onCancelPointerInput() {
        isPoolPlaced = false
    }

    override fun ContentDrawScope.draw() {
        // Painted before delegating, so the pool lands under the icons and labels rather than
        // washing them out. The Animatable reads here also register the draw invalidation that
        // keeps the pool gliding without any recomposition.
        drawPool()
        drawContent()
    }

    private fun ContentDrawScope.drawPool() {
        // The beam's energy is the press deformation itself. No separate spring, no hover gate:
        // the light strikes and dies with the squish, one signal, two expressions of it.
        val lit = pressProgress().coerceIn(0f, 1f) * config.intensity
        if (lit <= 0.001f) return
        val radius = config.radius * max(size.width, size.height)
        if (radius <= 0f) return

        val center = if (isPoolPlaced) {
            Offset(poolX.value, poolY.value)
        } else {
            Offset(size.width / 2f, size.height / 2f)
        }

        val peak = lit.coerceIn(0f, 1f)
        val exponent = config.falloff.coerceAtLeast(0.1f)
        val tint = config.tint
        val stops = Array(FalloffSamples) { index ->
            val position = index / (FalloffSamples - 1f)
            position to tint.copy(alpha = (peak * (1f - position).pow(exponent)).coerceIn(0f, 1f))
        }

        drawCircle(
            brush = Brush.radialGradient(colorStops = stops, center = center, radius = radius),
            radius = radius,
            center = center,
            blendMode = BlendMode.Plus,
        )
    }
}
