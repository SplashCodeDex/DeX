package com.dexstudios.dex.window.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dexstudios.dex.core.data.BatteryAlertPrefs
import com.dexstudios.dex.core.data.NotificationPrefs
import com.dexstudios.dex.core.data.WalkAwayProximityMode
import com.dexstudios.dex.core.designsystem.components.FluidSegmentedPicker
import com.dexstudios.dex.core.designsystem.components.SegmentOption
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonDefaults
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonShadow
import com.dexstudios.dex.core.designsystem.components.buttons.DeXCloseButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXCloseButtonDefaults
import com.dexstudios.dex.core.designsystem.components.buttons.DeXCloseButtonSize
import com.dexstudios.dex.core.designsystem.components.glass.LiquidToggle
import com.dexstudios.dex.core.designsystem.components.glass.kyantRim
import com.dexstudios.dex.core.designsystem.components.spotlight.SpotlightConfig
import com.dexstudios.dex.core.designsystem.generated.resources.Res
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_account_circle
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_bolt
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_clipboard
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_computer
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_folder
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_info
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_notifications
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_palette
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_settings
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_touch_app
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_warning
import com.dexstudios.dex.core.designsystem.generated.resources.profile_avatar
import com.dexstudios.dex.core.designsystem.icons.AnimatedDndBell
import com.dexstudios.dex.core.designsystem.icons.DeXIcons
import com.dexstudios.dex.core.designsystem.theme.applePalette
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.network.DeviceConfig
import com.dexstudios.dex.core.network.DiscoveryEngine
import com.dexstudios.dex.core.network.services.BatteryMonitorService
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.network.services.ConnectionDoctorService
import com.dexstudios.dex.core.network.services.NotificationMirrorService
import com.dexstudios.dex.core.network.services.PhotoBackupService
import com.dexstudios.dex.mirror.toImageBitmap
import com.dexstudios.dex.overlay.OverlayManager
import com.dexstudios.dex.window.DockedWindowStateController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource
import org.koin.compose.koinInject
import java.awt.Desktop
import java.io.File
import javax.swing.JFileChooser

/**
 * Geometry for the download-location and backup-location action trios. Open Folder, Change and
 * Reset share this definition so shadows and glare rims remain consistent.
 */
private val downloadDirActionStyle = DeXButtonDefaults.compact.copy(
    minHeight = 32.dp,
    horizontalPadding = 12.dp,
    verticalPadding = 0.dp,
)

/**
 * SettingsPanel:
 * - Profile & Account header (avatar, display name, email, Sign Out)
 * - Plan & Entitlement card (Free vs Pro strictly via [FeatureGate])
 * - Connection & Diagnostics (Connection Doctor launch, Do Not Disturb, Notification Sounds)
 * - Clipboard Hub (Sync, Incognito pause, App exclusions, History retention, Clear by range)
 * - Phone Notifications & Proximity (Per-app mute filter, Dismissed retention 1-30d, Call pause,
 *   Walk-Away Proximity toggle + mode)
 * - Photo Backup (Auto-backup toggle, Wi-Fi-only toggle, Include videos, Backup root chooser)
 * - Two-Way Battery Alerts (Low % default 20, Unplug target % default 80, Quiet hours)
 * - Identity, Appearance, Interaction, Storage, Developer Tools, and Maintenance
 */
