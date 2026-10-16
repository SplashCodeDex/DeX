package com.dexstudios.dex.core.designsystem.components.glass

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.dexstudios.dex.core.designsystem.theme.PaletteInk
import com.dexstudios.dex.core.designsystem.theme.PaletteMist
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow

/**
 * Core optical and physics tokens derived from iterative tuning
 * (Matching liquid-glass-2026-08-17T18-35-42.json)
 */
object LiquidGlassTokens {
    val LensHeight = 30.dp
    val LensAmount = 35.dp
    val BlurRadius = 5.dp
    val RestRefraction = 0.8f

    /** Light specular twin-lobe direction (screen degrees; 90° = downward axis). */
    val GlareAngle = 90f
    val GlareFalloff = 2.5f
    val GlareFactor = 0.95f
    val GlareRestAlpha = 0.80f

    /**
     * Dark/black kyant highlight on the horizontal axis — the side the light
     * lobe at [GlareAngle] does not reach. Same twin-lobe shader, inverted color.
     */
    val DarkGlareAngle = 180f
    val DarkGlareFalloff = 2.5f
    val DarkGlareAlpha = 0.44f
    val DarkGlareFactor = 0.80f

    val SheetGlareAngle = 90f
    val SheetGlareFalloff = 3.5f
    val SheetGlareFactor = 0.3f
    val SheetDarkGlareAngle = 180f

    val SurfaceTint = PaletteInk
    val DarkTintAlpha = 0.23f

    /**
     * Light-theme counterpart to [DarkTintAlpha], and the single knob that tunes tint strength
     * across every glass surface in both apps.
     *
     * It was previously a magic number written into each preset (0.35, 0.45, 0.5, 0.75), which
     * is why the history and profile buttons drifted apart despite being neighbours. Every preset
     * now reads this one value, so changing it re-tints the whole system at once.
     *
     * The starting point is the History button's former value.
     */
    val LightTintAlpha = 0.35f
    val ChromaticAberration = false
    val DepthEffect = true

    val InnerShadowRadius = 6.dp
    val InnerShadowOffset = DpOffset(x = 2.dp, y = 23.dp)
    val InnerShadowColor = PaletteInk
    val InnerShadowAlpha = 0f

    // Centralized Deep Drop Shadow tokens (Search Island & Floating NavBar)
    val ExpandedSearchShadowRadius = 33.dp
    val ExpandedSearchShadowOffset = DpOffset(0.dp, 36.dp)
    val ExpandedSearchShadowColor = PaletteInk.copy(alpha = 0.25f)
}

/**
 * Complete shadow parameter configuration encapsulating both outer drop shadow
 * and inner rim shadow for liquid glass surfaces.
 *
 * Includes all shadow parameters across both drop shadows and inner shadows:
 * - Drop Shadow: [radius], [color], [alpha], [offset] ([offsetX], [offsetY])
 * - Inner Shadow: [innerRadius], [innerColor], [innerAlpha], [innerOffset] ([innerOffsetX], [innerOffsetY])
 *
 * @param radius Outer drop shadow blur radius (0.dp disables drop shadow).
 * @param color Outer drop shadow base color.
 * @param alpha Outer drop shadow opacity (0f..1f).
 * @param offset Outer drop shadow translation offset (x, y).
 * @param innerRadius Inner shadow blur radius (0.dp disables inner shadow).
 * @param innerColor Inner shadow base color.
 * @param innerAlpha Inner shadow opacity (0f..1f).
 * @param innerOffset Inner shadow translation offset (x, y).
 */
