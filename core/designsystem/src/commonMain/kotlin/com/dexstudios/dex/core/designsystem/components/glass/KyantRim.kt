package com.dexstudios.dex.core.designsystem.components.glass

import androidx.compose.foundation.shape.CornerBasedShape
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceAtMost
import com.kyant.backdrop.RuntimeShader
import com.kyant.backdrop.asComposeShader
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.isRuntimeShaderSupported
import org.intellij.lang.annotations.Language
import kotlin.math.PI
import kotlin.math.ceil

/**
 * Rim stack:
 * 1. Light specular — real kyant [Highlight] via `drawBackdrop(emptyBackdrop)` (vertical 90°),
 *    library-clipped to the inner edge like stock.
 * 2. Dark arc — **outside** the edge, horizontal 180°, same angular span as the light
 *    (`pow(abs(dot(grad, angle)), falloff)`). Library Highlight always clips inward, so
 *    this lobe is a stroke + DstOut punch that keeps only the outer half.
 * 3. Optional hairline on the border.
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
        .drawBackdrop(
            backdrop = emptyBackdrop(),
            shape = { shape },
            effects = {},
            highlight = highlight,
            shadow = null,
            innerShadow = null,
        )
    if (darkHighlight != null) {
        rim = rim.then(KyantOuterDarkElement(shape, darkHighlight))
    }
    if (hairlineWidth.value > 0f && hairlineAlpha > 0f) {
        rim = rim.then(KyantHairlineElement(shape, hairlineWidth, hairlineColor, hairlineAlpha))
    }
    return rim
}

/** Light specular: stock kyant twin-lobe on the 90° axis (inner edge). */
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
 * Dark arc: outside the edge, horizontal 180°, same falloff as [DefaultKyantLight]
 * so both arcs cover the same angular distance.
 */
val DefaultKyantDark: Highlight = Highlight(
    width = DefaultGlareWidth,
    blurRadius = DefaultGlareWidth / 2f,
    alpha = DefaultDarkGlareIntensity,
    style = HighlightStyle.Default(
        color = Color.Black,
        blendMode = BlendMode.SrcOver,
        angle = DefaultDarkGlareAngle,
        falloff = LiquidGlassTokens.GlareFalloff,
    ),
)

/** Full-perimeter hairline — product decoration, not part of stock kyant Highlight. */
val DefaultKyantHairlineWidth = 0.5.dp
val DefaultKyantHairlineColor: Color = Color.Black
const val DefaultKyantHairlineAlpha = 0.38f

@Language("AGSL")
private const val OuterDarkSDF = """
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

/** Same twin-lobe formula as kyant DefaultHighlight — identical arc span to the light. */
@Language("AGSL")
private const val OuterDarkShader = """
uniform float2 size;
uniform float4 cornerRadii;
layout(color) uniform half4 color;
uniform float angle;
uniform float falloff;

$OuterDarkSDF

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centeredCoord = coord - halfSize;
    float radius = radiusAt(coord, cornerRadii);

    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 grad = gradSdRoundedRect(centeredCoord, halfSize, gradRadius);
    float2 normal = float2(cos(angle), sin(angle));
    float d = dot(grad, normal);
    float intensity = pow(abs(d), falloff);
    return color * intensity;
}"""

private data class KyantOuterDarkElement(val shape: Shape, val highlight: () -> Highlight?) : ModifierNodeElement<KyantOuterDarkNode>() {
    override fun create(): KyantOuterDarkNode = KyantOuterDarkNode(shape, highlight)

    override fun update(node: KyantOuterDarkNode) {
        node.shape = shape
        node.highlight = highlight
        node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "kyantOuterDark"
    }
}

/**
 * Black twin-lobe stroke on the 180° axis, **outside** the shape edge only.
 * Stroke straddles the outline; `DstOut` fill erases the inner half.
 */
private class KyantOuterDarkNode(var shape: Shape, var highlight: () -> Highlight?) :
    Modifier.Node(),
    DrawModifierNode {

    private val strokePaint = Paint().apply { style = PaintingStyle.Stroke }
    private val erasePaint = Paint().apply {
        style = PaintingStyle.Fill
        blendMode = BlendMode.DstOut
        color = Color.Black
    }
    private var clipPath: Path? = null
    private var shader: RuntimeShader? = null

    override fun ContentDrawScope.draw() {
        drawContent()
        val highlight = highlight() ?: return
        if (highlight.width.value <= 0f || highlight.alpha <= 0f) return

        val style = highlight.style
        val angle: Float
        val falloff: Float
        when (style) {
            is HighlightStyle.Default -> {
                angle = style.angle
                falloff = style.falloff
            }

            else -> {
                angle = DefaultDarkGlareAngle
                falloff = LiquidGlassTokens.GlareFalloff
            }
        }

        val outline = shape.createOutline(size, layoutDirection, this)
        // Straddle the edge; outer half survives the DstOut punch.
        val strokeWidth = ceil(highlight.width.toPx().fastCoerceAtMost(size.minDimension / 2f)) * 2f

        strokePaint.color = Color.Black
        strokePaint.alpha = highlight.alpha
        strokePaint.strokeWidth = strokeWidth
        strokePaint.blendMode = BlendMode.SrcOver
        strokePaint.shader = if (isRuntimeShaderSupported()) {
            obtainShader(angle, falloff).asComposeShader()
        } else {
            null
        }

        val canvas = drawContext.canvas
        canvas.save()
        canvas.drawOutline(outline, strokePaint)
        // Erase everything inside the shape → only the outer half of the stroke remains.
        canvas.drawOutline(outline, erasePaint)
        canvas.restore()
    }

    private fun DrawScope.obtainShader(angle: Float, falloff: Float): RuntimeShader {
        val key = "OuterDark|$angle|$falloff"
        val cached = shader?.takeIf { true } ?: RuntimeShader(OuterDarkShader).also { shader = it }
        cached.setFloatUniform("size", size.width, size.height)
        cached.setFloatUniform("cornerRadii", cornerRadiiOf(shape))
        cached.setColorUniform("color", Color.Black.copy(alpha = 1f))
        cached.setFloatUniform("angle", angle * (PI / 180f).toFloat())
        cached.setFloatUniform("falloff", falloff)
        return cached
    }

    override fun onDetach() {
        shader = null
        clipPath = null
    }
}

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