@Composable
fun SettingsPanel(
    onClose: () -> Unit = {},
    controller: DockedWindowStateController? = null,
    modifier: Modifier = Modifier,
    deviceConfig: DeviceConfig = koinInject(),
    discoveryEngine: DiscoveryEngine = koinInject(),
    overlayManager: OverlayManager = koinInject(),
    featureGate: FeatureGate = koinInject(),
    clipboardHubService: ClipboardHubService = koinInject(),
    notificationMirrorService: NotificationMirrorService = koinInject(),
    photoBackupService: PhotoBackupService = koinInject(),
    batteryMonitorService: BatteryMonitorService = koinInject(),
    connectionDoctorService: ConnectionDoctorService = koinInject(),
) {
    val coroutineScope = rememberCoroutineScope()
    val palette = applePalette()
    val settingsController = remember(
        deviceConfig,
        featureGate,
        clipboardHubService,
        notificationMirrorService,
        photoBackupService,
        batteryMonitorService,
    ) {
        SettingsController(
            deviceConfig = deviceConfig,
            featureGate = featureGate,
            clipboardHubService = clipboardHubService,
            notificationMirrorService = notificationMirrorService,
            photoBackupService = photoBackupService,
            batteryMonitorService = batteryMonitorService,
        )
    }

    val googleProfile by deviceConfig.googleProfileFlow.collectAsState()
    val isDndActive by deviceConfig.dndEnabledFlow.collectAsState()
    val isNotificationSoundEnabled by deviceConfig.notificationSoundEnabledFlow.collectAsState()
    val isClipboardSyncEnabled by deviceConfig.clipboardSyncEnabledFlow.collectAsState()
    val themeOverride by deviceConfig.themeOverrideFlow.collectAsState()
    val isWiggleEnabled by deviceConfig.wiggleEnabledFlow.collectAsState()
    val downloadDirPref by deviceConfig.downloadDirFlow.collectAsState()
    val deviceAlias by deviceConfig.aliasFlow.collectAsState()

    val entitlementSnapshot by settingsController.entitlement.collectAsState()
    val clipboardPrefs by settingsController.clipboardPrefs.collectAsState()
    val incognitoMode by settingsController.incognitoMode.collectAsState()
    val notifPrefs by settingsController.notificationPrefs.collectAsState()
    val mutedPackages by settingsController.mutedPackages.collectAsState()
    val backupPrefs by settingsController.photoBackupPrefs.collectAsState()
    val batteryPrefs by settingsController.batteryPrefs.collectAsState()
    val statusBanner by settingsController.statusBanner.collectAsState()

    val isPro = remember(entitlementSnapshot) { featureGate.isPro }
    val canUnlimitedClipboard = remember(entitlementSnapshot) {
        featureGate.isAllowed(GatedFeature.CLIPBOARD_HISTORY_UNLIMITED)
    }
    val canWalkAway = remember(entitlementSnapshot) {
        featureGate.isAllowed(GatedFeature.WALK_AWAY_NOTIFICATION_HIDE)
    }
    val canAutoPhotoBackup = remember(entitlementSnapshot) {
        featureGate.isAllowed(GatedFeature.AUTO_PHOTO_BACKUP)
    }
    val maxPairedLimit = remember(entitlementSnapshot) { featureGate.maxSimultaneousPairedDevices() }
    val clipboardLimit = remember(entitlementSnapshot) { featureGate.clipboardHistoryLimit() }

    var showResetConfirm by remember { mutableStateOf(false) }
    var showOverlayLab by remember { mutableStateOf(false) }
    var showConnectionDoctor by remember { mutableStateOf(false) }
    var excludedAppDraft by remember { mutableStateOf("") }
    var mutePackageDraft by remember { mutableStateOf("") }

    // Keep dock card visible while modal Connection Doctor or Reset Confirm dialogs hold focus.
    DisposableEffect(showConnectionDoctor, showResetConfirm) {
        val open = showConnectionDoctor || showResetConfirm
        if (open) {
            controller?.isModalDialogOpen = true
        }
        onDispose {
            if (open) {
                controller?.isModalDialogOpen = false
            }
        }
    }

    // Real Google avatar when signed in; fetched and decoded off the UI thread via the
    // shared skia helper. Falls back to the bundled placeholder when signed out or on
    // any fetch/decode failure.
    val avatarBitmap by produceState<ImageBitmap?>(initialValue = null, googleProfile.picture) {
        val url = googleProfile.picture
        if (url.isBlank()) return@produceState
        value =
            withContext(Dispatchers.IO) {
                runCatching {
                    java.net.URI(url).toURL().readBytes().toImageBitmap()
                }.getOrNull()
            }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(start = 24.dp, top = 20.dp, end = 16.dp, bottom = 16.dp),
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .kyantRim(shape = RoundedCornerShape(18.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_fluent_settings),
                        contentDescription = "Settings",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(end = 6.dp).size(18.dp),
                    )
                    Text(
                        text = "Settings",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            DeXCloseButton(
                size = DeXCloseButtonSize.Small,
                colors = DeXCloseButtonDefaults.subtleColors(),
                contentDescription = "Close Settings",
                onClick = onClose,
            )
        }

        AnimatedVisibility(visible = statusBanner != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = statusBanner.orEmpty(),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.weight(1f),
                )
                DeXCloseButton(
                    size = DeXCloseButtonSize.Micro,
                    colors = DeXCloseButtonDefaults.subtleColors(),
                    contentDescription = "Dismiss",
                    onClick = settingsController::clearStatusBanner,
                )
            }
        }

        // Scrollable Settings Sections
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(end = 8.dp),
        ) {
            // Profile Section
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .kyantRim(shape = RoundedCornerShape(16.dp))
                    .padding(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val avatar = avatarBitmap
                        if (avatar != null) {
                            Image(
                                bitmap = avatar,
                                contentDescription = "Avatar",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(CircleShape),
                            )
                        } else {
                            Image(
                                painter = painterResource(Res.drawable.profile_avatar),
                                contentDescription = "Avatar",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(CircleShape),
                            )
                        }
                        Spacer(modifier = Modifier.width(16.dp))
                        Column {
                            Text(
                                text = googleProfile.name.ifBlank { "DeX Desktop" },
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = googleProfile.email.ifBlank { "Not signed in" },
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = if (googleProfile.email.isNotBlank()) {
                                    "Same-account devices auto-trusted"
                                } else {
                                    "Sign in below to auto-trust your devices"
                                },
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }

                    if (googleProfile.email.isNotBlank()) {
                        DeXButton(
                            onClick = { deviceConfig.signOut() },
                            style = DeXButtonDefaults.dense.copy(
                                horizontalPadding = 10.dp,
                                shadow = DeXButtonShadow.None,
                            ),
                            containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.15f),
                        ) {
                            Text(
                                text = "Sign Out",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            // Plan & Pro Entitlement (exclusively evaluated via core/domain FeatureGate)
            SettingsSectionHeader("Plan & Entitlement")
            SettingsCard {
                val tierTitle = if (isPro) "DeX Pro Active" else "DeX Free (\$0 forever)"
                val tierSubtitle = if (isPro) {
                    val licensePart = entitlementSnapshot.licenseId?.takeIf { it.isNotBlank() }?.let { "License $it • " } ?: ""
                    "${licensePart}All continuity features unlocked"
                } else {
                    val pairLabel = maxPairedLimit?.let { "$it paired device" } ?: "Unlimited devices"
                    val clipLabel = clipboardLimit?.let { "$it recent clips" } ?: "Unlimited clips"
                    "Full LAN speed • $pairLabel • $clipLabel • \$29 one-time for Pro"
                }
                SettingsItem(
                    icon = painterResource(DeXIcons.Bolt),
                    title = tierTitle,
                    subtitle = tierSubtitle,
                    badge = if (isPro) "PRO" else "FREE",
                )
            }

            // Connection & Diagnostics Settings
            SettingsSectionHeader("Connection & Diagnostics")
            SettingsCard {
                SettingsItem(
                    icon = painterResource(DeXIcons.Wifi),
                    title = "Connection Doctor",
                    subtitle = "Check firewall rules, network profile, VPN & discovery health",
                    trailing = {
                        DeXButton(
                            onClick = { showConnectionDoctor = true },
                            style = DeXButtonDefaults.compact.copy(
                                minHeight = 28.dp,
                                horizontalPadding = 10.dp,
                                verticalPadding = 0.dp,
                                shadow = DeXButtonShadow.None,
                            ),
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                text = "Run Doctor",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    },
                )
                SettingsToggleItem(
                    title = "Do Not Disturb",
                    subtitle = "Mute alerts — files still arrive silently",
                    checked = isDndActive,
                    onCheckedChange = { deviceConfig.dndEnabled = it },
                    iconContent = { tint ->
                        AnimatedDndBell(
                            isDndActive = isDndActive,
                            size = 22.dp,
                            tint = tint,
                            contentDescription = "Do Not Disturb",
                        )
                    },
                )
                SettingsToggleItem(
                    icon = painterResource(Res.drawable.ic_fluent_notifications),
                    title = "Notification Sounds",
                    subtitle = "Play chime when files and transfers arrive",
                    checked = isNotificationSoundEnabled,
                    onCheckedChange = { deviceConfig.notificationSoundEnabled = it },
                )
            }

            // Clipboard Hub Settings
            SettingsSectionHeader("Clipboard Hub")
            SettingsCard {
                SettingsToggleItem(
                    icon = painterResource(Res.drawable.ic_fluent_clipboard),
                    title = "Clipboard Sync",
                    subtitle = "Seamlessly sync copied text and images with paired devices",
                    checked = isClipboardSyncEnabled,
                    onCheckedChange = { deviceConfig.clipboardSyncEnabled = it },
                )
                SettingsToggleItem(
                    icon = painterResource(DeXIcons.ClipboardOff),
                    title = "Incognito Pause",
                    subtitle = "Sync clips live without saving to local history or timeline",
                    checked = incognitoMode,
                    onCheckedChange = { enabled ->
                        coroutineScope.launch { settingsController.setClipboardIncognito(enabled) }
                    },
                )

                // History Retention & Expiry
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "History Retention & Expiry",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            val capNote = if (canUnlimitedClipboard) {
                                "${clipboardPrefs.retentionDays}d expiry • Up to ${clipboardPrefs.maxRetentionCount} clips"
                            } else {
                                "${clipboardPrefs.retentionDays}d expiry • Free retains ${clipboardLimit ?: FeatureGate.FREE_CLIPBOARD_HISTORY_LIMIT} recent clips"
                            }
                            Text(
                                text = capNote,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(7, 14, 30, 90).forEach { days ->
                            val selected = clipboardPrefs.retentionDays == days
                            SettingsPresetChip(
                                label = "${days}d",
                                selected = selected,
                                onClick = {
                                    coroutineScope.launch {
                                        settingsController.setClipboardRetention(
                                            maxCount = clipboardPrefs.maxRetentionCount,
                                            retentionDays = days,
                                        )
                                    }
                                },
                            )
                        }
                        if (canUnlimitedClipboard) {
                            listOf(100, 500, 2000).forEach { maxCount ->
                                val selected = clipboardPrefs.maxRetentionCount == maxCount
                                SettingsPresetChip(
                                    label = "$maxCount max",
                                    selected = selected,
                                    onClick = {
                                        coroutineScope.launch {
                                            settingsController.setClipboardRetention(
                                                maxCount = maxCount,
                                                retentionDays = clipboardPrefs.retentionDays,
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                // App Exclusion List
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Excluded Apps",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Clips copied in excluded apps never sync or enter history",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SettingsInlineTextField(
                            value = excludedAppDraft,
                            onValueChange = { excludedAppDraft = it },
                            placeholder = "e.g. 1password.exe, keepassxc",
                            onSubmit = {
                                val candidate = excludedAppDraft.trim()
                                if (candidate.isNotEmpty()) {
                                    coroutineScope.launch {
                                        if (settingsController.addExcludedApp(candidate)) {
                                            excludedAppDraft = ""
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        DeXButton(
                            onClick = {
                                val candidate = excludedAppDraft.trim()
                                if (candidate.isNotEmpty()) {
                                    coroutineScope.launch {
                                        if (settingsController.addExcludedApp(candidate)) {
                                            excludedAppDraft = ""
                                        }
                                    }
                                }
                            },
                            enabled = excludedAppDraft.isNotBlank(),
                            style = DeXButtonDefaults.compact.copy(minHeight = 32.dp, shadow = DeXButtonShadow.None),
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                text = "Exclude",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }

                    if (clipboardPrefs.excludedApps.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            clipboardPrefs.excludedApps.sorted().forEach { app ->
                                SettingsRemovableChip(
                                    label = app,
                                    onRemove = {
                                        coroutineScope.launch { settingsController.removeExcludedApp(app) }
                                    },
                                )
                            }
                        }
                    }
                }

                // Clear Clipboard History by Range
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Clear History by Range",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ClipboardClearRange.entries.forEach { range ->
                            val isClearAll = range == ClipboardClearRange.ALL_UNPINNED
                            DeXButton(
                                onClick = {
                                    coroutineScope.launch { settingsController.clearClipboardByRange(range) }
                                },
                                style = DeXButtonDefaults.compact.copy(
                                    minHeight = 28.dp,
                                    horizontalPadding = 10.dp,
                                    shadow = DeXButtonShadow.None,
                                ),
                                containerColor = if (isClearAll) {
                                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
                                } else {
                                    MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
                                },
                            ) {
                                Text(
                                    text = range.label,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (isClearAll) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }

            // Phone Notifications & Walk-Away Proximity Settings
            SettingsSectionHeader("Phone Notifications & Walk-Away")
            SettingsCard {
                SettingsToggleItem(
                    icon = painterResource(DeXIcons.MusicNote),
                    title = "Pause PC Media on Incoming Call",
                    subtitle = "Automatically pause PC playback while your phone rings",
                    checked = notifPrefs.autoPauseMediaOnIncomingCall,
                    onCheckedChange = { enabled ->
                        coroutineScope.launch { settingsController.setAutoPauseOnIncomingCall(enabled) }
                    },
                )

                // Dismissed History Retention (1-30 days)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Dismissed History Retention",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Keep cleared notifications searchable for ${notifPrefs.effectiveRetentionDays} day${if (notifPrefs.effectiveRetentionDays == 1) "" else "s"} (1–30d)",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        SettingsStepperControl(
                            valueText = "${notifPrefs.effectiveRetentionDays}d",
                            canDecrease = notifPrefs.effectiveRetentionDays > NotificationPrefs.MIN_RETENTION_DAYS,
                            canIncrease = notifPrefs.effectiveRetentionDays < NotificationPrefs.MAX_RETENTION_DAYS,
                            onDecrease = {
                                coroutineScope.launch {
                                    settingsController.setNotificationRetentionDays(notifPrefs.effectiveRetentionDays - 1)
                                }
                            },
                            onIncrease = {
                                coroutineScope.launch {
                                    settingsController.setNotificationRetentionDays(notifPrefs.effectiveRetentionDays + 1)
                                }
                            },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(1, 7, 14, 30).forEach { days ->
                            SettingsPresetChip(
                                label = "${days}d",
                                selected = notifPrefs.effectiveRetentionDays == days,
                                onClick = {
                                    coroutineScope.launch { settingsController.setNotificationRetentionDays(days) }
                                },
                            )
                        }
                    }
                }

                // Per-app Hide / Mute Filter
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Muted Phone Apps",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Hide mirrored notifications from specific Android packages",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SettingsInlineTextField(
                            value = mutePackageDraft,
                            onValueChange = { mutePackageDraft = it },
                            placeholder = "e.g. com.example.game",
                            onSubmit = {
                                val pkg = mutePackageDraft.trim()
                                if (pkg.isNotEmpty()) {
                                    coroutineScope.launch {
                                        if (settingsController.muteNotificationApp(pkg)) {
                                            mutePackageDraft = ""
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        DeXButton(
                            onClick = {
                                val pkg = mutePackageDraft.trim()
                                if (pkg.isNotEmpty()) {
                                    coroutineScope.launch {
                                        if (settingsController.muteNotificationApp(pkg)) {
                                            mutePackageDraft = ""
                                        }
                                    }
                                }
                            },
                            enabled = mutePackageDraft.isNotBlank(),
                            style = DeXButtonDefaults.compact.copy(minHeight = 32.dp, shadow = DeXButtonShadow.None),
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                text = "Mute",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }

                    if (mutedPackages.isEmpty()) {
                        Text(
                            text = "No muted apps — you can also click Mute App in the Notifications panel",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        )
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            mutedPackages.sorted().forEach { pkg ->
                                SettingsRemovableChip(
                                    label = pkg,
                                    onRemove = {
                                        coroutineScope.launch { settingsController.unmuteNotificationApp(pkg) }
                                    },
                                )
                            }
                        }
                    }
                }

                // Walk-Away Proximity Hide (Pro-gated via FeatureGate)
                SettingsToggleItem(
                    icon = painterResource(DeXIcons.Devices),
                    title = if (canWalkAway) "Walk-Away Proximity Hide" else "Walk-Away Proximity Hide (Pro)",
                    subtitle = if (canWalkAway) {
                        "Hold phone pop-ups while you step away from this PC"
                    } else {
                        "Requires DeX Pro — rotating BLE beacon + LAN proximity hold"
                    },
                    checked = notifPrefs.walkAwayEnabled && canWalkAway,
                    enabled = canWalkAway,
                    onCheckedChange = { enabled ->
                        coroutineScope.launch { settingsController.setWalkAwayEnabled(enabled) }
                    },
                )

                if (canWalkAway && notifPrefs.walkAwayEnabled) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Proximity Mode",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FluidSegmentedPicker(
                            options = listOf(
                                SegmentOption(WalkAwayProximityMode.BLE_WITH_LAN_FALLBACK, "BLE + LAN"),
                                SegmentOption(WalkAwayProximityMode.LAN_ONLY, "LAN Only"),
                                SegmentOption(WalkAwayProximityMode.OFF, "Off"),
                            ),
                            selectedOption = notifPrefs.walkAwayMode,
                            onOptionSelected = { mode ->
                                coroutineScope.launch { settingsController.setWalkAwayMode(mode) }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            // Photo Backup Settings (Pro-gated via FeatureGate)
            SettingsSectionHeader("Auto Photo Backup")
            SettingsCard {
                if (!canAutoPhotoBackup) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "DeX Pro unlocks Auto Photo Backup into non-destructive YYYY/MM folders with BLAKE3 deduplication.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }

                SettingsToggleItem(
                    icon = painterResource(DeXIcons.PhotoCamera),
                    title = if (canAutoPhotoBackup) "Auto Photo Backup" else "Auto Photo Backup (Pro)",
                    subtitle = "Automatically back up new phone photos into YYYY/MM folders",
                    checked = backupPrefs.enabled && canAutoPhotoBackup,
                    enabled = canAutoPhotoBackup,
                    onCheckedChange = { enabled ->
                        coroutineScope.launch { settingsController.setPhotoBackupEnabled(enabled) }
                    },
                )

                SettingsToggleItem(
                    icon = painterResource(DeXIcons.Wifi),
                    title = "Backup on Wi-Fi Only",
                    subtitle = "Skip automatic photo backup while phone is on cellular data",
                    checked = backupPrefs.wifiOnly,
                    enabled = canAutoPhotoBackup,
                    onCheckedChange = { wifiOnly ->
                        coroutineScope.launch { settingsController.setPhotoBackupWifiOnly(wifiOnly) }
                    },
                )

                SettingsToggleItem(
                    icon = painterResource(DeXIcons.VideoCamera),
                    title = "Include Camera Videos",
                    subtitle = "Back up videos alongside camera roll photos",
                    checked = backupPrefs.includeVideos,
                    enabled = canAutoPhotoBackup,
                    onCheckedChange = { include ->
                        coroutineScope.launch { settingsController.setPhotoBackupIncludeVideos(include) }
                    },
                )

                val effectiveBackupRoot = settingsController.effectiveBackupRoot(backupPrefs)
                val isCustomBackupRoot = backupPrefs.backupRootDir.isNotBlank()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(modifier = Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(DeXIcons.Folder),
                                contentDescription = "Photo Backup Root",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "Photo Backup Folder",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                if (isCustomBackupRoot) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                                            .padding(horizontal = 5.dp, vertical = 1.dp),
                                    ) {
                                        Text(
                                            text = "Custom",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                            Text(
                                text = effectiveBackupRoot,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DeXButton(
                            onClick = {
                                coroutineScope.launch(Dispatchers.IO) {
                                    runCatching {
                                        val dir = File(effectiveBackupRoot)
                                        if (!dir.exists()) dir.mkdirs()
                                        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                                            Desktop.getDesktop().open(dir)
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            style = downloadDirActionStyle,
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        ) {
                            Text(
                                text = "Open Folder",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }

                        DeXButton(
                            onClick = {
                                coroutineScope.launch {
                                    controller?.isModalDialogOpen = true
                                    try {
                                        val chosen = withContext(Dispatchers.IO) {
                                            val chooser = JFileChooser(effectiveBackupRoot).apply {
                                                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                                                dialogTitle = "Select Auto Photo Backup Folder"
                                                isAcceptAllFileFilterUsed = false
                                            }
                                            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                                chooser.selectedFile?.absolutePath
                                            } else {
                                                null
                                            }
                                        }
                                        if (chosen != null) {
                                            settingsController.setPhotoBackupRootDir(chosen)
                                        }
                                    } finally {
                                        controller?.isModalDialogOpen = false
                                    }
                                }
                            },
                            enabled = canAutoPhotoBackup,
                            modifier = Modifier.weight(1f),
                            style = downloadDirActionStyle,
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        ) {
                            Text(
                                text = "Choose",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }

                        if (isCustomBackupRoot) {
                            DeXButton(
                                onClick = {
                                    coroutineScope.launch { settingsController.setPhotoBackupRootDir("") }
                                },
                                enabled = canAutoPhotoBackup,
                                style = downloadDirActionStyle.copy(horizontalPadding = 10.dp),
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                            ) {
                                Text(
                                    text = "Reset",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }

            // Two-Way Battery Alert Thresholds
            SettingsSectionHeader("Two-Way Battery Alerts")
            SettingsCard {
                SettingsToggleItem(
                    icon = painterResource(DeXIcons.Battery1),
                    title = "Low-Battery Alerts",
                    subtitle = "Alert when paired phone or laptop battery drops below ${batteryPrefs.lowThresholdPct}%",
                    checked = batteryPrefs.enableLowBatteryAlerts,
                    onCheckedChange = { enabled ->
                        coroutineScope.launch { settingsController.setLowBatteryAlertsEnabled(enabled) }
                    },
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Low-Battery Threshold (default 20%)",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SettingsStepperControl(
                        valueText = "${batteryPrefs.lowThresholdPct}%",
                        canDecrease = batteryPrefs.lowThresholdPct > BatteryAlertPrefs.MIN_LOW_THRESHOLD_PCT,
                        canIncrease = batteryPrefs.lowThresholdPct < BatteryAlertPrefs.MAX_LOW_THRESHOLD_PCT,
                        onDecrease = { coroutineScope.launch { settingsController.stepLowBatteryThreshold(-5) } },
                        onIncrease = { coroutineScope.launch { settingsController.stepLowBatteryThreshold(+5) } },
                    )
                }

                SettingsToggleItem(
                    icon = painterResource(DeXIcons.BatteryCharging),
                    title = "Unplug Target Alerts",
                    subtitle = "Alert once when charging phone reaches ${batteryPrefs.unplugTargetPct}%",
                    checked = batteryPrefs.enableUnplugTargetAlerts,
                    onCheckedChange = { enabled ->
                        coroutineScope.launch { settingsController.setUnplugTargetAlertsEnabled(enabled) }
                    },
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Unplug Target Threshold (default 80%)",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SettingsStepperControl(
                        valueText = "${batteryPrefs.unplugTargetPct}%",
                        canDecrease = batteryPrefs.unplugTargetPct > BatteryAlertPrefs.MIN_UNPLUG_TARGET_PCT,
                        canIncrease = batteryPrefs.unplugTargetPct < BatteryAlertPrefs.MAX_UNPLUG_TARGET_PCT,
                        onDecrease = { coroutineScope.launch { settingsController.stepUnplugTargetThreshold(-5) } },
                        onIncrease = { coroutineScope.launch { settingsController.stepUnplugTargetThreshold(+5) } },
                    )
                }

                SettingsToggleItem(
                    icon = painterResource(DeXIcons.Info),
                    title = "Battery Alert Quiet Hours",
                    subtitle = if (batteryPrefs.quietHoursEnabled) {
                        "Suppress alerts from ${SettingsController.formatMinuteOfDay(batteryPrefs.quietHoursStartMinute)} to ${SettingsController.formatMinuteOfDay(batteryPrefs.quietHoursEndMinute)}"
                    } else {
                        "Off — alerts follow Do Not Disturb only"
                    },
                    checked = batteryPrefs.quietHoursEnabled,
                    onCheckedChange = { enabled ->
                        coroutineScope.launch { settingsController.setBatteryQuietHours(enabled) }
                    },
                )

                if (batteryPrefs.quietHoursEnabled) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "Quiet Start",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            SettingsStepperControl(
                                valueText = SettingsController.formatMinuteOfDay(batteryPrefs.quietHoursStartMinute),
                                canDecrease = true,
                                canIncrease = true,
                                onDecrease = {
                                    coroutineScope.launch { settingsController.stepQuietHoursWindow(deltaStartMinutes = -60) }
                                },
                                onIncrease = {
                                    coroutineScope.launch { settingsController.stepQuietHoursWindow(deltaStartMinutes = +60) }
                                },
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "Quiet End",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            SettingsStepperControl(
                                valueText = SettingsController.formatMinuteOfDay(batteryPrefs.quietHoursEndMinute),
                                canDecrease = true,
                                canIncrease = true,
                                onDecrease = {
                                    coroutineScope.launch { settingsController.stepQuietHoursWindow(deltaEndMinutes = -60) }
                                },
                                onIncrease = {
                                    coroutineScope.launch { settingsController.stepQuietHoursWindow(deltaEndMinutes = +60) }
                                },
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SettingsPresetChip(
                                label = "22:00–07:00",
                                selected = batteryPrefs.quietHoursStartMinute == 22 * 60 && batteryPrefs.quietHoursEndMinute == 7 * 60,
                                onClick = {
                                    coroutineScope.launch { settingsController.setQuietHoursRange(22 * 60, 7 * 60) }
                                },
                            )
                            SettingsPresetChip(
                                label = "23:00–07:00",
                                selected = batteryPrefs.quietHoursStartMinute == 23 * 60 && batteryPrefs.quietHoursEndMinute == 7 * 60,
                                onClick = {
                                    coroutineScope.launch { settingsController.setQuietHoursRange(23 * 60, 7 * 60) }
                                },
                            )
                            SettingsPresetChip(
                                label = "00:00–08:00",
                                selected = batteryPrefs.quietHoursStartMinute == 0 && batteryPrefs.quietHoursEndMinute == 8 * 60,
                                onClick = {
                                    coroutineScope.launch { settingsController.setQuietHoursRange(0, 8 * 60) }
                                },
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    DeXButton(
                        onClick = { coroutineScope.launch { settingsController.resetBatteryDefaults() } },
                        style = DeXButtonDefaults.compact.copy(
                            minHeight = 26.dp,
                            horizontalPadding = 10.dp,
                            shadow = DeXButtonShadow.None,
                        ),
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                    ) {
                        Text(
                            text = "Reset Thresholds (20% / 80%)",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.indigo.accessible,
                        )
                    }
                }
            }

            // Identity
            SettingsSectionHeader("Identity")
            SettingsCard {
                var isEditingAlias by remember { mutableStateOf(false) }
                var aliasDraft by remember(deviceAlias, isEditingAlias) { mutableStateOf(deviceAlias) }
                val focusRequester = remember { FocusRequester() }

                LaunchedEffect(isEditingAlias) {
                    if (isEditingAlias) {
                        focusRequester.requestFocus()
                    }
                }

                if (isEditingAlias) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "Edit Device Name",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "${aliasDraft.length}/32",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            // Sleek Input Field
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(34.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                    .border(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                        RoundedCornerShape(8.dp),
                                    )
                                    .padding(horizontal = 10.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                BasicTextField(
                                    value = aliasDraft,
                                    onValueChange = { aliasDraft = it.take(32) },
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(focusRequester)
                                        .onKeyEvent { keyEvent ->
                                            if (keyEvent.type == KeyEventType.KeyDown) {
                                                when (keyEvent.key) {
                                                    Key.Enter -> {
                                                        deviceConfig.alias = aliasDraft.trim()
                                                        isEditingAlias = false
                                                        true
                                                    }

                                                    Key.Escape -> {
                                                        isEditingAlias = false
                                                        true
                                                    }

                                                    else -> false
                                                }
                                            } else {
                                                false
                                            }
                                        },
                                    decorationBox = { innerTextField ->
                                        if (aliasDraft.isEmpty()) {
                                            Text(
                                                text = "e.g. My Studio PC",
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                                fontSize = 13.sp,
                                            )
                                        }
                                        innerTextField()
                                    },
                                )
                            }

                            // Save Button
                            DeXButton(
                                onClick = {
                                    deviceConfig.alias = aliasDraft.trim()
                                    isEditingAlias = false
                                },
                                style = DeXButtonDefaults.compact.copy(
                                    minHeight = 34.dp,
                                    horizontalPadding = 12.dp,
                                    verticalPadding = 0.dp,
                                    spotlight = SpotlightConfig.Focused,
                                ),
                                containerColor = MaterialTheme.colorScheme.primary,
                            ) {
                                Text(
                                    text = "Save",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            }

                            // Cancel Button
                            DeXButton(
                                onClick = { isEditingAlias = false },
                                style = DeXButtonDefaults.compact.copy(
                                    minHeight = 34.dp,
                                    horizontalPadding = 10.dp,
                                    verticalPadding = 0.dp,
                                    spotlight = SpotlightConfig.Focused,
                                ),
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            ) {
                                Text(
                                    text = "Cancel",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else {
                    SettingsItem(
                        icon = painterResource(Res.drawable.ic_fluent_settings),
                        title = "Device Name",
                        subtitle = deviceAlias.ifBlank { "Not set — phones see this name while pairing" },
                        trailing = {
                            DeXButton(
                                onClick = { isEditingAlias = true },
                                style = DeXButtonDefaults.compact.copy(
                                    minHeight = 26.dp,
                                    horizontalPadding = 8.dp,
                                    verticalPadding = 0.dp,
                                    shadow = DeXButtonShadow.None,
                                ),
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            ) {
                                Text(
                                    text = "Edit",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        },
                    )
                }

                SettingsItem(
                    icon = painterResource(Res.drawable.ic_fluent_account_circle),
                    title = "Sign in with Google",
                    subtitle = if (googleProfile.email.isNotBlank()) "Signed in as ${googleProfile.email}" else "Trust all devices signed in with your email",
                    trailing = if (googleProfile.email.isBlank()) {
                        {
                            DeXButton(
                                onClick = {
                                    coroutineScope.launch(Dispatchers.IO) {
                                        try {
                                            com.dexstudios.dex.core.network.LoopbackControlApi.triggerGoogleSignIn()
                                        } catch (e: Exception) {
                                            e.printStackTrace()
                                        }
                                    }
                                },
                                style = DeXButtonDefaults.compact.copy(
                                    minHeight = 26.dp,
                                    horizontalPadding = 8.dp,
                                    verticalPadding = 0.dp,
                                    shadow = DeXButtonShadow.None,
                                ),
                                containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                            ) {
                                Text(
                                    text = "Sign In",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    } else {
                        null
                    },
                )
            }

            // Appearance
            SettingsSectionHeader("Appearance")
            SettingsCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(modifier = Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_fluent_palette),
                                contentDescription = "Theme",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Theme Mode",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = when (themeOverride) {
                                    DeviceConfig.THEME_DARK -> "Dark — high contrast sleek dark mode"
                                    DeviceConfig.THEME_LIGHT -> "Light — clean daylight palette"
                                    else -> "System — follows OS theme automatically"
                                },
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    FluidSegmentedPicker(
                        options = listOf(
                            SegmentOption(value = DeviceConfig.THEME_SYSTEM, label = "System"),
                            SegmentOption(value = DeviceConfig.THEME_LIGHT, label = "Light"),
                            SegmentOption(value = DeviceConfig.THEME_DARK, label = "Dark"),
                        ),
                        selectedOption = themeOverride,
                        onOptionSelected = { deviceConfig.themeOverride = it },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            // Interaction
            SettingsSectionHeader("Interaction")
            SettingsCard {
                SettingsToggleItem(
                    icon = painterResource(Res.drawable.ic_fluent_touch_app),
                    title = "Wiggle-to-Open Menu",
                    subtitle = if (isWiggleEnabled) "Shake cursor horizontally to reveal dock" else "Disabled",
                    checked = isWiggleEnabled,
                    onCheckedChange = { deviceConfig.wiggleEnabled = it },
                )
            }
            // Shortcut reference (read-only): surfaces gestures that have no visible
            // affordance anywhere in the UI. The global-toggle row renders the combo
            // actually registered by GlobalShortcutService via DesktopEnvironment and
            // hides entirely on platforms without one (never advertise a fake shortcut).
            SettingsCard {
                if (com.dexstudios.dex.platform.DesktopEnvironment.globalToggleShortcutHint.isNotEmpty()) {
                    SettingsItem(
                        icon = painterResource(Res.drawable.ic_fluent_computer),
                        title = "Show / Hide DeX",
                        subtitle = "Global shortcut — works even while the menu is hidden",
                        badge = com.dexstudios.dex.platform.DesktopEnvironment.globalToggleShortcutHint,
                    )
                }
                SettingsItem(
                    icon = painterResource(Res.drawable.ic_fluent_bolt),
                    title = "Instant Exit",
                    subtitle = "Hold Shift and click Exit Engine to skip confirmation",
                    badge = "Shift+Click",
                )
                SettingsItem(
                    icon = painterResource(Res.drawable.ic_fluent_info),
                    title = "Force Exit During Transfers",
                    subtitle = "With a transfer running, clicking Exit Engine quits immediately",
                )
            }

            // Storage
            SettingsSectionHeader("Storage")
            SettingsCard {
                val effectiveDownloadDir = downloadDirPref.ifBlank { getDeXDownloadDirectory() }
                val isCustomPath = downloadDirPref.isNotBlank()

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(modifier = Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_fluent_folder),
                                contentDescription = "Download Location",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "Download Location",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                if (isCustomPath) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                                            .padding(horizontal = 5.dp, vertical = 1.dp),
                                    ) {
                                        Text(
                                            text = "Custom",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                            Text(
                                text = effectiveDownloadDir,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DeXButton(
                            onClick = {
                                coroutineScope.launch(Dispatchers.IO) {
                                    try {
                                        val dir = File(effectiveDownloadDir)
                                        if (!dir.exists()) dir.mkdirs()
                                        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                                            Desktop.getDesktop().open(dir)
                                        }
                                    } catch (e: Exception) {
                                        e.printStackTrace()
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            style = downloadDirActionStyle,
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        ) {
                            Text(
                                text = "Open Folder",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }

                        DeXButton(
                            onClick = {
                                coroutineScope.launch {
                                    controller?.isModalDialogOpen = true
                                    try {
                                        val selectedDir = withContext(Dispatchers.IO) {
                                            val chooser = JFileChooser(effectiveDownloadDir).apply {
                                                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                                                dialogTitle = "Select DeX Download Location"
                                                isAcceptAllFileFilterUsed = false
                                            }
                                            val result = chooser.showOpenDialog(null)
                                            if (result == JFileChooser.APPROVE_OPTION) {
                                                chooser.selectedFile?.absolutePath
                                            } else {
                                                null
                                            }
                                        }
                                        if (selectedDir != null) {
                                            deviceConfig.downloadDir = selectedDir
                                        }
                                    } finally {
                                        controller?.isModalDialogOpen = false
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            style = downloadDirActionStyle,
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        ) {
                            Text(
                                text = "Change",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }

                        if (isCustomPath) {
                            DeXButton(
                                onClick = { deviceConfig.downloadDir = "" },
                                style = downloadDirActionStyle.copy(horizontalPadding = 10.dp),
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                            ) {
                                Text(
                                    text = "Reset",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }

            // Developer Tools
            if (com.dexstudios.dex.AppBuildConfig.DEBUG) {
                SettingsSectionHeader("Developer Tools")
                SettingsCard {
                    SettingsItem(
                        icon = painterResource(Res.drawable.ic_fluent_notifications),
                        title = "Overlay Testing Lab",
                        subtitle = "Interactive playground for fluid banners, toasts, and overlays",
                        trailing = {
                            DeXButton(
                                onClick = { showOverlayLab = !showOverlayLab },
                                style = DeXButtonDefaults.compact.copy(
                                    minHeight = 26.dp,
                                    horizontalPadding = 8.dp,
                                    verticalPadding = 0.dp,
                                    shadow = DeXButtonShadow.None,
                                ),
                                containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                            ) {
                                Text(
                                    text = if (showOverlayLab) "Hide" else "Open",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        },
                    )
                    if (showOverlayLab) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(440.dp)
                                .padding(top = 8.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f))
                                .padding(12.dp),
                        ) {
                            OverlayTestingPlayground(
                                overlayManager = overlayManager,
                                controller = controller,
                                onClose = { showOverlayLab = false },
                            )
                        }
                    }
                }
            }

            // Maintenance
            SettingsSectionHeader("Maintenance")
            SettingsCard {
                SettingsItem(
                    icon = painterResource(Res.drawable.ic_fluent_warning),
                    title = "Reset Identity & Trust",
                    subtitle = "Revokes all paired devices and restarts identity",
                    isDanger = true,
                    trailing = {
                        DeXButton(
                            onClick = { showResetConfirm = true },
                            style = DeXButtonDefaults.compact.copy(
                                minHeight = 26.dp,
                                horizontalPadding = 8.dp,
                                verticalPadding = 0.dp,
                                shadow = DeXButtonShadow.None,
                            ),
                            containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.15f),
                        ) {
                            Text(
                                text = "Reset",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    },
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (showConnectionDoctor) {
        ConnectionDoctorDialog(
            onDismiss = { showConnectionDoctor = false },
            doctorService = connectionDoctorService,
            discoveryEngine = discoveryEngine,
        )
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("Reset Identity & Trust?") },
            text = {
                Text(
                    "This signs you out, revokes every paired device and rotates your identity hash. " +
                        "Phones will have to pair again from scratch.",
                )
            },
            confirmButton = {
                DeXButton(
                    onClick = {
                        showResetConfirm = false
                        // Revoke every persisted pairing, then rotate the identity hash so a
                        // previously known auto-trust credential dies with the reset.
                        coroutineScope.launch(Dispatchers.IO) {
                            com.dexstudios.dex.core.network.services.TrustRevocationService.revokeAll(deviceConfig)
                        }
                    },
                    style = DeXButtonDefaults.stadium.copy(horizontalPadding = 16.dp),
                    containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.15f),
                ) {
                    Text("Reset", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                DeXButton(
                    onClick = { showResetConfirm = false },
                    style = DeXButtonDefaults.stadium.copy(horizontalPadding = 16.dp),
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
        )
    }
}

@Composable
private fun SettingsInlineTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .height(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 12.sp,
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier
                .fillMaxWidth()
                .onKeyEvent { keyEvent ->
                    if (keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.Enter) {
                        onSubmit()
                        true
                    } else {
                        false
                    }
                },
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                inner()
            },
        )
    }
}

@Composable
private fun SettingsPresetChip(label: String, selected: Boolean, onClick: () -> Unit) {
    DeXButton(
        onClick = onClick,
        style = DeXButtonDefaults.chip.copy(
            minHeight = 26.dp,
            horizontalPadding = 10.dp,
            verticalPadding = 3.dp,
            border = BorderStroke(
                1.dp,
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
            ),
        ),
        containerColor = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)
        },
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SettingsRemovableChip(label: String, onRemove: () -> Unit) {
    DeXButton(
        onClick = onRemove,
        style = DeXButtonDefaults.chip.copy(
            minHeight = 26.dp,
            horizontalPadding = 10.dp,
            verticalPadding = 3.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ),
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
    ) {
        Text(
            text = "$label ×",
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun SettingsStepperControl(
    valueText: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        DeXButton(
            onClick = onDecrease,
            enabled = canDecrease,
            style = DeXButtonDefaults.compact.copy(
                minHeight = 26.dp,
                horizontalPadding = 8.dp,
                verticalPadding = 0.dp,
                shadow = DeXButtonShadow.None,
            ),
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
        ) {
            Text("−", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        }
        Text(
            text = valueText,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        DeXButton(
            onClick = onIncrease,
            enabled = canIncrease,
            style = DeXButtonDefaults.compact.copy(
                minHeight = 26.dp,
                horizontalPadding = 8.dp,
                verticalPadding = 0.dp,
                shadow = DeXButtonShadow.None,
            ),
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
        ) {
            Text("+", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 6.dp),
    )
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .kyantRim(shape = RoundedCornerShape(14.dp))
            .padding(4.dp),
        content = content,
    )
}

@Composable
private fun SettingsItem(
    icon: Painter,
    title: String,
    subtitle: String,
    badge: String? = null,
    isBadgeDanger: Boolean = false,
    isDanger: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    SettingsItem(
        title = title,
        subtitle = subtitle,
        badge = badge,
        isBadgeDanger = isBadgeDanger,
        isDanger = isDanger,
        trailing = trailing,
        onClick = onClick,
        iconContent = { tint ->
            Icon(
                painter = icon,
                contentDescription = title,
                tint = tint,
                modifier = Modifier.size(22.dp),
            )
        },
    )
}

@Composable
private fun SettingsItem(
    title: String,
    subtitle: String,
    badge: String? = null,
    isBadgeDanger: Boolean = false,
    isDanger: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    iconContent: @Composable (tint: Color) -> Unit,
) {
    val iconTint = if (isDanger) {
        MaterialTheme.colorScheme.error
    } else if (isBadgeDanger) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    val rowContent: @Composable RowScope.() -> Unit = {
        Box(modifier = Modifier.size(32.dp), contentAlignment = Alignment.Center) {
            iconContent(iconTint)
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = if (isDanger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        when {
            trailing != null -> trailing()

            badge != null -> {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isBadgeDanger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = badge,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isBadgeDanger) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
        }
    }

    if (onClick != null) {
        DeXButton(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            style = DeXButtonDefaults.listRow,
            containerColor = Color.Transparent,
            hoverContainerColor = Color.Transparent,
        ) {
            rowContent()
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = DeXButtonDefaults.listRow.horizontalPadding,
                    vertical = DeXButtonDefaults.listRow.verticalPadding,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            rowContent()
        }
    }
}

@Composable
private fun SettingsToggleItem(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    icon: Painter? = null,
    iconContent: (@Composable (tint: Color) -> Unit)? = null,
    enabled: Boolean = true,
) {
    val finalIconContent: @Composable (tint: Color) -> Unit = iconContent ?: { tint ->
        if (icon != null) {
            Icon(
                painter = icon,
                contentDescription = title,
                tint = tint,
                modifier = Modifier.size(22.dp),
            )
        }
    }

    SettingsItem(
        title = title,
        subtitle = subtitle,
        iconContent = finalIconContent,
        trailing = {
            LiquidToggle(
                checked = checked,
                onCheckedChange = if (enabled) onCheckedChange else null,
                enabled = enabled,
            )
        },
    )
}
