package com.dexstudios.dex.core.designsystem.components.glass

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceAtMost
import com.kyant.backdrop.RuntimeShader
import com.kyant.backdrop.asComposeShader
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.isRuntimeShaderSupported
import org.intellij.lang.annotations.Language
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.exp

/**
 * Kyant's DefaultHighlight shader (Apache-2.0, AndroidLiquidGlass / Shaders.kt),
 * plus an Ambient one-sided mode and an intensity-driven thickness taper.
 *
 * The library keeps the AGSL string `internal` and `HighlightStyle.createShader`
 * needs a `sealed` cache we cannot implement, so dual-lobe / no-backdrop rims run
 * the shader here via public `RuntimeShader` / `asComposeShader`.
 */
@Language("AGSL")
private const val RoundedRectSDF = """
float radiusAt(float2 coord, float4 radii) {
    if (coord.x >= 0.0) {
        if (coord.y <= 0.0) return radii.y;
        else return radii.z;
    } else {
        if (coord.y <= 0.0) return radii.x;
        else return radii.w;
    }
}

float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    float outside = length(max(cornerCoord, 0.0)) - radius;
    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
    return outside + inside;
}

float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
        return sign(coord) * normalize(max(cornerCoord, 0.0));
    } else {
        float gradX = step(cornerCoord.y, cornerCoord.x);
        return sign(coord) * float2(gradX, 1.0 - gradX);
    }
}"""

@Language("AGSL")
private const val KyantHighlightShader = """
uniform float2 size;
uniform float4 cornerRadii;
layout(color) uniform half4 color;
uniform float angle;
uniform float falloff;
uniform float thickness;
uniform float oneSided;

$RoundedRectSDF

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centeredCoord = coord - halfSize;
    float radius = radiusAt(coord, cornerRadii);

    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 grad = gradSdRoundedRect(centeredCoord, halfSize, gradRadius);
    float2 normal = float2(cos(angle), sin(angle));
    float d = dot(grad, normal);
    float intensity = pow(abs(d), falloff);

    // Ambient (oneSided=1): only the +normal half, matching the library's
    // `step(0, d)` mask. Default keeps the twin-lobe `abs(d)`.
    if (oneSided > 0.5) {
        intensity *= step(0.0, d);
    }

    // Taper: lobe peak stays thick, arc thins toward the center.
    float sd = sdRoundedRect(centeredCoord, halfSize, radius);
    float inward = max(0.0, -sd);
    float band = 1.0 - smoothstep(0.0, thickness * max(intensity, 0.12), inward);

    return color * intensity * band;
}"""

/** Default light specular: white twin-lobe on the 90° axis. */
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

/** Default dark highlight: black twin-lobe on the horizontal 180° axis. */
val DefaultKyantDark: Highlight = Highlight(
    width = DefaultGlareWidth,
    blurRadius = DefaultGlareWidth / 2f,
    alpha = DefaultDarkGlareIntensity,
    style = HighlightStyle.Default(
        color = Color.Black,
        blendMode = BlendMode.SrcOver,
        angle = DefaultDarkGlareAngle,
        falloff = LiquidGlassTokens.DarkGlareFalloff,
    ),
)

/** Full-perimeter hairline border: uniform 0.5dp black, no directional falloff. */
val DefaultKyantHairlineWidth = 0.5.dp
val DefaultKyantHairlineColor: Color = Color.Black

/**
 * Dual-lobe kyant AGSL rim: light specular at [DefaultGlareAngle] (90°) and a dark
 * black highlight at [DefaultDarkGlareAngle] (180°). No backdrop sampling, no lens,
 * no refraction.
 *
 * Parity with the library `HighlightNode`: offscreen [GraphicsLayer] with layer-level
 * alpha/blend, stroke blur scaled by [Highlight.blurRadius], Plain = solid stroke,
 * Ambient = one-sided shader. Plus a uniform hairline under the lobes and an
 * intensity-driven thickness taper on the AGSL path.
 */
fun Modifier.kyantRim(
    shape: Shape,
    highlight: () -> Highlight? = { DefaultKyantLight },
    darkHighlight: (() -> Highlight?)? = { DefaultKyantDark },
    hairlineWidth: Dp = DefaultKyantHairlineWidth,
    hairlineColor: Color = DefaultKyantHairlineColor,
    hairlineAlpha: Float = 0.38f,
): Modifier = this then KyantRimElement(shape, highlight, darkHighlight, hairlineWidth, hairlineColor, hairlineAlpha)

