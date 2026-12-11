package com.dexstudios.dex

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonDefaults
import com.dexstudios.dex.core.domain.handoff.HandoffParseResult
import com.dexstudios.dex.core.domain.handoff.HandoffParser
import com.dexstudios.dex.core.network.DiscoveredDevice
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.network.services.HandoffSendResult
import com.dexstudios.dex.core.network.services.HandoffService
import com.dexstudios.dex.network.AuthState
import com.dexstudios.dex.network.ClientEngine
import com.dexstudios.dex.network.DeviceConfig
import com.dexstudios.dex.network.DeviceManager
import com.dexstudios.dex.network.DiscoveryEngine
import com.dexstudios.dex.network.PendingShareForwarder
import com.dexstudios.dex.network.SafStorage
import com.dexstudios.dex.network.UploadWorkRequestFactory
import com.dexstudios.dex.network.WebSocketClientService
import com.dexstudios.dex.ui.share.ShareTargetSheetContent
import com.dexstudios.dex.ui.share.UploadProgressContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.koin.android.ext.android.inject
import timber.log.Timber

/**
 * Share-sheet trampoline. Two presentation modes, picked at launch:
 * 1. Direct-send (shortcut tap with a target fingerprint) — no UI, enqueue and exit.
 * 2. In-activity translucent bottom sheet otherwise (Play-Store-safe, no overlay permission).
 *
 * Accepts both file streams (`EXTRA_STREAM`) and plain text / URLs (`EXTRA_TEXT`).
 * The task is excluded from Recents (manifest) so the picker never lingers in the
 * recent-apps list like a regular activity.
 */
class ShareTargetActivity : ComponentActivity() {

    private companion object {
        // Bounded wait for a Direct Share target to appear in discovery before
        // falling back to the sandbox save. Long enough to cover a cold discovery
        // cycle, short enough to keep the tap-to-result feel responsive.
        const val DIRECT_TARGET_DISCOVERY_TIMEOUT_MS = 6_000L
    }

    private val sharedUris = mutableStateListOf<Uri>()
    private var sharedText: String? = null
    private val discoveryEngine: DiscoveryEngine by inject()
    private val clientEngine: ClientEngine by inject()
    private val deviceConfig: DeviceConfig by inject()
    private val clipboardHubService: ClipboardHubService by inject()
    private val handoffService: HandoffService by inject()
    private val webSocketClientService: WebSocketClientService by inject()
    private val featureGate: FeatureGate by inject()

