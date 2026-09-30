package com.dexstudios.dex.core.designsystem.components

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Scale applied to tab content while the travelling indicator is pressed.
 *
 * A *function*, not a value, and that is the whole point: the consumer invokes it inside its
 * `graphicsLayer` block, so the press spring is read in the draw pass. A plain `Float` would be
 * read while the tab bar composes and would recompose every tab on every frame of the press —
 * the exact lag this indirection exists to prevent.
 *
 * Provided by a tab bar and consumed by its tabs, so the content swells with the same press
 * that drives the indicator's own optics. Living in the design system rather than beside the
 * control means a tab bar on either platform publishes the same contract, and a tab written
 * against it does not care which bar hosts it.
 *
 * Defaults to 1f, so a tab rendered outside a bar — a preview, a standalone chip — is simply
 * unscaled rather than broken.
 */
val LocalLiquidTabsScale = staticCompositionLocalOf<() -> Float> { { 1f } }
