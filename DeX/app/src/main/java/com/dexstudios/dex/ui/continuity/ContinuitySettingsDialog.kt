package com.dexstudios.dex.ui.continuity

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dexstudios.dex.R
import com.dexstudios.dex.core.data.BatteryAlertPrefs
import com.dexstudios.dex.core.data.ClipboardHistoryDataStore
import com.dexstudios.dex.core.data.WalkAwayProximityMode
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonDefaults
import com.dexstudios.dex.core.designsystem.components.glass.LiquidToggle
import com.dexstudios.dex.core.designsystem.components.overlay.DeXDialogActions
import com.dexstudios.dex.core.designsystem.components.overlay.DeXDialogCard
import com.dexstudios.dex.core.designsystem.icons.DeXIcons
import com.dexstudios.dex.core.designsystem.theme.applePalette
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.network.PausedFeatures
import com.dexstudios.dex.core.network.services.BatteryMonitorService
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.network.services.NotificationMirrorService
import com.dexstudios.dex.core.network.services.PhotoBackupService
import com.dexstudios.dex.mirror.ScreenMirrorCaptureService
import com.dexstudios.dex.network.DeviceConfig
import com.dexstudios.dex.network.PermissionManager
import com.dexstudios.dex.network.checkHasMediaPermission
import com.dexstudios.dex.notifications.DeXNotificationListenerService
import com.dexstudios.dex.photos.PhotoBackupWorker
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

/**
 * Full Continuity & Feature Settings dialog covering:
 * - Plan / Entitlement status (Free vs Pro)
 * - Auto Photo Backup & Wi-Fi-only settings (Pro)
 * - Phone Notifications, mandatory Notification Access disclosure gate, and Walk-Away Proximity Hide (Pro)
 * - Clipboard Hub sync, Incognito, OTP filtering, and excluded apps
 * - Two-Way Battery Alerts & Quiet Hours
 * - View-Only Screen Mirroring (MediaProjection)
 * - Connection Doctor & Standard Android Battery Settings
 */