data class LiquidGlassShadowProperties(
    val radius: Dp = 0.dp,
    val color: Color = PaletteInk,
    val alpha: Float = 0.20f,
    val offset: DpOffset = DpOffset.Zero,
    val innerRadius: Dp = 0.dp,
    val innerColor: Color = PaletteInk,
    val innerAlpha: Float = 0f,
    val innerOffset: DpOffset = DpOffset.Zero,
) {
    val offsetX: Dp get() = offset.x
    val offsetY: Dp get() = offset.y
    val innerOffsetX: Dp get() = innerOffset.x
    val innerOffsetY: Dp get() = innerOffset.y

    constructor(
        radius: Dp = 0.dp,
        color: Color = PaletteInk,
        alpha: Float = 0.20f,
        offsetX: Dp = 0.dp,
        offsetY: Dp = 0.dp,
        innerRadius: Dp = 0.dp,
        innerColor: Color = PaletteInk,
        innerAlpha: Float = 0f,
        innerOffsetX: Dp = 0.dp,
        innerOffsetY: Dp = 0.dp,
    ) : this(
        radius = radius,
        color = color,
        alpha = alpha,
        offset = DpOffset(offsetX, offsetY),
        innerRadius = innerRadius,
        innerColor = innerColor,
        innerAlpha = innerAlpha,
        innerOffset = DpOffset(innerOffsetX, innerOffsetY),
    )

    /** Resolved Backdrop outer drop shadow, or null if disabled. */
    val dropShadow: Shadow?
        get() = if (radius > 0.dp && alpha > 0f) {
            Shadow(
                radius = radius,
                color = color.copy(alpha = alpha),
                offset = offset,
            )
        } else {
            null
        }

    /** Resolved Backdrop inner shadow, or null if disabled. */
    val innerShadow: InnerShadow?
        get() = if (innerRadius > 0.dp && innerAlpha > 0f) {
            InnerShadow(
                radius = innerRadius,
                offset = innerOffset,
                color = innerColor,
                alpha = innerAlpha,
            )
        } else {
            null
        }

    companion object {
        /** Unexpanded (resting/collapsed) shadow variant. CodeDeX tuned elevation with volumetric glass bezel. */
        val Unexpanded = LiquidGlassShadowProperties(
            radius = 23.dp,
            color = PaletteInk,
            alpha = 0.28f,
            offset = DpOffset(0.dp, 18.dp),
            innerRadius = 10.dp,
            innerColor = PaletteInk,
            innerAlpha = 0.22f,
            innerOffset = DpOffset(0.dp, 2.dp),
        )

        /** Expanded shadow variant. CodeDeX tuned deep atmospheric floating sheet shadow. */
        val Expanded = LiquidGlassShadowProperties(
            radius = 28.dp,
            color = PaletteInk,
            alpha = 0.20f,
            offset = DpOffset(0.dp, 24.dp),
            innerRadius = 12.dp,
            innerColor = PaletteInk,
            innerAlpha = 0.11f,
            innerOffset = DpOffset(0.dp, 7.dp),
        )

        /** Search Island expanded shadow variant. Matches signature search island deep elevation. */
        val ExpandedSearch = LiquidGlassShadowProperties(
            radius = LiquidGlassTokens.ExpandedSearchShadowRadius,
            color = PaletteInk,
            alpha = 0.25f,
            offset = LiquidGlassTokens.ExpandedSearchShadowOffset,
            innerRadius = LiquidGlassTokens.InnerShadowRadius,
            innerColor = LiquidGlassTokens.InnerShadowColor,
            innerAlpha = LiquidGlassTokens.InnerShadowAlpha,
            innerOffset = LiquidGlassTokens.InnerShadowOffset,
        )

        /** Flat / disabled shadows (for nested or flat glass elements). */
        val None = LiquidGlassShadowProperties(
            radius = 0.dp,
            alpha = 0f,
            innerRadius = 0.dp,
            innerAlpha = 0f,
        )
    }
}

/**
 * Central, reusable configuration for a liquid glass surface.
 */
