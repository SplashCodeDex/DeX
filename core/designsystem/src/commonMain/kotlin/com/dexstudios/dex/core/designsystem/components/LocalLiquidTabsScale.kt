package com.dexstudios.dex.core.designsystem.components

import androidx.compose.runtime.compositionLocalOf

/**
 * Scale applied to tab content while the travelling indicator is pressed.
 *
 * Provided by a tab bar and consumed by its tabs, so the content swells with the same press
 * that drives the indicator's own optics. Living in the design system rather than beside the
 * control means a tab bar on either platform publishes the same contract, and a tab written
 * against it does not care which bar hosts it.
 *
 * Defaults to 1f, so a tab rendered outside a bar — a preview, a standalone chip — is simply
 * unscaled rather than broken.
 */
val LocalLiquidTabsScale = compositionLocalOf { 1f }
