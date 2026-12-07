package com.dexstudios.dex.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dexstudios.dex.R
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonDefaults
import com.dexstudios.dex.core.designsystem.components.card.DeXGlareCard
import com.dexstudios.dex.core.designsystem.icons.DeXIcons
import com.dexstudios.dex.core.designsystem.theme.spatialMenuEnter
import com.dexstudios.dex.core.designsystem.theme.spatialMenuExit
import com.dexstudios.dex.core.network.DiscoveredDevice
import com.kyant.backdrop.Backdrop
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

@Composable
fun ConnectionOptionsDialog(device: DiscoveredDevice, backdrop: Backdrop, onPinCode: () -> Unit, onQrCode: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val transitionState = remember { MutableTransitionState(false) }
    var hasOpened by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { transitionState.targetState = true }

    fun dismiss() {
        transitionState.targetState = false
    }

    LaunchedEffect(transitionState.targetState) {
        if (transitionState.targetState) hasOpened = true
    }

    LaunchedEffect(transitionState.currentState, transitionState.isIdle) {
        if (hasOpened && transitionState.isIdle && !transitionState.targetState) onDismiss()
    }

    AnimatedVisibility(
        visibleState = transitionState,
        enter = spatialMenuEnter(),
        exit = spatialMenuExit(),
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.4f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = ::dismiss,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                DeXGlareCard(
                    shape = RoundedCornerShape(48.dp),
                    modifier = Modifier
                        .widthIn(max = 340.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ),
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            painter = painterResource(DeXIcons.Devices),
                            contentDescription = null,
                            modifier = Modifier.size(40.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        Text(
                            text = stringResource(R.string.connect_device_title, device.info.alias),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                        )

                        Spacer(modifier = Modifier.height(32.dp))

                        ConnectionOptionItem(
                            icon = DeXIcons.Pin,
                            label = stringResource(R.string.connect_option_pin),
                            onClick = {
                                onPinCode()
                                dismiss()
                            },
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        ConnectionOptionItem(
                            icon = DeXIcons.QrCodeScanner,
                            label = stringResource(R.string.connect_option_qr),
                            onClick = {
                                onQrCode()
                                dismiss()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionOptionItem(icon: DrawableResource, label: String, onClick: () -> Unit) {
    val optionStyle = remember { DeXButtonDefaults.pill.copy(shape = RoundedCornerShape(20.dp)) }
    DeXButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(64.dp),
        style = optionStyle,
        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(modifier = Modifier.width(16.dp))
            Text(
                text = label,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