data class LiquidGlassConfig(
    val shape: Shape = CircleShape,
    val blurRadius: Dp = LiquidGlassTokens.BlurRadius,
    val lensHeight: Dp = LiquidGlassTokens.LensHeight,
    val lensAmount: Dp = LiquidGlassTokens.LensAmount,
    val vibrancyEnabled: Boolean = false,
    val chromaticAberration: Boolean = LiquidGlassTokens.ChromaticAberration,
    val depthEffect: Boolean = LiquidGlassTokens.DepthEffect,
    val restRefraction: Float = LiquidGlassTokens.RestRefraction,
    val surfaceTint: Color = LiquidGlassTokens.SurfaceTint,
    val surfaceTintAlpha: Float = LiquidGlassTokens.DarkTintAlpha,
    val pressBlurRelief: Float = 0.5f,
    val pressRefractionBoost: Float = 0.15f,
    val pressLensHeight: Dp = 0.dp,
    val pressLensAmount: Dp = 0.dp,
    val glareFalloff: Float = LiquidGlassTokens.GlareFalloff,
    val glareFactor: Float = LiquidGlassTokens.GlareFactor * 100f,
    val glareRestAlpha: Float = LiquidGlassTokens.GlareRestAlpha,
    val glareAngle: Float = LiquidGlassTokens.GlareAngle,
    val darkGlareAngle: Float = LiquidGlassTokens.DarkGlareAngle,
    val darkGlareFalloff: Float = LiquidGlassTokens.DarkGlareFalloff,
    val darkGlareAlpha: Float = LiquidGlassTokens.DarkGlareAlpha,
    val darkGlareFactor: Float = LiquidGlassTokens.DarkGlareFactor,
    val useAmbientHighlight: Boolean = false,
    val shadowRadius: Dp = 0.dp,
    val shadowColor: Color = PaletteInk.copy(alpha = 0.2f),
    val shadowOffset: DpOffset = DpOffset.Zero,
    val innerShadowRadius: Dp = LiquidGlassTokens.InnerShadowRadius,
    val innerShadowOffset: DpOffset = LiquidGlassTokens.InnerShadowOffset,
    val innerShadowColor: Color = LiquidGlassTokens.InnerShadowColor,
    val innerShadowAlpha: Float = LiquidGlassTokens.InnerShadowAlpha,
    val shadowProperties: LiquidGlassShadowProperties? = null,
) {
    /**
     * Blur radius in pixels at press compression [progress] (0f rest, 1f fully pressed).
     *
     * Pressing a real glass control sheds blur: the finger displaces the surface and the
     * light behind it resolves. [pressBlurRelief] is the fraction of the resting blur given
     * back at full press.
     */
    fun blurRadiusPx(progress: Float, density: Density): Float = blurRadius.value * density.density * (1f - pressBlurRelief * progress)

    /**
     * Lens depth multiplier at press compression [progress].
     *
     * Applied on top of the resting lens, deepening it by [pressRefractionBoost] at full
     * press — compression bends more light the harder the surface is pushed.
     */
    fun refractionScale(progress: Float): Float = restRefraction * (1f + pressRefractionBoost * progress)

    /**
     * The extra lens contributed purely by pressing, in pixels, reaching full strength at
     * [progress] = 1f. Lets a surface whose lens is dark at rest "open" under the finger
     * without giving up its resting optics.
     */
    fun pressLensHeightPx(progress: Float, density: Density): Float = pressLensHeight.value * density.density * progress

    /** Refraction-amount counterpart to [pressLensHeightPx]. */
    fun pressLensAmountPx(progress: Float, density: Density): Float = pressLensAmount.value * density.density * progress

    val highlight: Highlight
        get() = if (useAmbientHighlight) {
            Highlight.Ambient
        } else {
            Highlight(
                style = HighlightStyle.Default(
                    angle = glareAngle,
                    falloff = glareFalloff,
                ),
                alpha = glareFactor / 100f,
            )
        }

    /**
     * Dark/black counterpart to [highlight] — a kyant-style twin-lobe rim on the
     * horizontal axis ([darkGlareAngle]), where the light specular does not reach.
     *
     * [HighlightStyle.Default] is twin-lobe (`pow(abs(dot(grad, angle)), falloff)`),
     * so this paints both horizontal sides. `Plus` blend is wrong for black (it adds
     * nothing); `SrcOver` paints the dark rim as a real stroke.
     */
    val darkHighlight: Highlight
        get() = Highlight(
            style = HighlightStyle.Default(
                color = PaletteInk.copy(alpha = darkGlareAlpha),
                blendMode = BlendMode.SrcOver,
                angle = darkGlareAngle,
                falloff = darkGlareFalloff,
            ),
            alpha = darkGlareFactor,
        )

    /**
     * Computes dynamic specular highlight reacting to physical touch compression [progress] (0f = rest, 1f = compressed).
     *
     * In authentic Apple glass optics, physical compression concentrates light along the incident rim:
     * - Specular glare alpha flares from [glareRestAlpha] up to [glareFactor] / 100f.
     * - Falloff tightens slightly, sharpening the rim reflection.
     */
    fun dynamicHighlight(progress: Float): Highlight {
        if (useAmbientHighlight) return Highlight.Ambient
        val peakAlpha = glareFactor / 100f
        val baseAlpha = glareRestAlpha.coerceAtMost(peakAlpha)
        val animatedAlpha = (baseAlpha + (peakAlpha - baseAlpha) * progress).coerceIn(0f, 1f)
        val animatedFalloff = glareFalloff * (1f + 0.25f * progress.coerceIn(0f, 1.5f))
        return Highlight(
            style = HighlightStyle.Default(
                angle = glareAngle,
                falloff = animatedFalloff,
            ),
            alpha = animatedAlpha,
        )
    }

    /** Press-reactive dark rim: tightens and deepens slightly under compression. */
    fun dynamicDarkHighlight(progress: Float): Highlight {
        val peakAlpha = darkGlareFactor
        val animatedAlpha = (peakAlpha * (0.85f + 0.15f * progress)).coerceIn(0f, 1f)
        val animatedFalloff = darkGlareFalloff * (1f + 0.25f * progress.coerceIn(0f, 1.5f))
        return Highlight(
            style = HighlightStyle.Default(
                color = PaletteInk.copy(alpha = darkGlareAlpha),
                blendMode = BlendMode.SrcOver,
                angle = darkGlareAngle,
                falloff = animatedFalloff,
            ),
            alpha = animatedAlpha,
        )
    }

    /** Resolved outer drop shadow, delegating to [shadowProperties] when present or fallback fields. */
    val dropShadow: Shadow?
        get() = shadowProperties?.dropShadow ?: if (shadowRadius > 0.dp) {
            Shadow(
                radius = shadowRadius,
                color = shadowColor,
                offset = shadowOffset,
            )
        } else {
            null
        }

    /** Resolved inner shadow, delegating to [shadowProperties] when present or fallback fields. */
    val innerShadow: InnerShadow?
        get() = shadowProperties?.innerShadow ?: if (innerShadowAlpha > 0f || innerShadowRadius > 0.dp) {
            InnerShadow(
                radius = innerShadowRadius,
                offset = innerShadowOffset,
                color = innerShadowColor,
                alpha = innerShadowAlpha,
            )
        } else {
            null
        }

    /** Returns a copy with updated [LiquidGlassShadowProperties] and synchronized legacy fields. */
    fun withShadowProperties(properties: LiquidGlassShadowProperties): LiquidGlassConfig = copy(
        shadowProperties = properties,
        shadowRadius = properties.radius,
        shadowColor = properties.color.copy(alpha = properties.alpha),
        shadowOffset = properties.offset,
        innerShadowRadius = properties.innerRadius,
        innerShadowOffset = properties.innerOffset,
        innerShadowColor = properties.innerColor,
        innerShadowAlpha = properties.innerAlpha,
    )
}

