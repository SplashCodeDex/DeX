package com.dexstudios.dex.ui.continuity

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dexstudios.dex.R
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonDefaults
import com.dexstudios.dex.core.designsystem.components.overlay.DeXDialogActions
import com.dexstudios.dex.core.designsystem.components.overlay.DeXDialogCard
import com.dexstudios.dex.core.designsystem.icons.DeXIcons
import org.jetbrains.compose.resources.painterResource

/**
 * Mandatory Google Play prominent disclosure dialog displayed BEFORE opening
 * Android Notification Access settings (`Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS`).
 */
@Composable
fun NotificationAccessDisclosureDialog(onContinue: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val continueButtonStyle = remember { DeXButtonDefaults.pill.copy(horizontalPadding = 18.dp) }
    val cancelButtonStyle = remember { DeXButtonDefaults.text }

    DeXDialogCard(
        title = stringResource(R.string.notif_disclosure_title),
        onDismiss = onCancel,
        dismissOnScrimTap = false,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    painter = painterResource(DeXIcons.Notifications),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp),
                )
                Text(
                    text = stringResource(R.string.notif_listener_label),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Text(
                text = stringResource(R.string.notif_disclosure_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        DeXDialogActions {
            DeXButton(
                onClick = onCancel,
                style = cancelButtonStyle,
                containerColor = Color.Transparent,
            ) {
                Text(
                    text = stringResource(R.string.notif_disclosure_cancel),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            DeXButton(
                onClick = onContinue,
                style = continueButtonStyle,
                containerColor = MaterialTheme.colorScheme.primary,
            ) {
                Text(
                    text = stringResource(R.string.notif_disclosure_continue),
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