private data class KyantRimElement(
    val shape: Shape,
    val highlight: () -> Highlight?,
    val darkHighlight: (() -> Highlight?)?,
    val hairlineWidth: Dp,
    val hairlineColor: Color,
    val hairlineAlpha: Float,
) : ModifierNodeElement<KyantRimNode>() {
    override fun create(): KyantRimNode = KyantRimNode(shape, highlight, darkHighlight, hairlineWidth, hairlineColor, hairlineAlpha)

    override fun update(node: KyantRimNode) {
        node.shape = shape
        node.highlight = highlight
        node.darkHighlight = darkHighlight
        node.hairlineWidth = hairlineWidth
        node.hairlineColor = hairlineColor
        node.hairlineAlpha = hairlineAlpha
        node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "kyantRim"
        properties["shape"] = shape
        properties["hairlineWidth"] = hairlineWidth
    }
}

private class KyantRimNode(var shape: Shape, var highlight: () -> Highlight?, var darkHighlight: (() -> Highlight?)?, var hairlineWidth: Dp, var hairlineColor: Color, var hairlineAlpha: Float) :
    Modifier.Node(),
    DrawModifierNode {

    private val shaders = mutableMapOf<String, RuntimeShader>()
    private val paint = Paint().apply { style = PaintingStyle.Stroke }
    private var clipPath: Path? = null
    private var highlightLayer: GraphicsLayer? = null

    override fun onAttach() {
        highlightLayer = requireGraphicsContext().createGraphicsLayer()
    }

    override fun onDetach() {
        highlightLayer?.let { requireGraphicsContext().releaseGraphicsLayer(it) }
        highlightLayer = null
        shaders.clear()
        clipPath = null
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        // Hairline is the edge definition and sits UNDER the lobes.
        drawHairline()
        darkHighlight?.let { drawKyantStroke(it()) }
        drawKyantStroke(highlight())
    }

    /** Uniform hairline border around the entire shape (no directional shader). */
    private fun DrawScope.drawHairline() {
        if (hairlineWidth.value <= 0f || hairlineAlpha <= 0f) return
        val outline = shape.createOutline(size, layoutDirection, this)
        val strokeWidth = hairlineWidth.toPx().fastCoerceAtMost(size.minDimension / 2f) * 2f
        paint.shader = null
        paint.color = hairlineColor.copy(alpha = hairlineAlpha)
        paint.strokeWidth = strokeWidth
        paint.alpha = 1f
        drawIntoCanvasClip(outline, listOf(strokeWidth to 1f))
    }

    /**
     * Library-faithful stroke: record into a [GraphicsLayer] (1px pad for blur bleed),
     * apply [Highlight.alpha] and [HighlightStyle.blendMode] at layer level, and soften
     * the edge with a Gaussian-weighted multi-pass stand-in for the internal
     * `Paint.blur(blurRadius)`.
     */
    private fun DrawScope.drawKyantStroke(highlight: Highlight?) {
        if (highlight == null || highlight.width.value <= 0f || highlight.alpha <= 0f) return

        val style = highlight.style
        val oneSided: Float
        val angle: Float
        val falloff: Float
        val rgb: Color
        val blend: BlendMode
        val useShader: Boolean
        when (style) {
            is HighlightStyle.Default -> {
                angle = style.angle
                falloff = style.falloff
                rgb = style.color
                blend = style.blendMode
                oneSided = 0f
                useShader = true
            }

            is HighlightStyle.Plain -> {
                // Library createShader returns null — solid rim, no directional AGSL.
                angle = 0f
                falloff = 1f
                rgb = style.color
                blend = style.blendMode
                oneSided = 0f
                useShader = false
            }

            is HighlightStyle.Ambient -> {
                // Library Ambient shader: hardcoded 45°, falloff 1, one-sided.
                angle = 45f
                falloff = 1f
                rgb = style.color
                blend = style.blendMode
                oneSided = 1f
                useShader = true
            }

            else -> {
                angle = DefaultGlareAngle
                falloff = 1f
                rgb = style.color
                blend = BlendMode.SrcOver
                oneSided = 0f
                useShader = false
            }
        }

        val outline = shape.createOutline(size, layoutDirection, this)
        val coreWidth = ceil(highlight.width.toPx().fastCoerceAtMost(size.minDimension / 2f)) * 2f
        val blurPx = highlight.blurRadius.toPx().fastCoerceAtMost(size.minDimension / 2f)
        val taperPx = coreWidth * 0.5f

        // Preserve style.color alpha for the no-shader fallback (library parity).
        paint.color = rgb
        paint.blendMode = BlendMode.SrcOver // layer carries the real blend
        paint.shader = if (useShader && isRuntimeShaderSupported()) {
            obtainShader(angle, falloff, rgb.copy(alpha = 1f), taperPx, oneSided).asComposeShader()
        } else {
            null
        }

        // Gaussian stand-in: sample the stroke at several widths with exp weights
        // so the edge softens over ~blurRadius instead of a hard cut.
        val passes = softPasses(coreWidth, blurPx)

        val layer = highlightLayer ?: run {
            // No graphics context — direct draw with paint-level alpha.
            paint.alpha = highlight.alpha
            drawIntoCanvasClip(outline, passes)
            return
        }

        val pad = if (blurPx > 0f) 1 else 0
        val safeSize = IntSize(ceil(size.width).toInt() + pad * 2, ceil(size.height).toInt() + pad * 2)

        layer.alpha = highlight.alpha
        layer.blendMode = blend
        layer.record(safeSize) {
            if (pad != 0) {
                translate(pad.toFloat(), pad.toFloat()) {
                    paint.strokeWidth = coreWidth
                    drawIntoCanvasClip(outline, passes)
                }
            } else {
                paint.strokeWidth = coreWidth
                drawIntoCanvasClip(outline, passes)
            }
        }

        if (pad != 0) {
            translate(-pad.toFloat(), -pad.toFloat()) { drawLayer(layer) }
        } else {
            drawLayer(layer)
        }
    }

    private fun DrawScope.drawIntoCanvasClip(outline: Outline, passes: List<Pair<Float, Float>>) {
        val canvas = drawContext.canvas
        canvas.save()
        clipTo(outline)
        for ((width, alpha) in passes) {
            if (alpha <= 0f) continue
            paint.strokeWidth = width
            paint.alpha = alpha
            canvas.drawOutline(outline, paint)
        }
        canvas.restore()
    }

    /**
     * Widths/alphas approximating `Paint.blur(blurRadius)`. Core width at full
     * alpha, plus a short Gaussian tail. `blurRadius = 0` → a single hard pass.
     */
    private fun softPasses(coreWidth: Float, blurPx: Float): List<Pair<Float, Float>> {
        if (blurPx <= 0.5f) return listOf(coreWidth to 1f)
        val steps = 4
        val result = ArrayList<Pair<Float, Float>>(steps + 1)
        // Core
        result.add(coreWidth to 1f)
        // Tail: wider strokes, exponentially falling alpha (sigma ~ blurPx)
        val sigma = blurPx.coerceAtLeast(0.5f)
        for (i in 1..steps) {
            val t = i / steps.toFloat()
            val width = coreWidth + blurPx * 2f * t
            val weight = exp(-0.5f * (blurPx * t / sigma) * (blurPx * t / sigma)) * 0.45f
            result.add(width to weight)
        }
        return result
    }

    private fun DrawScope.clipTo(outline: Outline) {
        val canvas = drawContext.canvas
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
    }

    private fun DrawScope.obtainShader(angle: Float, falloff: Float, color: Color, thickness: Float, oneSided: Float): RuntimeShader {
        val key = "Default|$angle|$falloff|$color|$thickness|$oneSided"
        val shader: RuntimeShader = shaders.getOrPut(key) { RuntimeShader(KyantHighlightShader) }
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("cornerRadii", cornerRadiiOf(shape))
        shader.setColorUniform("color", color.copy(alpha = 1f))
        shader.setFloatUniform("angle", angle * (PI / 180f).toFloat())
        shader.setFloatUniform("falloff", falloff)
        shader.setFloatUniform("thickness", thickness)
        shader.setFloatUniform("oneSided", oneSided)
        return shader
    }
}

private fun DrawScope.cornerRadiiOf(shape: Shape): FloatArray {
    val maxRadius = size.minDimension / 2f
    val cornerShape = shape as? CornerBasedShape
        ?: return FloatArray(4) { maxRadius }
    val isLtr = layoutDirection == LayoutDirection.Ltr
    val topLeft = if (isLtr) cornerShape.topStart.toPx(size, this) else cornerShape.topEnd.toPx(size, this)
    val topRight = if (isLtr) cornerShape.topEnd.toPx(size, this) else cornerShape.topStart.toPx(size, this)
    val bottomRight = if (isLtr) cornerShape.bottomEnd.toPx(size, this) else cornerShape.bottomStart.toPx(size, this)
    val bottomLeft = if (isLtr) cornerShape.bottomStart.toPx(size, this) else cornerShape.bottomEnd.toPx(size, this)
    return floatArrayOf(
        topLeft.fastCoerceAtMost(maxRadius),
        topRight.fastCoerceAtMost(maxRadius),
        bottomRight.fastCoerceAtMost(maxRadius),
        bottomLeft.fastCoerceAtMost(maxRadius),
    )
}