@Composable
fun ContinuitySettingsDialog(
    deviceConfig: DeviceConfig,
    featureGate: FeatureGate,
    photoBackupService: PhotoBackupService,
    notificationMirrorService: NotificationMirrorService,
    clipboardHubService: ClipboardHubService,
    clipboardHistoryDataStore: ClipboardHistoryDataStore,
    batteryMonitorService: BatteryMonitorService,
    isConnectedToPeer: Boolean,
    onOpenNotificationDisclosure: () -> Unit,
    onOpenConnectionDoctor: () -> Unit,
    onStartScreenMirroring: () -> Unit,
    onStopScreenMirroring: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val entitlement by featureGate.entitlementFlow.collectAsStateWithLifecycle()
    val photoPrefs by photoBackupService.prefs.collectAsStateWithLifecycle()
    val photoProgress by photoBackupService.progress.collectAsStateWithLifecycle()
    val notifPrefs by notificationMirrorService.prefs.collectAsStateWithLifecycle()
    val mutedPackages by notificationMirrorService.mutedPackages.collectAsStateWithLifecycle()
    val clipPrefs by clipboardHubService.prefs.collectAsStateWithLifecycle()
    val isIncognito by clipboardHubService.incognitoMode.collectAsStateWithLifecycle()
    val batteryPrefs by batteryMonitorService.prefs.collectAsStateWithLifecycle()
    val isMirroring by ScreenMirrorCaptureService.isMirroring.collectAsStateWithLifecycle()
    val clipboardSyncEnabled by deviceConfig.clipboardSyncEnabledFlow.collectAsStateWithLifecycle()

    var hasBleScanPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var hasNotificationAccess by remember {
        mutableStateOf(DeXNotificationListenerService.isNotificationAccessEnabled(context))
    }
    var hasMediaAccess by remember {
        mutableStateOf(checkHasMediaPermission(context))
    }
    val blePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasBleScanPermission = granted
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotificationAccess = DeXNotificationListenerService.isNotificationAccessEnabled(context)
                hasMediaAccess = checkHasMediaPermission(context)
                hasBleScanPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.BLUETOOTH_SCAN,
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var newExcludedApp by remember { mutableStateOf("") }

    val compactBtn = remember { DeXButtonDefaults.compact }
    val chipBtn = remember { DeXButtonDefaults.chip }
    val textBtn = remember { DeXButtonDefaults.text }
    val palette = applePalette()

    DeXDialogCard(
        title = "Continuity & Settings",
        onDismiss = onDismiss,
        maxWidth = 460.dp,
        widthFraction = 0.94f,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Entitlement Tier
            SettingsSectionCard(title = if (entitlement.tier == EntitlementTier.PRO) "DeX Pro Active" else "DeX Free Plan") {
                val isPro = entitlement.tier == EntitlementTier.PRO
                Text(
                    text = if (isPro) {
                        "All Pro features unlocked: Auto Photo Backup, Unlimited Clipboard & Pins, WAN Relay, Play on Phone, Walk-Away Hide, and Unlimited Multi-Device."
                    } else {
                        "Includes full-speed LAN transfers, QR/PIN pairing, basic clipboard sync, LAN offline queue, Handoff, Phone Notifications, Now Playing, View-Only Mirroring, Battery Alerts, Connection Doctor, and Camera Roll."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 2. Auto Photo Backup (Pro)
            val canAutoPhotoBackup = featureGate.isAllowed(GatedFeature.AUTO_PHOTO_BACKUP)
            SettingsSectionCard(
                title = "Auto Photo Backup",
                badge = if (canAutoPhotoBackup) "Pro" else "Pro Required",
            ) {
                if (!hasMediaAccess) {
                    Text(
                        text = stringResource(R.string.onboarding_step_media_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                ToggleRow(
                    label = "Enable Auto Photo Backup",
                    subtitle = when {
                        !canAutoPhotoBackup -> "DeX Pro required for automatic YYYY/MM photo backup"
                        hasMediaAccess -> "Non-destructive YYYY/MM backup to paired PC"
                        else -> "Grant Photo/Video access to enable backup"
                    },
                    checked = photoPrefs.enabled && canAutoPhotoBackup,
                    onCheckedChange = { enabled ->
                        if (enabled && !canAutoPhotoBackup) {
                            Toast.makeText(context, "DeX Pro unlocks Auto Photo Backup", Toast.LENGTH_SHORT).show()
                            return@ToggleRow
                        }
                        if (enabled && !hasMediaAccess) {
                            PermissionManager.triggerMedia()
                        }
                        scope.launch {
                            photoBackupService.updatePrefs { it.copy(enabled = enabled) }
                            if (enabled) {
                                PhotoBackupWorker.schedulePeriodic(context, photoPrefs.wifiOnly)
                            } else {
                                PhotoBackupWorker.cancelScheduled(context)
                            }
                        }
                    },
                )
                ToggleRow(
                    label = "Wi-Fi Only",
                    subtitle = "Pause backup on cellular connections",
                    checked = photoPrefs.wifiOnly,
                    onCheckedChange = { wifiOnly ->
                        if (!canAutoPhotoBackup) {
                            Toast.makeText(context, "DeX Pro unlocks Auto Photo Backup", Toast.LENGTH_SHORT).show()
                            return@ToggleRow
                        }
                        scope.launch {
                            photoBackupService.updatePrefs { it.copy(wifiOnly = wifiOnly) }
                            if (photoPrefs.enabled && canAutoPhotoBackup) {
                                PhotoBackupWorker.schedulePeriodic(context, wifiOnly)
                            }
                        }
                    },
                )
                ToggleRow(
                    label = "Include Videos",
                    subtitle = "Back up videos alongside photos",
                    checked = photoPrefs.includeVideos,
                    onCheckedChange = { includeVideos ->
                        if (!canAutoPhotoBackup) {
                            Toast.makeText(context, "DeX Pro unlocks Auto Photo Backup", Toast.LENGTH_SHORT).show()
                            return@ToggleRow
                        }
                        scope.launch {
                            photoBackupService.updatePrefs { it.copy(includeVideos = includeVideos) }
                        }
                    },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DeXButton(
                        onClick = {
                            if (!hasMediaAccess) {
                                PermissionManager.triggerMedia()
                            } else if (!canAutoPhotoBackup) {
                                Toast.makeText(context, "DeX Pro unlocks Auto Photo Backup", Toast.LENGTH_SHORT).show()
                            } else {
                                PhotoBackupWorker.enqueueImmediate(context, photoPrefs.wifiOnly)
                            }
                        },
                        style = compactBtn,
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    ) {
                        Text(
                            text = when {
                                !hasMediaAccess -> "Grant Media Access"
                                !canAutoPhotoBackup -> "Pro Required"
                                else -> "Back Up Now"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (photoProgress.isRunning) {
                        Text(
                            text = "Backing up ${photoProgress.completed}/${photoProgress.totalPlanned}…",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else if (photoProgress.lastBlockedReason != null) {
                        Text(
                            text = "Paused: ${photoProgress.lastBlockedReason?.name?.lowercase()?.replace('_', ' ')}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.orange.resolve(true),
                        )
                    }
                }
            }

            // 3. Phone Notifications & Walk-Away Proximity
            SettingsSectionCard(
                title = "Phone Notifications & Walk-Away",
                badge = if (hasNotificationAccess) "Access Granted" else "Setup Needed",
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Notification Access",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = if (hasNotificationAccess) {
                                "Mirroring alerts, inline replies & Now Playing active"
                            } else {
                                "Required to mirror alerts and Now Playing"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    DeXButton(
                        onClick = onOpenNotificationDisclosure,
                        style = compactBtn,
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    ) {
                        Text(
                            text = if (hasNotificationAccess) "Review" else "Enable",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                val canWalkAwayHide = featureGate.isAllowed(GatedFeature.WALK_AWAY_NOTIFICATION_HIDE)
                ToggleRow(
                    label = "Walk-Away Notification Hide",
                    subtitle = if (canWalkAwayHide) {
                        "Hide PC notification popups when you step away"
                    } else {
                        "Pro feature: hides PC popups when away"
                    },
                    checked = notifPrefs.walkAwayEnabled && canWalkAwayHide,
                    onCheckedChange = { enabled ->
                        if (enabled && !canWalkAwayHide) {
                            Toast.makeText(context, "DeX Pro unlocks Walk-Away Notification Hide", Toast.LENGTH_SHORT).show()
                            return@ToggleRow
                        }
                        scope.launch { notificationMirrorService.setWalkAwayEnabled(enabled) }
                    },
                )

                Text(
                    text = "Proximity Detection Mode",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        WalkAwayProximityMode.BLE_WITH_LAN_FALLBACK to "BLE + LAN",
                        WalkAwayProximityMode.LAN_ONLY to "LAN Only",
                        WalkAwayProximityMode.OFF to "Off",
                    ).forEach { (mode, label) ->
                        val selected = notifPrefs.walkAwayMode == mode
                        DeXButton(
                            onClick = {
                                if (mode != WalkAwayProximityMode.OFF && !canWalkAwayHide) {
                                    Toast.makeText(context, "DeX Pro unlocks Walk-Away Notification Hide", Toast.LENGTH_SHORT).show()
                                    return@DeXButton
                                }
                                scope.launch { notificationMirrorService.setWalkAwayMode(mode) }
                            },
                            style = chipBtn,
                            containerColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent,
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                if (canWalkAwayHide && notifPrefs.walkAwayMode == WalkAwayProximityMode.BLE_WITH_LAN_FALLBACK && !hasBleScanPermission) {
                    DeXButton(
                        onClick = { blePermLauncher.launch(Manifest.permission.BLUETOOTH_SCAN) },
                        style = compactBtn,
                        containerColor = palette.orange.resolve(true).copy(alpha = 0.14f),
                    ) {
                        Text(
                            text = "Grant Nearby Bluetooth Scan (No GPS)",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = palette.orange.resolve(true),
                        )
                    }
                }

                ToggleRow(
                    label = "Pause PC Media on Incoming Call",
                    subtitle = "Automatically pauses PC playback while phone rings",
                    checked = notifPrefs.autoPauseMediaOnIncomingCall,
                    onCheckedChange = { enabled ->
                        scope.launch { notificationMirrorService.setAutoPauseOnIncomingCall(enabled) }
                    },
                )

                Text(
                    text = "Dismissed History Retention (${notifPrefs.effectiveRetentionDays}d)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1, 7, 14, 30).forEach { days ->
                        val selected = notifPrefs.effectiveRetentionDays == days
                        DeXButton(
                            onClick = {
                                scope.launch { notificationMirrorService.setDismissedRetentionDays(days) }
                            },
                            style = chipBtn,
                            containerColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent,
                        ) {
                            Text(
                                text = "${days}d",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                if (mutedPackages.isNotEmpty()) {
                    Text(
                        text = "Muted Apps (tap to unmute)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        mutedPackages.forEach { pkg ->
                            DeXButton(
                                onClick = { scope.launch { notificationMirrorService.unmuteApp(pkg) } },
                                style = chipBtn,
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            ) {
                                Text(
                                    text = "$pkg ✕",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }

            // 4. Clipboard Hub & Privacy
            SettingsSectionCard(title = "Clipboard Hub & Privacy") {
                ToggleRow(
                    label = "Clipboard Auto-Sync",
                    subtitle = "Sync copied text and images between paired devices",
                    checked = clipboardSyncEnabled,
                    onCheckedChange = { deviceConfig.clipboardSyncEnabled = it },
                )
                ToggleRow(
                    label = "Incognito Mode",
                    subtitle = "Sync live without saving clips to Clipboard History",
                    checked = isIncognito,
                    onCheckedChange = { enabled ->
                        scope.launch { clipboardHubService.setIncognito(enabled) }
                    },
                )
                ToggleRow(
                    label = "Exclude OTP / 2FA Codes from History",
                    subtitle = "Never save 6–8 digit verification codes to history",
                    checked = clipPrefs.blockOtpInHistory,
                    onCheckedChange = { block ->
                        scope.launch { clipboardHistoryDataStore.updatePrefs { it.copy(blockOtpInHistory = block) } }
                    },
                )

                Text(
                    text = "History Retention (${clipPrefs.retentionDays}d)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf(7, 30, 90).forEach { days ->
                        val selected = clipPrefs.retentionDays == days
                        DeXButton(
                            onClick = {
                                scope.launch {
                                    clipboardHubService.setRetention(
                                        maxCount = clipPrefs.maxRetentionCount,
                                        retentionDays = days,
                                    )
                                }
                            },
                            style = chipBtn,
                            containerColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent,
                        ) {
                            Text(
                                text = "${days}d",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    DeXButton(
                        onClick = {
                            scope.launch {
                                clipboardHubService.clearByAge(24L * 60L * 60L * 1000L, keepPinned = true)
                                Toast.makeText(context, "Cleared unpinned clips older than 24h", Toast.LENGTH_SHORT).show()
                            }
                        },
                        style = compactBtn,
                        containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                    ) {
                        Text(
                            text = "Prune >24h",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BasicTextField(
                        value = newExcludedApp,
                        onValueChange = { newExcludedApp = it },
                        singleLine = true,
                        textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        decorationBox = { inner ->
                            if (newExcludedApp.isEmpty()) {
                                Text(
                                    text = "Exclude app package (e.g. com.bitwarden)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                )
                            }
                            inner()
                        },
                    )
                    DeXButton(
                        onClick = {
                            val pkg = newExcludedApp.trim()
                            if (pkg.isNotEmpty()) {
                                scope.launch { clipboardHubService.addExcludedApp(pkg) }
                                newExcludedApp = ""
                            }
                        },
                        style = compactBtn,
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    ) {
                        Text(
                            text = "Add",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                if (clipPrefs.excludedApps.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        clipPrefs.excludedApps.forEach { pkg ->
                            DeXButton(
                                onClick = { scope.launch { clipboardHubService.removeExcludedApp(pkg) } },
                                style = chipBtn,
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            ) {
                                Text(
                                    text = "$pkg ✕",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }

            // 5. Two-Way Battery Alerts
            SettingsSectionCard(title = "Two-Way Battery Alerts") {
                ToggleRow(
                    label = "Low Battery Alerts",
                    subtitle = "Notify when paired device drops below threshold",
                    checked = batteryPrefs.enableLowBatteryAlerts,
                    onCheckedChange = { enabled ->
                        scope.launch { batteryMonitorService.updatePrefs { it.copy(enableLowBatteryAlerts = enabled) } }
                    },
                )
                ThresholdStepperRow(
                    label = "Low Threshold",
                    valueText = "${batteryPrefs.lowThresholdPct}%",
                    onDecrement = {
                        scope.launch {
                            batteryMonitorService.updatePrefs {
                                it.copy(
                                    lowThresholdPct = (it.lowThresholdPct - 5)
                                        .coerceIn(BatteryAlertPrefs.MIN_LOW_THRESHOLD_PCT, BatteryAlertPrefs.MAX_LOW_THRESHOLD_PCT),
                                )
                            }
                        }
                    },
                    onIncrement = {
                        scope.launch {
                            batteryMonitorService.updatePrefs {
                                it.copy(
                                    lowThresholdPct = (it.lowThresholdPct + 5)
                                        .coerceIn(BatteryAlertPrefs.MIN_LOW_THRESHOLD_PCT, BatteryAlertPrefs.MAX_LOW_THRESHOLD_PCT),
                                )
                            }
                        }
                    },
                )

                ToggleRow(
                    label = "Unplug Charge Target Alerts",
                    subtitle = "Notify when paired device reaches charge target",
                    checked = batteryPrefs.enableUnplugTargetAlerts,
                    onCheckedChange = { enabled ->
                        scope.launch { batteryMonitorService.updatePrefs { it.copy(enableUnplugTargetAlerts = enabled) } }
                    },
                )
                ThresholdStepperRow(
                    label = "Unplug Target",
                    valueText = "${batteryPrefs.unplugTargetPct}%",
                    onDecrement = {
                        scope.launch {
                            batteryMonitorService.updatePrefs {
                                it.copy(
                                    unplugTargetPct = (it.unplugTargetPct - 5)
                                        .coerceIn(BatteryAlertPrefs.MIN_UNPLUG_TARGET_PCT, BatteryAlertPrefs.MAX_UNPLUG_TARGET_PCT),
                                )
                            }
                        }
                    },
                    onIncrement = {
                        scope.launch {
                            batteryMonitorService.updatePrefs {
                                it.copy(
                                    unplugTargetPct = (it.unplugTargetPct + 5)
                                        .coerceIn(BatteryAlertPrefs.MIN_UNPLUG_TARGET_PCT, BatteryAlertPrefs.MAX_UNPLUG_TARGET_PCT),
                                )
                            }
                        }
                    },
                )

                ToggleRow(
                    label = "Quiet Hours",
                    subtitle = "Silence alerts from ${formatHourMin(batteryPrefs.quietHoursStartMinute)} to ${formatHourMin(batteryPrefs.quietHoursEndMinute)}",
                    checked = batteryPrefs.quietHoursEnabled,
                    onCheckedChange = { enabled ->
                        scope.launch { batteryMonitorService.updatePrefs { it.copy(quietHoursEnabled = enabled) } }
                    },
                )
            }

            // 6. View-Only Screen Mirroring
            if (!PausedFeatures.isPaused(PausedFeatures.SCREEN_MIRROR)) {
                SettingsSectionCard(title = "View-Only Screen Mirroring") {
                    Text(
                        text = if (isMirroring) {
                            "Screen is currently streaming view-only to your paired PC."
                        } else if (isConnectedToPeer) {
                            "Stream your Android display view-only to your paired PC via MediaProjection."
                        } else {
                            "Connect to a paired PC first to start view-only mirroring."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    DeXButton(
                        onClick = { if (isMirroring) onStopScreenMirroring() else onStartScreenMirroring() },
                        enabled = isMirroring || isConnectedToPeer,
                        style = compactBtn,
                        containerColor = if (isMirroring) {
                            MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
                        } else {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                        },
                    ) {
                        Text(
                            text = if (isMirroring) "Stop Mirroring" else "Start View-Only Mirroring",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (isMirroring) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            // 7. Diagnostics & Battery Settings
            SettingsSectionCard(title = "Diagnostics & System") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DeXButton(
                        onClick = onOpenConnectionDoctor,
                        style = compactBtn,
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    ) {
                        Icon(
                            painter = painterResource(DeXIcons.Wifi),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Connection Doctor",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    DeXButton(
                        onClick = { openStandardBatterySettings(context) },
                        style = compactBtn,
                        containerColor = MaterialTheme.colorScheme.surface,
                    ) {
                        Icon(
                            painter = painterResource(DeXIcons.BatteryFull),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Battery Settings",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        DeXDialogActions {
            DeXButton(
                onClick = onDismiss,
                style = textBtn,
                containerColor = Color.Transparent,
            ) {
                Text(
                    text = "Done",
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(title: String, badge: String? = null, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (!badge.isNullOrBlank()) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
        content()
    }
}

@Composable
private fun ToggleRow(label: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LiquidToggle(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun ThresholdStepperRow(label: String, valueText: String, onDecrement: () -> Unit, onIncrement: () -> Unit) {
    val compactBtn = remember { DeXButtonDefaults.compact }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DeXButton(onClick = onDecrement, style = compactBtn, containerColor = MaterialTheme.colorScheme.surfaceVariant) {
                Text("-5%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
            }
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            DeXButton(onClick = onIncrement, style = compactBtn, containerColor = MaterialTheme.colorScheme.surfaceVariant) {
                Text("+5%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

private fun formatHourMin(minuteOfDay: Int): String {
    val h = (minuteOfDay / 60).coerceIn(0, 23)
    val m = (minuteOfDay % 60).coerceIn(0, 59)
    return "%02d:%02d".format(h, m)
}
