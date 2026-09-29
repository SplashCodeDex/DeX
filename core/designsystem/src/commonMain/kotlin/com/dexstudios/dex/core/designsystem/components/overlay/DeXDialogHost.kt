package com.dexstudios.dex.core.designsystem.components.overlay

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.zIndex
import com.dexstudios.dex.core.designsystem.components.glass.LocalBackdrop
import com.dexstudios.dex.core.designsystem.theme.OverlayPhysics
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

/**
 * Full-screen host for a modal surface: a dim scrim that dismisses, and the dialog centred above it.
 *
 * Every dialog in DeX needs the same three layers, and hand-rolling them is how they drift apart —
 * one scrim at 0.4f, another at 0.6f, one that swallows taps on the card and one that does not.
 * This is the single place that decides all of it.
 *
 * The scrim is registered as a [LocalBackdrop] sample, so a dialog that draws glass
 * ([LiquidGlassIconButton], or a card that reads [LocalBackdrop]) refracts the dimmed page
 * underneath rather than painting over it. That is why the scrim is captured in its own
 * [BoxScope.layerBackdrop] sibling rather than drawn into the dialog.
 *
 * @param scrimAlpha Opacity of the dim layer over the page.
 * @param dismissOnScrimTap When false, tapping outside the dialog does nothing. Use for dialogs
 *   that must be answered rather than dismissed.
 * @param onDismiss Invoked by a scrim tap. Taps on the dialog itself never reach here.
 */
@Composable
fun DeXDialogHost(
    modifier: Modifier = Modifier,
    scrimColor: Color = MaterialTheme.colorScheme.scrim,
    scrimAlpha: Float = OverlayPhysics.DIALOG_SCRIM_ALPHA,
    dismissOnScrimTap: Boolean = true,
    onDismiss: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val dialogBackdrop = rememberLayerBackdrop()

    Box(
        modifier = modifier
            .fillMaxSize()
            // Above app chrome, below the system IME overlay.
            .zIndex(OverlayPhysics.DIALOG_Z_INDEX),
    ) {
        // 1. The dim layer, and the backdrop everything above it samples.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(dialogBackdrop),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scrimColor.copy(alpha = scrimAlpha))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = dismissOnScrimTap,
                        onClick = onDismiss,
                    ),
            )
        }

        // 2. The dialog, centred, lifted clear of the keyboard.
        CompositionLocalProvider(LocalBackdrop provides dialogBackdrop) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding(),
                contentAlignment = Alignment.Center,
            ) {
                // Consume taps so pressing the dialog body is not a dismissal.
                Box(
                    modifier = Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
                ) {
                    content()
                }
            }
        }
    }
}