    // True only while the bottom-sheet presentation is on screen.
    // The headless direct-send path must never finish on STOP — leaving the
    // app during its bounded discovery wait should let the transfer proceed.
    private var presentationActive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val notificationPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { _ -> }
        notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)

        // Handle incoming intent (files or plain text / URLs)
        val incomingUris = mutableListOf<Uri>()
        when (intent?.action) {
            Intent.ACTION_SEND -> {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)?.let { incomingUris.add(it) }
                if (incomingUris.isEmpty()) {
                    sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.takeIf { it.isNotEmpty() }
                }
            }

            Intent.ACTION_SEND_MULTIPLE -> {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)?.let { incomingUris.addAll(it) }
            }
        }
        sharedUris.addAll(incomingUris)

        val textPayload = sharedText
        if (sharedUris.isEmpty() && textPayload == null) {
            Toast.makeText(this, getString(R.string.share_no_files), Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val targetFingerprint = intent?.getStringExtra(ShortcutHelper.EXTRA_TARGET_FINGERPRINT)
            // Direct Share launches always carry the tapped shortcut's ID — the system
            // injects it into the merged share intent. It is the authoritative routing
            // key when the chooser drops custom extras. (Constant is an inlined string.)
            ?: intent?.getStringExtra("android.intent.extra.SHORTCUT_ID")
        if (targetFingerprint != null) {
            if (sharedUris.isNotEmpty()) {
                resolveDirectTarget(targetFingerprint)
            } else if (textPayload != null) {
                val alias = DeviceManager.pairedAliases[targetFingerprint] ?: "Device"
                sendSharedText(textPayload, targetFingerprint, alias, asHandoff = HandoffParser.parse(textPayload) is HandoffParseResult.Valid)
            }
            return
        }

        if (textPayload != null && sharedUris.isEmpty()) {
            presentTextShareSheet(textPayload)
            return
        }

        Timber.i("ShareTarget: bottom-sheet presentation")
        presentAsBottomSheet()
    }

    override fun onStop() {
        super.onStop()
        // Leaving the app (HOME gesture, task switch) exits the share picker exactly
        // like the back gesture: the panel is torn down immediately instead of
        // lingering over the launcher or rotting inside a backgrounded task.
        if (presentationActive) {
            finish()
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    private fun presentTextShareSheet(text: String) {
        presentationActive = true
        val parsed = HandoffParser.parse(text)
        val canHandoff = parsed is HandoffParseResult.Valid
        setContent {
            MaterialTheme {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                var showSheet by remember { mutableStateOf(true) }
                val discoveredDevices by discoveryEngine.devices.collectAsStateWithLifecycle()
                val (trustedLocal, _) = remember(discoveredDevices) { partitionDevices(discoveredDevices) }
                val connectedFp = webSocketClientService.connectedFingerprint
                val targetDevice = trustedLocal.firstOrNull { it.info.fingerprint == connectedFp }
                    ?: trustedLocal.firstOrNull()
                val targetFp = connectedFp?.takeIf { it.isNotBlank() }
                    ?: targetDevice?.info?.fingerprint
                    ?: AuthState.pairedFingerprints.firstOrNull()
                val targetAlias = webSocketClientService.connectedAlias?.takeIf { it.isNotBlank() }
                    ?: targetDevice?.info?.alias
                    ?: targetFp?.let { DeviceManager.pairedAliases[it] }
                    ?: "Paired Device"

                if (showSheet) {
                    ModalBottomSheet(
                        onDismissRequest = {
                            showSheet = false
                            finish()
                        },
                        sheetState = sheetState,
                        containerColor = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(topStart = 40.dp, topEnd = 40.dp),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                        ) {
                            Text(
                                text = "Send to DeX",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(20.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                if (canHandoff && targetFp != null) {
                                    DeXButton(
                                        onClick = {
                                            showSheet = false
                                            sendSharedText(text, targetFp, targetAlias, asHandoff = true)
                                        },
                                        modifier = Modifier.weight(1f).height(50.dp),
                                        style = DeXButtonDefaults.pill,
                                        containerColor = MaterialTheme.colorScheme.primary,
                                    ) {
                                        Text(
                                            text = "Open on $targetAlias",
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                DeXButton(
                                    onClick = {
                                        showSheet = false
                                        sendSharedText(text, targetFp, targetAlias, asHandoff = false)
                                    },
                                    modifier = Modifier.weight(1f).height(50.dp),
                                    style = DeXButtonDefaults.pill,
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                ) {
                                    Text(
                                        text = "Copy to Clipboard",
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Spacer(Modifier.height(16.dp))
                        }
                    }
                }
            }
        }
    }

    private fun sendSharedText(text: String, targetFingerprint: String?, targetAlias: String, asHandoff: Boolean) {
        lifecycleScope.launch {
            val message = if (asHandoff && targetFingerprint != null) {
                when (
                    handoffService.sendHandoff(
                        targetFingerprint = targetFingerprint,
                        targetAlias = targetAlias,
                        rawInput = text,
                        enqueueIfOffline = true,
                    )
                ) {
                    is HandoffSendResult.Sent -> "Opened on $targetAlias"
                    is HandoffSendResult.QueuedOffline -> "Queued link for $targetAlias"
                    is HandoffSendResult.FailedDelivery -> "Could not reach $targetAlias"
                    is HandoffSendResult.Rejected -> "Unsupported link format"
                }
            } else {
                val res = clipboardHubService.onLocalTextCopied(
                    text = text,
                    sourceApp = "share_sheet",
                    isSensitive = false,
                    targetFingerprint = targetFingerprint,
                )
                when {
                    res.syncedToPeer -> "Sent to $targetAlias clipboard"
                    !targetFingerprint.isNullOrBlank() -> "Queued for $targetAlias (offline)"
                    else -> "Saved to DeX Clipboard Hub"
                }
            }
            Toast.makeText(this@ShareTargetActivity, message, Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    /**
     * Translucent activity hosting a ModalBottomSheet device picker.
     */
    @OptIn(ExperimentalMaterial3Api::class)
    private fun presentAsBottomSheet() {
        presentationActive = true
        setContent {
            MaterialTheme {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                var showSheet by remember { mutableStateOf(true) }
                val discoveredDevices by discoveryEngine.devices.collectAsStateWithLifecycle()
                val uploadState by clientEngine.uploadState.collectAsStateWithLifecycle()
                val (trustedLocal, untrustedDevices) = remember(discoveredDevices) {
                    partitionDevices(discoveredDevices)
                }

                if (showSheet) {
                    ModalBottomSheet(
                        onDismissRequest = {
                            showSheet = false
                            finish()
                        },
                        sheetState = sheetState,
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 8.dp,
                        shape = RoundedCornerShape(topStart = 40.dp, topEnd = 40.dp),
                    ) {
                        if (uploadState.isUploading || uploadState.isSuccess || uploadState.error != null) {
                            UploadProgressContent(
                                uploadState = uploadState,
                                onCancel = { clientEngine.cancelUpload(this@ShareTargetActivity) },
                                onDone = { finish() },
                                onRetry = { clientEngine.resetUploadState() },
                            )
                        } else {
                            ShareTargetSheetContent(
                                sharedUris = sharedUris,
                                trustedDevices = trustedLocal,
                                untrustedDevices = untrustedDevices,
                                onSaveToSandbox = {
                                    saveToSandbox()
                                    showSheet = false
                                },
                                onSendToDevice = { device ->
                                    sendUrisToDevice(device, sharedUris) {
                                        startActivity(Intent(this@ShareTargetActivity, MainActivity::class.java))
                                        finish()
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    private fun partitionDevices(discovered: Map<String, DiscoveredDevice>): Pair<List<DiscoveredDevice>, List<DiscoveredDevice>> = discovered.values.partition { device ->
        AuthState.pairedFingerprints.contains(device.info.fingerprint) ||
            (device.info.identityHash != null && device.info.identityHash == deviceConfig.identityHash)
    }

    /**
     * Routing for a Direct Share tap on a specific shortcut. Discovery gets a short
     * window to surface the target — the PC is frequently already broadcasting but not
     * yet in the map when the sheet resolves (cold process, wake from sleep). Falls
     * back to the sandbox save when the PC genuinely never appears.
     */
    private fun resolveDirectTarget(fingerprint: String) {
        lifecycleScope.launch {
            val device = withTimeoutOrNull(DIRECT_TARGET_DISCOVERY_TIMEOUT_MS) {
                discoveryEngine.devices
                    .firstOrNull { it.containsKey(fingerprint) }
                    ?.getValue(fingerprint)
            }
            if (device != null) {
                sendUrisToDevice(device, sharedUris) { finish() }
            } else {
                // True AirDrop behavior: keep the share alive behind an ongoing
                // notification and fire it the moment the PC appears, instead of
                // dumping the files into the sandbox. The alias comes from the
                // persisted Direct Share store when known.
                PendingShareForwarder.enqueue(
                    this@ShareTargetActivity,
                    fingerprint,
                    DeviceManager.pairedAliases[fingerprint] ?: "PC",
                    sharedUris.toList(),
                )
                finish()
            }
        }
    }

    private var isEnqueuing = false

    private fun sendUrisToDevice(device: DiscoveredDevice, uris: List<Uri>, onEnqueued: () -> Unit = {}) {
        if ((device.viaWan || device.viaRoster) && !featureGate.canUseWanRelay()) {
            Toast.makeText(this, "DeX Pro unlocks WAN & Cloud Relay transfers", Toast.LENGTH_LONG).show()
            return
        }
        if (isEnqueuing) return
        val pendingUris = uris.toList()
        isEnqueuing = true
        lifecycleScope.launch {
            try {
                val urisJson = withContext(Dispatchers.IO) { Json.encodeToString(pendingUris.map { it.toString() }) }
                clientEngine.activeWorkId = UploadWorkRequestFactory.enqueue(this@ShareTargetActivity, device, urisJson)
                onEnqueued()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Cannot queue shared files")
                Toast.makeText(this@ShareTargetActivity, "Could not queue files. Please try again.", Toast.LENGTH_LONG).show()
            } finally {
                isEnqueuing = false
            }
        }
    }

    private fun saveToSandbox() {
        lifecycleScope.launch {
            val successCount = withContext(Dispatchers.IO) {
                SafStorage.saveUrisToSandbox(this@ShareTargetActivity, sharedUris.toList())
            }
            if (successCount == sharedUris.size) {
                Toast.makeText(this@ShareTargetActivity, "Saved to DeX Sandbox", Toast.LENGTH_SHORT).show()
            } else if (successCount > 0) {
                Toast.makeText(this@ShareTargetActivity, "Saved $successCount of ${sharedUris.size} files", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this@ShareTargetActivity, "Failed to save files. Grant folder access in Settings.", Toast.LENGTH_LONG).show()
            }
            finish()
        }
    }
}
