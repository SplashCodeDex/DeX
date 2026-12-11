package com.dexstudios.dex.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.dexstudios.dex.core.data.di.dataModule
import com.dexstudios.dex.core.domain.capability.CapabilityRegistry
import com.dexstudios.dex.core.domain.clipboard.ClipboardHistoryStore
import com.dexstudios.dex.core.domain.diagnostics.EnvironmentProbePort
import com.dexstudios.dex.core.domain.entitlement.EntitlementStore
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.notifications.CallMediaCoordinator
import com.dexstudios.dex.core.domain.photos.PhotoBackupIndex
import com.dexstudios.dex.core.domain.queue.FileIntegrityChecker
import com.dexstudios.dex.core.domain.queue.OfflineQueueStore
import com.dexstudios.dex.core.network.AndroidEnvironmentProbePort
import com.dexstudios.dex.core.network.HardwareTelemetry
import com.dexstudios.dex.core.network.HashUtils
import com.dexstudios.dex.core.network.localAdvertisedCapabilities
import com.dexstudios.dex.core.network.services.BatteryMonitorService
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.network.services.ConnectionDoctorService
import com.dexstudios.dex.core.network.services.HandoffService
import com.dexstudios.dex.core.network.services.MediaContinuityService
import com.dexstudios.dex.core.network.services.MultiDevicePolicy
import com.dexstudios.dex.core.network.services.NotificationMirrorService
import com.dexstudios.dex.core.network.services.OfflineQueueCoordinator
import com.dexstudios.dex.core.network.services.PhotoBackupService
import com.dexstudios.dex.core.network.services.PhotoGalleryService
import com.dexstudios.dex.core.network.storage.DataStoreClipboardHistoryStore
import com.dexstudios.dex.core.network.storage.DataStoreEntitlementStore
import com.dexstudios.dex.core.network.storage.DataStoreOfflineQueueStore
import com.dexstudios.dex.core.network.storage.DataStorePhotoBackupIndex
import com.dexstudios.dex.core.network.storage.TimelineRepository
import com.dexstudios.dex.media.PhoneMediaSessionController
import com.dexstudios.dex.media.PlayOnPhoneReceiver
import com.dexstudios.dex.network.AndroidConnectionDoctorProbe
import com.dexstudios.dex.network.AndroidFileIntegrityChecker
import com.dexstudios.dex.network.AndroidHardwareTelemetry
import com.dexstudios.dex.network.ClientEngine
import com.dexstudios.dex.network.ClipboardSyncManager
import com.dexstudios.dex.network.DeviceConfig
import com.dexstudios.dex.network.DiscoveryEngine
import com.dexstudios.dex.network.FileShareManager
import com.dexstudios.dex.network.HandoffLauncher
import com.dexstudios.dex.network.MessageHandler
import com.dexstudios.dex.network.NotificationHelper
import com.dexstudios.dex.network.OfflineQueueBridge
import com.dexstudios.dex.network.PunchSession
import com.dexstudios.dex.network.QuicClient
import com.dexstudios.dex.network.TransferHistory
import com.dexstudios.dex.network.WebSocketClientService
import com.dexstudios.dex.network.dataStore
import com.dexstudios.dex.photos.PhonePhotoProvider
import com.dexstudios.dex.proximity.BleProximityMonitor
import com.dexstudios.dex.ui.main.MainScreenViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.koin.android.ext.koin.androidContext
import org.koin.core.Koin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.bind
import org.koin.dsl.module
import java.util.TimeZone
import com.dexstudios.dex.core.network.TransferRecord as SharedTransferRecord

private val timelineBridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

private fun androidTransfersAsSharedFlow(): StateFlow<List<SharedTransferRecord>> = TransferHistory.items
        .map { list ->
            list.map { rec ->
                SharedTransferRecord(
                    id = rec.id,
                    name = rec.name,
                    size = rec.size,
                    timestamp = rec.timestamp,
                    direction = rec.direction,
                    uri = rec.uri,
                    peerDevice = rec.peerDevice,
                    status = rec.status,
                )
            }
        }
        .stateIn(timelineBridgeScope, SharingStarted.Eagerly, emptyList())