/**
 * Curated glass presets. Every preset inherits from the Master Tokens
 * and automatically adapts to Light/Dark themes.
 */
object LiquidGlassPresets {

    /**
     * Master source of truth for the "Liquid" look.
     */
    private val MasterSpec = LiquidGlassConfig()

    /**
     * Internal helper to resolve theme-aware tinting.
     */
    @Composable
    private fun resolve(config: LiquidGlassConfig): LiquidGlassConfig = if (isSystemInDarkTheme()) config else config.copy(surfaceTintAlpha = 0f)

    /**
     * Crisp glass tuned for top-bar icon buttons.
     */
    val IconButton: LiquidGlassConfig
        @Composable get() {
            val isDark = isSystemInDarkTheme()
            return MasterSpec.copy(
                shadowRadius = 4.dp,
                surfaceTint = MaterialTheme.colorScheme.surfaceVariant,
                surfaceTintAlpha = if (isDark) LiquidGlassTokens.DarkTintAlpha else LiquidGlassTokens.LightTintAlpha,
            )
        }

    /**
     * The travelling glass bead: [LiquidPebble]'s optics.
     *
     * Named for the pebble rather than for the switch, because the navigation indicator uses
     * this same preset — it is the pebble's material, not a switch's.
     *
     * Reads as a solid glass bead at rest — no lens, no rim — and only comes alive under the
     * pointer: blur sheds, the lens opens, dispersion kicks in and an ambient rim fades in. All
     * of that is press-driven rather than ambient because a travelling control's job is to
     * acknowledge the finger, and one that is already fully dressed at rest spends its only
     * opportunity to respond.
     */
    val Pebble: LiquidGlassConfig
        @Composable get() {
            val isDark = isSystemInDarkTheme()
            return MasterSpec.copy(
                shape = RoundedCornerShape(50),
                blurRadius = 8.dp,
                // Full relief, not the icon button's 50%: the toggle's blur is meant to
                // resolve all the way to clear glass under the finger (8dp -> 0dp).
                pressBlurRelief = 1f,
                lensHeight = 0.dp,
                lensAmount = 0.dp,
                restRefraction = 0f,
                chromaticAberration = true,
                // Deliberate departure from the reference, which omits depthEffect and so
                // renders a thin shell. True thickens the pebble into a solid glass bead and
                // gives the edge real volume. Stated explicitly rather than inherited so a
                // later "cleanup" does not silently re-flatten it.
                depthEffect = true,
                pressLensHeight = 5.dp,
                pressLensAmount = 10.dp,
                useAmbientHighlight = true,
                // Structured rather than the four legacy scalar fields. The legacy
                // `innerShadow` resolver is guarded by `alpha > 0f || radius > 0.dp`, so it
                // happily returns a non-null inner shadow whose alpha is 0 — the exact trap
                // that made this thumb's inner shadow invisible on the first pass. The
                // structured resolver guards on `&&` and is correct.
                shadowProperties = LiquidGlassShadowProperties(
                    radius = 4.dp,
                    color = PaletteInk,
                    alpha = 0.05f,
                    // The library's `Shadow` default offsets by `radius / 6` so a shadow
                    // reads as ambient occlusion rather than a hard drop. Stated as the
                    // ratio rather than the resolved value so the two cannot drift.
                    offset = DpOffset(0.dp, 4.dp / 6),
                    innerRadius = 4.dp,
                    innerColor = PaletteInk,
                    innerAlpha = 1f,
                    innerOffset = DpOffset(0.dp, 4.dp),
                ),
                surfaceTint = MaterialTheme.colorScheme.surfaceVariant,
                surfaceTintAlpha = if (isDark) LiquidGlassTokens.DarkTintAlpha else LiquidGlassTokens.LightTintAlpha,
            )
        }

