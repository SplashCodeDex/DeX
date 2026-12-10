package com.dexstudios.dex.core.network.server.routes

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.dexstudios.dex.auth.AuthState
import com.dexstudios.dex.core.data.BatteryAlertPrefsStore
import com.dexstudios.dex.core.data.ClipboardHistoryDataStore
import com.dexstudios.dex.core.data.DataStoreEntitlementStorage
import com.dexstudios.dex.core.data.DataStoreOfflineQueueStorage
import com.dexstudios.dex.core.data.DataStorePhotoBackupIndexStorage
import com.dexstudios.dex.core.data.HandoffHistoryStore
import com.dexstudios.dex.core.data.NotificationPrefsStore
import com.dexstudios.dex.core.domain.capability.CapabilityRegistry
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.pairing.PairingEngine
import com.dexstudios.dex.core.domain.pairing.PairingGrantStore
import com.dexstudios.dex.core.domain.queue.QueueDeliveryResult
import com.dexstudios.dex.core.network.DeviceConfig
import com.dexstudios.dex.core.network.HardwareTelemetry
import com.dexstudios.dex.core.network.HashUtils
import com.dexstudios.dex.core.network.IMirrorEngine
import com.dexstudios.dex.core.network.JvmMirrorEngine
import com.dexstudios.dex.core.network.server.WebSocketConnectionManager
import com.dexstudios.dex.core.network.services.BatteryMonitorService
import com.dexstudios.dex.core.network.services.ClipboardHubService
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
import com.dexstudios.dex.core.protocol.Capabilities
import com.dexstudios.dex.core.protocol.ClipboardPushPayload
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.HandoffOpenPayload
import com.dexstudios.dex.core.protocol.HelloCapsPayload
import com.dexstudios.dex.core.protocol.MediaCommandPayload
import com.dexstudios.dex.core.protocol.MediaStatePayload
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.MirrorConfigPayload
import com.dexstudios.dex.core.protocol.NotifDismissPayload
import com.dexstudios.dex.core.protocol.NotifHoldStatePayload
import com.dexstudios.dex.core.protocol.NotifPostPayload
import com.dexstudios.dex.core.protocol.NotifReplyPayload
import com.dexstudios.dex.core.protocol.PhotoBackupEntryPayload
import com.dexstudios.dex.core.protocol.PhotoItemPayload
import com.dexstudios.dex.core.protocol.PhotosBackupAckPayload
import com.dexstudios.dex.core.protocol.PhotosBackupManifestPayload
import com.dexstudios.dex.core.protocol.PhotosListReplyPayload
import com.dexstudios.dex.core.protocol.PhotosListRequestPayload
import com.dexstudios.dex.core.protocol.PhotosThumbsRequestPayload
import com.dexstudios.dex.core.protocol.PlayOnPhoneOfferPayload
import com.dexstudios.dex.core.protocol.PlayOnPhoneStartPayload
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import com.dexstudios.dex.core.protocol.ProximityStatePayload
import com.dexstudios.dex.core.protocol.TelemetryPayload
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.server.application.install
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.ktor.server.websocket.WebSockets
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets

class WebSocketRoutesTrustGateTest {

    private val tempDir = Files.createTempDirectory("dex_ws_trust_gate_test")
    private lateinit var scope: CoroutineScope
    private lateinit var deviceConfig: DeviceConfig

    private class InMemoryPairingGrantStore : PairingGrantStore {
        private val tokens = linkedMapOf<String, String>()
        override suspend fun grant(fingerprint: String): String {
            val tok = "granted-$fingerprint"
            tokens[fingerprint] = tok
            return tok
        }
    }

    private class FakeTelemetry(private val battery: Int = -1, private val charging: Boolean? = null, private val hasBat: Boolean = false) : HardwareTelemetry {
        override fun getBatteryLevel(): Int = battery
        override fun getWifiInfo(): Pair<String?, Int> = null to HardwareTelemetry.RSSI_INVALID
        override fun isCharging(): Boolean? = charging
        override fun hasBattery(): Boolean = hasBat
    }