val appModule = module {
    // Shared DataStore<Preferences> used by both DeviceConfig and :core:data Wave 2 stores
    single<DataStore<Preferences>> { androidContext().dataStore }
    includes(dataModule)

    // ---- Wave 1–2 Shared Core Domain Adapters & Services ----
    single { DataStoreEntitlementStore(storage = get()) } bind EntitlementStore::class
    single { FeatureGate(store = get()) }
    single { DataStoreOfflineQueueStore(storage = get()) } bind OfflineQueueStore::class
    single { DataStoreClipboardHistoryStore(backing = get()) } bind ClipboardHistoryStore::class
    single { DataStorePhotoBackupIndex(backing = get()) } bind PhotoBackupIndex::class

    single<FileIntegrityChecker> { AndroidFileIntegrityChecker(androidContext()) }
    single {
        AndroidEnvironmentProbePort().also { probe ->
            AndroidConnectionDoctorProbe.attachTo(androidContext(), probe)
        }
    } bind EnvironmentProbePort::class

    single<HardwareTelemetry> { AndroidHardwareTelemetry(androidContext()) }
    single {
        CapabilityRegistry(
            localCapabilities = localAdvertisedCapabilities(),
            featureGate = get(),
            nowMillis = { HashUtils.currentTimeMillis() },
        )
    }
    single { MultiDevicePolicy(featureGate = get()) }
    single { ConnectionDoctorService(probe = get()) }

    single { DeviceConfig(androidContext()) }
    single { NotificationHelper(androidContext()) }
    single(createdAtStart = true) { QuicClient(androidContext()) }
    single { ClientEngine(quicClient = get(), deviceConfig = get(), context = androidContext()) }
    single { DiscoveryEngine(get(), androidContext()) }
    single { FileShareManager(get(), get(), androidContext()) }

    single {
        OfflineQueueCoordinator(
            store = get(),
            featureGate = get(),
            integrityChecker = get(),
        )
    }
    single {
        ClipboardHubService(
            historyStore = get(),
            featureGate = get(),
            localFingerprintProvider = { get<DeviceConfig>().fingerprint },
            localAliasProvider = { get<DeviceConfig>().alias.ifBlank { android.os.Build.MODEL ?: "Android" } },
        ).also { hub ->
            hub.offlineQueueCoordinator = get()
        }
    }
    single {
        TimelineRepository(
            clipboardItemsFlow = get<ClipboardHubService>().items,
            handoffStore = get(),
            transfersFlow = androidTransfersAsSharedFlow(),
            localFingerprintProvider = { get<DeviceConfig>().fingerprint },
            tzOffsetMinutesProvider = { TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000 },
        )
    }
    single { HandoffLauncher(androidContext()) }
    single {
        HandoffService(
            timelineRepository = get(),
            offlineQueueCoordinator = get(),
        ).also { svc ->
            val launcher: HandoffLauncher = get()
            svc.platformLauncher = { parsed -> launcher.launch(parsed) }
        }
    }
    single {
        MediaContinuityService(
            featureGate = get(),
            capabilityRegistry = get(),
            handoffService = get(),
        )
    } bind CallMediaCoordinator::class
    single {
        NotificationMirrorService(
            prefsStore = get(),
            featureGate = get(),
            callMediaCoordinator = get(),
        )
    }
    single { PhotoGalleryService() }
    single {
        PhotoBackupService(
            index = get(),
            featureGate = get(),
            tzOffsetMinutesProvider = { TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000 },
        )
    }
    single {
        BatteryMonitorService(
            prefsStore = get(),
            hardwareTelemetry = get(),
        )
    }

    // ---- Android Network Stack (wired to Wave 2 services) ----
    single {
        MessageHandler(
            deviceConfig = get(),
            context = androidContext(),
            notificationHelper = get(),
            fileShareManager = get(),
            capabilityRegistry = get(),
            clipboardHubService = get(),
            handoffService = get(),
            notificationMirrorService = get(),
            photoGalleryService = get(),
            photoBackupService = get(),
            mediaContinuityService = get(),
            batteryMonitorService = get(),
        )
    }
    single {
        WebSocketClientService(
            deviceConfig = get(),
            discoveryEngine = get(),
            messageHandler = get(),
            context = androidContext(),
            capabilityRegistry = get(),
            offlineQueueCoordinator = get(),
            batteryMonitorService = get(),
            mediaContinuityService = get(),
            notificationMirrorService = get(),
            multiDevicePolicy = get(),
        )
    }
    single {
        ClipboardSyncManager(
            context = androidContext(),
            webSocketClientService = get(),
            clientEngine = get(),
            deviceConfig = get(),
            clipboardHubService = get(),
        )
    }
    single { PunchSession(get(), get(), get(), androidContext()) }

    // ---- Wave 3 Android Continuity Bridges ----
    single {
        OfflineQueueBridge(
            context = androidContext(),
            coordinator = get(),
            discoveryEngine = get(),
            webSocketClientService = get(),
            clientEngine = get(),
        )
    }
    single {
        BleProximityMonitor(
            context = androidContext(),
            webSocketClientService = get(),
            notificationMirrorService = get(),
            featureGate = get(),
        )
    }
    single {
        PhonePhotoProvider(
            context = androidContext(),
            webSocketClientService = get(),
            clientEngine = get(),
            photoGalleryService = get(),
        )
    }
    single {
        PhoneMediaSessionController(
            context = androidContext(),
            mediaContinuityService = get(),
        )
    }
    single {
        com.dexstudios.dex.network.CallMonitorManager(
            context = androidContext(),
            webSocketClientService = get(),
            messageHandler = get(),
        )
    }
    single {
        val ws: WebSocketClientService = get()
        val client: ClientEngine = get()
        PlayOnPhoneReceiver(
            featureGate = get(),
            mediaContinuityService = get(),
            handoffLauncher = get(),
            peerEndpointProvider = { fp ->
                if (ws.connectedFingerprint == fp && !ws.connectedIp.isNullOrBlank()) {
                    ws.connectedIp!! to ws.connectedPort
                } else {
                    null
                }
            },
            bearerTokenProvider = { fp -> client.authToken(fp, null, null) },
        )
    }

    viewModel {
        MainScreenViewModel(
            discoveryEngine = get(),
            clientEngine = get(),
            webSocketClientService = get(),
            featureGate = get(),
            clipboardHubService = get(),
            offlineQueueCoordinator = get(),
            mediaContinuityService = get(),
            notificationMirrorService = get(),
            photoBackupService = get(),
            batteryMonitorService = get(),
            connectionDoctorService = get(),
            timelineRepository = get(),
            playOnPhoneReceiver = get(),
            handoffLauncher = get(),
            deviceConfig = get(),
            clipboardHistoryDataStore = get(),
            offlineQueueBridge = get(),
            phoneMediaSessionController = get(),
        )
    }
}

