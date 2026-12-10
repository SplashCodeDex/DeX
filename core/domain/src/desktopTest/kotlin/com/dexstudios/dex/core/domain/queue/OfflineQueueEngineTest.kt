package com.dexstudios.dex.core.domain.queue

import com.dexstudios.dex.core.domain.entitlement.EntitlementSnapshot
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.InMemoryEntitlementStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OfflineQueueEngineTest {

    @Test
    fun `control lane drains independently and never gets blocked by big failing data files`() = runTest {
        var now = 1_000L
        val delivered = mutableListOf<String>()
        val engine = OfflineQueueEngine(
            store = InMemoryOfflineQueueStore(),
            transport = { item, _ ->
                if (item.lane == QueueLane.DATA) {
                    QueueDeliveryResult.RetryLater("temporary upload timeout")
                } else {
                    delivered.add(item.queueId)
                    QueueDeliveryResult.Delivered
                }
            },
            featureGate = FeatureGate(InMemoryEntitlementStore()),
            nowMillis = { now },
        )

        // Enqueue a huge video FIRST, then a clipboard clip and Handoff link AFTER.
        engine.enqueue("video-1", "fp-phone", OfflineQueueItemKind.FILE, "/tmp/movie.mp4", expectedByteSize = 2_000_000_000L)
        now += 10L
        engine.enqueue("clip-1", "fp-phone", OfflineQueueItemKind.CLIPBOARD, "https://dex.example")
        now += 10L
        engine.enqueue("handoff-1", "fp-phone", OfflineQueueItemKind.HANDOFF, "https://youtu.be/abc?t=30")

        val report = engine.drainForPeer("fp-phone", PeerConnectivity.LAN)

        assertEquals(QueueRouteDecision.DELIVER_LAN, report.routeDecision)
        assertEquals(listOf("clip-1", "handoff-1"), report.deliveredIds)
        assertEquals(listOf("clip-1", "handoff-1"), delivered)
        assertEquals(listOf("video-1"), report.deferredIds)
        assertEquals(1, engine.pendingCount("fp-phone", QueueLane.DATA))
        assertEquals(0, engine.pendingCount("fp-phone", QueueLane.CONTROL))
    }

    @Test
    fun `expiry respects 24h for links and clips and 7d for files`() = runTest {
        var now = 10_000L
        val engine = OfflineQueueEngine(
            store = InMemoryOfflineQueueStore(),
            transport = { _, _ -> QueueDeliveryResult.Delivered },
            featureGate = FeatureGate(InMemoryEntitlementStore()),
            nowMillis = { now },
        )

        engine.enqueue("clip-1", "fp-phone", OfflineQueueItemKind.CLIPBOARD, "copied text")
        engine.enqueue("file-1", "fp-phone", OfflineQueueItemKind.FILE, "/tmp/report.pdf")

        // Advance 24 hours: clipboard expires, file stays pending.
        now += OfflineQueueEngine.CONTROL_TTL_MS
        val expiredAt24h = engine.purgeExpired()
        assertEquals(listOf("clip-1"), expiredAt24h.map { it.queueId })
        assertEquals(1, engine.pendingCount("fp-phone", QueueLane.DATA))

        // Advance to 7 days total: file expires too.
        now = 10_000L + OfflineQueueEngine.DATA_TTL_MS
        val expiredAt7d = engine.purgeExpired()
        assertEquals(listOf("file-1"), expiredAt7d.map { it.queueId })
        assertEquals(0, engine.pendingCount())
    }

    @Test
    fun `file integrity check surfaces clear error instead of sending modified or deleted file`() = runTest {
        var now = 1_000L
        val sentIds = mutableListOf<String>()
        val snapshots = mapOf(
            "/tmp/deleted.bin" to FileIntegritySnapshot(exists = false),
            "/tmp/resized.bin" to FileIntegritySnapshot(exists = true, mtimeMillis = 500L, byteSize = 999L),
            "/tmp/touched.bin" to FileIntegritySnapshot(exists = true, mtimeMillis = 777L, byteSize = 100L),
            "/tmp/intact.bin" to FileIntegritySnapshot(exists = true, mtimeMillis = 500L, byteSize = 100L),
        )
        val engine = OfflineQueueEngine(
            store = InMemoryOfflineQueueStore(),
            transport = { item, _ ->
                sentIds.add(item.queueId)
                QueueDeliveryResult.Delivered
            },
            featureGate = FeatureGate(InMemoryEntitlementStore()),
            integrityChecker = { path -> snapshots.getValue(path) },
            nowMillis = { now },
        )

        engine.enqueue("q-del", "fp-1", OfflineQueueItemKind.FILE, "/tmp/deleted.bin", expectedMtimeMillis = 500L, expectedByteSize = 100L)
        now += 1L
        engine.enqueue("q-size", "fp-1", OfflineQueueItemKind.FILE, "/tmp/resized.bin", expectedMtimeMillis = 500L, expectedByteSize = 100L)
        now += 1L
        engine.enqueue("q-mtime", "fp-1", OfflineQueueItemKind.FILE, "/tmp/touched.bin", expectedMtimeMillis = 500L, expectedByteSize = 100L)
        now += 1L
        engine.enqueue("q-ok", "fp-1", OfflineQueueItemKind.FILE, "/tmp/intact.bin", expectedMtimeMillis = 500L, expectedByteSize = 100L)

        val report = engine.drainForPeer("fp-1", PeerConnectivity.LAN)

        assertEquals(listOf("q-ok"), report.deliveredIds)
        assertEquals(listOf("q-ok"), sentIds)
        assertEquals(listOf("q-del", "q-size", "q-mtime"), report.integrityFailedIds)

        val failedItems = engine.items.value.associateBy { it.queueId }
        assertEquals(QueueItemState.FAILED_INTEGRITY, failedItems["q-del"]?.state)
        assertTrue(failedItems["q-del"]?.failureReason?.contains("deleted", ignoreCase = true) == true)
        assertTrue(failedItems["q-size"]?.failureReason?.contains("bytes", ignoreCase = true) == true)
        assertTrue(failedItems["q-mtime"]?.failureReason?.contains("mtime", ignoreCase = true) == true)
    }

    @Test
    fun `wan routing requires pro while lan works on free`() = runTest {
        val entitlementStore = InMemoryEntitlementStore(EntitlementSnapshot(tier = EntitlementTier.FREE))
        val deliveredRoutes = mutableListOf<QueueRouteDecision>()
        val engine = OfflineQueueEngine(
            store = InMemoryOfflineQueueStore(),
            transport = { _, route ->
                deliveredRoutes.add(route)
                QueueDeliveryResult.Delivered
            },
            featureGate = FeatureGate(entitlementStore),
            nowMillis = { 1_000L },
        )

        engine.enqueue("h-1", "fp-phone", OfflineQueueItemKind.HANDOFF, "https://example.com")

        // Free on WAN -> waits for LAN (Pro required).
        val freeWanReport = engine.drainForPeer("fp-phone", PeerConnectivity.WAN_RELAY)
        assertEquals(QueueRouteDecision.WAIT_FOR_LAN_PRO_REQUIRED, freeWanReport.routeDecision)
        assertTrue(freeWanReport.deliveredIds.isEmpty())
        assertEquals(1, engine.pendingCount("fp-phone"))

        // Upgrade to Pro -> WAN relay drains immediately.
        entitlementStore.update(EntitlementSnapshot(tier = EntitlementTier.PRO))
        val proWanReport = engine.drainForPeer("fp-phone", PeerConnectivity.WAN_RELAY)
        assertEquals(QueueRouteDecision.DELIVER_WAN_RELAY, proWanReport.routeDecision)
        assertEquals(listOf("h-1"), proWanReport.deliveredIds)
        assertEquals(listOf(QueueRouteDecision.DELIVER_WAN_RELAY), deliveredRoutes)
    }

    @Test
    fun `cancel and cancelAll remove items cleanly per peer or globally`() = runTest {
        val engine = OfflineQueueEngine(
            store = InMemoryOfflineQueueStore(),
            transport = { _, _ -> QueueDeliveryResult.Delivered },
            featureGate = FeatureGate(InMemoryEntitlementStore()),
            nowMillis = { 1_000L },
        )

        engine.enqueue("q-1", "fp-a", OfflineQueueItemKind.CLIPBOARD, "a")
        engine.enqueue("q-2", "fp-a", OfflineQueueItemKind.FILE, "/tmp/a.txt")
        engine.enqueue("q-3", "fp-b", OfflineQueueItemKind.FILE, "/tmp/b.txt")

        assertTrue(engine.cancel("q-1"))
        assertFalse(engine.cancel("non-existent"))
        assertEquals(1, engine.pendingCount("fp-a"))

        assertEquals(1, engine.cancelAll("fp-a"))
        assertEquals(0, engine.pendingCount("fp-a"))
        assertEquals(1, engine.pendingCount("fp-b"))

        assertEquals(1, engine.cancelAll())
        assertEquals(0, engine.pendingCount())
    }

    @Test
    fun `drainForPeer reports expired items across both control and data lanes including mid-drain expiry`() = runTest {
        var now = 1_000L
        val engine = OfflineQueueEngine(
            store = InMemoryOfflineQueueStore(),
            transport = { item, _ ->
                if (item.queueId == "file-first") {
                    // Simulate clock advancing past file-second's TTL while file-first is uploading.
                    now += 10_000L
                }
                QueueDeliveryResult.Delivered
            },
            featureGate = FeatureGate(InMemoryEntitlementStore()),
            nowMillis = { now },
        )

        engine.enqueue("clip-expired", "fp-p", OfflineQueueItemKind.CLIPBOARD, "old clip", customTtlMillis = 100L)
        engine.enqueue("file-expired", "fp-p", OfflineQueueItemKind.FILE, "/tmp/old.bin", customTtlMillis = 100L)
        engine.enqueue("file-first", "fp-p", OfflineQueueItemKind.FILE, "/tmp/first.bin", customTtlMillis = 50_000L)
        now += 10L
        engine.enqueue("file-mid-expired", "fp-p", OfflineQueueItemKind.FILE, "/tmp/mid.bin", customTtlMillis = 5_000L)

        // Advance past clip-expired & file-expired, before file-mid-expired.
        now = 1_500L
        val report = engine.drainForPeer("fp-p", PeerConnectivity.LAN)

        assertEquals(listOf("file-first"), report.deliveredIds)
        assertEquals(listOf("clip-expired", "file-expired", "file-mid-expired"), report.expiredIds)
        assertEquals(0, engine.pendingCount("fp-p"))
    }

    @Test
    fun `hydrate resets crash-interrupted SENDING items back to PENDING`() = runTest {
        val store = InMemoryOfflineQueueStore()
        store.upsert(
            OfflineQueueItem(
                queueId = "crash-1",
                targetFingerprint = "fp-1",
                kind = OfflineQueueItemKind.FILE,
                payloadRef = "/tmp/interrupted.mp4",
                createdAtMillis = 1_000L,
                expiresAtMillis = 100_000L,
                state = QueueItemState.SENDING,
            ),
        )

        val engine = OfflineQueueEngine(
            store = store,
            transport = { _, _ -> QueueDeliveryResult.Delivered },
            featureGate = FeatureGate(InMemoryEntitlementStore()),
            nowMillis = { 2_000L },
        )

        engine.hydrate()
        assertEquals(QueueItemState.PENDING, engine.items.value.single().state)
        assertEquals(QueueItemState.PENDING, store.loadAll().single().state)

        val report = engine.drainForPeer("fp-1", PeerConnectivity.LAN)
        assertEquals(listOf("crash-1"), report.deliveredIds)
    }

    @Test
    fun `cancelling while transport deliver is suspended never resurrects the item in store`() = runTest {
        val store = InMemoryOfflineQueueStore()
        lateinit var engine: OfflineQueueEngine
        engine = OfflineQueueEngine(
            store = store,
            transport = { item, _ ->
                // User cancels the in-flight item while network delivery is suspended.
                engine.cancel(item.queueId)
                QueueDeliveryResult.RetryLater("connection dropped during cancel")
            },
            featureGate = FeatureGate(InMemoryEntitlementStore()),
            nowMillis = { 1_000L },
        )

        engine.enqueue("inflight-1", "fp-1", OfflineQueueItemKind.FILE, "/tmp/big.zip")
        val report = engine.drainForPeer("fp-1", PeerConnectivity.LAN)

        assertTrue(report.deferredIds.isEmpty())
        assertTrue(report.deliveredIds.isEmpty())
        assertTrue(engine.items.value.isEmpty(), "cancelled item must not remain in state")
        assertTrue(store.loadAll().isEmpty(), "cancelled item must never be resurrected in store")
    }
}