    /**
     * Dedicated preset for the Search button (collapsed).
     */
    val SearchIconButton: LiquidGlassConfig
        @Composable get() {
            val isDark = isSystemInDarkTheme()
            return MasterSpec.copy(
                shape = CircleShape,
                surfaceTint = MaterialTheme.colorScheme.surfaceVariant,
                surfaceTintAlpha = if (isDark) LiquidGlassTokens.DarkTintAlpha else LiquidGlassTokens.LightTintAlpha,
            ).withShadowProperties(LiquidGlassShadowProperties.Unexpanded)
        }

    /**
     * Dedicated preset for the Profile button (collapsed).
     */
    val ProfileIconButton: LiquidGlassConfig
        @Composable get() {
            val isDark = isSystemInDarkTheme()
            return MasterSpec.copy(
                surfaceTint = MaterialTheme.colorScheme.surfaceVariant,
                surfaceTintAlpha = if (isDark) LiquidGlassTokens.DarkTintAlpha else LiquidGlassTokens.LightTintAlpha,
            ).withShadowProperties(LiquidGlassShadowProperties.Unexpanded)
        }

    /**
     * Dedicated preset for the History button (collapsed).
     */
    val HistoryIconButton: LiquidGlassConfig
        @Composable get() {
            val isDark = isSystemInDarkTheme()
            return MasterSpec.copy(
                shape = CircleShape,
                surfaceTint = MaterialTheme.colorScheme.surfaceVariant,
                surfaceTintAlpha = if (isDark) LiquidGlassTokens.DarkTintAlpha else LiquidGlassTokens.LightTintAlpha,
            ).withShadowProperties(LiquidGlassShadowProperties.Unexpanded)
        }

    /**
     * Theme-aware preset for the expanded Dynamic Island look.
     */
    val DynamicIsland: LiquidGlassConfig
        @Composable get() {
            val isDark = isSystemInDarkTheme()
            return MasterSpec.copy(
                shape = RoundedCornerShape(48.dp),
                blurRadius = 25.dp,
                restRefraction = 1.05f,
                shadowRadius = 12.dp,
                shadowOffset = DpOffset(0.dp, 4.dp),
                surfaceTint = MaterialTheme.colorScheme.surfaceVariant,
                surfaceTintAlpha = if (isDark) LiquidGlassTokens.DarkTintAlpha else LiquidGlassTokens.LightTintAlpha,
            )
        }

