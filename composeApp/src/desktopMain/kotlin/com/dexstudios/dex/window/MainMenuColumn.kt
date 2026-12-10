package com.dexstudios.dex.window

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import co.touchlab.kermit.Logger
import com.dexstudios.dex.auth.AuthState
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonDefaults
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonShadow
import com.dexstudios.dex.core.designsystem.components.overlay.ToastVariant
import com.dexstudios.dex.core.designsystem.icons.DeXIcons
import com.dexstudios.dex.core.domain.handoff.HandoffParseResult
import com.dexstudios.dex.core.domain.handoff.HandoffParser
import com.dexstudios.dex.core.network.ClientEngine
import com.dexstudios.dex.core.network.DeviceConfig
import com.dexstudios.dex.core.network.DiscoveredDevice
import com.dexstudios.dex.core.network.DiscoveryEngine
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.network.services.HandoffSendResult
import com.dexstudios.dex.core.network.services.HandoffService
import com.dexstudios.dex.core.network.services.NotificationMirrorService
import com.dexstudios.dex.overlay.OverlayManager
import com.dexstudios.dex.platform.DesktopClipboardBridge
import com.dexstudios.dex.window.components.BottomDockPanel
import com.dexstudios.dex.window.components.ConnectedDeviceType
import com.dexstudios.dex.window.components.ConnectionDoctorDialog
import com.dexstudios.dex.window.components.DeviceItemUiModel
import com.dexstudios.dex.window.components.DeviceListPanel
import com.dexstudios.dex.window.components.LocalExternalDragState
import com.dexstudios.dex.window.components.NowPlayingCard
import com.dexstudios.dex.window.components.OfflineQueueBar
import com.dexstudios.dex.window.components.TopActionsPanel
import com.dexstudios.dex.window.components.resolveDeviceCategory
import com.dexstudios.dex.window.kinematics.DockCardAnimations
import com.dexstudios.dex.window.kinematics.DockCardPhysics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.koin.compose.koinInject
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun MainMenuColumn(
    controller: DockedWindowStateController,
    onExpandFileExplorer: () -> Unit,
    onExpandSettings: () -> Unit,
    onContract: () -> Unit,
    onPairDevice: (DiscoveredDevice) -> Unit,
    onExitEngine: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    discoveryEngine: DiscoveryEngine = koinInject(),
    deviceConfig: DeviceConfig = koinInject(),
    clientEngine: ClientEngine = koinInject(),
    fileSender: com.dexstudios.dex.desktop.transfer.DesktopFileSendService = koinInject(),
    overlayManager: OverlayManager = koinInject(),
    clipboardHubService: ClipboardHubService = koinInject(),
    notificationMirrorService: NotificationMirrorService = koinInject(),
    handoffService: HandoffService = koinInject(),
    clipboardBridge: DesktopClipboardBridge = koinInject(),
) {
    val coroutineScope = rememberCoroutineScope()
    val devicesMap by discoveryEngine.devices.collectAsState()
    val pairedFingerprints by AuthState.pairedFingerprints.collectAsState()
    val isUploading by remember(clientEngine) {
        clientEngine.uploadState
            .map { it.isUploading }
            .distinctUntilChanged()
    }.collectAsState(initial = false)
    val isClipboardSyncEnabled by deviceConfig.clipboardSyncEnabledFlow.collectAsState()
    val isDndActive by deviceConfig.dndEnabledFlow.collectAsState()
    val clipboardItems by clipboardHubService.items.collectAsState()
    val activeNotifications by notificationMirrorService.activeNotifications.collectAsState()

    // Pinned default send destination
    val preferredTargetFp by fileSender.preferredTargetFlow.collectAsState()

    var isMirroringActive by remember { mutableStateOf(false) }
    var mirrorTargetAlias by remember { mutableStateOf<String?>(null) }
    var showConnectionDoctor by remember { mutableStateOf(false) }
    var handoffTargetDevice by remember { mutableStateOf<DeviceItemUiModel?>(null) }
    var handoffUrlDraft by remember { mutableStateOf("") }

    DisposableEffect(showConnectionDoctor, handoffTargetDevice != null) {
        val open = showConnectionDoctor || handoffTargetDevice != null
        if (open) {
            controller.isModalDialogOpen = true
        }
        onDispose {
            if (open) {
                controller.isModalDialogOpen = false
            }
        }
    }

    var isContentVisible by remember { mutableStateOf(false) }

    LaunchedEffect(controller.isVisible) {
        if (controller.isVisible) {
            delay(80)
            isContentVisible = true
        } else {
            isContentVisible = false
        }
    }

    val isMacOS = com.dexstudios.dex.platform.DesktopEnvironment.isMacOS

    val menuTranslateY by animateDpAsState(
        targetValue = if (controller.isVisible) {
            0.dp
        } else if (isMacOS) {
            (-20).dp
        } else {
            20.dp
        },
        animationSpec = if (controller.isVisible) DockCardAnimations.PopInMenuTranslateYSpec else DockCardAnimations.HideEaseDp,
        label = "menuTranslateY",
    )

    val contentTranslateY by animateDpAsState(
        targetValue = if (isContentVisible) {
            0.dp
        } else if (isMacOS) {
            (-35).dp
        } else {
            35.dp
        },
        animationSpec = if (isContentVisible) DockCardAnimations.PopInMenuContentTranslateYSpec else DockCardAnimations.HideEaseDp,
        label = "contentTranslateY",
    )

    val contentAlpha by animateFloatAsState(
        targetValue = if (isContentVisible) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (isContentVisible) DockCardAnimations.CONTENT_REVEAL_MS else DockCardAnimations.CONTENT_COLLAPSE_MS,
        ),
        label = "contentAlpha",
    )

    // Partition discovered devices vs paired devices (including offline paired devices for queue parity)
    val (discoveredList, pairedList) = remember(devicesMap, pairedFingerprints) {
        val discovered = mutableListOf<DeviceItemUiModel>()
        val paired = mutableListOf<DeviceItemUiModel>()
        val onlinePairedFps = HashSet<String>()

        devicesMap.values.forEach { device ->
            val fp = device.info.fingerprint
            val isPaired = pairedFingerprints.contains(fp)
            val uiModel = DeviceItemUiModel(
                id = fp.ifBlank { device.ip },
                alias = device.info.alias.ifBlank { device.info.deviceModel.ifBlank { "DeX Device" } },
                modelText = device.info.deviceModel,
                ip = device.ip,
                fingerprint = fp,
                isPaired = isPaired,
                isOnline = true,
                batteryPercent = device.info.battery,
                isCharging = device.info.isCharging ?: false,
                wifiBand = device.info.wifiBand ?: device.info.wifiSsid,
                deviceType = device.info.deviceType,
                rawDevice = device,
            )
            if (isPaired) {
                onlinePairedFps.add(fp)
                paired.add(uiModel)
            } else {
                discovered.add(uiModel)
            }
        }

        pairedFingerprints.sorted().forEach { fp ->
            if (fp.isNotBlank() && fp !in onlinePairedFps) {
                paired.add(
                    DeviceItemUiModel(
                        id = fp,
                        alias = "Paired Device (${fp.take(6)})",
                        modelText = "Offline — drops queue automatically",
                        ip = "",
                        fingerprint = fp,
                        isPaired = true,
                        isOnline = false,
                        deviceType = "",
                        rawDevice = null,
                    ),
                )
            }
        }

        Pair(discovered, paired)
    }

    val devices = remember(devicesMap) { devicesMap.values.toList() }

    // Dedicated Live View-Only Screen Mirroring Window (Phase 8, guarded by PausedFeatures)
    if (isMirroringActive && !com.dexstudios.dex.core.network.PausedFeatures.isPaused(com.dexstudios.dex.core.network.PausedFeatures.SCREEN_MIRROR)) {
        val activeDeviceName = mirrorTargetAlias
            ?: devices.firstOrNull { !it.info.deviceType.equals("desktop", ignoreCase = true) }?.info?.alias
            ?: devices.firstOrNull()?.info?.alias
            ?: "Connected Phone"
        MirrorWindow(
            peerName = activeDeviceName,
            onClose = {
                isMirroringActive = false
                mirrorTargetAlias = null
            },
        )
    }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .padding(horizontal = 8.dp, vertical = 12.dp)
            .graphicsLayer {
                translationY = menuTranslateY.toPx()
            },
    ) {
        // Top Actions Panel with DragPillHandle & Tactile QuickActionBar
        Box(
            modifier = Modifier.graphicsLayer {
                translationY = contentTranslateY.toPx()
                alpha = contentAlpha
            },
        ) {
            TopActionsPanel(
                controller = controller,
                isDndActive = isDndActive,
                onToggleDnd = { deviceConfig.dndEnabled = !isDndActive },
                isMirroringActive = isMirroringActive,
                onToggleMirror = {
                    if (com.dexstudios.dex.core.network.PausedFeatures.isPaused(com.dexstudios.dex.core.network.PausedFeatures.SCREEN_MIRROR)) {
                        Logger.i(com.dexstudios.dex.core.network.PausedFeatures.pauseNotice(com.dexstudios.dex.core.network.PausedFeatures.SCREEN_MIRROR))
                    } else {
                        mirrorTargetAlias = null
                        isMirroringActive = !isMirroringActive
                    }
                },
                isTransfersActive = controller.expandedPanel == ExpandedPanel.FileExplorer,
                onToggleTransfers = {
                    if (controller.expandedPanel == ExpandedPanel.FileExplorer) {
                        controller.collapsePanel()
                    } else {
                        controller.expandPanel(ExpandedPanel.FileExplorer)
                    }
                },
                isClipboardActive = isClipboardSyncEnabled,
                onToggleClipboard = {
                    deviceConfig.clipboardSyncEnabled = !deviceConfig.clipboardSyncEnabled
                },
                clipboardBadgeCount = clipboardItems.size.coerceAtMost(99),
            )
        }

        // Continuity Drawer Strip: 1-click reachability to Clipboard Hub, Photos, Notifications & Connection Doctor
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .graphicsLayer {
                    translationY = contentTranslateY.toPx()
                    alpha = contentAlpha
                },
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DockContinuityChip(
                label = "Clips",
                icon = DeXIcons.Clipboard,
                badgeCount = clipboardItems.size.coerceAtMost(99),
                selected = controller.expandedPanel == ExpandedPanel.ClipboardHub,
                onClick = { controller.togglePanel(ExpandedPanel.ClipboardHub) },
                modifier = Modifier.weight(1f),
            )
            DockContinuityChip(
                label = "Photos",
                icon = DeXIcons.PhotoCamera,
                badgeCount = 0,
                selected = controller.expandedPanel == ExpandedPanel.Photos,
                onClick = { controller.togglePanel(ExpandedPanel.Photos) },
                modifier = Modifier.weight(1f),
            )
            DockContinuityChip(
                label = "Alerts",
                icon = DeXIcons.Notifications,
                badgeCount = activeNotifications.size.coerceAtMost(99),
                selected = controller.expandedPanel == ExpandedPanel.Notifications,
                onClick = { controller.togglePanel(ExpandedPanel.Notifications) },
                modifier = Modifier.weight(1f),
            )
            DockContinuityChip(
                label = "Doctor",
                icon = DeXIcons.Wifi,
                badgeCount = 0,
                selected = showConnectionDoctor,
                onClick = { showConnectionDoctor = true },
                modifier = Modifier.weight(1f),
            )
        }

        val externalDragState = LocalExternalDragState.current

        val deviceDropTarget = remember(pairedList, discoveredList, pairedFingerprints, preferredTargetFp) {
            object : DragAndDropTarget {
                override fun onStarted(event: DragAndDropEvent) {
                    externalDragState.isExternalDragActive = true
                }

                override fun onEntered(event: DragAndDropEvent) {
                    externalDragState.isDeviceSectionHovered = true
                }

                override fun onExited(event: DragAndDropEvent) {
                    externalDragState.isDeviceSectionHovered = false
                }

                override fun onEnded(event: DragAndDropEvent) {
                    externalDragState.isExternalDragActive = false
                    externalDragState.isDeviceSectionHovered = false
                }

                override fun onDrop(event: DragAndDropEvent): Boolean {
                    externalDragState.isExternalDragActive = false
                    externalDragState.isDeviceSectionHovered = false
                    val transferable = event.awtTransferable
                    if (transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                        @Suppress("UNCHECKED_CAST")
                        val files = (transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<java.io.File>).orEmpty()
                        if (files.isNotEmpty()) {
                            val onlineTarget = (pairedList + discoveredList).firstOrNull { it.isOnline }
                            val resolvedTargetFp = onlineTarget?.fingerprint?.takeIf { it.isNotBlank() }
                                ?: preferredTargetFp?.takeIf { it.isNotBlank() }
                                ?: pairedFingerprints.firstOrNull { it.isNotBlank() }
                            if (resolvedTargetFp != null) {
                                coroutineScope.launch(Dispatchers.IO) {
                                    fileSender.sendFiles(files, resolvedTargetFp)
                                }
                                return true
                            } else {
                                overlayManager.showToast(
                                    message = "Pair a device first to send files",
                                    variant = ToastVariant.Warning,
                                )
                                return false
                            }
                        }
                    }
                    return false
                }
            }
        }

        val isDropZoneHovered = externalDragState.isDeviceSectionHovered
        val dropZoneScale by animateFloatAsState(
            targetValue = if (isDropZoneHovered) 1.03f else 1.0f,
            animationSpec = tween(durationMillis = 200, easing = DockCardPhysics.HoverEase),
            label = "deviceDropZoneScale",
        )
        val dropZoneBorderColor by animateColorAsState(
            targetValue = if (isDropZoneHovered) MaterialTheme.colorScheme.primary else Color.Transparent,
            animationSpec = tween(200),
            label = "deviceDropZoneBorder",
        )

        // Device List - occupies flexible viewport
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxSize()
                .graphicsLayer {
                    translationY = contentTranslateY.toPx()
                    alpha = contentAlpha
                    scaleX = dropZoneScale
                    scaleY = dropZoneScale
                }
                .border(
                    width = if (isDropZoneHovered) 1.5.dp else 0.dp,
                    color = dropZoneBorderColor,
                    shape = RoundedCornerShape(16.dp),
                )
                .clip(RoundedCornerShape(16.dp))
                .dragAndDropTarget(
                    shouldStartDragAndDrop = { event ->
                        event.awtTransferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)
                    },
                    target = deviceDropTarget,
                ),
        ) {
            DeviceListPanel(
                discoveredDevices = discoveredList,
                pairedDevices = pairedList,
                isPanelVisible = controller.isVisible,
                onPairDevice = { item ->
                    val selectedDevice = item.rawDevice ?: devices.find { it.info.fingerprint == item.fingerprint }
                    selectedDevice?.let { onPairDevice(it) }
                },
                onViewDeviceStatus = { item ->
                    controller.selectedDeviceFingerprint = item?.fingerprint
                    val category = resolveDeviceCategory(item?.rawDevice, item?.alias.orEmpty())
                    val panel = when (category) {
                        ConnectedDeviceType.Tablet -> ExpandedPanel.DeviceStatusTablet
                        ConnectedDeviceType.Watch -> ExpandedPanel.DeviceStatusWatch
                        ConnectedDeviceType.Laptop -> ExpandedPanel.DeviceStatusLaptop
                        ConnectedDeviceType.Phone -> ExpandedPanel.DeviceStatus
                    }
                    controller.expandPanel(panel)
                },
                onSendFile = { item ->
                    // Pin this device as the default drop target, then send picked files
                    // explicitly to it (auto-queues into OfflineQueueBar if device is offline).
                    coroutineScope.launch(Dispatchers.IO) {
                        fileSender.setPreferredTarget(item.fingerprint)
                        val picked = kotlinx.coroutines.withContext(Dispatchers.IO) {
                            runCatching {
                                controller.isModalDialogOpen = true
                                try {
                                    val holder = arrayOfNulls<List<java.io.File>>(1)
                                    java.awt.EventQueue.invokeAndWait {
                                        val dialog = java.awt.FileDialog(null as java.awt.Frame?, "Send files to ${item.alias}", java.awt.FileDialog.LOAD)
                                        dialog.isMultipleMode = true
                                        dialog.isVisible = true
                                        holder[0] = dialog.files.toList()
                                    }
                                    holder[0].orEmpty()
                                } finally {
                                    controller.isModalDialogOpen = false
                                }
                            }.getOrDefault(emptyList())
                        }
                        if (picked.isNotEmpty()) {
                            fileSender.sendFiles(picked, item.fingerprint)
                        }
                    }
                },
                onSendClipboard = { item ->
                    coroutineScope.launch(Dispatchers.IO) {
                        try {
                            val capture = clipboardBridge.readCurrentClipboard()
                            val text = capture?.text ?: run {
                                val clipboard = Toolkit.getDefaultToolkit().systemClipboard
                                clipboard.getData(DataFlavor.stringFlavor) as? String
                            }
                            if (text.isNullOrBlank()) {
                                overlayManager.showToast(
                                    message = "Clipboard is empty or not text",
                                    variant = ToastVariant.Info,
                                )
                                return@launch
                            }
                            val device = item.rawDevice
                            if (device != null && item.isOnline && device.ip.isNotBlank()) {
                                val ok = clientEngine.sendClipboard(
                                    ip = item.ip,
                                    port = device.info.port,
                                    text = text,
                                    targetFingerprint = device.info.fingerprint,
                                    targetIdentityHash = device.info.identityHash,
                                    targetGoogleSub = device.info.googleSub,
                                )
                                if (ok) {
                                    overlayManager.showToast("Sent clipboard to ${item.alias}", ToastVariant.Success)
                                } else {
                                    clipboardHubService.onLocalTextCopied(
                                        text = text,
                                        sourceApp = capture?.sourceApp,
                                        isSensitive = capture?.isSensitive == true,
                                        targetFingerprint = item.fingerprint,
                                    )
                                }
                            } else {
                                clipboardHubService.onLocalTextCopied(
                                    text = text,
                                    sourceApp = capture?.sourceApp,
                                    isSensitive = capture?.isSensitive == true,
                                    targetFingerprint = item.fingerprint,
                                )
                                overlayManager.showToast("Queued clipboard for ${item.alias}", ToastVariant.Info)
                            }
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                    }
                },
                onSendHandoff = { item ->
                    val prefill = runCatching {
                        val text = clipboardBridge.readCurrentClipboard()?.text?.trim().orEmpty()
                        if (text.isNotEmpty() && HandoffParser.parse(text) is HandoffParseResult.Valid) text else ""
                    }.getOrDefault("")
                    handoffUrlDraft = prefill
                    handoffTargetDevice = item
                },
                onBrowsePhotos = {
                    controller.expandPanel(ExpandedPanel.Photos)
                },
                onMirrorScreen = { item ->
                    if (!com.dexstudios.dex.core.network.PausedFeatures.isPaused(com.dexstudios.dex.core.network.PausedFeatures.SCREEN_MIRROR)) {
                        mirrorTargetAlias = item.alias
                        isMirroringActive = !isMirroringActive
                    }
                },
                onConnectAdb = { item ->
                    val targetIp = item.ip.ifBlank { "127.0.0.1" }
                    coroutineScope.launch(Dispatchers.IO) {
                        com.dexstudios.dex.desktop.AdbManager.connect(targetIp)
                    }
                },
                onDisconnectAdb = { item ->
                    val targetIp = item.ip.ifBlank { "127.0.0.1" }
                    coroutineScope.launch(Dispatchers.IO) {
                        com.dexstudios.dex.desktop.AdbManager.disconnect(targetIp)
                    }
                },
                onCopyIp = { ip ->
                    try {
                        Toolkit.getDefaultToolkit().systemClipboard.setContents(
                            StringSelection(ip),
                            null,
                        )
                    } catch (_: Exception) {}
                },
                onForgetDevice = { item ->
                    coroutineScope.launch(Dispatchers.IO) {
                        com.dexstudios.dex.core.network.services.TrustRevocationService.revokeDevice(
                            fingerprint = item.fingerprint,
                            deviceConfig = deviceConfig,
                        )
                        Logger.i("Forgot device ${item.fingerprint}; trust revoked")
                    }
                },
                onRunConnectionDoctor = { showConnectionDoctor = true },
            )
        }

        // Compact Offline Send Queue ("Waiting to send") & Now Playing continuity cards
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    translationY = contentTranslateY.toPx()
                    alpha = contentAlpha
                },
        ) {
            OfflineQueueBar()
            NowPlayingCard()
        }

        // Bottom Dock Panel (Profile avatar -> Settings, 2-stage Exit Engine)
        Box(
            modifier = Modifier.graphicsLayer {
                translationY = contentTranslateY.toPx()
                alpha = contentAlpha
            },
        ) {
            BottomDockPanel(
                onProfileClick = {
                    if (controller.expandedPanel == ExpandedPanel.Settings) {
                        controller.collapsePanel()
                    } else {
                        controller.expandPanel(ExpandedPanel.Settings)
                    }
                },
                onExitEngine = onExitEngine,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                hasActiveTransfers = isUploading,
                isMirroringActive = isMirroringActive,
                isPanelVisible = controller.isVisible,
            )
        }
    }

    if (showConnectionDoctor) {
        ConnectionDoctorDialog(
            onDismiss = { showConnectionDoctor = false },
            discoveryEngine = discoveryEngine,
        )
    }

    val targetForHandoff = handoffTargetDevice
    if (targetForHandoff != null) {
        AlertDialog(
            onDismissRequest = { handoffTargetDevice = null },
            title = { Text("Send Link / Handoff to ${targetForHandoff.alias}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Paste a webpage URL, street address, or YouTube/Vimeo link (timestamps preserved). Only safe http, https, and geo links are allowed.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        BasicTextField(
                            value = handoffUrlDraft,
                            onValueChange = { handoffUrlDraft = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 12.sp,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.fillMaxWidth(),
                            decorationBox = { inner ->
                                if (handoffUrlDraft.isEmpty()) {
                                    Text(
                                        text = "https://youtu.be/... or 1600 Amphitheatre Pkwy",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                    )
                                }
                                inner()
                            },
                        )
                    }
                }
            },
            confirmButton = {
                DeXButton(
                    onClick = {
                        val raw = handoffUrlDraft.trim()
                        val target = targetForHandoff
                        handoffTargetDevice = null
                        if (raw.isNotEmpty()) {
                            coroutineScope.launch(Dispatchers.IO) {
                                when (
                                    val res = handoffService.sendHandoff(
                                        targetFingerprint = target.fingerprint,
                                        targetAlias = target.alias,
                                        rawInput = raw,
                                        enqueueIfOffline = true,
                                    )
                                ) {
                                    is HandoffSendResult.Sent -> overlayManager.showToast("Opened on ${target.alias}", ToastVariant.Success)
                                    is HandoffSendResult.QueuedOffline -> overlayManager.showToast("Queued handoff for ${target.alias}", ToastVariant.Info)
                                    is HandoffSendResult.Rejected -> overlayManager.showToast(res.detail, ToastVariant.Warning)
                                    is HandoffSendResult.FailedDelivery -> overlayManager.showToast(res.reason, ToastVariant.Error)
                                }
                            }
                        }
                    },
                    enabled = handoffUrlDraft.isNotBlank(),
                    style = DeXButtonDefaults.stadium.copy(horizontalPadding = 16.dp),
                    containerColor = MaterialTheme.colorScheme.primary,
                ) {
                    Text("Send Handoff", color = MaterialTheme.colorScheme.onPrimary)
                }
            },
            dismissButton = {
                DeXButton(
                    onClick = { handoffTargetDevice = null },
                    style = DeXButtonDefaults.stadium.copy(horizontalPadding = 14.dp),
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
        )
    }
}

@Composable
private fun DockContinuityChip(
    label: String,
    icon: DrawableResource,
    badgeCount: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DeXButton(
        onClick = onClick,
        modifier = modifier,
        style = DeXButtonDefaults.chip.copy(
            minHeight = 28.dp,
            horizontalPadding = 6.dp,
            verticalPadding = 4.dp,
            fillWidth = true,
            fillSurface = true,
            contentGap = 4.dp,
            shadow = DeXButtonShadow.None,
            border = BorderStroke(
                1.dp,
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
            ),
        ),
        containerColor = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
        },
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = label,
            tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(12.dp),
        )
        Text(
            text = if (badgeCount > 0) "$label ($badgeCount)" else label,
            fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
