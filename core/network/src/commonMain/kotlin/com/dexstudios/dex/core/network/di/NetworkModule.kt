package com.dexstudios.dex.core.network.di

import com.dexstudios.dex.auth.AuthState
import com.dexstudios.dex.core.data.di.dataModule
import com.dexstudios.dex.core.domain.capability.CapabilityRegistry
import com.dexstudios.dex.core.domain.clipboard.ClipboardHistoryStore
import com.dexstudios.dex.core.domain.diagnostics.EnvironmentProbePort
import com.dexstudios.dex.core.domain.entitlement.EntitlementStore
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.notifications.CallMediaCoordinator
import com.dexstudios.dex.core.domain.pairing.PairingEngine
import com.dexstudios.dex.core.domain.pairing.PairingGrantStore
import com.dexstudios.dex.core.domain.photos.PhotoBackupIndex
import com.dexstudios.dex.core.domain.queue.FileIntegrityChecker
import com.dexstudios.dex.core.domain.queue.OfflineQueueStore
import com.dexstudios.dex.core.network.ClientEngine
import com.dexstudios.dex.core.network.DeviceConfig
import com.dexstudios.dex.core.network.DeviceManagerPairingGrantStore
import com.dexstudios.dex.core.network.DiscoveryEngine
import com.dexstudios.dex.core.network.HardwareTelemetry
import com.dexstudios.dex.core.network.HashUtils
import com.dexstudios.dex.core.network.IDiscoveryService
import com.dexstudios.dex.core.network.IMirrorEngine
import com.dexstudios.dex.core.network.MessageHandler
import com.dexstudios.dex.core.network.WebSocketEngine
import com.dexstudios.dex.core.network.createPlatformEnvironmentProbe
import com.dexstudios.dex.core.network.createPlatformFileIntegrityChecker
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
import io.ktor.client.HttpClient
import io.ktor.client.engine.*
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import org.koin.core.Koin
import org.koin.core.qualifier.named
import org.koin.dsl.bind
import org.koin.dsl.module
import kotlin.time.Duration.Companion.seconds

object HttpClientQualifiers {
    /** Strict system-CA TLS client for WAN/cloud endpoints (sync host, WAN relay, public IP echo). */
    val WAN = named("wan")

    /**
     * Peer-to-peer client for DeX devices serving ephemeral self-signed certs on LAN/direct links.
     * NEVER inject this into WAN/cloud callers carrying Google ID tokens or talking to public hosts.
     */
    val PEER_LAN = named("peer_lan")
}

private fun resolvePeerBearerToken(deviceConfig: DeviceConfig, targetFingerprint: String): String {
    if (deviceConfig.email.isNotBlank() && deviceConfig.googleSub.isNotBlank()) {
        return deviceConfig.googleSub
    }
    AuthState.pairedTokens.value[targetFingerprint]?.takeIf { it.isNotBlank() }?.let { return it }
    if (deviceConfig.email.isNotBlank() && deviceConfig.identityHash.isNotBlank()) {
        return deviceConfig.identityHash
    }
    return ""
}

