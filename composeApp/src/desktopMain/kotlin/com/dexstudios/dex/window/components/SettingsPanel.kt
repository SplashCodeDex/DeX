package com.dexstudios.dex.window.components
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dexstudios.dex.core.designsystem.components.FluidSegmentedPicker
import com.dexstudios.dex.core.designsystem.components.SegmentOption
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonDefaults
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonShadow
import com.dexstudios.dex.core.designsystem.components.glass.LiquidToggle
import com.dexstudios.dex.core.designsystem.components.glass.shinyGlare
import com.dexstudios.dex.core.designsystem.components.spotlight.SpotlightConfig
import com.dexstudios.dex.core.designsystem.generated.resources.Res
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_account_circle
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_bolt
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_clipboard
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_computer
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_do_not_disturb
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_folder
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_info
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_notifications
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_palette
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_settings
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_touch_app
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_tune
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_warning
import com.dexstudios.dex.core.designsystem.generated.resources.profile_avatar
import com.dexstudios.dex.core.designsystem.icons.AnimatedDndBell
import com.dexstudios.dex.core.designsystem.theme.DeXTheme
import com.dexstudios.dex.core.network.DeviceConfig
import com.dexstudios.dex.mirror.toImageBitmap
import com.dexstudios.dex.overlay.OverlayManager
import com.dexstudios.dex.window.DockedWindowStateController
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource
import org.koin.compose.koinInject
import java.awt.Desktop
import java.io.File
import javax.swing.JFileChooser

/**
 * Geometry for the download-location action trio. Open Folder, Change and Reset were three
 * byte-for-byte chains differing only in label and action, and they now share this definition;
 * the 1dp outline that used to be hand-painted on each is folded into the fill alpha instead,
 * because a shadow plus a glare rim already describes the edge.
 */
private val downloadDirActionStyle = DeXButtonDefaults.compact.copy(
    minHeight = 32.dp,
    horizontalPadding = 12.dp,
    verticalPadding = 0.dp,
)

/**
 * SettingsPanel:
 * - Profile & Account header (avatar — Google picture when signed in, display name, email,
 *   Sign Out; neutral placeholders when signed out, never fabricated account data)
 * - Categorized preferences:
 *   1. Connection (Do Not Disturb switch, Notification Sounds switch, Clipboard Sync switch)
 *   2. Dev Tools (ADB Connect & Auto-Connect Hotspot)
 *   3. Identity (Device Name editor, Google OAuth loopback sign-in)
 *   4. Appearance (Theme: System / Dark / Light)
 *   5. Interaction (Wiggle-to-Open Menu switch + read-only shortcut reference card)
 *   6. Storage (Download Location folder chooser — persisted via DeviceConfig.downloadDir;
 *      the modal-dialog guard is raised during pick)
 *   7. Maintenance (Reset Identity & Trust behind a confirmation dialog)
 */
@Composable
fun SettingsPanel(
    onClose: () -> Unit = {},
    controller: DockedWindowStateController? = null,
    modifier: Modifier = Modifier,
    deviceConfig: DeviceConfig = koinInject(),
    discoveryEngine: com.dexstudios.dex.core.network.DiscoveryEngine = koinInject(),
    overlayManager: OverlayManager = koinInject(),
) {
    val coroutineScope = rememberCoroutineScope()
    val googleProfile by deviceConfig.googleProfileFlow.collectAsState()
    val isDndActive by deviceConfig.dndEnabledFlow.collectAsState()
    val isNotificationSoundEnabled by deviceConfig.notificationSoundEnabledFlow.collectAsState()
    val isClipboardSyncEnabled by deviceConfig.clipboardSyncEnabledFlow.collectAsState()
    val themeOverride by deviceConfig.themeOverrideFlow.collectAsState()
    val isWiggleEnabled by deviceConfig.wiggleEnabledFlow.collectAsState()
    val downloadDirPref by deviceConfig.downloadDirFlow.collectAsState()
    val deviceAlias by deviceConfig.aliasFlow.collectAsState()
    var showResetConfirm by remember { mutableStateOf(false) }
    var showOverlayLab by remember { mutableStateOf(false) }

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
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .shinyGlare(shape = RoundedCornerShape(18.dp))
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
                    .shinyGlare(shape = RoundedCornerShape(16.dp))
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

            // Connection Settings
            SettingsSectionHeader("Connection")
            SettingsCard {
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
                SettingsToggleItem(
                    icon = painterResource(Res.drawable.ic_fluent_clipboard),
                    title = "Clipboard Sync",
                    subtitle = "Seamlessly sync copied text and images with phone",
                    checked = isClipboardSyncEnabled,
                    onCheckedChange = { deviceConfig.clipboardSyncEnabled = it },
                )
            }

            // Developer Tools
            SettingsSectionHeader("Developer Tools")
            SettingsCard {
                if (com.dexstudios.dex.AppBuildConfig.DEBUG) {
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

                    // Action Buttons: Open Folder & Change Location — the former twin chains,
                    // now one style, differing only in the label and the action.
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // Open Folder Button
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

                        // Change Button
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
                            // Reset Button — same geometry, quieter fill, danger label.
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
            .shinyGlare(shape = RoundedCornerShape(14.dp))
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

    // A row is only a button when it does something. Static rows keep a plain Row so a label that
    // is not interactive does not carry a press state, and they borrow the same metrics so the
    // two kinds stay aligned down the list.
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

    // No row-level onClick: the label and icon are descriptive, not controls. Only the toggle
    // itself is a hit target, so a click on "Clipboard Sync" can never flip a setting the user
    // was only reading — and a missed click can never be mistaken for a broken switch.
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
