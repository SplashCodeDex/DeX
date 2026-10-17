package com.dexstudios.dex.core.designsystem.components.glass

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceAtMost
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import kotlin.math.ceil

/**
 * Dual-lobe rim built from the **real** kyant [Highlight] path — not a reimplementation.
 *
 * Each lobe is a `drawBackdrop(emptyBackdrop, effects = {})` pass, so width, blur,
 * AGSL falloff, layer alpha/blend and stroke geometry are exactly whatever
 * `io.github.kyant0:backdrop` draws. The only product-specific addition is a second
 * dark highlight on the 180° axis (the library exposes one `highlight` slot per pass).
 *
 * Flat surfaces still pay no sampling/refraction: empty backdrop + empty effects.
 * Glass callers pass `highlight = { null }` and keep only [darkHighlight] next to
 * their real `drawBackdrop` light slot.
 */
fun Modifier.kyantRim(
    shape: Shape,
    highlight: () -> Highlight? = { DefaultKyantLight },
    darkHighlight: (() -> Highlight?)? = { DefaultKyantDark },
    hairlineWidth: Dp = DefaultKyantHairlineWidth,
    hairlineColor: Color = DefaultKyantHairlineColor,
    hairlineAlpha: Float = DefaultKyantHairlineAlpha,
): Modifier {
    var rim = this
    if (hairlineWidth.value > 0f && hairlineAlpha > 0f) {
        rim = rim.then(KyantHairlineElement(shape, hairlineWidth, hairlineColor, hairlineAlpha))
    }
    // Inner dark first (behind the edge), light specular on top — same arc.
    if (darkHighlight != null) {
        rim = rim.drawBackdrop(
            backdrop = emptyBackdrop(),
            shape = { shape },
            effects = {},
            highlight = darkHighlight,
            shadow = null,
            innerShadow = null,
        )
    }
    rim = rim.drawBackdrop(
        backdrop = emptyBackdrop(),
        shape = { shape },
        effects = {},
        highlight = highlight,
        shadow = null,
        innerShadow = null,
    )
    return rim
}

/** Light specular: stock kyant twin-lobe on the 90° axis. */
val DefaultKyantLight: Highlight = Highlight(
    width = DefaultGlareWidth,
    blurRadius = DefaultGlareWidth / 2f,
    alpha = DefaultGlareIntensity,
    style = HighlightStyle.Default(
        color = Color.White,
        blendMode = BlendMode.Plus,
        angle = DefaultGlareAngle,
        falloff = LiquidGlassTokens.GlareFalloff,
    ),
)

/**
 * Inner dark shade: **same arc** as the light specular, sitting behind the edge
 * (wider stroke under the light, not a 180° border lobe). Stock Apple liquid glass
 * keeps depth under the highlight; a black rim on the opposite axis was wrong.
 */
val DefaultKyantDark: Highlight = Highlight(
    width = DefaultGlareWidth * 1.6f,
    blurRadius = DefaultGlareWidth / 2f,
    alpha = DefaultDarkGlareIntensity,
    style = HighlightStyle.Default(
        color = Color.Black,
        blendMode = BlendMode.SrcOver,
        angle = DefaultGlareAngle,
        falloff = LiquidGlassTokens.GlareFalloff,
    ),
)

/** Full-perimeter hairline — product decoration, not part of stock kyant Highlight. */
val DefaultKyantHairlineWidth = 0.5.dp
val DefaultKyantHairlineColor: Color = Color.Black
const val DefaultKyantHairlineAlpha = 0.38f

private data class KyantHairlineElement(val shape: Shape, val width: Dp, val color: Color, val alpha: Float) : ModifierNodeElement<KyantHairlineNode>() {
    override fun create(): KyantHairlineNode = KyantHairlineNode(shape, width, color, alpha)

    override fun update(node: KyantHairlineNode) {
        node.shape = shape
        node.width = width
        node.color = color
        node.alpha = alpha
        node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "kyantHairline"
        properties["width"] = width
    }
}

private class KyantHairlineNode(var shape: Shape, var width: Dp, var color: Color, var alpha: Float) :
    Modifier.Node(),
    DrawModifierNode {

    private val paint = Paint().apply { style = PaintingStyle.Stroke }
    private var clipPath: Path? = null

    override fun ContentDrawScope.draw() {
        drawContent()
        if (width.value <= 0f || alpha <= 0f) return
        val outline = shape.createOutline(size, layoutDirection, this)
        // Same width/clip convention as kyant's HighlightNode stroke.
        val strokeWidth = ceil(width.toPx().fastCoerceAtMost(size.minDimension / 2f)) * 2f
        paint.color = color.copy(alpha = alpha)
        paint.strokeWidth = strokeWidth
        val canvas = drawContext.canvas
        canvas.save()
        when (outline) {
            is Outline.Rectangle -> canvas.clipRect(outline.rect.left, outline.rect.top, outline.rect.right, outline.rect.bottom)

            is Outline.Rounded -> {
                val path = clipPath ?: Path().also { clipPath = it }
                path.reset()
                path.addRoundRect(outline.roundRect)
                canvas.clipPath(path)
            }

            is Outline.Generic -> canvas.clipPath(outline.path)
        }
        canvas.drawOutline(outline, paint)
        canvas.restore()
    }

    override fun onDetach() {
        clipPath = null
    }
}
