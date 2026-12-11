package com.dexstudios.dex.ui.main

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dexstudios.dex.R
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonDefaults
import com.dexstudios.dex.core.designsystem.icons.DeXIcons
import com.dexstudios.dex.core.designsystem.theme.applePalette
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.media.ActiveAndroidPlayOnPhone
import com.dexstudios.dex.network.TcpDownloadService
import com.dexstudios.dex.notifications.DeXNotificationListenerService
import com.dexstudios.dex.ui.components.NetworkErrorDialog
import com.dexstudios.dex.ui.continuity.ClipboardHubHomeCard
import com.dexstudios.dex.ui.continuity.NowPlayingHomeCard
import com.dexstudios.dex.ui.continuity.OfflineQueueHomeCard
import org.jetbrains.compose.resources.painterResource
import org.koin.androidx.compose.koinViewModel

@Composable
fun MainScreen(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    onOpenClipboardHub: () -> Unit = {},
    onOpenConnectionDoctor: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenNotificationDisclosure: () -> Unit = {},
    onOpenTimeline: () -> Unit = {},
    onOpenPlayOnPhone: (ActiveAndroidPlayOnPhone) -> Unit = {},
    viewModel: MainScreenViewModel = koinViewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val discoveredDevices = (uiState as? MainScreenUiState.Success)?.data.orEmpty()
    val uploadState by viewModel.clientEngine.uploadState.collectAsStateWithLifecycle()
    val downloadState by TcpDownloadService.downloadState.collectAsStateWithLifecycle()

    val entitlement by viewModel.entitlement.collectAsStateWithLifecycle()
    val clipboardItems by viewModel.clipboardItems.collectAsStateWithLifecycle()
    val isIncognito by viewModel.clipboardIncognito.collectAsStateWithLifecycle()
    val queueItems by viewModel.offlineQueueItems.collectAsStateWithLifecycle()
    val remoteMediaStates by viewModel.remoteMediaStates.collectAsStateWithLifecycle()
    val localMediaState by viewModel.localMediaState.collectAsStateWithLifecycle()
    val activePlayOnPhone by viewModel.activePlayOnPhone.collectAsStateWithLifecycle()
    val peerBatteries by viewModel.peerBatteries.collectAsStateWithLifecycle()
    val remoteHoldState by viewModel.remoteNotificationHoldState.collectAsStateWithLifecycle()

    var resumeRefresh by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeRefresh++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val hasNotificationAccess = remember(resumeRefresh) {
        DeXNotificationListenerService.isNotificationAccessEnabled(context)
    }

    LaunchedEffect(hasNotificationAccess) {
        if (hasNotificationAccess) {
            viewModel.phoneMediaSessionController?.refreshAfterPermissionGrant()
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ -> }

    LaunchedEffect(Unit) {
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    val isPro = entitlement.tier == EntitlementTier.PRO
    val canUseWanRelay = viewModel.canUseWanRelay()
    val isSessionTrusted by viewModel.isSessionTrustedState.collectAsStateWithLifecycle()
    val rawConnectedAlias by viewModel.connectedPeerAliasState.collectAsStateWithLifecycle()
    val connectedAlias = rawConnectedAlias?.takeIf { it.isNotBlank() }
    val isConnected = isSessionTrusted && connectedAlias != null
    val palette = applePalette()

    val compactBtn = remember { DeXButtonDefaults.compact }
    val chipBtn = remember { DeXButtonDefaults.chip }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(bottom = contentPadding.calculateBottomPadding())
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Top Continuity Status Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "DeX",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = if (isPro) "PRO" else "FREE",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (isPro) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (isPro) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                                    },
                                )
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isConnected) {
                                        palette.green.resolve(true)
                                    } else if (discoveredDevices.isNotEmpty()) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        palette.orange.resolve(true)
                                    },
                                ),
                        )
                        Text(
                            text = when {
                                isConnected -> "Connected • $connectedAlias"
                                discoveredDevices.isNotEmpty() -> "${discoveredDevices.size} device(s) on LAN"
                                else -> "Searching local network"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                DeXButton(
                    onClick = onOpenConnectionDoctor,
                    style = compactBtn,
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
                ) {
                    Icon(
                        painter = painterResource(DeXIcons.Wifi),
                        contentDescription = stringResource(R.string.connection_doctor_title),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Doctor",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                DeXButton(
                    onClick = onOpenSettings,
                    style = compactBtn,
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
                ) {
                    Icon(
                        painter = painterResource(DeXIcons.Settings),
                        contentDescription = "Continuity Settings",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Settings",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            // Live Peer Battery & Walk-Away Notification Hold Status Pills
            val batteryEntries = peerBatteries.values.filter { it.hasBattery && it.batteryPct != null }
            if (batteryEntries.isNotEmpty() || remoteHoldState?.held == true) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    batteryEntries.forEach { reading ->
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                painter = painterResource(if (reading.isCharging) DeXIcons.BatteryCharging else DeXIcons.BatteryFull),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "${reading.deviceAlias} • ${reading.batteryPct}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    if (remoteHoldState?.held == true) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.orange.resolve(true).copy(alpha = 0.14f))
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                painter = painterResource(DeXIcons.Notifications),
                                contentDescription = null,
                                tint = palette.orange.resolve(true),
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "PC alerts paused while away",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.orange.resolve(true),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            // Quick Navigation Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DeXButton(
                    onClick = onOpenTimeline,
                    style = chipBtn,
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                ) {
                    Icon(
                        painter = painterResource(DeXIcons.History),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = stringResource(R.string.history_title),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                DeXButton(
                    onClick = onOpenClipboardHub,
                    style = chipBtn,
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                ) {
                    Icon(
                        painter = painterResource(DeXIcons.Clipboard),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "Clipboard (${clipboardItems.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                if (!hasNotificationAccess) {
                    DeXButton(
                        onClick = onOpenNotificationDisclosure,
                        style = chipBtn,
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    ) {
                        Icon(
                            painter = painterResource(DeXIcons.Notifications),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "Allow Notifications",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            // 1. Two-Way Now Playing + Play on Phone Card
            NowPlayingHomeCard(
                remoteMediaStates = remoteMediaStates,
                localMediaState = localMediaState,
                activePlayOnPhone = activePlayOnPhone,
                peerAliasLookup = { fp -> viewModel.peerAliasFor(fp, discoveredDevices) },
                hasNotificationAccess = hasNotificationAccess,
                onSendRemoteCommand = { fp, cmd -> viewModel.sendRemoteMediaCommand(fp, cmd) },
                onLocalCommand = { cmd -> viewModel.sendLocalMediaCommand(cmd) },
                onOpenPlayOnPhone = onOpenPlayOnPhone,
                onDismissPlayOnPhone = { viewModel.stopPlayOnPhone() },
                onEnableNotificationAccess = onOpenNotificationDisclosure,
            )

            // 2. Offline Send Queue ("Waiting to send") Card
            OfflineQueueHomeCard(
                items = queueItems,
                peerAliasLookup = { fp -> viewModel.peerAliasFor(fp, discoveredDevices) },
                isWanProAllowed = canUseWanRelay,
                onCancelItem = { queueId -> viewModel.cancelOfflineQueueItem(queueId) },
                onCancelAll = { viewModel.cancelAllOfflineQueueItems() },
            )

            // 3. Clipboard Hub Preview Card (with Smart Context Chips & Incognito)
            ClipboardHubHomeCard(
                items = clipboardItems,
                isIncognito = isIncognito,
                onToggleIncognito = { enabled -> viewModel.toggleClipboardIncognito(enabled) },
                onCopyClip = { clip ->
                    if (viewModel.copyClipToDeviceClipboard(context, clip)) {
                        Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "Image clip stored in Hub", Toast.LENGTH_SHORT).show()
                    }
                },
                onChipClick = { chip ->
                    if (!viewModel.launchSmartChip(chip)) {
                        Toast.makeText(context, "Unable to open ${chip.label}", Toast.LENGTH_SHORT).show()
                    }
                },
                onOpenHub = onOpenClipboardHub,
            )

            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    if (uploadState.error != null) {
        NetworkErrorDialog(
            error = stringResource(R.string.upload_failed, humanizeTransferError(uploadState.error ?: "")),
            onDismiss = { viewModel.clientEngine.resetUploadState() },
        )
    }

    if (downloadState.error != null) {
        NetworkErrorDialog(
            error = stringResource(R.string.download_failed, humanizeTransferError(downloadState.error ?: "")),
            onDismiss = { TcpDownloadService.resetDownloadState() },
        )
    }
}

private fun humanizeTransferError(raw: String): String = when {
    raw.contains("certificate changed", ignoreCase = true) -> raw

    raw.contains("HTTP 404", ignoreCase = true) ||
        raw.contains("HTTP 403", ignoreCase = true) ||
        raw.contains("HTTP 410", ignoreCase = true) -> "Transfer link expired"

    raw.contains("no connection to PC", ignoreCase = true) ||
        raw.contains("ConnectException", ignoreCase = true) ||
        raw.contains("SocketTimeoutException", ignoreCase = true) ||
        raw.contains("Failed to connect", ignoreCase = true) ||
        raw.contains("QUIC", ignoreCase = true) -> "Cannot connect to device"

    raw.contains("Cannot write to Downloads/DeX", ignoreCase = true) -> "Permission error on storage"

    raw.contains("cancelled", ignoreCase = true) -> "Transfer cancelled"

    raw.contains("Upload failed for all files", ignoreCase = true) -> "Upload failed"

    else -> raw
}