/**
 * Attaches trusted WebSocket outbound senders and Android OS appliers onto all shared
 * Wave 2 services inside [koin]. Safe to call once during app/service startup.
 */
fun attachAndroidServiceTransports(context: Context, koin: Koin) {
    val ws = koin.get<WebSocketClientService>()
    val trustedSender: suspend (targetFingerprint: String?, envelopeJson: String) -> Boolean = { targetFp, json ->
        if (!ws.isSessionTrusted) {
            false
        } else if (targetFp.isNullOrBlank() || ws.connectedFingerprint == targetFp) {
            ws.sendTrustedMessage(json)
        } else {
            false
        }
    }
    val targetedSender: suspend (targetFingerprint: String, envelopeJson: String) -> Boolean = { targetFp, json ->
        trustedSender(targetFp, json)
    }

    koin.get<ClipboardHubService>().apply {
        outboundSender = trustedSender
        localTextApplier = { text -> ClipboardSyncManager.applyRemoteText(context, text) }
    }
    koin.get<HandoffService>().outboundSender = targetedSender
    koin.get<NotificationMirrorService>().outboundSender = trustedSender
    koin.get<PhotoGalleryService>().outboundSender = targetedSender
    koin.get<PhotoBackupService>().outboundSender = targetedSender
    koin.get<MediaContinuityService>().outboundSender = trustedSender
    koin.get<BatteryMonitorService>().outboundSender = trustedSender
}
