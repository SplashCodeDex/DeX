package com.dexstudios.dex.core.network.services

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.dexstudios.dex.core.data.BatteryAlertPrefsStore
import com.dexstudios.dex.core.data.ClipboardHistoryDataStore
import com.dexstudios.dex.core.data.DataStoreEntitlementStorage
import com.dexstudios.dex.core.data.DataStoreOfflineQueueStorage
import com.dexstudios.dex.core.data.DataStorePhotoBackupIndexStorage
import com.dexstudios.dex.core.data.HandoffHistoryStore
import com.dexstudios.dex.core.data.NativeDiagnosticCheckDto
import com.dexstudios.dex.core.data.NativeDoctorReportDto
import com.dexstudios.dex.core.data.NotificationPrefsStore
import com.dexstudios.dex.core.domain.battery.BatteryAlertKind
import com.dexstudios.dex.core.domain.capability.CapabilityRegistry
import com.dexstudios.dex.core.domain.capability.PeerCapabilityStatus
import com.dexstudios.dex.core.domain.clipboard.ClipboardPolicyReason
import com.dexstudios.dex.core.domain.clipboard.SmartChipKind
import com.dexstudios.dex.core.domain.diagnostics.DiagnosticPlatform
import com.dexstudios.dex.core.domain.diagnostics.DiagnosticSeverity
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureAccessDecision
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.domain.handoff.HandoffRejectReason
import com.dexstudios.dex.core.domain.media.ActiveDesktopMedia
import com.dexstudios.dex.core.domain.media.PlayOnPhoneRoute
import com.dexstudios.dex.core.domain.photos.BackupBlockedReason
import com.dexstudios.dex.core.domain.photos.NetworkMeteredState
import com.dexstudios.dex.core.domain.queue.FileIntegrityChecker
import com.dexstudios.dex.core.domain.queue.FileIntegritySnapshot
import com.dexstudios.dex.core.domain.queue.QueueDeliveryResult
import com.dexstudios.dex.core.domain.queue.QueueRouteDecision
import com.dexstudios.dex.core.domain.timeline.TimelineEntryType
import com.dexstudios.dex.core.domain.timeline.TimelineFilter
import com.dexstudios.dex.core.network.DesktopEnvironmentProbePort
import com.dexstudios.dex.core.network.DeviceConfig
import com.dexstudios.dex.core.network.HardwareTelemetry
import com.dexstudios.dex.core.network.MessageHandler
import com.dexstudios.dex.core.network.TransferRecord
import com.dexstudios.dex.core.network.WebSocketEngine
import com.dexstudios.dex.core.network.di.attachDesktopServiceTransports
import com.dexstudios.dex.core.network.di.commonNetworkModule
import com.dexstudios.dex.core.network.di.desktopNetworkModule
import com.dexstudios.dex.core.network.di.hydrateWave2Stores
import com.dexstudios.dex.core.network.server.MediaStreamRegistry
import com.dexstudios.dex.core.network.storage.DataStoreClipboardHistoryStore
import com.dexstudios.dex.core.network.storage.DataStoreEntitlementStore
import com.dexstudios.dex.core.network.storage.DataStoreOfflineQueueStore
import com.dexstudios.dex.core.network.storage.DataStorePhotoBackupIndex
import com.dexstudios.dex.core.network.storage.TimelineRepository
import com.dexstudios.dex.core.network.sync.WanRelayClient
import com.dexstudios.dex.core.protocol.Capabilities
import com.dexstudios.dex.core.protocol.ClipboardPushPayload
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.HandoffOpenPayload
import com.dexstudios.dex.core.protocol.MediaStatePayload
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.NotifDismissPayload
import com.dexstudios.dex.core.protocol.NotifPostPayload
import com.dexstudios.dex.core.protocol.PhotoBackupEntryPayload
import com.dexstudios.dex.core.protocol.PhotoItemPayload
import com.dexstudios.dex.core.protocol.PhotosBackupManifestPayload
import com.dexstudios.dex.core.protocol.PhotosListReplyPayload
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import com.dexstudios.dex.core.protocol.ProximityStatePayload
import com.dexstudios.dex.core.protocol.TelemetryPayload
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.io.File
import java.nio.file.Files
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Wave2ServicesTest {

    private val tempDir = Files.createTempDirectory("dex_wave2_services_test")

    @After
    fun tearDown() {
        runCatching { stopKoin() }
        tempDir.toFile().deleteRecursively()
    }

    private fun newDataStore(name: String): DataStore<Preferences> = PreferenceDataStoreFactory.createWithPath(
        produceFile = { tempDir.resolve("$name.preferences_pb").toString().toPath() },
    )

    // ---- 1. Entitlement + CapabilityRegistry + OfflineQueueCoordinator ----

    @Test
    fun `OfflineQueueCoordinator drains CONTROL before DATA, enforces file integrity, and gates WAN relay behind Pro`() = runTest {
        val ds = newDataStore("offline_queue")
        val entStore = DataStoreEntitlementStore(DataStoreEntitlementStorage(ds))
        val gate = FeatureGate(entStore)

        var fileBytes = 1024L
        var fileMtime = 5000L
        val checker = FileIntegrityChecker { path ->
            if (path.endsWith("modified.bin")) {
                FileIntegritySnapshot(exists = true, mtimeMillis = fileMtime, byteSize = fileBytes)
            } else {
                FileIntegritySnapshot(exists = true, mtimeMillis = 1000L, byteSize = 512L)
            }
        }

        val deliveredOrder = mutableListOf<String>()
        val coordinator = OfflineQueueCoordinator(
            store = DataStoreOfflineQueueStore(DataStoreOfflineQueueStorage(ds)),
            featureGate = gate,
            integrityChecker = checker,
            nowMillis = { 10_000L },
        ).apply {
            deliveryDelegate = { item, _ ->
                deliveredOrder.add(item.queueId)
                QueueDeliveryResult.Delivered
            }
        }

        // Enqueue DATA file first, then CONTROL handoff link, then another file whose bytes will change
        coordinator.enqueueFile("peer-1", "/tmp/video.mp4", expectedMtimeMillis = 1000L, expectedByteSize = 512L, queueId = "file-1")
        coordinator.enqueueHandoff("peer-1", HandoffOpenPayload(url = "https://example.com", kind = FieldNames.KIND_WEB), queueId = "handoff-1")
        coordinator.enqueueFile("peer-1", "/tmp/modified.bin", expectedMtimeMillis = 5000L, expectedByteSize = 1024L, queueId = "file-changed")

        // Mutate file size before draining to trigger integrity failure
        fileBytes = 2048L

        // On Free tier, WAN relay is blocked (waits for LAN)
        val freeWanReport = coordinator.onPeerConnected("peer-1", viaWan = true)
        assertEquals(QueueRouteDecision.WAIT_FOR_LAN_PRO_REQUIRED, freeWanReport.routeDecision)
        assertTrue(deliveredOrder.isEmpty())

        // On LAN (Free), CONTROL drains strictly before DATA, and modified file fails integrity check
        val lanReport = coordinator.onPeerConnected("peer-1", viaWan = false)
        assertEquals(QueueRouteDecision.DELIVER_LAN, lanReport.routeDecision)
        assertEquals(listOf("handoff-1", "file-1"), deliveredOrder)
        assertEquals(listOf("file-changed"), lanReport.integrityFailedIds)

        // Upgrade to Pro -> WAN relay now drains immediately
        entStore.setTier(EntitlementTier.PRO, licenseId = "pro-1")
        deliveredOrder.clear()
        coordinator.enqueueClipboard("peer-1", ClipboardPushPayload(id = "c1", kind = FieldNames.KIND_TEXT, text = "wan clip"), queueId = "clip-wan")
        val proWanReport = coordinator.onPeerConnected("peer-1", viaWan = true)
        assertEquals(QueueRouteDecision.DELIVER_WAN_RELAY, proWanReport.routeDecision)
        assertEquals(listOf("clip-wan"), deliveredOrder)
    }

    // ---- 2. ClipboardHubService + Privacy + Echo Guard + Smart Chips ----

    @Test
    fun `ClipboardHubService enforces sensitive, OTP, excluded apps, incognito, Smart Context Chips, and echo loop prevention`() = runTest {
        val ds = newDataStore("clipboard_hub")
        val entStore = DataStoreEntitlementStore(DataStoreEntitlementStorage(ds))
        entStore.setTier(EntitlementTier.PRO)
        val gate = FeatureGate(entStore)

        var clock = 100_000L
        val sentFrames = mutableListOf<String>()
        val appliedTexts = mutableListOf<String>()
        val hub = ClipboardHubService(
            historyStore = DataStoreClipboardHistoryStore(ClipboardHistoryDataStore(ds)),
            featureGate = gate,
            localFingerprintProvider = { "pc-1" },
            localAliasProvider = { "My PC" },
            nowMillis = { clock },
        ).apply {
            outboundSender = { _, frame ->
                sentFrames.add(frame)
                true
            }
            localTextApplier = { appliedTexts.add(it) }
        }
        hub.hydrate()

        // 1. Sensitive password clip -> NEVER synced, NEVER saved
        val sensitiveRes = hub.onLocalTextCopied("SuperSecret!123", isSensitive = true)
        assertEquals(ClipboardPolicyReason.SENSITIVE_CONTENT, sensitiveRes.decision.reason)
        assertFalse(sensitiveRes.syncedToPeer)
        assertFalse(sensitiveRes.savedToHistory)
        assertTrue(sentFrames.isEmpty())

        // 2. 6-digit OTP code -> syncs in real time, NEVER saved to history
        val otpRes = hub.onLocalTextCopied("482910")
        assertEquals(ClipboardPolicyReason.OTP_CODE_DETECTED, otpRes.decision.reason)
        assertTrue(otpRes.syncedToPeer)
        assertFalse(otpRes.savedToHistory)
        assertTrue(hub.items.value.isEmpty())

        // 3. Excluded app -> skipped for both sync and history
        hub.addExcludedApp("1Password.exe")
        val excludedRes = hub.onLocalTextCopied("copied in vault", sourceApp = "1password.exe")
        assertEquals(ClipboardPolicyReason.EXCLUDED_APP, excludedRes.decision.reason)
        assertFalse(excludedRes.syncedToPeer)
        assertFalse(excludedRes.savedToHistory)

        // 4. Normal inbound clip with URL + tracking number -> applied, parsed into smart chips, saved, AND echo-guarded
        val inboundRes = hub.handleInboundPush(
            senderFingerprint = "phone-1",
            senderAlias = "Pixel",
            payload = ClipboardPushPayload(
                id = "remote-1",
                kind = FieldNames.KIND_TEXT,
                text = "Track https://example.com/order email help@dex.dev",
            ),
        )
        assertTrue(inboundRes.savedToHistory)
        assertEquals(listOf("Track https://example.com/order email help@dex.dev"), appliedTexts)
        val chips = inboundRes.item!!.chips.map { it.kind }.toSet()
        assertTrue(SmartChipKind.OPEN_URL in chips)
        assertTrue(SmartChipKind.SEND_EMAIL in chips)

        // Immediate local echo within 3s window MUST be suppressed
        val sentBefore = sentFrames.size
        val echoRes = hub.onLocalTextCopied("Track https://example.com/order email help@dex.dev")
        assertTrue(echoRes.skippedEcho)
        assertEquals(sentBefore, sentFrames.size)

        // 5. Incognito mode syncs without saving to history
        hub.setIncognito(true)
        val incogRes = hub.onLocalTextCopied("private search term")
        assertEquals(ClipboardPolicyReason.INCOGNITO_MODE, incogRes.decision.reason)
        assertTrue(incogRes.syncedToPeer)
        assertFalse(incogRes.savedToHistory)

        // 6. Oversized >15 MB image rejected
        val hugeImg = hub.onLocalImageCopied(mimeType = "image/png", byteSize = 20L * 1024 * 1024, imageTransferId = "img-big")
        assertEquals(ClipboardPolicyReason.IMAGE_TOO_LARGE, hugeImg.decision.reason)
        assertFalse(hugeImg.syncedToPeer)
    }

    // ---- 3. HandoffService + TimelineRepository ----

    @Test
    fun `HandoffService enforces safe scheme allowlist, preserves video timestamp, and feeds TimelineRepository`() = runTest {
        val ds = newDataStore("handoff_timeline")
        val entStore = DataStoreEntitlementStore(DataStoreEntitlementStorage(ds))
        val gate = FeatureGate(entStore)

        val clipHub = ClipboardHubService(
            historyStore = DataStoreClipboardHistoryStore(ClipboardHistoryDataStore(ds)),
            featureGate = gate,
            localFingerprintProvider = { "pc-1" },
            localAliasProvider = { "PC" },
            nowMillis = { 1_770_000_000_000L },
        )
        val transfersFlow = MutableStateFlow(
            listOf(
                TransferRecord(
                    id = "tx-1",
                    name = "vacation.mp4",
                    size = 4096L,
                    timestamp = 1_770_000_050_000L,
                    direction = "received",
                    status = "Completed",
                    peerDevice = "Pixel 9",
                ),
            ),
        )
        val timelineRepo = TimelineRepository(
            clipboardItemsFlow = clipHub.items,
            handoffStore = HandoffHistoryStore(ds),
            transfersFlow = transfersFlow,
            localFingerprintProvider = { "pc-1" },
            nowMillis = { 1_770_000_100_000L },
        )

        val launched = mutableListOf<String>()
        val handoffService = HandoffService(
            timelineRepository = timelineRepo,
            nowMillis = { 1_770_000_080_000L },
        ).apply {
            outboundSender = { _, _ -> true }
            platformLauncher = { h ->
                launched.add(h.url)
                true
            }
        }

        // Reject unsafe schemes (file://, javascript:, cmd:)
        val badFile = handoffService.handleInboundHandoff("phone-1", "Pixel", HandoffOpenPayload("file:///etc/passwd", FieldNames.KIND_WEB))
        assertIs<HandoffReceiveResult.Rejected>(badFile)
        assertEquals(HandoffRejectReason.UNSAFE_SCHEME, badFile.reason)

        val badJs = handoffService.handleInboundHandoff("phone-1", "Pixel", HandoffOpenPayload("javascript:alert(1)", FieldNames.KIND_WEB))
        assertIs<HandoffReceiveResult.Rejected>(badJs)
        assertTrue(launched.isEmpty())

        // Valid YouTube video with timestamp launches and lands in TimelineRepository
        val ok = handoffService.handleInboundHandoff(
            "phone-1",
            "Pixel 9",
            HandoffOpenPayload("https://youtu.be/abc123?t=95", FieldNames.KIND_VIDEO, timestampSec = 95L, title = "Keynote"),
        )
        assertIs<HandoffReceiveResult.Opened>(ok)
        assertTrue(ok.launched)
        assertEquals(listOf("https://youtu.be/abc123?t=95"), launched)

        // Record a clip too and verify Unified Searchable Timeline merges all 3 sources
        clipHub.onLocalTextCopied("hello timeline world")
        val allGroups = timelineRepo.query(TimelineFilter(), now = 1_770_000_100_000L)
        assertEquals(1, allGroups.size)
        assertEquals(3, allGroups.single().entries.size)

        val onlyLinks = timelineRepo.query(TimelineFilter(types = setOf(TimelineEntryType.HANDOFF), query = "keynote"), now = 1_770_000_100_000L)
        assertEquals(1, onlyLinks.single().entries.size)
        assertEquals(TimelineEntryType.HANDOFF, onlyLinks.single().entries.single().type)
    }

    // ---- 4. NotificationMirrorService (incoming-call pause + walk-away + persisted history search) ----

    @Test
    fun `NotificationMirrorService pauses media on incoming call, holds on Pro walk-away, and searches persisted history after restart`() = runTest {
        val ds = newDataStore("notifications")
        val entStore = DataStoreEntitlementStore(DataStoreEntitlementStorage(ds))
        entStore.setTier(EntitlementTier.PRO)
        val gate = FeatureGate(entStore)

        val mediaCommands = mutableListOf<String>()
        val mediaService = MediaContinuityService(featureGate = gate).apply {
            localCommandHandler = { cmd ->
                mediaCommands.add(cmd.command)
                true
            }
            publishLocalMediaState(MediaStatePayload(title = "Podcast", playbackState = FieldNames.PLAYBACK_PLAYING))
        }

        var clock = 10_000_000L
        val sentFrames = mutableListOf<String>()
        val notifService = NotificationMirrorService(
            prefsStore = NotificationPrefsStore(ds),
            featureGate = gate,
            callMediaCoordinator = mediaService,
            nowMillis = { clock },
        ).apply {
            outboundSender = { _, frame ->
                sentFrames.add(frame)
                true
            }
        }
        notifService.hydrate()

        // Incoming call pauses active PC media
        notifService.handleNotifPost(
            "phone-1",
            NotifPostPayload(key = "call-1", packageName = "com.android.dialer", appName = "Phone", title = "Mom", timestampMs = clock, isIncomingCall = true),
        )
        assertEquals(listOf(FieldNames.CMD_PAUSE), mediaCommands)

        // Dismissing call from phone resumes PC media and persists dismissed record
        clock += 5_000L
        notifService.handleRemoteDismiss(NotifDismissPayload(key = "call-1"))
        assertEquals(listOf(FieldNames.CMD_PAUSE, FieldNames.CMD_PLAY), mediaCommands)

        // Walk-away proximity hides popups on Pro
        val hold = notifService.handleProximityState("phone-1", ProximityStatePayload(FieldNames.PROXIMITY_AWAY, FieldNames.REASON_BLE))
        assertTrue(hold.held)
        notifService.handleNotifPost(
            "phone-1",
            NotifPostPayload(key = "msg-1", packageName = "org.telegram", appName = "Telegram", title = "Sam", body = "Lunch?", timestampMs = clock, canReply = true),
        )
        assertTrue(notifService.visiblePopups.value.isEmpty(), "Popups must stay hidden while away")

        // Inline reply works for replyable active notification
        assertTrue(notifService.sendReply("msg-1", "On my way!"))
        assertTrue(sentFrames.any { ProtocolEnvelope.decodeType(it) == MessageTypes.NOTIF_REPLY })

        // Simulated restart: persisted dismissed history is still searchable!
        val restarted = NotificationMirrorService(
            prefsStore = NotificationPrefsStore(ds),
            featureGate = gate,
            nowMillis = { clock + 1_000L },
        )
        restarted.hydrate()
        val found = restarted.searchDismissedHistory(query = "Mom")
        assertEquals(1, found.size)
        assertEquals("call-1", found.single().notification.key)
    }

    // ---- 5. PhotoGalleryService + PhotoBackupService + DesktopPhotoBackupFileWriter ----

    @Test
    fun `PhotoGalleryService encodes-decodes thumb batches, correlates list replies, and rejects traversal paths`() = runTest {
        val entries = listOf(
            PhotoThumbEntry("img-1", 256, 256, "image/jpeg", byteArrayOf(1, 2, 3, 4)),
            PhotoThumbEntry("img-2", 128, 128, "image/webp", byteArrayOf(9, 8, 7)),
        )
        val encoded = PhotoThumbBatchCodec.encode(entries)
        assertEquals(entries, PhotoThumbBatchCodec.decode(encoded))

        val mockHttp = HttpClient(
            MockEngine { req ->
                assertEquals("Bearer tok-gallery", req.headers[HttpHeaders.Authorization])
                when (req.url.encodedPath) {
                    "/api/dex/photos/thumbs/batch-1" -> respond(
                        content = encoded,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, PhotoThumbBatchCodec.CONTENT_TYPE),
                    )

                    "/api/dex/photos/original/img-1" -> respond(
                        content = byteArrayOf(42, 43, 44),
                        status = HttpStatusCode.OK,
                    )

                    else -> respond(content = ByteArray(0), status = HttpStatusCode.NotFound)
                }
            },
        )
        val gallery = PhotoGalleryService(httpClient = mockHttp)

        // Path traversal, null-byte, query/fragment, and whitespace rejected before hitting transport
        assertTrue(gallery.fetchThumbnailBatch("10.0.0.2", streamPath = "/api/dex/photos/thumbs/../../etc/passwd", bearerToken = "tok-gallery").isEmpty())
        assertTrue(gallery.fetchThumbnailBatch("10.0.0.2", streamPath = "/api/dex/photos/thumbs/%2e%2e/secret", bearerToken = "tok-gallery").isEmpty())
        assertTrue(gallery.fetchThumbnailBatch("10.0.0.2", streamPath = "/api/dex/photos/thumbs/a%00b", bearerToken = "tok-gallery").isEmpty())
        assertTrue(gallery.fetchThumbnailBatch("10.0.0.2", streamPath = "/api/dex/photos/thumbs/b?x=1", bearerToken = "tok-gallery").isEmpty())
        assertTrue(gallery.fetchThumbnailBatch("10.0.0.2", streamPath = "/api/dex/photos/thumbs/b#frag", bearerToken = "tok-gallery").isEmpty())
        assertTrue(gallery.fetchThumbnailBatch("10.0.0.2", streamPath = "/api/dex/photos/thumbs/b space", bearerToken = "tok-gallery").isEmpty())

        // Unsafe mediaIds are rejected outright (never mutated into a valid-looking ID)
        assertNull(gallery.fetchOriginalPhoto("10.0.0.2", mediaId = "../img-1", bearerToken = "tok-gallery"))
        assertNull(gallery.fetchOriginalPhoto("10.0.0.2", mediaId = "a/img-1", bearerToken = "tok-gallery"))
        assertNull(gallery.fetchOriginalPhoto("10.0.0.2", mediaId = "a\\img-1", bearerToken = "tok-gallery"))
        assertNull(gallery.fetchOriginalPhoto("10.0.0.2", mediaId = "img-1?foo=bar", bearerToken = "tok-gallery"))
        assertNull(gallery.fetchOriginalPhoto("10.0.0.2", mediaId = "img-1#hash", bearerToken = "tok-gallery"))
        assertNull(gallery.fetchOriginalPhoto("10.0.0.2", mediaId = "img 1", bearerToken = "tok-gallery"))
        assertNull(gallery.fetchOriginalPhoto("10.0.0.2", mediaId = "img%2e1", bearerToken = "tok-gallery"))

        // Valid batch fetch populates cache
        val fetched = gallery.fetchThumbnailBatch("10.0.0.2", streamPath = "/api/dex/photos/thumbs/batch-1", bearerToken = "tok-gallery")
        assertEquals(2, fetched.size)
        assertEquals(2, gallery.thumbnails.value.size)

        // Original photo fetch
        val orig = gallery.fetchOriginalPhoto("10.0.0.2", mediaId = "img-1", bearerToken = "tok-gallery")
        assertContentEquals(byteArrayOf(42, 43, 44), orig)

        // Request/reply correlation over WS
        gallery.outboundSender = { _, frame ->
            val reqId = Json.parseToJsonElement(frame).jsonObject["data"]!!.jsonObject["requestId"]!!.jsonPrimitive.content
            gallery.handlePhotosListReply(
                PhotosListReplyPayload(
                    requestId = reqId,
                    items = listOf(PhotoItemPayload("img-1", "IMG_01.jpg", "image/jpeg", 100L, 640, 480, 1000L, 1000L, album = "Camera")),
                    nextCursor = "cursor-2",
                ),
            )
            true
        }
        val reply = gallery.listPhotos("phone-1")
        assertNotNull(reply)
        assertEquals("cursor-2", gallery.nextCursor.value)
        assertEquals(listOf("Camera"), gallery.albums.value)
    }

    @Test
    fun `PhotoBackupService enforces Pro and Wi-Fi-only policy, dedups by hash, and writes non-destructively in YYYY-MM layout`() = runTest {
        val ds = newDataStore("photo_backup")
        val entStore = DataStoreEntitlementStore(DataStoreEntitlementStorage(ds))
        val gate = FeatureGate(entStore)

        val backupRoot = tempDir.resolve("backup_root").toFile().apply { mkdirs() }
        val writer = DesktopPhotoBackupFileWriter(backupRootProvider = { backupRoot })

        // Verify writer rejects traversal and absolute POSIX/Windows paths, and never overwrites existing files
        assertNull(writer.writeNonDestructive("../escape.jpg", byteArrayOf(1, 2)))
        assertNull(writer.writeNonDestructive("/etc/passwd", byteArrayOf(1, 2)))
        assertNull(writer.writeNonDestructive("\\Windows\\System32\\evil.jpg", byteArrayOf(1, 2)))
        assertNull(writer.writeNonDestructive("C:\\Users\\evil.jpg", byteArrayOf(1, 2)))
        val firstRel = assertNotNull(writer.writeNonDestructive("2026/04/IMG_1.jpg", "v1".encodeToByteArray()))
        val secondRel = assertNotNull(writer.writeNonDestructive("2026/04/IMG_1.jpg", "v2".encodeToByteArray()))
        assertEquals("2026/04/IMG_1.jpg", firstRel)
        assertEquals("2026/04/IMG_1 (1).jpg", secondRel)
        assertEquals("v1", File(backupRoot, firstRel).readText(), "Existing backup file must NEVER be overwritten")
        assertEquals("v2", File(backupRoot, secondRel).readText())

        // Concurrent commits targeting the same path produce 16 distinct non-overwritten files
        val concurrentPaths = (1..16).map { idx ->
            async(Dispatchers.IO) {
                writer.writeNonDestructive("2026/04/IMG_RACE.jpg", "payload-$idx".encodeToByteArray())
            }
        }.map { assertNotNull(it.await()) }
        assertEquals(16, concurrentPaths.toSet().size, "Concurrent non-destructive writes must never overwrite each other")
        assertEquals((1..16).map { "payload-$it" }.toSet(), concurrentPaths.map { File(backupRoot, it).readText() }.toSet())

        val service = PhotoBackupService(
            index = DataStorePhotoBackupIndex(DataStorePhotoBackupIndexStorage(ds)),
            featureGate = gate,
        ).apply {
            fileWriter = writer
        }
        service.updatePrefs { it.copy(enabled = true, wifiOnly = true) }

        val manifest = PhotosBackupManifestPayload(
            requestId = "m-1",
            entries = listOf(
                PhotoBackupEntryPayload("p-1", "CON.jpg", "image/jpeg", 5L, 1_775_000_000_000L, 1_775_000_000_000L, "hash-a"),
            ),
        )

        // Free tier -> blocked
        val freeAck = service.handleBackupManifest("phone-1", manifest, NetworkMeteredState.UNMETERED_WIFI)
        assertTrue(freeAck.acceptedIds.isEmpty())
        assertEquals(BackupBlockedReason.PRO_REQUIRED, service.progress.value.lastBlockedReason)

        // Pro + metered cellular with wifiOnly=true -> blocked
        entStore.setTier(EntitlementTier.PRO)
        val meteredAck = service.handleBackupManifest("phone-1", manifest, NetworkMeteredState.METERED_CELLULAR)
        assertTrue(meteredAck.acceptedIds.isEmpty())
        assertEquals(BackupBlockedReason.WIFI_REQUIRED, service.progress.value.lastBlockedReason)

        // Pro + unmetered Wi-Fi -> accepted with sanitized Windows-safe filename under YYYY/MM
        val wifiAck = service.handleBackupManifest("phone-1", manifest, NetworkMeteredState.UNMETERED_WIFI)
        assertEquals(listOf("p-1"), wifiAck.acceptedIds)
        val committed = assertNotNull(service.commitUploadedBackup("p-1", "photo".encodeToByteArray()))
        assertFalse(committed.relativePath.endsWith("/CON.jpg"), "Windows reserved name CON must be sanitized")
        assertTrue(File(backupRoot, committed.relativePath).isFile)

        // Re-sending same manifest -> deduped & skipped!
        val dupAck = service.handleBackupManifest("phone-1", manifest, NetworkMeteredState.UNMETERED_WIFI)
        assertTrue(dupAck.acceptedIds.isEmpty())
        assertEquals(listOf("p-1"), dupAck.skippedIds)
    }

    // ---- 6. MediaContinuityService (Pro 3-path Play on Phone) ----

    @Test
    fun `MediaContinuityService routes DRM Handoff, LocalFile byte-range stream, and LiveCapture on Pro while blocking Free`() = runTest {
        val ds = newDataStore("media_continuity")
        val entStore = DataStoreEntitlementStore(DataStoreEntitlementStorage(ds))
        val gate = FeatureGate(entStore)
        val capRegistry = CapabilityRegistry(Capabilities.ALL, gate) { 1000L }
        val registry = MediaStreamRegistry(allowedRoots = listOf(tempDir))
        val sampleVideo = tempDir.resolve("movie.mp4").toFile().apply { writeBytes(ByteArray(64)) }

        val sent = mutableListOf<String>()
        val service = MediaContinuityService(
            featureGate = gate,
            capabilityRegistry = capRegistry,
            streamRegistrar = registry,
            bearerTokenForPeer = { "paired-token-0123456789abcdef" },
        ).apply {
            outboundSender = { _, frame ->
                sent.add(frame)
                true
            }
            localCommandHandler = { true }
        }

        // Free tier -> Play on Phone blocked
        val blocked = service.startPlayOnPhone(
            "phone-1",
            ActiveDesktopMedia(sessionId = "s-drm-free", title = "Stranger Things", sourceUrl = "https://www.netflix.com/watch/12345", positionMs = 120_000L),
            peerSupportsOverride = true,
        )
        assertIs<PlayOnPhoneRoute.Blocked>(blocked)

        // Upgrade to Pro
        entStore.setTier(EntitlementTier.PRO)

        // Path 1: DRM origin -> Handoff + PC pause
        val drm = service.startPlayOnPhone(
            "phone-1",
            ActiveDesktopMedia(sessionId = "s-drm", title = "Show", sourceUrl = "https://www.netflix.com/watch/12345", positionMs = 120_000L),
            peerSupportsOverride = true,
        )
        assertIs<PlayOnPhoneRoute.DrmHandoff>(drm)

        // Path 2: Local video file -> registered in MediaStreamRegistry with random token path
        val local = service.startPlayOnPhone(
            "phone-1",
            ActiveDesktopMedia(sessionId = "s-local", title = "Movie", localFilePath = sampleVideo.absolutePath, mimeType = "video/mp4", positionMs = 30_000L),
            peerSupportsOverride = true,
        )
        assertIs<PlayOnPhoneRoute.LocalFileQuicStream>(local)
        val activeUrl = assertNotNull(service.activePlayOnPhone.value?.streamUrl)
        assertTrue(activeUrl.startsWith(MediaStreamRegistry.STREAM_ROUTE_PREFIX))

        // Stopping unregisters the stream token
        service.stopPlayOnPhone()
        assertNull(service.activePlayOnPhone.value)
        assertNull(registry.resolve(activeUrl.removePrefix(MediaStreamRegistry.STREAM_ROUTE_PREFIX)))

        // Path 3: General window -> LiveCaptureStream with auto-mute
        val live = service.startPlayOnPhone(
            "phone-1",
            ActiveDesktopMedia(sessionId = "s-live", title = "Browser Video", windowHandleOrId = "win-42"),
            peerSupportsOverride = true,
        )
        assertIs<PlayOnPhoneRoute.LiveCaptureStream>(live)
        assertTrue(live.muteDesktopAudio)
    }

    // ---- 7. BatteryMonitorService + ConnectionDoctorService + MultiDevicePolicy ----

    @Test
    fun `BatteryMonitorService evaluates two-way battery alerts and skips desktop towers without battery`() = runTest {
        val ds = newDataStore("battery_monitor")
        val prefsStore = BatteryAlertPrefsStore(ds)

        val towerTelemetry = object : HardwareTelemetry {
            override fun getBatteryLevel(): Int = -1
            override fun getWifiInfo(): Pair<String?, Int> = null to HardwareTelemetry.RSSI_INVALID
            override fun hasBattery(): Boolean = false
        }
        val towerService = BatteryMonitorService(prefsStore, towerTelemetry, localMinuteOfDayProvider = { 12 * 60 })
        assertNull(towerService.buildLocalTelemetryPayload(), "Desktop tower with no battery and no Wi-Fi must skip outbound telemetry")

        val laptopTelemetry = object : HardwareTelemetry {
            override fun getBatteryLevel(): Int = 65
            override fun getWifiInfo(): Pair<String?, Int> = "Office5G" to -50
            override fun isCharging(): Boolean = true
            override fun hasBattery(): Boolean = true
            override fun deviceRole(): String = FieldNames.ROLE_LAPTOP
        }
        val laptopService = BatteryMonitorService(prefsStore, laptopTelemetry, localMinuteOfDayProvider = { 12 * 60 })
        val localPayload = assertNotNull(laptopService.buildLocalTelemetryPayload())
        assertEquals(65, localPayload.battery)
        assertEquals(true, localPayload.isCharging)
        assertEquals(true, localPayload.hasBattery)
        assertEquals(FieldNames.ROLE_LAPTOP, localPayload.deviceRole)

        // Low-battery threshold crossing (20%) triggers once and hysteresis prevents spam
        val alert1 = laptopService.onRemoteTelemetry("phone-1", "Pixel", TelemetryPayload(battery = 18, isCharging = false, hasBattery = true))
        assertEquals(BatteryAlertKind.LOW_BATTERY, alert1?.kind)
        val alertRepeat = laptopService.onRemoteTelemetry("phone-1", "Pixel", TelemetryPayload(battery = 17, isCharging = false, hasBattery = true))
        assertNull(alertRepeat, "Hysteresis must suppress duplicate low-battery alert")

        // Unplug target (80%) while charging triggers UNPLUG_TARGET_REACHED
        val unplugAlert = laptopService.onRemoteTelemetry("phone-1", "Pixel", TelemetryPayload(battery = 82, isCharging = true, hasBattery = true))
        assertEquals(BatteryAlertKind.UNPLUG_TARGET_REACHED, unplugAlert?.kind)
    }

    @Test
    fun `ConnectionDoctorService maps Windows native checks cleanly and surfaces actionable fixes`() = runTest {
        val probe = DesktopEnvironmentProbePort(
            osNameProvider = { "Windows 11" },
            nativeReportProvider = {
                NativeDoctorReportDto(
                    platform = "windows",
                    overallOk = false,
                    checks = listOf(
                        NativeDiagnosticCheckDto("firewall_rules", "Firewall", "fail", "Port 48424 blocked"),
                        NativeDiagnosticCheckDto("network_profile", "Profile", "warn", "Public profile"),
                        NativeDiagnosticCheckDto("vpn_adapters", "VPN", "warn", "wg0"),
                        NativeDiagnosticCheckDto("udp_multicast", "UDP", "pass", "OK"),
                    ),
                )
            },
            vpnDetector = { emptyList() },
            udpLoopbackProbe = { true },
        )
        val doctor = ConnectionDoctorService(probe = probe, nowMillis = { 5000L })
        val report = doctor.runDiagnostics()

        assertEquals(DiagnosticPlatform.WINDOWS, report.platform)
        assertTrue(report.checks.any { it.severity == DiagnosticSeverity.FAIL })
        assertTrue(report.checks.any { it.severity == DiagnosticSeverity.WARNING })
        assertEquals(report, doctor.latestReport.value)
    }

    @Test
    fun `MultiDevicePolicy enforces PC-to-PC Pro gating, Free 1-pair limit, and Phone-to-Phone parity`() = runTest {
        val ds = newDataStore("multidevice_policy")
        val entStore = DataStoreEntitlementStore(DataStoreEntitlementStorage(ds))
        val gate = FeatureGate(entStore)
        val policy = MultiDevicePolicy(gate)

        // Free tier: 1st phone pair allowed, PC-to-PC blocked, 2nd device blocked
        assertEquals(MultiDeviceDecision.Allowed, policy.evaluatePairingAllowed(PeerDeviceRole.DESKTOP, PeerDeviceRole.PHONE, emptySet(), "phone-1"))
        assertEquals(MultiDeviceDecision.Allowed, policy.evaluatePairingAllowed(PeerDeviceRole.PHONE, PeerDeviceRole.PHONE, emptySet(), "phone-2"))
        assertIs<MultiDeviceDecision.UpgradeRequired>(policy.evaluatePairingAllowed(PeerDeviceRole.DESKTOP, PeerDeviceRole.LAPTOP, emptySet(), "mac-1"))
        assertIs<MultiDeviceDecision.UpgradeRequired>(policy.evaluatePairingAllowed(PeerDeviceRole.DESKTOP, PeerDeviceRole.PHONE, setOf("phone-1"), "phone-2"))
        // Already-paired peer can always reconnect
        assertEquals(MultiDeviceDecision.Allowed, policy.canConnectPeer(PeerDeviceRole.DESKTOP, PeerDeviceRole.PHONE, setOf("phone-1"), "phone-1"))

        // Pro tier: PC-to-PC and unlimited multi-device all allowed
        entStore.setTier(EntitlementTier.PRO)
        assertEquals(MultiDeviceDecision.Allowed, policy.evaluatePairingAllowed(PeerDeviceRole.DESKTOP, PeerDeviceRole.LAPTOP, setOf("phone-1", "tablet-1"), "mac-1"))
        assertEquals(FeatureAccessDecision.Allowed, policy.evaluateFeature(GatedFeature.MULTI_DEVICE_UNLIMITED))
    }

    // ---- 8. WanRelayClient E2EE Pro Control Mailbox ----

    @Test
    fun `WanRelayClient seals control mailbox payloads end-to-end and decrypts only with matching paired token`() = runTest {
        var capturedEnqueueBody = ""
        var deletedPath = ""
        val mockClient = HttpClient(
            MockEngine { req ->
                when {
                    req.method == HttpMethod.Post && req.url.encodedPath == "/relay/v1/mailbox/enqueue" -> {
                        capturedEnqueueBody = (req.body as TextContent).text
                        respond(
                            content = """{"id":"mb-1","recipientFingerprint":"phone-1","kind":"handoff","byteSize":64,"createdAtMs":100,"expiresAtMs":200}""",
                            status = HttpStatusCode.Created,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    }

                    req.method == HttpMethod.Get && req.url.encodedPath == "/relay/v1/mailbox/drain" -> {
                        val ct = Json.parseToJsonElement(capturedEnqueueBody).jsonObject["ciphertextB64"]!!.jsonPrimitive.content
                        val body = """
                            {
                              "recipientFingerprint": "phone-1",
                              "items": [
                                {
                                  "id": "mb-1",
                                  "senderFingerprint": "pc-1",
                                  "recipientFingerprint": "phone-1",
                                  "kind": "handoff",
                                  "ciphertextB64": "$ct",
                                  "byteSize": 64,
                                  "createdAtMs": 100,
                                  "expiresAtMs": 200
                                }
                              ],
                              "remaining": 0,
                              "hasMore": false
                            }
                        """.trimIndent()
                        respond(
                            content = body,
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    }

                    req.method == HttpMethod.Delete && req.url.encodedPath == "/relay/v1/mailbox/mb-1" -> {
                        deletedPath = req.url.encodedPath
                        respond(
                            content = """{"deleted":true,"id":"mb-1"}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    }

                    else -> respond(content = "", status = HttpStatusCode.NotFound)
                }
            },
        )

        val relay = WanRelayClient(
            client = mockClient,
            baseUrlProvider = { "https://relay.dex.example" },
            tokenProvider = { "google-id-token-live" },
        )

        val secretEnvelope = ProtocolEnvelope.envelopeOfPayload(
            MessageTypes.HANDOFF_OPEN,
            HandoffOpenPayload(url = "https://secret.example/private-doc", kind = FieldNames.KIND_WEB),
        )
        val pairedToken = "paired-e2ee-secret-token"

        // Oversized (>256 KiB sealed) control mailbox payload is rejected locally without hitting HTTP
        val oversizedEnvelope = "x".repeat(WanRelayClient.MAX_MAILBOX_CIPHERTEXT_BYTES)
        assertFalse(
            relay.enqueueControlMailbox(
                itemId = "mb-too-big",
                senderFingerprint = "pc-1",
                recipientFingerprint = "phone-1",
                kind = "clipboard",
                plaintextEnvelopeJson = oversizedEnvelope,
                pairedToken = pairedToken,
                ttlMs = 3_600_000L,
            ),
        )

        // TTL exceeding 24h is clamped to MAX_MAILBOX_TTL_MS (86_400_000L)
        assertTrue(
            relay.enqueueControlMailbox(
                itemId = "mb-1",
                senderFingerprint = "pc-1",
                recipientFingerprint = "phone-1",
                kind = "handoff",
                plaintextEnvelopeJson = secretEnvelope,
                pairedToken = pairedToken,
                ttlMs = WanRelayClient.MAX_MAILBOX_TTL_MS * 3L,
            ),
        )
        assertEquals(
            WanRelayClient.MAX_MAILBOX_TTL_MS.toString(),
            Json.parseToJsonElement(capturedEnqueueBody).jsonObject["ttlMs"]?.jsonPrimitive?.content,
        )
        // Privacy law: plaintext URL MUST NOT appear anywhere in the HTTP request body!
        assertFalse(capturedEnqueueBody.contains("secret.example"), "Mailbox enqueue body must contain only E2EE ciphertext")

        // Wrong paired token fails AEAD authentication and yields empty list
        val wrongDecrypt = relay.drainControlMailbox("phone-1", pairedTokenForSender = { "wrong-token" })
        assertTrue(wrongDecrypt.isEmpty())

        // Correct paired token decrypts exact original envelope
        val drained = relay.drainControlMailbox("phone-1", pairedTokenForSender = { pairedToken })
        assertEquals(1, drained.size)
        assertEquals(secretEnvelope, drained.single().plaintextUtf8)

        // Delete/cancel hits DELETE /relay/v1/mailbox/{id}
        assertTrue(relay.deleteControlMailboxItem("mb-1", senderFingerprint = "pc-1"))
        assertEquals("/relay/v1/mailbox/mb-1", deletedPath)
    }

    // ---- 9. Full Koin DI Graph Resolution + Hydrate + Desktop Transport Wiring ----

    @Test
    fun `Koin commonNetworkModule and desktopNetworkModule resolve all Wave 2 stores and services without cycles`() = runBlocking {
        val ds = newDataStore("koin_full_graph")
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val koinApp = startKoin {
            modules(
                module {
                    single<CoroutineScope> { appScope }
                    single<DataStore<Preferences>> { ds }
                    single { DeviceConfig(get(), get()) }
                },
                commonNetworkModule,
                desktopNetworkModule,
            )
        }
        try {
            val koin = koinApp.koin
            val entStore = koin.get<DataStoreEntitlementStore>()
            val gate = koin.get<FeatureGate>()
            val capRegistry = koin.get<CapabilityRegistry>()
            val queue = koin.get<OfflineQueueCoordinator>()
            val clipboard = koin.get<ClipboardHubService>()
            val timeline = koin.get<TimelineRepository>()
            val handoff = koin.get<HandoffService>()
            val notifs = koin.get<NotificationMirrorService>()
            val gallery = koin.get<PhotoGalleryService>()
            val backup = koin.get<PhotoBackupService>()
            val media = koin.get<MediaContinuityService>()
            val battery = koin.get<BatteryMonitorService>()
            val doctor = koin.get<ConnectionDoctorService>()
            val multiDevice = koin.get<MultiDevicePolicy>()
            val streamReg = koin.get<MediaStreamRegistry>()
            val msgHandler = koin.get<MessageHandler>()
            val wsEngine = koin.get<WebSocketEngine>()

            assertNotNull(entStore)
            assertNotNull(gate)
            assertNotNull(capRegistry)
            assertNotNull(queue)
            assertNotNull(clipboard)
            assertNotNull(timeline)
            assertNotNull(handoff)
            assertNotNull(notifs)
            assertNotNull(gallery)
            assertNotNull(backup)
            assertNotNull(media)
            assertNotNull(battery)
            assertNotNull(doctor)
            assertNotNull(multiDevice)
            assertNotNull(streamReg)
            assertNotNull(msgHandler)
            assertNotNull(wsEngine)

            hydrateWave2Stores(koin)
            attachDesktopServiceTransports(koin)

            assertNotNull(clipboard.outboundSender)
            assertNotNull(handoff.outboundSender)
            assertNotNull(notifs.outboundSender)
            assertNotNull(gallery.outboundSender)
            assertNotNull(gallery.quicFetcher)
            assertNotNull(backup.outboundSender)
            assertNotNull(backup.fileWriter)
            assertNotNull(media.outboundSender)
            assertNotNull(battery.outboundSender)
            assertNotNull(queue.deliveryDelegate)

            // Verify CapabilityRegistry free-vs-pro matrix calculation via DI-resolved instances
            capRegistry.recordRemoteCapabilities("phone-x", Capabilities.ALL)
            assertEquals(PeerCapabilityStatus.REQUIRES_PRO, capRegistry.matrixFor("phone-x").statusOf(Capabilities.PHOTOS_BACKUP))
            assertEquals(PeerCapabilityStatus.ENABLED, capRegistry.matrixFor("phone-x").statusOf(Capabilities.HANDOFF_OPEN))

            // Cleanly flush DeviceConfig writes before deleting tempDir
            koin.get<DeviceConfig>().flushPersistedWrites()
        } finally {
            runCatching { stopKoin() }
            appScope.coroutineContext.cancelChildren()
        }
    }
}
