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
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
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
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.isRuntimeShaderSupported
import org.intellij.lang.annotations.Language
import kotlin.math.PI
import kotlin.math.ceil

/**
 * Kyant's DefaultHighlight shader, vendored from
 * [AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) (Apache-2.0)
 * `backdrop/.../internal/Shaders.kt`. The library keeps the string `internal`, and
 * `HighlightStyle.createShader` requires a `sealed` cache we cannot implement, so the
 * only public path to this shader is `drawBackdrop`'s single highlight slot. To paint
 * a **second** dark lobe (or a rim with no backdrop at all) we run the same AGSL here
 * through the public `RuntimeShader` / `asComposeShader` API.
 *
 * Formula: `pow(abs(dot(sdfGradient, direction(angle))), falloff)` — a symmetric
 * twin-lobe rim. `abs` lights both sides of the angle axis; `color` tints the lobes.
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

    // Taper thickness with the same intensity: the lobe peak stays thick, the
    // arc thins as it runs toward the center. A uniform stroke only faded alpha
    // (constant geometric width); this shrinks the visible band instead.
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
val DefaultKyantHairlineWidth = 0.35.dp
val DefaultKyantHairlineColor: Color = Color.Black

/**
 * Dual-lobe kyant AGSL rim: light specular at [DefaultGlareAngle] (90°) and a dark
 * black highlight at [DefaultDarkGlareAngle] (180°). No backdrop sampling, no lens,
 * no refraction — only the SDF stroke shader.
 *
 * Also paints a uniform [hairlineWidth] black border around the whole shape, and
 * feathers the dark lobe (wider faint passes under the core) so it blurs slightly
 * without gaining thickness.
 *
 * Use on flat surfaces where nothing needs to refract through the control. For glass
 * that already paints light via `drawBackdrop`'s `highlight` slot, pass
 * `highlight = { null }` and keep only [darkHighlight].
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

    override fun ContentDrawScope.draw() {
        drawContent()
        // Order matters: hairline is the edge definition and must sit UNDER the
        // lobes. Drawing it last paints black over the 90° specular and kills it.
        drawHairline()
        darkHighlight?.let { drawKyantStroke(it(), soft = true) }
        drawKyantStroke(highlight(), soft = false)
    }

    /** Uniform hairline border around the entire shape (no directional shader). */
    private fun DrawScope.drawHairline() {
        if (hairlineWidth.value <= 0f || hairlineAlpha <= 0f) return
        val outline = shape.createOutline(size, layoutDirection, this)
        // No ceil: 0.5dp must stay 0.5dp. *2 + clip-to-shape = half the centered
        // stroke is visible, i.e. exactly hairlineWidth on the edge.
        val strokeWidth = hairlineWidth.toPx().fastCoerceAtMost(size.minDimension / 2f) * 2f
        paint.shader = null
        paint.color = hairlineColor
        paint.strokeWidth = strokeWidth
        drawIntoCanvas { canvas ->
            canvas.save()
            clipTo(outline)
            paint.alpha = hairlineAlpha
            canvas.drawOutline(outline, paint)
            canvas.restore()
        }
    }

    /**
     * @param soft Feather the dark lobe with wider faint passes under the core, so the
     * edge blooms slightly while the visible core thickness stays [Highlight.width].
     * True Gaussian stroke blur lives on the library's internal `Paint.blur`; this is
     * the portable approximation.
     */
    private fun DrawScope.drawKyantStroke(highlight: Highlight?, soft: Boolean) {
        if (highlight == null || highlight.width.value <= 0f || highlight.alpha <= 0f) return

        val style = highlight.style
        val angle: Float
        val falloff: Float
        val rgb: Color
        val blend: BlendMode
        when (style) {
            is HighlightStyle.Default -> {
                angle = style.angle
                falloff = style.falloff
                rgb = style.color
                blend = style.blendMode
            }

            is HighlightStyle.Plain -> {
                angle = DefaultGlareAngle
                falloff = 1f
                rgb = style.color
                blend = style.blendMode
            }

            is HighlightStyle.Ambient -> {
                angle = 45f
                falloff = 1f
                rgb = style.color
                blend = style.blendMode
            }

            else -> {
                angle = DefaultGlareAngle
                falloff = 1f
                rgb = style.color
                blend = BlendMode.SrcOver
            }
        }

        val outline = shape.createOutline(size, layoutDirection, this)
        // Library parity: stroke is doubled and clipped to the shape, so only the
        // inner half of the centered stroke reads as a rim on the edge.
        val coreWidth = ceil(highlight.width.toPx().fastCoerceAtMost(size.minDimension / 2f)) * 2f

        paint.color = rgb.copy(alpha = 1f)
        paint.blendMode = blend
        // Visible band after clip = coreWidth/2. Shader tapers inward over
        // thickness*intensity so the lobe peak stays thick and the arc thins
        // toward the center — not a constant-width stroke with fading alpha.
        val taperPx = coreWidth * 0.5f
        paint.shader = if (isRuntimeShaderSupported()) {
            obtainShader(angle, falloff, rgb, taperPx).asComposeShader()
        } else {
            null
        }

        // Feather under the core: wider + fainter = soft inner falloff after clip,
        // while the core pass keeps the nominal thickness.
        val passes =
            if (soft) {
                listOf(
                    coreWidth * 2.6f to highlight.alpha * 0.07f,
                    coreWidth * 1.45f to highlight.alpha * 0.18f,
                    coreWidth to highlight.alpha,
                )
            } else {
                listOf(coreWidth to highlight.alpha)
            }

        drawIntoCanvas { canvas ->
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

    private fun DrawScope.obtainShader(angle: Float, falloff: Float, color: Color, thickness: Float): RuntimeShader {
        val key = "Default|$angle|$falloff|$color|$thickness"
        val shader = shaders.getOrPut(key) { RuntimeShader(KyantHighlightShader) }
        // Uniforms are reapplied every frame: size tracks the node bounds.
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("cornerRadii", cornerRadiiOf(shape))
        shader.setColorUniform("color", color.copy(alpha = 1f))
        shader.setFloatUniform("angle", angle * (PI / 180f).toFloat())
        shader.setFloatUniform("falloff", falloff)
        shader.setFloatUniform("thickness", thickness)
        return shader
    }

    override fun onDetach() {
        shaders.clear()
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
