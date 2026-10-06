package com.dexstudios.dex.core.designsystem.components.overlay

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter

/**
 * A ready-to-call confirmation dialog: [DeXDialogHost] wrapping the shared [ConfirmationPopup].
 *
 * This is the shape almost every "are you sure?" in the product wants, so it is a single call
 * rather than each screen re-assembling a scrim, a card and two pills. Use the bare
 * [ConfirmationPopup] directly only when a dialog has to live inside a host this one does not
 * provide — a non-dismissible dialog, or one with a custom scrim opacity.
 *
 * @param isDestructive Paints the confirm pill in the error colour. Set this for anything that
 *   deletes or discards; leaving it off on a destructive action is the mistake worth preventing.
 * @param onCancel Invoked by the cancel pill, by a scrim tap, and by the system back gesture.
 */
@Composable
fun ConfirmationDialog(
    title: String,
    message: String,
    confirmButtonText: String,
    modifier: Modifier = Modifier,
    cancelButtonText: String = "Cancel",
    isDestructive: Boolean = false,
    isLoading: Boolean = false,
    dismissOnScrimTap: Boolean = true,
    iconPainter: Painter? = null,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    DeXDialogHost(
        modifier = modifier,
        dismissOnScrimTap = dismissOnScrimTap,
        onDismiss = onCancel,
    ) {
        ConfirmationPopup(
            title = title,
            message = message,
            iconPainter = iconPainter,
            confirmButtonText = confirmButtonText,
            cancelButtonText = cancelButtonText,
            isDestructive = isDestructive,
            isLoading = isLoading,
            onConfirm = onConfirm,
            onCancel = onCancel,
        )
    }
}