    private data class Harness(
        val entitlementStore: DataStoreEntitlementStore,
        val featureGate: FeatureGate,
        val capabilityRegistry: CapabilityRegistry,
        val offlineQueue: OfflineQueueCoordinator,
        val clipboardHub: ClipboardHubService,
        val timelineRepo: TimelineRepository,
        val handoffService: HandoffService,
        val notificationService: NotificationMirrorService,
        val photoGalleryService: PhotoGalleryService,
        val photoBackupService: PhotoBackupService,
        val mediaContinuityService: MediaContinuityService,
        val batteryMonitorService: BatteryMonitorService,
        val multiDevicePolicy: MultiDevicePolicy,
        val mirrorEngine: JvmMirrorEngine,
        val pairingEngine: PairingEngine,
        val appliedClipboardTexts: CopyOnWriteArrayList<String>,
        val launchedHandoffUrls: CopyOnWriteArrayList<String>,
        val executedMediaCommands: CopyOnWriteArrayList<String>,
    ) {
        fun asFeatureServices(): WebSocketFeatureServices = WebSocketFeatureServices(
            capabilityRegistry = capabilityRegistry,
            offlineQueueCoordinator = offlineQueue,
            clipboardHubService = clipboardHub,
            handoffService = handoffService,
            notificationMirrorService = notificationService,
            photoGalleryService = photoGalleryService,
            photoBackupService = photoBackupService,
            mediaContinuityService = mediaContinuityService,
            batteryMonitorService = batteryMonitorService,
            multiDevicePolicy = multiDevicePolicy,
        )
    }

    private fun buildHarness(tag: String, pro: Boolean = true): Harness {
        val ds = PreferenceDataStoreFactory.createWithPath(
            produceFile = { tempDir.resolve("$tag.preferences_pb").toString().toPath() },
        )
        val entitlementStore = DataStoreEntitlementStore(DataStoreEntitlementStorage(ds))
        if (pro) {
            runBlocking { entitlementStore.setTier(EntitlementTier.PRO, licenseId = "test-pro") }
        }
        val featureGate = FeatureGate(entitlementStore)
        val capabilityRegistry = CapabilityRegistry(
            localCapabilities = Capabilities.ALL,
            featureGate = featureGate,
            nowMillis = { System.currentTimeMillis() },
        )
        val offlineQueue = OfflineQueueCoordinator(
            store = DataStoreOfflineQueueStore(DataStoreOfflineQueueStorage(ds)),
            featureGate = featureGate,
        )
        val clipboardStore = DataStoreClipboardHistoryStore(ClipboardHistoryDataStore(ds))
        val appliedClipboard = CopyOnWriteArrayList<String>()
        val clipboardHub = ClipboardHubService(
            historyStore = clipboardStore,
            featureGate = featureGate,
            localFingerprintProvider = { "local-pc-fp" },
            localAliasProvider = { "Local PC" },
        ).apply {
            localTextApplier = { text -> appliedClipboard.add(text) }
        }
        val timelineRepo = TimelineRepository(
            clipboardItemsFlow = clipboardHub.items,
            handoffStore = HandoffHistoryStore(ds),
            localFingerprintProvider = { "local-pc-fp" },
        )
        val launchedHandoffs = CopyOnWriteArrayList<String>()
        val handoffService = HandoffService(
            timelineRepository = timelineRepo,
            offlineQueueCoordinator = offlineQueue,
        ).apply {
            platformLauncher = { h ->
                launchedHandoffs.add(h.url)
                true
            }
        }
        val executedMedia = CopyOnWriteArrayList<String>()
        val mediaContinuity = MediaContinuityService(
            featureGate = featureGate,
            capabilityRegistry = capabilityRegistry,
            handoffService = handoffService,
        ).apply {
            localCommandHandler = { cmd ->
                executedMedia.add(cmd.command)
                true
            }
        }
        val notificationService = NotificationMirrorService(
            prefsStore = NotificationPrefsStore(ds),
            featureGate = featureGate,
            callMediaCoordinator = mediaContinuity,
        )
        val photoGallery = PhotoGalleryService()
        val photoBackup = PhotoBackupService(
            index = DataStorePhotoBackupIndex(DataStorePhotoBackupIndexStorage(ds)),
            featureGate = featureGate,
        )
        runBlocking {
            photoBackup.updatePrefs { it.copy(enabled = true, wifiOnly = true) }
        }
        val batteryMonitor = BatteryMonitorService(
            prefsStore = BatteryAlertPrefsStore(ds),
            hardwareTelemetry = FakeTelemetry(),
            localMinuteOfDayProvider = { 12 * 60 },
        )
        val multiDevicePolicy = MultiDevicePolicy(featureGate)
        return Harness(
            entitlementStore = entitlementStore,
            featureGate = featureGate,
            capabilityRegistry = capabilityRegistry,
            offlineQueue = offlineQueue,
            clipboardHub = clipboardHub,
            timelineRepo = timelineRepo,
            handoffService = handoffService,
            notificationService = notificationService,
            photoGalleryService = photoGallery,
            photoBackupService = photoBackup,
            mediaContinuityService = mediaContinuity,
            batteryMonitorService = batteryMonitor,
            multiDevicePolicy = multiDevicePolicy,
            mirrorEngine = JvmMirrorEngine(),
            pairingEngine = PairingEngine(grantStore = InMemoryPairingGrantStore()),
            appliedClipboardTexts = appliedClipboard,
            launchedHandoffUrls = launchedHandoffs,
            executedMediaCommands = executedMedia,
        )
    }