val commonNetworkModule = module {
    includes(dataModule)

    single<HttpClientEngine>(HttpClientQualifiers.WAN) {
        CIO.create {}
    }

    single<HttpClient>(HttpClientQualifiers.WAN) {
        HttpClient(get<HttpClientEngine>(HttpClientQualifiers.WAN)) {
            install(HttpTimeout) {
                connectTimeoutMillis = 10.seconds.inWholeMilliseconds
            }
            install(ContentNegotiation) {
                json(
                    Json {
                        ignoreUnknownKeys = true
                        encodeDefaults = true
                    },
                )
            }
        }
    }

    // Secure-by-default unqualified aliases resolve to the strict system-CA WAN client.
    single<HttpClientEngine> { get(HttpClientQualifiers.WAN) }
    single<HttpClient> { get(HttpClientQualifiers.WAN) }

    single<HttpClientEngine>(HttpClientQualifiers.PEER_LAN) {
        CIO.create {
            https {
                // The PC serves wss:// with an ephemeral self-signed certificate, so we trust all certs on the LAN
                @Suppress("TrustAllX509TrustManager", "CustomX509TrustManager")
                val trustAllManager = object : javax.net.ssl.X509TrustManager {
                    override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
                    override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
                    override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
                }
                trustManager = trustAllManager
            }
        }
    }

    single<HttpClient>(HttpClientQualifiers.PEER_LAN) {
        HttpClient(get<HttpClientEngine>(HttpClientQualifiers.PEER_LAN)) {
            // Bound only at the connect stage: no global request timeout, because this
            // client also streams multi-GB file uploads (ClientEngine.uploadFile).
            // Short-lived calls (e.g. the manual discovery probe) override per-request.
            install(HttpTimeout) {
                connectTimeoutMillis = 10.seconds.inWholeMilliseconds
            }
            install(ContentNegotiation) {
                json(
                    Json {
                        ignoreUnknownKeys = true
                        encodeDefaults = true
                    },
                )
            }
            install(WebSockets) {
                pingInterval = 30.seconds
            }
        }
    }

    // ---- Wave 2 Domain Storage Adapters & Policies ----
    single { DataStoreEntitlementStore(storage = get()) } bind EntitlementStore::class
    single { FeatureGate(store = get()) }
    single { DataStoreOfflineQueueStore(storage = get()) } bind OfflineQueueStore::class
    single { DataStoreClipboardHistoryStore(backing = get()) } bind ClipboardHistoryStore::class
    single { DataStorePhotoBackupIndex(backing = get()) } bind PhotoBackupIndex::class

    single<FileIntegrityChecker> { createPlatformFileIntegrityChecker() }
    single<EnvironmentProbePort> { createPlatformEnvironmentProbe() }

    single {
        CapabilityRegistry(
            localCapabilities = localAdvertisedCapabilities(),
            featureGate = get(),
            nowMillis = { HashUtils.currentTimeMillis() },
        )
    }
    single { MultiDevicePolicy(featureGate = get()) }
    single { ConnectionDoctorService(probe = get()) }

    // ---- Wave 2 Continuity & Feature Services ----
    single {
        OfflineQueueCoordinator(
            store = get(),
            featureGate = get(),
            integrityChecker = getOrNull(),
        )
    }
    single {
        ClipboardHubService(
            historyStore = get(),
            featureGate = get(),
            localFingerprintProvider = { get<DeviceConfig>().fingerprint },
            localAliasProvider = { get<DeviceConfig>().alias },
        ).also {
            it.offlineQueueCoordinator = getOrNull()
        }
    }
    single {
        TimelineRepository(
            clipboardItemsFlow = get<ClipboardHubService>().items,
            handoffStore = get(),
            localFingerprintProvider = { get<DeviceConfig>().fingerprint },
        )
    }
    single {
        HandoffService(
            timelineRepository = get(),
            offlineQueueCoordinator = getOrNull(),
        )
    }
    single {
        MediaContinuityService(
            featureGate = get(),
            capabilityRegistry = get(),
            handoffService = get(),
            streamRegistrar = getOrNull(),
            bearerTokenForPeer = { fp -> resolvePeerBearerToken(get(), fp) },
        )
    } bind CallMediaCoordinator::class
    single {
        NotificationMirrorService(
            prefsStore = get(),
            featureGate = get(),
            callMediaCoordinator = getOrNull(),
        )
    }
    single { PhotoGalleryService(httpClient = get(HttpClientQualifiers.PEER_LAN)) }
    single { PhotoBackupService(index = get(), featureGate = get()) }
    single { BatteryMonitorService(prefsStore = get(), hardwareTelemetry = get()) }

    // ---- Core Control & Discovery Engines ----
    single {
        MessageHandler(
            deviceConfig = get(),
            engine = get(),
            capabilityRegistry = getOrNull(),
            clipboardHubService = getOrNull(),
            handoffService = getOrNull(),
            notificationMirrorService = getOrNull(),
            photoGalleryService = getOrNull(),
            photoBackupService = getOrNull(),
            mediaContinuityService = getOrNull(),
            batteryMonitorService = getOrNull(),
        )
    }
    single { DiscoveryEngine(deviceConfig = get(), discoveryServices = getAll(), httpClient = get(HttpClientQualifiers.PEER_LAN)) }
    single { ClientEngine(client = get(HttpClientQualifiers.PEER_LAN), quicClient = getOrNull(), deviceConfig = get()) }
    single {
        WebSocketEngine(
            client = get(HttpClientQualifiers.PEER_LAN),
            deviceConfig = get(),
            discoveryEngine = get(),
            messageHandler = get(),
            hardwareTelemetry = get(),
            mirrorEngine = get(),
            capabilityRegistry = getOrNull(),
            offlineQueueCoordinator = getOrNull(),
            batteryMonitorService = getOrNull(),
            mediaContinuityService = getOrNull(),
            notificationMirrorService = getOrNull(),
            multiDevicePolicy = getOrNull(),
        )
    }
    single<PairingGrantStore> { DeviceManagerPairingGrantStore() }
    single { PairingEngine(grantStore = get()) }
    single {
        com.dexstudios.dex.core.domain.transfer.TransferUseCase(
            lingerScope = kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
            ),
        )
    }

    // Sync layer (plan 031): the DataStore-backed SyncStorage adapter lives in core/data;
    // the HLC gets the platform wall clock; the engine's device identity is OUR fingerprint
    // (stable across restarts, unique per device — exactly the sync author semantic).
    // The persisted HLC state is restored (monotonic-only) at graph construction so
    // restarts never reissue timestamps the device already stamped.
    single<com.dexstudios.dex.core.sync.SyncStorage> {
        com.dexstudios.dex.core.network.DataStoreSyncStorage(dataStore = get())
    }
    single {
        val clock = com.dexstudios.dex.core.sync.HybridLogicalClock(
            wallClock = { com.dexstudios.dex.core.network.HashUtils.currentTimeMillis() },
        )
        val saved = runCatching {
            kotlinx.coroutines.runBlocking { get<com.dexstudios.dex.core.sync.SyncStorage>().loadClock() }
        }.getOrNull()
        if (saved != null) clock.restore(saved)
        clock
    }
    single {
        com.dexstudios.dex.core.sync.SyncEngine(
            storage = get(),
            clock = get(),
            deviceId = get<com.dexstudios.dex.core.network.DeviceConfig>().fingerprint,
            wallClock = { com.dexstudios.dex.core.network.HashUtils.currentTimeMillis() },
        )
    }
}

/**
 * Hydrates all Wave 2 DataStore-backed stores and services (entitlements, offline queue,
 * clipboard hub, handoff timeline, notifications, photo backup, and battery alert prefs).
 * Safe to invoke during desktop or Android app startup; partial Koin graphs skip cleanly.
 */
suspend fun hydrateWave2Stores(koin: Koin) {
    runCatching { koin.getOrNull<DataStoreEntitlementStore>()?.hydrate() }
    runCatching { koin.getOrNull<OfflineQueueCoordinator>()?.hydrate() }
    runCatching { koin.getOrNull<ClipboardHubService>()?.hydrate() }
    runCatching { koin.getOrNull<TimelineRepository>()?.hydrate() }
    runCatching { koin.getOrNull<NotificationMirrorService>()?.hydrate() }
    runCatching { koin.getOrNull<PhotoBackupService>()?.hydrate() }
    runCatching { koin.getOrNull<BatteryMonitorService>()?.hydrate() }
}
