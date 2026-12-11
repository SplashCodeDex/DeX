package com.dexstudios.dex.ui.main

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dexstudios.dex.core.data.ClipboardHistoryDataStore
import com.dexstudios.dex.core.domain.battery.BatteryTelemetryReading
import com.dexstudios.dex.core.domain.clipboard.ClipboardHistoryItem
import com.dexstudios.dex.core.domain.clipboard.SmartContextChip
import com.dexstudios.dex.core.domain.entitlement.EntitlementSnapshot
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureAccessDecision
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.domain.notifications.NotificationHoldState
import com.dexstudios.dex.core.domain.queue.OfflineQueueItem
import com.dexstudios.dex.core.network.DiscoveredDevice
import com.dexstudios.dex.core.network.services.BatteryMonitorService
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.network.services.ConnectionDoctorService
import com.dexstudios.dex.core.network.services.MediaContinuityService
import com.dexstudios.dex.core.network.services.MultiDeviceDecision
import com.dexstudios.dex.core.network.services.NotificationMirrorService
import com.dexstudios.dex.core.network.services.OfflineQueueCoordinator
import com.dexstudios.dex.core.network.services.PhotoBackupService
import com.dexstudios.dex.core.network.storage.TimelineRepository
import com.dexstudios.dex.core.protocol.MediaCommandPayload
import com.dexstudios.dex.core.protocol.MediaStatePayload
import com.dexstudios.dex.media.ActiveAndroidPlayOnPhone
import com.dexstudios.dex.media.PhoneMediaSessionController
import com.dexstudios.dex.media.PlayOnPhoneReceiver
import com.dexstudios.dex.network.ClientEngine
import com.dexstudios.dex.network.ClipboardSyncManager
import com.dexstudios.dex.network.DeviceConfig
import com.dexstudios.dex.network.DeviceManager
import com.dexstudios.dex.network.DiscoveryEngine
import com.dexstudios.dex.network.HandoffLauncher
import com.dexstudios.dex.network.OfflineQueueBridge
import com.dexstudios.dex.network.WebSocketClientService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainScreenViewModel(
    val discoveryEngine: DiscoveryEngine,
    val clientEngine: ClientEngine,
    private val webSocketClientService: WebSocketClientService,
    val featureGate: FeatureGate? = null,
    val clipboardHubService: ClipboardHubService? = null,
    val offlineQueueCoordinator: OfflineQueueCoordinator? = null,
    val mediaContinuityService: MediaContinuityService? = null,
    val notificationMirrorService: NotificationMirrorService? = null,
    val photoBackupService: PhotoBackupService? = null,
    val batteryMonitorService: BatteryMonitorService? = null,
    val connectionDoctorService: ConnectionDoctorService? = null,
    val timelineRepository: TimelineRepository? = null,
    val playOnPhoneReceiver: PlayOnPhoneReceiver? = null,
    val handoffLauncher: HandoffLauncher? = null,
    val deviceConfig: DeviceConfig? = null,
    val clipboardHistoryDataStore: ClipboardHistoryDataStore? = null,
    val offlineQueueBridge: OfflineQueueBridge? = null,
    val phoneMediaSessionController: PhoneMediaSessionController? = null,
) : ViewModel() {

    private val fallbackEntitlement = MutableStateFlow(EntitlementSnapshot())
    private val fallbackClips = MutableStateFlow<List<ClipboardHistoryItem>>(emptyList())
    private val fallbackIncognito = MutableStateFlow(false)
    private val fallbackQueue = MutableStateFlow<List<OfflineQueueItem>>(emptyList())
    private val fallbackRemoteMedia = MutableStateFlow<Map<String, MediaStatePayload>>(emptyMap())
    private val fallbackLocalMedia = MutableStateFlow<MediaStatePayload?>(null)
    private val fallbackPlayOnPhone = MutableStateFlow<ActiveAndroidPlayOnPhone?>(null)
    private val fallbackBatteries = MutableStateFlow<Map<String, BatteryTelemetryReading>>(emptyMap())
    private val fallbackHoldState = MutableStateFlow<NotificationHoldState?>(null)

    val uiState: StateFlow<MainScreenUiState> =
        discoveryEngine.devices
            .map<Map<String, DiscoveredDevice>, MainScreenUiState> { devicesMap -> MainScreenUiState.Success(devicesMap.values.toList()) }
            .catch { emit(MainScreenUiState.Error(it)) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MainScreenUiState.Loading)

    val entitlement: StateFlow<EntitlementSnapshot> =
        featureGate?.entitlementFlow ?: fallbackEntitlement

    val clipboardItems: StateFlow<List<ClipboardHistoryItem>> =
        clipboardHubService?.items ?: fallbackClips

    val clipboardIncognito: StateFlow<Boolean> =
        clipboardHubService?.incognitoMode ?: fallbackIncognito

    val offlineQueueItems: StateFlow<List<OfflineQueueItem>> =
        offlineQueueCoordinator?.items ?: fallbackQueue

    val remoteMediaStates: StateFlow<Map<String, MediaStatePayload>> =
        mediaContinuityService?.remoteMediaStates ?: fallbackRemoteMedia

    val localMediaState: StateFlow<MediaStatePayload?> =
        mediaContinuityService?.localMediaState ?: fallbackLocalMedia

    val activePlayOnPhone: StateFlow<ActiveAndroidPlayOnPhone?> =
        playOnPhoneReceiver?.activeSession ?: fallbackPlayOnPhone

    val peerBatteries: StateFlow<Map<String, BatteryTelemetryReading>> =
        batteryMonitorService?.peerBatteries ?: fallbackBatteries

    val remoteNotificationHoldState: StateFlow<NotificationHoldState?> =
        notificationMirrorService?.remoteHoldState ?: fallbackHoldState

    val isSessionTrustedState: StateFlow<Boolean> =
        webSocketClientService.isSessionTrustedFlow

    val connectedPeerAliasState: StateFlow<String?> =
        webSocketClientService.connectedAliasFlow

    val connectedPeerFingerprintState: StateFlow<String?> =
        webSocketClientService.connectedFingerprintFlow

    // ---- Central Pro Policy Checks (strictly delegated to FeatureGate) ----

    fun isPro(): Boolean = featureGate?.isPro == true || entitlement.value.tier == EntitlementTier.PRO

    fun isFeatureAllowed(feature: GatedFeature): Boolean = featureGate?.isAllowed(feature) == true

    fun canPinClipboardItems(): Boolean = featureGate?.canPinClipboardItems() == true

    fun canUseWanRelay(): Boolean = featureGate?.canUseWanRelay() == true

    fun canUseAutoPhotoBackup(): Boolean = featureGate?.isAllowed(GatedFeature.AUTO_PHOTO_BACKUP) == true

    fun canUseWalkAwayHide(): Boolean = featureGate?.isAllowed(GatedFeature.WALK_AWAY_NOTIFICATION_HIDE) == true

    fun canUsePlayOnPhone(): Boolean = featureGate?.isAllowed(GatedFeature.PLAY_ON_PHONE) == true

    fun canPairMultiDevice(): Boolean = featureGate?.isAllowed(GatedFeature.MULTI_DEVICE_UNLIMITED) == true

    fun isSessionTrusted(): Boolean = webSocketClientService.isSessionTrusted

    fun connectedPeerAlias(): String? = webSocketClientService.connectedAlias

    fun connectedPeerFingerprint(): String? = webSocketClientService.connectedFingerprint

    fun peerAliasFor(fingerprint: String, discoveredDevices: List<DiscoveredDevice> = emptyList()): String {
        discoveredDevices.firstOrNull { it.info.fingerprint == fingerprint }
            ?.info
            ?.alias
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        DeviceManager.pairedAliases[fingerprint]?.takeIf { it.isNotBlank() }?.let { return it }
        return fingerprint.take(8).ifBlank { "Paired Device" }
    }

    // ---- Pairing & Multi-Device Connection ----

    fun requestPairing(device: DiscoveredDevice, onResult: (Boolean) -> Unit = {}) {
        // Phone-initiated pairing: ask the PC to push a PIN prompt back to this phone.
        // Trust is established via the PIN exchange; this alone never marks the device as paired.
        // Connects to the tapped PC first (the phone auto-connects to only one target PC, so a
        // different discovered PC needs an explicit switch) and reports the result on the UI thread.
        webSocketClientService.requestPairingWith(device) { ok ->
            viewModelScope.launch { onResult(ok) }
        }
    }

    fun requestUnpair(device: DiscoveredDevice, onResult: (Boolean) -> Unit = {}) {
        // Asks the PC to forget this device from its paired_devices.json.
        webSocketClientService.requestUnpairWith(device) { ok ->
            viewModelScope.launch { onResult(ok) }
        }
    }

    fun connectPeerWithPolicy(device: DiscoveredDevice, onUpgradeRequired: () -> Unit = {}, onConnected: () -> Unit = {}): MultiDeviceDecision {
        val decision = webSocketClientService.connectToPeer(device, onConnected)
        if (decision is MultiDeviceDecision.UpgradeRequired) {
            onUpgradeRequired()
        }
        return decision
    }

    // ---- Clipboard Hub Actions ----

    fun toggleClipboardIncognito(enabled: Boolean) {
        viewModelScope.launch {
            clipboardHubService?.setIncognito(enabled)
        }
    }

    fun togglePinClipboardItem(item: ClipboardHistoryItem, onUpgradeRequired: () -> Unit = {}) {
        val svc = clipboardHubService ?: return
        viewModelScope.launch {
            if (item.pinned) {
                svc.unpin(item.id)
            } else {
                val decision = svc.pin(item.id)
                if (decision is FeatureAccessDecision.UpgradeRequired) {
                    onUpgradeRequired()
                }
            }
        }
    }

    fun reorderPinnedClips(orderedIds: List<String>) {
        viewModelScope.launch {
            clipboardHubService?.reorderPins(orderedIds)
        }
    }

    fun deleteClipboardItem(id: String) {
        viewModelScope.launch {
            clipboardHubService?.delete(id)
        }
    }

    fun clearRecentClipboardItems() {
        viewModelScope.launch {
            clipboardHubService?.clearAll(keepPinned = true)
        }
    }

    fun copyClipToDeviceClipboard(context: Context, item: ClipboardHistoryItem): Boolean {
        val text = item.text?.takeIf { it.isNotBlank() } ?: return false
        ClipboardSyncManager.applyRemoteText(context, text)
        return true
    }

    fun launchSmartChip(chip: SmartContextChip): Boolean = handoffLauncher?.launchSmartChip(chip) == true

    // ---- Offline Queue Actions ----

    fun cancelOfflineQueueItem(queueId: String) {
        viewModelScope.launch {
            offlineQueueCoordinator?.cancel(queueId)
        }
    }

    fun cancelAllOfflineQueueItems(targetFingerprint: String? = null) {
        viewModelScope.launch {
            offlineQueueCoordinator?.cancelAll(targetFingerprint)
        }
    }

    suspend fun enqueueUrisForOfflinePeer(targetFingerprint: String, uris: List<Uri>): Int = offlineQueueBridge?.enqueueUrisForOfflinePeer(targetFingerprint, uris) ?: 0

    // ---- Now Playing & Play on Phone Actions ----

    fun sendRemoteMediaCommand(targetFingerprint: String, command: MediaCommandPayload) {
        viewModelScope.launch {
            mediaContinuityService?.sendMediaCommand(targetFingerprint, command)
        }
    }

    fun sendLocalMediaCommand(command: MediaCommandPayload): Boolean = phoneMediaSessionController?.executeLocalCommand(command) == true

    fun stopPlayOnPhone(sessionId: String? = null) {
        val activeId = sessionId ?: playOnPhoneReceiver?.activeSession?.value?.sessionId
        playOnPhoneReceiver?.dismissActiveSession()
        mediaContinuityService?.stopPlayOnPhone(activeId)
    }
}

sealed interface MainScreenUiState {
    object Loading : MainScreenUiState

    data class Error(val throwable: Throwable) : MainScreenUiState

    data class Success(val data: List<DiscoveredDevice>) : MainScreenUiState
}