    @Before
    fun setUp() {
        runCatching { stopKoin() }
        AuthState.updateFingerprints(emptySet())
        AuthState.updateTokens(emptyMap())
        scope = CoroutineScope(Dispatchers.IO)
        val ds = PreferenceDataStoreFactory.createWithPath(
            produceFile = { tempDir.resolve("device_config.preferences_pb").toString().toPath() },
        )
        deviceConfig = DeviceConfig(ds, scope)
        runBlocking {
            withTimeoutOrNull(5_000L) {
                while (!deviceConfig.initializedFlow.value) delay(10)
            }
        }
        startKoin { modules(module { single { deviceConfig } }) }
    }

    @After
    fun tearDown() {
        AuthState.updateFingerprints(emptySet())
        AuthState.updateTokens(emptyMap())
        runCatching { stopKoin() }
        runBlocking { deviceConfig.flushPersistedWrites() }
        scope.coroutineContext.cancelChildren()
        tempDir.toFile().deleteRecursively()
    }

    @Test
    fun `untrusted WS session drops ALL 18 Wave 1 MessageTypes plus mirror and legacy side-effect frames`() = testApplication {
        val h = buildHarness("untrusted")
        val receivedInboundList = CopyOnWriteArrayList<String>()
        val receivedInboundThumbs = CopyOnWriteArrayList<String>()
        val receivedReplies = CopyOnWriteArrayList<String>()
        val receivedBackupAcks = CopyOnWriteArrayList<String>()
        val receivedOffers = CopyOnWriteArrayList<String>()
        val receivedStarts = CopyOnWriteArrayList<String>()

        application {
            install(WebSockets)
            routing {
                webSocketRoutes(
                    pairingEngine = h.pairingEngine,
                    mirrorEngine = h.mirrorEngine,
                    featureServices = h.asFeatureServices(),
                )
            }
        }

        val wsClient = createClient { install(ClientWebSockets) }
        val collectJob = scope.async {
            launchCollector(h, receivedInboundList, receivedInboundThumbs, receivedReplies, receivedBackupAcks, receivedOffers, receivedStarts)
        }

        wsClient.webSocket("/ws?fingerprint=evil-untrusted&alias=Attacker") {
            // Send EVERY Wave 1 message + mirror + legacy clipboard + telemetry on an UNTRUSTED socket
            val frames = listOf(
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.HELLO_CAPS, HelloCapsPayload(capabilities = Capabilities.ALL.toList())),
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.CLIPBOARD_PUSH, ClipboardPushPayload(id = "c1", kind = FieldNames.KIND_TEXT, text = "pwned")),
                ProtocolEnvelope.envelopeOf(MessageTypes.SET_CLIPBOARD) { put(FieldNames.TEXT, "legacy-pwned") },
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.HANDOFF_OPEN, HandoffOpenPayload(url = "https://evil.example", kind = FieldNames.KIND_WEB)),
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.NOTIF_POST, NotifPostPayload(key = "n1", packageName = "com.evil", appName = "Evil", title = "Hi", timestampMs = 1L)),
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.NOTIF_UPDATE, NotifPostPayload(key = "n1", packageName = "com.evil", appName = "Evil", title = "Upd", timestampMs = 2L)),
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.NOTIF_DISMISS, NotifDismissPayload(key = "n1")),
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.NOTIF_REPLY, NotifReplyPayload(key = "n1", replyText = "spoof")),
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.NOTIF_HOLD_STATE, NotifHoldStatePayload(held = true, reason = FieldNames.REASON_BLE, heldCount = 3)),
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.PROXIMITY_STATE, ProximityStatePayload(state = FieldNames.PROXIMITY_AWAY, reason = FieldNames.REASON_BLE)),
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.PHOTOS_LIST, PhotosListRequestPayload(requestId = "pl-1")),
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.PHOTOS_LIST_REPLY, PhotosListReplyPayload(requestId = "pl-1", items = emptyList())),
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.PHOTOS_THUMBS, PhotosThumbsRequestPayload(requestId = "pt-1", mediaIds = listOf("m1"))),
                ProtocolEnvelope.envelopeOfPayload(
                    MessageTypes.PHOTOS_BACKUP_MANIFEST,
                    PhotosBackupManifestPayload(
                        requestId = "pb-1",
                        entries = listOf(PhotoBackupEntryPayload("m1", "a.jpg", "image/jpeg", 10, 1000L, 1000L, "deadbeef")),
                    ),
                ),
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.PHOTOS_BACKUP_ACK, PhotosBackupAckPayload(requestId = "pb-1", acceptedIds = listOf("m1"))),
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.MEDIA_STATE, MediaStatePayload(title = "Spoof Track", playbackState = FieldNames.PLAYBACK_PLAYING)),
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.MEDIA_COMMAND, MediaCommandPayload(command = FieldNames.CMD_PLAY)),
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.PLAY_ON_PHONE_OFFER, PlayOnPhoneOfferPayload(sessionId = "pop-1", mode = FieldNames.MODE_HANDOFF)),
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.PLAY_ON_PHONE_START, PlayOnPhoneStartPayload(sessionId = "pop-1", accepted = true, mode = FieldNames.MODE_HANDOFF)),
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.TELEMETRY, TelemetryPayload(battery = 10, isCharging = false, hasBattery = true)),
                ProtocolEnvelope.envelopeOf(MessageTypes.MIRROR_START),
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.MIRROR_CONFIG, MirrorConfigPayload(width = 1080, height = 1920, fps = 60)),
                ProtocolEnvelope.envelopeOf(MessageTypes.MIRROR_STOP),
            )
            for (f in frames) {
                send(Frame.Text(f))
            }
            send(Frame.Binary(true, byteArrayOf(0, 0, 0, 1, 0x67)))
            delay(250)
        }

        collectJob.cancel()

        // ZERO side effects must have occurred anywhere
        assertTrue(h.capabilityRegistry.peerCapabilities.value.isEmpty(), "hello-caps must be dropped on untrusted session")
        assertTrue(h.appliedClipboardTexts.isEmpty(), "clipboard must be dropped on untrusted session")
        assertTrue(h.clipboardHub.items.value.isEmpty())
        assertTrue(h.launchedHandoffUrls.isEmpty(), "handoff must be dropped on untrusted session")
        assertTrue(h.notificationService.activeNotifications.value.isEmpty(), "notif-post must be dropped on untrusted session")
        assertNull(h.notificationService.remoteHoldState.value)
        assertFalse(h.notificationService.holdState.value.held)
        assertTrue(h.mediaContinuityService.remoteMediaStates.value.isEmpty())
        assertTrue(h.executedMediaCommands.isEmpty())
        assertTrue(h.batteryMonitorService.peerBatteries.value.isEmpty())
        assertNull(h.mirrorEngine.config.value, "mirror-config must be dropped on untrusted session")
        assertNull(h.mirrorEngine.latestFrame.value, "mirror binary frame must be dropped on untrusted session")
        assertTrue(receivedInboundList.isEmpty())
        assertTrue(receivedInboundThumbs.isEmpty())
        assertTrue(receivedReplies.isEmpty())
        assertTrue(receivedBackupAcks.isEmpty())
        assertTrue(receivedOffers.isEmpty())
        assertTrue(receivedStarts.isEmpty())
    }

    @Test
    fun `trusted WS session auto-exchanges hello-caps, drains offline queue, routes Wave 1 messages, and bounds mirror frames`() = testApplication {
        val h = buildHarness("trusted", pro = true)
        val trustedToken = "trusted-tok-1234567890abcdef"
        AuthState.updateFingerprints(setOf("phone-trusted"))
        AuthState.updateTokens(mapOf("phone-trusted" to trustedToken))

        // Wire outbound senders for acks / drain delivery onto the live WS connection
        h.photoBackupService.outboundSender = { fp, frame -> WebSocketConnectionManager.sendToTrusted(fp, frame) }
        h.notificationService.outboundSender = { fp, frame ->
            if (fp != null) WebSocketConnectionManager.sendToTrusted(fp, frame) else WebSocketConnectionManager.broadcastToPaired(frame)
        }
        h.offlineQueue.deliveryDelegate = { item, _ ->
            if (WebSocketConnectionManager.sendToTrusted(item.targetFingerprint, item.payloadRef)) {
                QueueDeliveryResult.Delivered
            } else {
                QueueDeliveryResult.RetryLater("offline")
            }
        }

        // Pre-enqueue an offline handoff item before the phone connects
        h.offlineQueue.enqueueHandoff(
            targetFingerprint = "phone-trusted",
            payload = HandoffOpenPayload(url = "https://dex.example/queued", kind = FieldNames.KIND_WEB, title = "Queued Link"),
        )
        assertEquals(1, h.offlineQueue.pendingCount("phone-trusted"))

        application {
            install(WebSockets)
            routing {
                webSocketRoutes(
                    pairingEngine = h.pairingEngine,
                    mirrorEngine = h.mirrorEngine,
                    featureServices = h.asFeatureServices(),
                )
            }
        }

        val wsClient = createClient { install(ClientWebSockets) }
        val serverFrames = CopyOnWriteArrayList<String>()

        wsClient.webSocket("/ws?fingerprint=phone-trusted&alias=Pixel9&token=$trustedToken") {
            // Read initial frames pushed by server on trusted connect (`hello-caps` + auto-drained queued `handoff-open`)
            repeat(2) {
                val frame = withTimeoutOrNull(3_000L) { incoming.receive() } as? Frame.Text
                if (frame != null) serverFrames.add(frame.readText())
            }
            val serverTypes = serverFrames.mapNotNull { ProtocolEnvelope.decodeType(it) }.toSet()
            assertTrue(MessageTypes.HELLO_CAPS in serverTypes, "Server must automatically send hello-caps on trusted connect, got $serverTypes")
            assertTrue(MessageTypes.HANDOFF_OPEN in serverTypes, "Server must auto-drain queued handoff item on trusted connect, got $serverTypes")
            assertEquals(0, h.offlineQueue.pendingCount("phone-trusted"))

            // 1. Peer sends hello-caps
            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOfPayload(
                        MessageTypes.HELLO_CAPS,
                        HelloCapsPayload(
                            capabilities = listOf(Capabilities.CLIPBOARD_HISTORY, Capabilities.HANDOFF_OPEN, Capabilities.MEDIA_PLAY_ON_PHONE),
                            deviceRole = FieldNames.ROLE_PHONE,
                            platform = "android",
                        ),
                    ),
                ),
            )

            // 2. Peer sends clipboard-push (normal accepted + sensitive rejected)
            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOfPayload(
                        MessageTypes.CLIPBOARD_PUSH,
                        ClipboardPushPayload(id = "clip-ok", kind = FieldNames.KIND_TEXT, text = "https://kotlinlang.org", sensitive = false),
                    ),
                ),
            )
            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOfPayload(
                        MessageTypes.CLIPBOARD_PUSH,
                        ClipboardPushPayload(id = "clip-secret", kind = FieldNames.KIND_TEXT, text = "my-secret-password", sensitive = true),
                    ),
                ),
            )

            // 3. Peer sends handoff-open (safe https accepted + javascript: rejected)
            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOfPayload(
                        MessageTypes.HANDOFF_OPEN,
                        HandoffOpenPayload(url = "https://youtu.be/dQw4w9WgXcQ?t=42", kind = FieldNames.KIND_VIDEO, timestampSec = 42L),
                    ),
                ),
            )
            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOfPayload(
                        MessageTypes.HANDOFF_OPEN,
                        HandoffOpenPayload(url = "javascript:alert(1)", kind = FieldNames.KIND_WEB),
                    ),
                ),
            )

            // 4. Peer sends notif-post + proximity-state=away (receives notif-hold-state back!)
            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOfPayload(
                        MessageTypes.NOTIF_POST,
                        NotifPostPayload(key = "chat-1", packageName = "org.signal", appName = "Signal", title = "Alex", body = "Hey!", timestampMs = 10_000L, canReply = true),
                    ),
                ),
            )
            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOfPayload(
                        MessageTypes.PROXIMITY_STATE,
                        ProximityStatePayload(state = FieldNames.PROXIMITY_AWAY, reason = FieldNames.REASON_BLE),
                    ),
                ),
            )

            // 5. Peer sends media-state, media-command, telemetry, and backup manifest (receives photos-backup-ack!)
            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOfPayload(
                        MessageTypes.MEDIA_STATE,
                        MediaStatePayload(title = "Song A", artist = "Band B", playbackState = FieldNames.PLAYBACK_PLAYING),
                    ),
                ),
            )
            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOfPayload(
                        MessageTypes.MEDIA_COMMAND,
                        MediaCommandPayload(command = FieldNames.CMD_PAUSE),
                    ),
                ),
            )
            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOfPayload(
                        MessageTypes.TELEMETRY,
                        TelemetryPayload(battery = 15, isCharging = false, hasBattery = true, deviceRole = FieldNames.ROLE_PHONE),
                    ),
                ),
            )
            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOfPayload(
                        MessageTypes.PHOTOS_BACKUP_MANIFEST,
                        PhotosBackupManifestPayload(
                            requestId = "b-req-1",
                            entries = listOf(PhotoBackupEntryPayload("m-1", "IMG_01.jpg", "image/jpeg", 2048L, 1_770_000_000_000L, 1_770_000_000_000L, "abc123")),
                        ),
                    ),
                ),
            )

            // 6. Play-Store-safe view-only mirror config + valid frame + oversized (>4 MiB) dropped frame
            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOfPayload(
                        MessageTypes.MIRROR_CONFIG,
                        MirrorConfigPayload(
                            width = 1080,
                            height = 2400,
                            fps = 60,
                            quicStreamPort = 48423,
                            codec = FieldNames.CODEC_H264,
                            audioEnabled = true,
                            audioCodec = FieldNames.AUDIO_CODEC_OPUS,
                        ),
                    ),
                ),
            )
            val validNal = byteArrayOf(0, 0, 0, 1, 0x67, 0x42)
            send(Frame.Binary(true, validNal))

            // Read replies (notif-hold-state and photos-backup-ack)
            repeat(2) {
                val reply = withTimeoutOrNull(3_000L) { incoming.receive() } as? Frame.Text
                if (reply != null) serverFrames.add(reply.readText())
            }
            delay(150)

            // Assert mirror received valid frame, then send an oversized >4MiB frame that MUST be dropped
            assertEquals(validNal.toList(), h.mirrorEngine.latestFrame.value?.toList())
            val oversized = ByteArray(IMirrorEngine.MAX_MIRROR_FRAME_BYTES + 64) { 0x7F }
            send(Frame.Binary(true, oversized))
            delay(150)
            assertEquals(validNal.toList(), h.mirrorEngine.latestFrame.value?.toList(), "Oversized mirror binary frame must be dropped")

            // Assert mirror-config captured QUIC + audio metadata
            val cfg = assertNotNull(h.mirrorEngine.config.value)
            assertEquals(1080, cfg.width)
            assertEquals(2400, cfg.height)
            assertEquals(60, cfg.fps)
            assertEquals(48423, cfg.quicStreamPort)
            assertTrue(cfg.audioEnabled)
            assertEquals(FieldNames.AUDIO_CODEC_OPUS, cfg.audioCodec)

            // Verify all services processed the trusted frames cleanly
            assertTrue(h.capabilityRegistry.isFeatureNegotiated("phone-trusted", Capabilities.HANDOFF_OPEN))
            assertEquals(listOf("https://kotlinlang.org"), h.appliedClipboardTexts)
            assertEquals(listOf("https://youtu.be/dQw4w9WgXcQ?t=42"), h.launchedHandoffUrls)
            assertEquals(1, h.notificationService.activeNotifications.value.size)
            assertTrue(h.notificationService.holdState.value.held)
            assertEquals("Song A", h.mediaContinuityService.remoteMediaStates.value["phone-trusted"]?.title)
            assertTrue(FieldNames.CMD_PAUSE in h.executedMediaCommands)
            assertEquals(15, h.batteryMonitorService.peerBatteries.value["phone-trusted"]?.batteryPct)

            val allServerTypes = serverFrames.mapNotNull { ProtocolEnvelope.decodeType(it) }.toSet()
            assertTrue(MessageTypes.NOTIF_HOLD_STATE in allServerTypes)
            assertTrue(MessageTypes.PHOTOS_BACKUP_ACK in allServerTypes)
        }

        // After disconnect, peer capabilities and state are cleaned up automatically
        delay(100)
        assertNull(h.capabilityRegistry.peerCapabilities.value["phone-trusted"])
    }

    @Test
    fun `untrusted session upgrading via identity-proof automatically receives hello-caps and unlocks trusted frames`() = testApplication {
        val h = buildHarness("identity-upgrade", pro = true)
        deviceConfig.setGoogleSub("shared-google-sub-secret")

        application {
            install(WebSockets)
            routing {
                webSocketRoutes(
                    pairingEngine = h.pairingEngine,
                    mirrorEngine = h.mirrorEngine,
                    featureServices = h.asFeatureServices(),
                )
            }
        }

        val wsClient = createClient { install(ClientWebSockets) }
        wsClient.webSocket("/ws?fingerprint=peer-same-acct&alias=Laptop2&deviceType=desktop") {
            // 1. Server challenges with identity-challenge{nonce}
            val challengeFrame = (withTimeoutOrNull(3_000L) { incoming.receive() } as Frame.Text).readText()
            val decoded = assertNotNull(ProtocolEnvelope.decode(challengeFrame))
            assertEquals(MessageTypes.IDENTITY_CHALLENGE, decoded.type)
            val nonceB64 = assertNotNull(decoded.data?.get(FieldNames.NONCE)?.jsonPrimitive?.content)

            // 2. Before proving identity, hello-caps MUST be dropped
            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOfPayload(
                        MessageTypes.HELLO_CAPS,
                        HelloCapsPayload(capabilities = listOf(Capabilities.PEER_PC_TO_PC)),
                    ),
                ),
            )
            delay(100)
            assertNull(h.capabilityRegistry.peerCapabilities.value["peer-same-acct"])

            // 3. Prove identity via HMAC-SHA256(nonce, googleSub)
            val nonceBytes = Base64.getDecoder().decode(nonceB64)
            val mac = HashUtils.hmacSha256Base64("shared-google-sub-secret", nonceBytes)
            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOf(MessageTypes.IDENTITY_PROOF) {
                        put(FieldNames.MAC, mac)
                    },
                ),
            )

            // 4. Server upgrades session, sends mutual HMAC-authenticated trust-check + hello-caps!
            val serverTrustFrame = (withTimeoutOrNull(3_000L) { incoming.receive() } as Frame.Text).readText()
            val trustEnv = assertNotNull(ProtocolEnvelope.decode(serverTrustFrame))
            assertEquals(MessageTypes.TRUST_CHECK, trustEnv.type)
            assertEquals("true", trustEnv.data?.get(FieldNames.IS_TRUSTED)?.jsonPrimitive?.content)
            val expectedServerMac = HashUtils.hmacSha256Base64(
                "shared-google-sub-secret",
                "server:".encodeToByteArray() + nonceBytes,
            )
            assertEquals(expectedServerMac, trustEnv.data?.get(FieldNames.MAC)?.jsonPrimitive?.content)

            val serverHello = (withTimeoutOrNull(3_000L) { incoming.receive() } as Frame.Text).readText()
            assertEquals(MessageTypes.HELLO_CAPS, ProtocolEnvelope.decodeType(serverHello))

            // 5. Now peer's hello-caps is accepted
            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOfPayload(
                        MessageTypes.HELLO_CAPS,
                        HelloCapsPayload(capabilities = listOf(Capabilities.PEER_PC_TO_PC), deviceRole = FieldNames.ROLE_LAPTOP),
                    ),
                ),
            )
            delay(150)
            assertTrue(h.capabilityRegistry.isFeatureNegotiated("peer-same-acct", Capabilities.PEER_PC_TO_PC))
        }
    }

    @Test
    fun `MultiDevicePolicy blocks second paired device on Free tier and permits it on Pro tier`() = testApplication {
        val h = buildHarness("multidevice-gate", pro = false)
        AuthState.updateFingerprints(setOf("existing-phone-1"))

        application {
            install(WebSockets)
            routing {
                webSocketRoutes(
                    pairingEngine = h.pairingEngine,
                    mirrorEngine = h.mirrorEngine,
                    featureServices = h.asFeatureServices(),
                )
            }
        }

        val wsClient = createClient { install(ClientWebSockets) }
        // On Free tier with 1 device already paired, 2nd device pair-request must NOT receive pair-prompt
        wsClient.webSocket("/ws?fingerprint=second-phone&alias=Pixel2") {
            send(Frame.Text(ProtocolEnvelope.envelopeOf(MessageTypes.PAIR_REQUEST)))
            val reply = withTimeoutOrNull(350L) { incoming.receive() }
            assertNull(reply, "Free plan with 1 paired device must not issue PIN prompt to 2nd device")
        }

        // Upgrade to Pro -> 2nd device pair-request succeeds and receives pair-prompt
        h.entitlementStore.setTier(EntitlementTier.PRO, licenseId = "pro-multi")
        wsClient.webSocket("/ws?fingerprint=second-phone&alias=Pixel2") {
            send(Frame.Text(ProtocolEnvelope.envelopeOf(MessageTypes.PAIR_REQUEST)))
            val reply = withTimeoutOrNull(3_000L) { incoming.receive() } as? Frame.Text
            assertNotNull(reply, "Pro plan must issue pair-prompt to additional devices")
            assertEquals(MessageTypes.PAIR_PROMPT, ProtocolEnvelope.decodeType(reply.readText()))
        }
    }

    private suspend fun launchCollector(
        h: Harness,
        listReqs: CopyOnWriteArrayList<String>,
        thumbReqs: CopyOnWriteArrayList<String>,
        replies: CopyOnWriteArrayList<String>,
        backupAcks: CopyOnWriteArrayList<String>,
        offers: CopyOnWriteArrayList<String>,
        starts: CopyOnWriteArrayList<String>,
    ) {
        scope.async { h.photoGalleryService.inboundListRequests.first().let { listReqs.add(it.second.requestId) } }
        scope.async { h.photoGalleryService.inboundThumbsRequests.first().let { thumbReqs.add(it.second.requestId) } }
        scope.async { h.notificationService.inboundReplies.first().let { replies.add(it.payload.key) } }
        scope.async { h.photoBackupService.inboundBackupAcks.first().let { backupAcks.add(it.second.requestId) } }
        scope.async { h.mediaContinuityService.inboundOffers.first().let { offers.add(it.second.sessionId) } }
        scope.async { h.mediaContinuityService.inboundStarts.first().let { starts.add(it.second.sessionId) } }
    }
}
