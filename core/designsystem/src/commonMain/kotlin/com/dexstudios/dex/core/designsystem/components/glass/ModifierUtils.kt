package com.dexstudios.dex.core.designsystem.components.glass

import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.highlight.Highlight
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// Glare tokens carried over from the retired `LiquidGlassTokens` (Android-derived,
// matching liquid-glass-2026-08-17T18-35-42.json). shinyGlare never sampled
// backdrops, it only paints directional rims.
//
// Dual-lobe lighting: a light specular rim at [DefaultGlareAngle] and a dark
// (black) kyant-style highlight on the horizontal axis at [DefaultDarkGlareAngle],
// where the light lobe does not reach.
val DefaultGlareWidth = 1.dp
const val DefaultGlareAngle = 90f
const val DefaultGlareIntensity = 0.78f
const val DefaultDarkGlareAngle = 180f
const val DefaultDarkGlareIntensity = 0.42f

/**
 * Applies a smooth vertical fading edge (alpha gradient mask) to scrollable containers,
 * seamlessly dissolving scrolling items before they reach viewport boundaries instead of
 * hitting an abrupt, sharp cut-off.
 *
 * @param topFadeHeight Height of the top fade region (default 40.dp). Set to 0.dp to disable top fade.
 * @param bottomFadeHeight Height of the bottom fade region (default 16.dp). Set to 0.dp to disable bottom fade.
 */
fun Modifier.verticalFadingEdge(topFadeHeight: Dp = 40.dp, bottomFadeHeight: Dp = 16.dp): Modifier = this
    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    .drawWithContent {
        drawContent()

        val topFadePx = topFadeHeight.toPx()
        val bottomFadePx = bottomFadeHeight.toPx()
        val height = size.height

        if (height <= 0f) return@drawWithContent

        val colorStops = mutableListOf<Pair<Float, Color>>()

        if (topFadePx > 0f && topFadePx < height) {
            val topStop = (topFadePx / height).coerceIn(0f, 1f)
            colorStops.add(0f to Color.Transparent)
            colorStops.add(topStop to Color.Black)
        } else {
            colorStops.add(0f to Color.Black)
        }

        if (bottomFadePx > 0f && bottomFadePx < height) {
            val bottomStop = ((height - bottomFadePx) / height).coerceIn(0f, 1f)
            colorStops.add(bottomStop to Color.Black)
            colorStops.add(1f to Color.Transparent)
        } else {
            colorStops.add(1f to Color.Black)
        }

        val brush = Brush.verticalGradient(
            colorStops = colorStops.toTypedArray(),
            startY = 0f,
            endY = height,
        )

        drawRect(
            brush = brush,
            blendMode = BlendMode.DstIn,
        )
    }

/**
 * Applies a 100% native frosted surface styling:
 * 1. Clips to [shape].
 * 2. Draws the background with [opacity] (default 1.0f for 100% opaque).
 * 3. Adds the directional [shinyGlare] border highlight rim.
 *
 * @param shape Outline shape to clip and outline.
 * @param backgroundColor Base solid color (typically MaterialTheme.colorScheme.surfaceVariant).
 * @param opacity Opacity fraction for the solid base fill (defaults to 1.0f for completely opaque).
 * @param withGlare Whether to include the shiny glare border highlight (defaults to true).
 * @param glareIntensity Intensity multiplier for the glare rim (defaults to DefaultGlareIntensity = 0.78f).
 */
fun Modifier.frostedSurface(shape: Shape, backgroundColor: Color, opacity: Float = 1.0f, withGlare: Boolean = true, glareIntensity: Float = DefaultGlareIntensity): Modifier {
    var modifier = this
        .clip(shape)
        .background(backgroundColor.copy(alpha = opacity))

    if (withGlare) {
        modifier = modifier.shinyGlare(shape = shape, intensity = glareIntensity)
    }

    return modifier
}

/**
 * Real kyant [Highlight] rim on a flat surface — no backdrop sampling, no blur,
 * no lens, no refraction.
 *
 * [Highlight] is an SDF stroke shader (`pow(abs(dot(grad, angle)), falloff)`); it
 * never reads backdrop pixels. Only `effects` (`blur`/`lens`/`vibrancy`) pay that
 * cost. This entry point runs [drawBackdrop] against [emptyBackdrop] with an empty
 * effects block so the control gets the authentic kyant rim (including its soft
 * stroke edge) and nothing else — the right treatment where nothing dynamic needs
 * to refract through the element.
 *
 * The dark 180° lobe is still [shinyGlare], because `drawBackdrop` accepts only one
 * [Highlight] slot and that slot carries the light specular.
 */
fun Modifier.kyantRim(shape: Shape, highlight: () -> Highlight?, darkIntensity: Float = DefaultDarkGlareIntensity, includeDarkLobe: Boolean = true): Modifier {
    val rim = this.drawBackdrop(
        backdrop = emptyBackdrop(),
        shape = { shape },
        effects = {},
        highlight = highlight,
        shadow = null,
        innerShadow = null,
    )
    return if (includeDarkLobe && darkIntensity > 0f) {
        rim.shinyGlare(
            shape = shape,
            intensity = 0f,
            darkIntensity = darkIntensity,
            drawLight = false,
            drawDark = true,
        )
    } else {
        rim
    }
}