    /**
     * Dedicated preset for the Search island (expanded).
     */
    val SearchIsland: LiquidGlassConfig
        @Composable get() {
            val isDark = isSystemInDarkTheme()
            return MasterSpec.copy(
                shape = CircleShape,
                blurRadius = 2.dp,
                restRefraction = 1.05f,
                surfaceTint = MaterialTheme.colorScheme.surfaceVariant,
                surfaceTintAlpha = if (isDark) LiquidGlassTokens.DarkTintAlpha else LiquidGlassTokens.LightTintAlpha,
            ).withShadowProperties(LiquidGlassShadowProperties.Expanded)
        }

    /**
     * Dedicated preset for the Profile island (expanded).
     */
    val ProfileIsland: LiquidGlassConfig
        @Composable get() {
            val isDark = isSystemInDarkTheme()
            return MasterSpec.copy(
                shape = RoundedCornerShape(48.dp),
                blurRadius = 24.dp,
                restRefraction = 1.05f,
                surfaceTint = MaterialTheme.colorScheme.surfaceVariant,
                surfaceTintAlpha = if (isDark) LiquidGlassTokens.DarkTintAlpha else LiquidGlassTokens.LightTintAlpha,
            ).withShadowProperties(LiquidGlassShadowProperties.Expanded)
        }

    /**
     * Theme-aware preset for the floating bottom navigation bar.
     */
    val NavBar: LiquidGlassConfig
        @Composable get() = resolve(
            MasterSpec.copy(
                shadowRadius = LiquidGlassTokens.ExpandedSearchShadowRadius,
                shadowOffset = LiquidGlassTokens.ExpandedSearchShadowOffset,
                shadowColor = LiquidGlassTokens.ExpandedSearchShadowColor,
            ),
        )

    /**
     * Theme-aware preset for cards with a shiny border but no refraction.
     */
    val ShinyCard: LiquidGlassConfig
        @Composable get() = resolve(
            MasterSpec.copy(
                lensHeight = 0.dp,
                lensAmount = 0.dp,
                blurRadius = 0.dp,
                restRefraction = 0f,
            ),
        )

    /**
     * Theme-aware preset for a heavier, more matte look suited to generic panels.
     */
    val Frosted: LiquidGlassConfig
        @Composable get() = resolve(
            MasterSpec.copy(
                blurRadius = 1.dp,
                restRefraction = 1.0f,
            ),
        )

    /**
     * Theme-aware preset for dialogs and cards over a dimmed scene.
     */
    val Dialog: LiquidGlassConfig
        @Composable get() = resolve(
            MasterSpec.copy(
                shape = RoundedCornerShape(48.dp),
                blurRadius = 16.dp,
                restRefraction = 1.0f,
                shadowRadius = 16.dp,
                shadowColor = PaletteInk.copy(alpha = 0.3f),
            ),
        )

    /**
     * Minimalist flat glass with no lens distortion.
     */
    val Flat: LiquidGlassConfig
        @Composable get() = resolve(
            LiquidGlassConfig(
                shape = RoundedCornerShape(48.dp),
                blurRadius = 24.dp,
                lensHeight = 0.dp,
                lensAmount = 0.dp,
                vibrancyEnabled = false,
                chromaticAberration = false,
                depthEffect = false,
                surfaceTint = PaletteMist,
                surfaceTintAlpha = 0.12f,
                useAmbientHighlight = true,
                shadowRadius = 12.dp,
                shadowColor = PaletteInk.copy(alpha = 0.15f),
            ),
        )

    /**
     * Interactive version of the flat glass.
     */
    val FlatInteractive: LiquidGlassConfig
        @Composable get() = resolve(
            LiquidGlassConfig(
                shape = CircleShape,
                blurRadius = 16.dp,
                lensHeight = 0.dp,
                lensAmount = 0.dp,
                vibrancyEnabled = false,
                chromaticAberration = false,
                depthEffect = false,
                surfaceTint = PaletteMist,
                surfaceTintAlpha = 0.15f,
                useAmbientHighlight = true,
                shadowRadius = 8.dp,
                shadowColor = PaletteInk.copy(alpha = 0.2f),
            ),
        )

    /**
     * Dedicated preset for the navigation bottom sheet.
     */
    val Sheet: LiquidGlassConfig
        @Composable get() = resolve(
            MasterSpec.copy(
                glareAngle = LiquidGlassTokens.SheetGlareAngle,
                glareFalloff = LiquidGlassTokens.SheetGlareFalloff,
                glareFactor = LiquidGlassTokens.SheetGlareFactor * 100f,
                darkGlareAngle = LiquidGlassTokens.SheetDarkGlareAngle,
            ),
        )
}
