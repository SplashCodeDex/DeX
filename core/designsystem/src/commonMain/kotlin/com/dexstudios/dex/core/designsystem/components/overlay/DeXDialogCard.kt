package com.dexstudios.dex.core.designsystem.components.overlay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dexstudios.dex.core.designsystem.components.card.DeXGlareCard
import com.dexstudios.dex.core.designsystem.theme.OverlayPhysics

/** Gap between a dialog title and its body, and between its body and its actions. */
private val DIALOG_BLOCK_GAP = 16.dp

/** Gap between a dialog body and its action row. */
private val DIALOG_ACTION_GAP = 24.dp

/**
 * A dialog for anything that is not a yes/no question: a form, a notice, a list of instructions.
 *
 * [ConfirmationDialog] covers "are you sure?" — two pills, a destructive tint, nothing to type.
 * This covers the other half, and it exists because those dialogs were each rebuilding the same
 * scrim, card, title and action row. Build the body directly in [content]; put trailing actions in
 * [DeXDialogActions], which is where the number-of-actions difference lives.
 *
 * @param titleColor Paints the title in the error colour for failure dialogs.
 * @param widthFraction Fraction of the available width the card claims, capped by [maxWidth].
 *   Phones are narrow enough that a fixed dialog width would either overflow or look lost.
 * @param content The dialog body.
 */
@Composable
fun DeXDialogCard(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    titleStyle: TextStyle = MaterialTheme.typography.headlineSmall,
    cornerRadius: Dp = OverlayPhysics.CORNER_RADIUS_DIALOG,
    maxWidth: Dp = 400.dp,
    widthFraction: Float = 0.9f,
    dismissOnScrimTap: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    DeXDialogHost(
        modifier = modifier,
        dismissOnScrimTap = dismissOnScrimTap,
        onDismiss = onDismiss,
    ) {
        DeXGlareCard(
            shape = RoundedCornerShape(cornerRadius),
            modifier = Modifier
                .fillMaxWidth(widthFraction)
                .widthIn(max = maxWidth),
        ) {
            Column(modifier = Modifier.padding(24.dp)) {
                Text(
                    text = title,
                    style = titleStyle,
                    color = titleColor,
                )
                Spacer(Modifier.height(DIALOG_BLOCK_GAP))
                content()
            }
        }
    }
}

/**
 * The trailing action row of a [DeXDialogCard], aligned to the end.
 *
 * Lives here rather than inlining a `Row` at each call site so the gap above the buttons and their
 * alignment are decided once — a dialog whose dismiss sits flush under its body reads as a
 * different dialog from one with a gap, and nothing about the content should decide that.
 */
@Composable
fun ColumnScope.DeXDialogActions(content: @Composable RowScope.() -> Unit) {
    Spacer(Modifier.height(DIALOG_ACTION_GAP))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        content = content,
    )
}