/**
 * Applies a "shiny glare" border effect that simulates a directional light source.
 * This is a high-performance visual illusion that does not require a backdrop.
 *
 * Draws two independent twin-lobe rims:
 * 1. A light specular shine along [angle] (default 90°).
 * 2. A dark/black kyant-style highlight along [darkAngle] (default 180°, the
 *    horizontal axis the light lobe does not cover).
 *
 * @param shape The outline of the glare.
 * @param width Thickness of the shiny rim.
 * @param tint Optional color tint for the light glare (defaults to white).
 * @param angle The direction of the light source in degrees.
 * @param intensity Opacity of the light rim.
 * @param darkTint Color of the dark highlight (defaults to black).
 * @param darkAngle Direction of the dark highlight in degrees.
 * @param darkIntensity Opacity of the dark rim.
 * @param drawLight Set false when a kyant `Highlight` already paints the light lobe.
 * @param drawDark Set false to restore the legacy single-lobe light-only rim.
 */
fun Modifier.shinyGlare(
    shape: Shape,
    width: Dp = DefaultGlareWidth,
    tint: Color = Color.White,
    angle: Float = DefaultGlareAngle,
    intensity: Float = DefaultGlareIntensity,
    darkTint: Color = Color.Black,
    darkAngle: Float = DefaultDarkGlareAngle,
    darkIntensity: Float = DefaultDarkGlareIntensity,
    drawLight: Boolean = true,
    drawDark: Boolean = true,
): Modifier = this then ShinyGlareElement(shape, width, tint, angle, intensity, darkTint, darkAngle, darkIntensity, drawLight, drawDark)

private data class ShinyGlareElement(
    val shape: Shape,
    val width: Dp,
    val tint: Color,
    val angle: Float,
    val intensity: Float,
    val darkTint: Color,
    val darkAngle: Float,
    val darkIntensity: Float,
    val drawLight: Boolean,
    val drawDark: Boolean,
) : ModifierNodeElement<ShinyGlareNode>() {
    override fun create(): ShinyGlareNode = ShinyGlareNode(shape, width, tint, angle, intensity, darkTint, darkAngle, darkIntensity, drawLight, drawDark)

    override fun update(node: ShinyGlareNode) {
        node.shape = shape
        node.width = width
        node.tint = tint
        node.angle = angle
        node.intensity = intensity
        node.darkTint = darkTint
        node.darkAngle = darkAngle
        node.darkIntensity = darkIntensity
        node.drawLight = drawLight
        node.drawDark = drawDark
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "shinyGlare"
        properties["shape"] = shape
        properties["width"] = width
        properties["tint"] = tint
        properties["angle"] = angle
        properties["intensity"] = intensity
        properties["darkTint"] = darkTint
        properties["darkAngle"] = darkAngle
        properties["darkIntensity"] = darkIntensity
        properties["drawLight"] = drawLight
        properties["drawDark"] = drawDark
    }
}

private class ShinyGlareNode(
    var shape: Shape,
    var width: Dp,
    var tint: Color,
    var angle: Float,
    var intensity: Float,
    var darkTint: Color,
    var darkAngle: Float,
    var darkIntensity: Float,
    var drawLight: Boolean,
    var drawDark: Boolean,
) : Modifier.Node(),
    DrawModifierNode {

    override fun ContentDrawScope.draw() {
        drawContent()

        if (drawLight && intensity > 0f) {
            drawDirectionalRim(angle, tint, intensity)
        }
        if (drawDark && darkIntensity > 0f) {
            drawDirectionalRim(darkAngle, darkTint, darkIntensity)
        }
    }

    private fun ContentDrawScope.drawDirectionalRim(rimAngle: Float, rimTint: Color, rimIntensity: Float) {
        val angleRad = rimAngle * (PI / 180f).toFloat()
        val dx = cos(angleRad)
        val dy = sin(angleRad)

        // Map angle to start/end points of the linear gradient relative to the center.
        // We use the diagonal length as a span to ensure the gradient covers the entire shape.
        val radius = sqrt(size.width * size.width + size.height * size.height) / 2f
        val center = Offset(size.width / 2f, size.height / 2f)

        val start = center - Offset(dx * radius, dy * radius)
        val end = center + Offset(dx * radius, dy * radius)

        val brush = Brush.linearGradient(
            0.0f to rimTint.copy(alpha = rimIntensity), // Twin-lobe opposite side
            0.2f to rimTint.copy(alpha = 0f), // Fade to transparent
            0.7f to rimTint.copy(alpha = 0f), // Keep transparent across the middle
            1.0f to rimTint.copy(alpha = rimIntensity), // Tight primary lobe
            start = start,
            end = end,
        )

        drawOutline(
            outline = shape.createOutline(size, layoutDirection, this),
            brush = brush,
            style = Stroke(width.toPx()),
        )
    }
}
