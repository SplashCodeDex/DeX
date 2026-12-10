package com.dexstudios.dex.core.network

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.dexstudios.dex.auth.AuthState
import com.dexstudios.dex.core.data.BatteryAlertPrefsStore
import com.dexstudios.dex.core.data.ClipboardHistoryDataStore
import com.dexstudios.dex.core.data.DataStoreEntitlementStorage
import com.dexstudios.dex.core.data.DataStorePhotoBackupIndexStorage
import com.dexstudios.dex.core.data.HandoffHistoryStore
import com.dexstudios.dex.core.data.NotificationPrefsStore
import com.dexstudios.dex.core.domain.capability.CapabilityRegistry
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.network.engine.IPlatformEngine
import com.dexstudios.dex.core.network.services.BatteryMonitorService
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.network.services.HandoffService
import com.dexstudios.dex.core.network.services.MediaContinuityService
import com.dexstudios.dex.core.network.services.NotificationMirrorService
import com.dexstudios.dex.core.network.services.PhotoBackupService
import com.dexstudios.dex.core.network.services.PhotoGalleryService
import com.dexstudios.dex.core.network.storage.DataStoreClipboardHistoryStore
import com.dexstudios.dex.core.network.storage.DataStoreEntitlementStore
import com.dexstudios.dex.core.network.storage.DataStorePhotoBackupIndex
import com.dexstudios.dex.core.network.storage.TimelineRepository
import com.dexstudios.dex.core.protocol.Capabilities
import com.dexstudios.dex.core.protocol.ClipboardPushPayload
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.HandoffOpenPayload
import com.dexstudios.dex.core.protocol.HelloCapsPayload
import com.dexstudios.dex.core.protocol.MediaCommandPayload
import com.dexstudios.dex.core.protocol.MediaStatePayload
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.NotifReplyPayload
import com.dexstudios.dex.core.protocol.PhotosBackupAckPayload
import com.dexstudios.dex.core.protocol.PhotosListRequestPayload
import com.dexstudios.dex.core.protocol.PlayOnPhoneOfferPayload
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import com.dexstudios.dex.core.protocol.TelemetryPayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Wave2ClientMessageHandlerTest {

    private val tempDir = Files.createTempDirectory("dex_wave2_client_mh_test")

    @Before
    fun setUp() {
        AuthState.updateFingerprints(emptySet())
        AuthState.updateTokens(emptyMap())
    }

    @After
    fun tearDown() {
        AuthState.updateFingerprints(emptySet())
        AuthState.updateTokens(emptyMap())
        tempDir.toFile().deleteRecursively()
    }

    private class RecordingPlatformEngine : IPlatformEngine {
        val mirrorStarts = AtomicInteger(0)
        val mirrorStops = AtomicInteger(0)
        val downloads = AtomicInteger(0)
        val wanDownloads = AtomicInteger(0)
        val clipboardTexts = CopyOnWriteArrayList<String>()

        override fun showPairingRequestNotification(alias: String) {}
        override fun cancelPairingNotification() {}
        override fun showIncomingFileNotification(sessionId: String, notificationId: Int, fileCount: Int) {}
        override fun setClipboardText(text: String) {
            clipboardTexts.add(text)
        }
        override fun downloadBatch(senderIp: String, port: Int, tcpFallbackPort: Int, files: List<PullFileDto>, fingerprint: String, sourceAlias: String, quicPort: Int) {
            downloads.incrementAndGet()
        }
        override fun downloadWanRelay(sessionId: String, streamToken: String, relayUrl: String, fileName: String, totalBytes: Long, fingerprint: String, sourceAlias: String) {
            wanDownloads.incrementAndGet()
        }
        override fun handleFileExplorerRequest(type: String, data: JsonObject) {}
        override fun handleMirrorStart() {
            mirrorStarts.incrementAndGet()
        }
        override fun handleMirrorStop() {
            mirrorStops.incrementAndGet()
        }
    }

    @Test
    fun `untrusted client session drops side-effect frames and forged bare trust-check, unlocking only after valid server HMAC or pairing`() = runBlocking {
        val ds = PreferenceDataStoreFactory.createWithPath(
            produceFile = { tempDir.resolve("client_untrusted.preferences_pb").toString().toPath() },
        )
        DeviceManager.init(ds)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val deviceConfig = DeviceConfig(ds, scope)
        val initialized = withTimeoutOrNull(5_000L) {
            while (!deviceConfig.initializedFlow.value) delay(10)
            true
        }
        assertEquals(true, initialized)
        deviceConfig.setGoogleSub("client-shared-sub-secret")

        val entStore = DataStoreEntitlementStore(DataStoreEntitlementStorage(ds))
        entStore.setTier(EntitlementTier.PRO)
        val gate = FeatureGate(entStore)

        val capRegistry = CapabilityRegistry(Capabilities.ALL, gate) { System.currentTimeMillis() }
        val appliedClips = CopyOnWriteArrayList<String>()
        val clipboardHub = ClipboardHubService(
            historyStore = DataStoreClipboardHistoryStore(ClipboardHistoryDataStore(ds)),
            featureGate = gate,
        ).apply {
            localTextApplier = { appliedClips.add(it) }
        }
        val timelineRepo = TimelineRepository(clipboardHub.items, HandoffHistoryStore(ds))
        val launchedUrls = CopyOnWriteArrayList<String>()
        val handoffService = HandoffService(timelineRepo).apply {
            platformLauncher = {
                launchedUrls.add(it.url)
                true
            }
        }
        val notifService = NotificationMirrorService(NotificationPrefsStore(ds), gate)
        val galleryService = PhotoGalleryService()
        val mediaCommands = CopyOnWriteArrayList<String>()
        val mediaService = MediaContinuityService(gate, capRegistry, handoffService).apply {
            localCommandHandler = {
                mediaCommands.add(it.command)
                true
            }
        }
        val platformEngine = RecordingPlatformEngine()

        var sessionTrusted = false
        val sentFrames = CopyOnWriteArrayList<String>()
        val trustedCallbacks = CopyOnWriteArrayList<String>()
        val handler = MessageHandler(
            deviceConfig = deviceConfig,
            engine = platformEngine,
            handlerScope = scope,
            capabilityRegistry = capRegistry,
            clipboardHubService = clipboardHub,
            handoffService = handoffService,
            notificationMirrorService = notifService,
            photoGalleryService = galleryService,
            mediaContinuityService = mediaService,
        ).apply {
            peerFingerprintProvider = { "rogue-or-peer-pc" }
            peerAliasProvider = { "Peer PC" }
            isPeerTrustedProvider = { sessionTrusted }
            onSendMessage = { sentFrames.add(it) }
            onSessionTrusted = { fp ->
                trustedCallbacks.add(fp)
                sessionTrusted = true
            }
            onSessionDistrusted = {
                sessionTrusted = false
            }
        }

        val replyEvent = async { withTimeoutOrNull(300L) { notifService.inboundReplies.first() } }
        val listEvent = async { withTimeoutOrNull(300L) { galleryService.inboundListRequests.first() } }

        try {
            // 1. While sessionTrusted == false, ALL non-handshake side-effect frames MUST be dropped
            handler.handleMessage(ProtocolEnvelope.envelopeOf(MessageTypes.MIRROR_START), "10.0.0.9", 48424)
            handler.handleMessage(ProtocolEnvelope.envelopeOf(MessageTypes.MIRROR_STOP), "10.0.0.9", 48424)
            handler.handleMessage(ProtocolEnvelope.envelopeOfPayload(MessageTypes.HANDOFF_OPEN, HandoffOpenPayload("https://evil.example", FieldNames.KIND_WEB)), "10.0.0.9", 48424)
            handler.handleMessage(ProtocolEnvelope.envelopeOfPayload(MessageTypes.CLIPBOARD_PUSH, ClipboardPushPayload("c-bad", FieldNames.KIND_TEXT, text = "pwned")), "10.0.0.9", 48424)
            handler.handleMessage(ProtocolEnvelope.envelopeOf(MessageTypes.SET_CLIPBOARD) { put(FieldNames.TEXT, "legacy-pwned") }, "10.0.0.9", 48424)
            handler.handleMessage(ProtocolEnvelope.envelopeOfPayload(MessageTypes.NOTIF_REPLY, NotifReplyPayload("k1", "spoof")), "10.0.0.9", 48424)
            handler.handleMessage(ProtocolEnvelope.envelopeOfPayload(MessageTypes.PHOTOS_LIST, PhotosListRequestPayload("pl-bad")), "10.0.0.9", 48424)
            handler.handleMessage(ProtocolEnvelope.envelopeOfPayload(MessageTypes.MEDIA_COMMAND, MediaCommandPayload(FieldNames.CMD_PLAY)), "10.0.0.9", 48424)
            handler.handleMessage(ProtocolEnvelope.envelopeOfPayload(MessageTypes.HELLO_CAPS, HelloCapsPayload(capabilities = Capabilities.ALL.toList())), "10.0.0.9", 48424)

            // 2. Forged bare trust-check { isTrusted: true } (no HMAC, unpaired) MUST NOT upgrade trust!
            handler.handleMessage(
                ProtocolEnvelope.envelopeOf(MessageTypes.TRUST_CHECK) {
                    put(FieldNames.IS_TRUSTED, true)
                    put(FieldNames.FINGERPRINT, "rogue-or-peer-pc")
                },
                "10.0.0.9",
                48424,
            )
            delay(100)

            assertFalse(sessionTrusted, "Forged bare trust-check=true must NOT upgrade an unpaired session")
            assertTrue(trustedCallbacks.isEmpty())
            assertEquals(0, platformEngine.mirrorStarts.get())
            assertEquals(0, platformEngine.mirrorStops.get())
            assertTrue(launchedUrls.isEmpty())
            assertTrue(appliedClips.isEmpty())
            assertTrue(platformEngine.clipboardTexts.isEmpty())
            assertTrue(mediaCommands.isEmpty())
            assertTrue(capRegistry.peerCapabilities.value.isEmpty())
            assertNull(replyEvent.await())
            assertNull(listEvent.await())

            // 3. Mutual same-account proof: identity-challenge -> wrong server HMAC rejected -> valid server HMAC unlocks!
            val nonceBytes = ByteArray(32) { idx -> (idx + 7).toByte() }
            val nonceB64 = Base64.getEncoder().encodeToString(nonceBytes)
            handler.handleMessage(
                ProtocolEnvelope.envelopeOf(MessageTypes.IDENTITY_CHALLENGE) { put(FieldNames.NONCE, nonceB64) },
                "10.0.0.9",
                48424,
            )
            assertEquals(1, sentFrames.size)
            assertEquals(MessageTypes.IDENTITY_PROOF, ProtocolEnvelope.decodeType(sentFrames.single()))

            // Wrong server MAC is rejected
            handler.handleMessage(
                ProtocolEnvelope.envelopeOf(MessageTypes.TRUST_CHECK) {
                    put(FieldNames.IS_TRUSTED, true)
                    put(FieldNames.FINGERPRINT, "rogue-or-peer-pc")
                    put(FieldNames.MAC, Base64.getEncoder().encodeToString(ByteArray(32)))
                },
                "10.0.0.9",
                48424,
            )
            assertFalse(sessionTrusted, "Wrong server HMAC must NOT upgrade trust")

            // Valid server MAC = HMAC-SHA256(googleSub, "server:" + nonce) upgrades trust!
            val validServerMac = HashUtils.hmacSha256Base64("client-shared-sub-secret", "server:".encodeToByteArray() + nonceBytes)
            handler.handleMessage(
                ProtocolEnvelope.envelopeOf(MessageTypes.TRUST_CHECK) {
                    put(FieldNames.IS_TRUSTED, true)
                    put(FieldNames.FINGERPRINT, "rogue-or-peer-pc")
                    put(FieldNames.MAC, validServerMac)
                },
                "10.0.0.9",
                48424,
            )
            assertTrue(sessionTrusted, "Valid server HMAC trust-check must unlock session")
            assertEquals(listOf("rogue-or-peer-pc"), trustedCallbacks)

            // Now trusted side-effect frames are accepted!
            handler.handleMessage(ProtocolEnvelope.envelopeOf(MessageTypes.MIRROR_START), "10.0.0.9", 48424)
            handler.handleMessage(ProtocolEnvelope.envelopeOfPayload(MessageTypes.HANDOFF_OPEN, HandoffOpenPayload("https://trusted.example", FieldNames.KIND_WEB)), "10.0.0.9", 48424)
            val waited = withTimeoutOrNull(2_000L) {
                while (launchedUrls.isEmpty()) delay(20)
                true
            }
            assertEquals(true, waited)
            assertEquals(1, platformEngine.mirrorStarts.get())
            assertEquals(listOf("https://trusted.example"), launchedUrls)

            // 4. Pairing grant (`pair-accepted`) also upgrades trust from an untrusted state
            sessionTrusted = false
            handler.handleMessage(
                ProtocolEnvelope.envelopeOf(MessageTypes.PAIR_ACCEPTED) {
                    put(FieldNames.TOKEN, "minted-pair-tok-123")
                    put(FieldNames.FINGERPRINT, "rogue-or-peer-pc")
                },
                "10.0.0.9",
                48424,
            )
            val pairUpgraded = withTimeoutOrNull(2_000L) {
                while (!sessionTrusted) delay(20)
                true
            }
            assertEquals(true, pairUpgraded, "pair-accepted must upgrade client session trust")
        } finally {
            handler.shutdown()
            deviceConfig.flushPersistedWrites()
            scope.coroutineContext.cancelChildren()
        }
    }

    @Test
    fun `client MessageHandler routes all Wave 1-2 payloads to attached services on a trusted session`() = runBlocking {
        val ds = PreferenceDataStoreFactory.createWithPath(
            produceFile = { tempDir.resolve("client_mh.preferences_pb").toString().toPath() },
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val deviceConfig = DeviceConfig(ds, scope)
        val entStore = DataStoreEntitlementStore(DataStoreEntitlementStorage(ds))
        entStore.setTier(EntitlementTier.PRO)
        val gate = FeatureGate(entStore)

        val capRegistry = CapabilityRegistry(Capabilities.ALL, gate) { System.currentTimeMillis() }
        val appliedClips = CopyOnWriteArrayList<String>()
        val clipboardHub = ClipboardHubService(
            historyStore = DataStoreClipboardHistoryStore(ClipboardHistoryDataStore(ds)),
            featureGate = gate,
        ).apply {
            localTextApplier = { appliedClips.add(it) }
        }
        val timelineRepo = TimelineRepository(clipboardHub.items, HandoffHistoryStore(ds))
        val launchedUrls = CopyOnWriteArrayList<String>()
        val handoffService = HandoffService(timelineRepo).apply {
            platformLauncher = {
                launchedUrls.add(it.url)
                true
            }
        }
        val notifService = NotificationMirrorService(NotificationPrefsStore(ds), gate)
        val galleryService = PhotoGalleryService()
        val backupService = PhotoBackupService(DataStorePhotoBackupIndex(DataStorePhotoBackupIndexStorage(ds)), gate)
        val mediaService = MediaContinuityService(gate, capRegistry, handoffService)
        val batteryService = BatteryMonitorService(
            BatteryAlertPrefsStore(ds),
            object : HardwareTelemetry {
                override fun getBatteryLevel(): Int = 80
                override fun getWifiInfo(): Pair<String?, Int> = null to HardwareTelemetry.RSSI_INVALID
            },
            localMinuteOfDayProvider = { 12 * 60 },
        )

        // Pre-mark peer as locally paired so trust-check=true confirms trusted session
        AuthState.updateFingerprints(setOf("pc-server-fp"))
        val trustedEvents = CopyOnWriteArrayList<String>()
        val handler = MessageHandler(
            deviceConfig = deviceConfig,
            engine = RecordingPlatformEngine(),
            handlerScope = scope,
            capabilityRegistry = capRegistry,
            clipboardHubService = clipboardHub,
            handoffService = handoffService,
            notificationMirrorService = notifService,
            photoGalleryService = galleryService,
            photoBackupService = backupService,
            mediaContinuityService = mediaService,
            batteryMonitorService = batteryService,
        ).apply {
            peerFingerprintProvider = { "pc-server-fp" }
            peerAliasProvider = { "Workstation" }
            isPeerTrustedProvider = { true }
            onSessionTrusted = { trustedEvents.add(it) }
        }

        try {
            val replyDeferred = async { notifService.inboundReplies.first() }
            val listDeferred = async { galleryService.inboundListRequests.first() }
            val ackDeferred = async { backupService.inboundBackupAcks.first() }
            val offerDeferred = async { mediaService.inboundOffers.first() }
            delay(50)

            // 1. trust-check=true for already-paired peer notifies onSessionTrusted
            handler.handleMessage("""{"type":"trust-check","data":{"isTrusted":true,"fingerprint":"pc-server-fp"}}""", "10.0.0.5", 48424)
            assertEquals(listOf("pc-server-fp"), trustedEvents)

            // 2. hello-caps updates CapabilityRegistry
            handler.handleMessage(
                ProtocolEnvelope.envelopeOfPayload(
                    MessageTypes.HELLO_CAPS,
                    HelloCapsPayload(capabilities = listOf(Capabilities.HANDOFF_OPEN, Capabilities.MEDIA_PLAY_ON_PHONE), deviceRole = FieldNames.ROLE_LAPTOP),
                ),
                "10.0.0.5",
                48424,
            )
            assertTrue(capRegistry.isFeatureNegotiated("pc-server-fp", Capabilities.MEDIA_PLAY_ON_PHONE))

            // 3. clipboard-push (normal applied, sensitive dropped)
            handler.handleMessage(
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.CLIPBOARD_PUSH, ClipboardPushPayload(id = "c1", kind = FieldNames.KIND_TEXT, text = "client-clip")),
                "10.0.0.5",
                48424,
            )
            handler.handleMessage(
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.CLIPBOARD_PUSH, ClipboardPushPayload(id = "c2", kind = FieldNames.KIND_TEXT, text = "secret", sensitive = true)),
                "10.0.0.5",
                48424,
            )

            // 4. handoff-open (https launched, file:// rejected)
            handler.handleMessage(
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.HANDOFF_OPEN, HandoffOpenPayload(url = "https://dex.dev/docs", kind = FieldNames.KIND_WEB)),
                "10.0.0.5",
                48424,
            )
            handler.handleMessage(
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.HANDOFF_OPEN, HandoffOpenPayload(url = "file:///C:/Windows/cmd.exe", kind = FieldNames.KIND_WEB)),
                "10.0.0.5",
                48424,
            )

            // 5. notif-reply, photos-list, photos-backup-ack, media-state, play-on-phone-offer, telemetry
            handler.handleMessage(ProtocolEnvelope.envelopeOfPayload(MessageTypes.NOTIF_REPLY, NotifReplyPayload(key = "k1", replyText = "Sounds good!")), "10.0.0.5", 48424)
            handler.handleMessage(ProtocolEnvelope.envelopeOfPayload(MessageTypes.PHOTOS_LIST, PhotosListRequestPayload(requestId = "pr-1", limit = 30)), "10.0.0.5", 48424)
            handler.handleMessage(ProtocolEnvelope.envelopeOfPayload(MessageTypes.PHOTOS_BACKUP_ACK, PhotosBackupAckPayload(requestId = "ba-1", acceptedIds = listOf("p1"))), "10.0.0.5", 48424)
            handler.handleMessage(ProtocolEnvelope.envelopeOfPayload(MessageTypes.MEDIA_STATE, MediaStatePayload(title = "Track 1", playbackState = FieldNames.PLAYBACK_PLAYING)), "10.0.0.5", 48424)
            handler.handleMessage(
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.PLAY_ON_PHONE_OFFER, PlayOnPhoneOfferPayload(sessionId = "s1", mode = FieldNames.MODE_LOCAL_STREAM)),
                "10.0.0.5",
                48424,
            )
            handler.handleMessage(
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.TELEMETRY, TelemetryPayload(battery = 12, isCharging = false, hasBattery = true, deviceRole = FieldNames.ROLE_LAPTOP)),
                "10.0.0.5",
                48424,
            )

            assertEquals("Sounds good!", assertNotNull(withTimeoutOrNull(2_000L) { replyDeferred.await() }).payload.replyText)
            assertEquals("pr-1", assertNotNull(withTimeoutOrNull(2_000L) { listDeferred.await() }).second.requestId)
            assertEquals(listOf("p1"), assertNotNull(withTimeoutOrNull(2_000L) { ackDeferred.await() }).second.acceptedIds)
            assertEquals("s1", assertNotNull(withTimeoutOrNull(2_000L) { offerDeferred.await() }).second.sessionId)

            val waited = withTimeoutOrNull(2_000L) {
                while (appliedClips.isEmpty() || launchedUrls.isEmpty()) delay(20)
                true
            }
            assertEquals(true, waited)
            assertEquals(listOf("client-clip"), appliedClips)
            assertEquals(listOf("https://dex.dev/docs"), launchedUrls)
            assertEquals("Track 1", mediaService.remoteMediaStates.value["pc-server-fp"]?.title)
            assertEquals(12, batteryService.peerBatteries.value["pc-server-fp"]?.batteryPct)
        } finally {
            handler.shutdown()
            deviceConfig.flushPersistedWrites()
            scope.coroutineContext.cancelChildren()
        }
    }
}
