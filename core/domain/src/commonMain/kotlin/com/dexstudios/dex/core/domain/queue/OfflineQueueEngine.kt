package com.dexstudios.dex.core.domain.queue

import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Dual-lane scheduling guarantees that control items (clipboard clips and Handoff links)
 * drain independently of large file/image transfers — a 2 GB queued video never blocks
 * a copied link.
 */
enum class QueueLane {
    CONTROL,
    DATA,
}

/** Item categories stored in the Offline Send Queue with type-appropriate default expiry. */
enum class OfflineQueueItemKind(val lane: QueueLane, val defaultTtlMillis: Long) {
    CLIPBOARD(QueueLane.CONTROL, OfflineQueueEngine.CONTROL_TTL_MS),
    HANDOFF(QueueLane.CONTROL, OfflineQueueEngine.CONTROL_TTL_MS),
    IMAGE(QueueLane.DATA, OfflineQueueEngine.DATA_TTL_MS),
    FILE(QueueLane.DATA, OfflineQueueEngine.DATA_TTL_MS),
}

enum class QueueItemState {
    PENDING,
    SENDING,
    DELIVERED,
    EXPIRED,
    FAILED_INTEGRITY,
    FAILED_DELIVERY,
    CANCELLED,
}

/** One persisted item waiting to be delivered to a target device. */
data class OfflineQueueItem(
    val queueId: String,
    val targetFingerprint: String,
    val kind: OfflineQueueItemKind,
    /** Path/URI for FILE/IMAGE items, or serialized payload/reference for CLIPBOARD/HANDOFF. */
    val payloadRef: String,
    val displayName: String = "",
    val expectedMtimeMillis: Long? = null,
    val expectedByteSize: Long? = null,
    val createdAtMillis: Long,
    val expiresAtMillis: Long,
    val state: QueueItemState = QueueItemState.PENDING,
    val failureReason: String? = null,
) {
    val lane: QueueLane
        get() = kind.lane

    fun isExpiredAt(nowMillis: Long): Boolean = nowMillis >= expiresAtMillis
}

/** Reachability of the target peer when evaluating queue drain routing. */
enum class PeerConnectivity {
    OFFLINE,
    LAN,
    WAN_RELAY,
}

/** Routing verdict computed from connectivity and Free vs Pro entitlement. */
enum class QueueRouteDecision {
    DELIVER_LAN,
    DELIVER_WAN_RELAY,
    WAIT_FOR_LAN_PRO_REQUIRED,
    WAIT_OFFLINE,
}

/** File metadata returned by [FileIntegrityChecker] immediately before transmitting a queued file. */
data class FileIntegritySnapshot(val exists: Boolean, val mtimeMillis: Long = 0L, val byteSize: Long = 0L)

/**
 * Infrastructure port verifying that a queued file still exists with the exact mtime and
 * byte size recorded at enqueue time (prevents silently sending modified or deleted files).
 */
fun interface FileIntegrityChecker {
    suspend fun inspect(payloadRef: String): FileIntegritySnapshot
}

/** Persistence port for the Offline Send Queue (backed by `native/dex-store` in production). */
interface OfflineQueueStore {
    suspend fun loadAll(): List<OfflineQueueItem>

    suspend fun upsert(item: OfflineQueueItem)

    suspend fun delete(queueId: String)

    suspend fun deleteForTarget(targetFingerprint: String)

    suspend fun clear()
}

/** In-memory [OfflineQueueStore] preserving insertion order for tests and lightweight hosts. */
class InMemoryOfflineQueueStore : OfflineQueueStore {
    private val map = LinkedHashMap<String, OfflineQueueItem>()

    override suspend fun loadAll(): List<OfflineQueueItem> = map.values.toList()

    override suspend fun upsert(item: OfflineQueueItem) {
        map[item.queueId] = item
    }

    override suspend fun delete(queueId: String) {
        map.remove(queueId)
    }

    override suspend fun deleteForTarget(targetFingerprint: String) {
        val keys = map.values.filter { it.targetFingerprint == targetFingerprint }.map { it.queueId }
        keys.forEach { map.remove(it) }
    }

    override suspend fun clear() {
        map.clear()
    }
}

sealed interface QueueDeliveryResult {
    data object Delivered : QueueDeliveryResult

    data class RetryLater(val reason: String) : QueueDeliveryResult

    data class PermanentFailure(val reason: String) : QueueDeliveryResult
}

/** Transport port executing actual LAN or WAN Relay delivery for one queued item. */
fun interface OfflineQueueTransport {
    suspend fun deliver(item: OfflineQueueItem, route: QueueRouteDecision): QueueDeliveryResult
}

/** Summary returned by [OfflineQueueEngine.drainLane] and [OfflineQueueEngine.drainForPeer]. */
data class DrainReport(
    val routeDecision: QueueRouteDecision,
    val deliveredIds: List<String> = emptyList(),
    val expiredIds: List<String> = emptyList(),
    val integrityFailedIds: List<String> = emptyList(),
    val deliveryFailedIds: List<String> = emptyList(),
    val deferredIds: List<String> = emptyList(),
)

/**
 * Platform-neutral Offline Send Queue engine (Phase 2).
 *
 * Guarantees:
 * - Dual-lane FIFO: [QueueLane.CONTROL] (clipboard/Handoff) drains independently of
 *   [QueueLane.DATA] (files/images), so large files never delay links or clips.
 * - Default expiry: 24 hours for links/clips, 7 days for files/images.
 * - Pre-send file integrity check on `(exists, byteSize, mtimeMillis)` so modified or
 *   deleted files surface a clear [QueueItemState.FAILED_INTEGRITY] error instead of being
 *   silently transmitted.
 * - Routing policy: LAN reconnect drains on Free & Pro; WAN Cloud Relay drains on Pro only.
 * - Supports per-item [cancel] and bulk [cancelAll].
 */
class OfflineQueueEngine(
    private val store: OfflineQueueStore,
    private val transport: OfflineQueueTransport,
    private val featureGate: FeatureGate,
    private val integrityChecker: FileIntegrityChecker? = null,
    private val nowMillis: () -> Long,
) {
    private val _items = MutableStateFlow<List<OfflineQueueItem>>(emptyList())
    val items: StateFlow<List<OfflineQueueItem>> = _items.asStateFlow()

    companion object {
        /** 24 hours default TTL for clipboard clips and Handoff links. */
        const val CONTROL_TTL_MS = 24L * 60L * 60L * 1000L

        /** 7 days default TTL for files and images. */
        const val DATA_TTL_MS = 7L * 24L * 60L * 60L * 1000L
    }

    /**
     * Hydrates the in-memory view from [store], resets any crash-interrupted
     * [QueueItemState.SENDING] items back to [QueueItemState.PENDING], and purges expired items.
     */
    suspend fun hydrate() {
        val loaded = store.loadAll()
        val recovered = loaded.map { item ->
            if (item.state == QueueItemState.SENDING) {
                val reset = item.copy(state = QueueItemState.PENDING)
                store.upsert(reset)
                reset
            } else {
                item
            }
        }
        _items.value = recovered.sortedBy { it.createdAtMillis }
        purgeExpired()
    }

    /** Enqueues an item for [targetFingerprint] with default or custom TTL. */
    suspend fun enqueue(
        queueId: String,
        targetFingerprint: String,
        kind: OfflineQueueItemKind,
        payloadRef: String,
        displayName: String = "",
        expectedMtimeMillis: Long? = null,
        expectedByteSize: Long? = null,
        customTtlMillis: Long? = null,
    ): OfflineQueueItem {
        require(queueId.isNotBlank()) { "queueId must not be blank" }
        require(targetFingerprint.isNotBlank()) { "targetFingerprint must not be blank" }
        require(payloadRef.isNotBlank()) { "payloadRef must not be blank" }

        val createdAt = nowMillis()
        val ttl = (customTtlMillis ?: kind.defaultTtlMillis).coerceAtLeast(1L)
        val item = OfflineQueueItem(
            queueId = queueId,
            targetFingerprint = targetFingerprint,
            kind = kind,
            payloadRef = payloadRef,
            displayName = displayName.ifBlank { payloadRef },
            expectedMtimeMillis = expectedMtimeMillis,
            expectedByteSize = expectedByteSize,
            createdAtMillis = createdAt,
            expiresAtMillis = createdAt + ttl,
            state = QueueItemState.PENDING,
        )
        store.upsert(item)
        refreshFromList(_items.value.filterNot { it.queueId == queueId } + item)
        return item
    }

    /** Computes how queued items should route given peer connectivity and entitlement tier. */
    fun decideRoute(connectivity: PeerConnectivity): QueueRouteDecision = when (connectivity) {
        PeerConnectivity.OFFLINE -> QueueRouteDecision.WAIT_OFFLINE

        PeerConnectivity.LAN -> QueueRouteDecision.DELIVER_LAN

        PeerConnectivity.WAN_RELAY -> if (featureGate.isAllowed(GatedFeature.OFFLINE_QUEUE_WAN)) {
            QueueRouteDecision.DELIVER_WAN_RELAY
        } else {
            QueueRouteDecision.WAIT_FOR_LAN_PRO_REQUIRED
        }
    }

    /**
     * Removes expired [QueueItemState.PENDING] items matching the optional [targetFingerprint]
     * and [lane] filters, returning them marked [QueueItemState.EXPIRED].
     */
    suspend fun purgeExpired(targetFingerprint: String? = null, lane: QueueLane? = null): List<OfflineQueueItem> {
        val now = nowMillis()
        val current = _items.value
        val expired = current.filter { item ->
            item.state == QueueItemState.PENDING &&
                item.isExpiredAt(now) &&
                (targetFingerprint == null || item.targetFingerprint == targetFingerprint) &&
                (lane == null || item.lane == lane)
        }
        if (expired.isEmpty()) return emptyList()

        val expiredIds = expired.map { it.queueId }.toSet()
        for (id in expiredIds) {
            store.delete(id)
        }
        refreshFromList(current.filterNot { it.queueId in expiredIds })
        return expired.map { it.copy(state = QueueItemState.EXPIRED, failureReason = "Queued item expired") }
    }

    /**
     * Drains a single [lane] for [targetFingerprint] strictly FIFO.
     * A transient retry failure halts only this lane so the other lane remains unblocked.
     */
    suspend fun drainLane(targetFingerprint: String, lane: QueueLane, connectivity: PeerConnectivity): DrainReport {
        val expiredIds = purgeExpired(targetFingerprint = targetFingerprint, lane = lane)
            .map { it.queueId }
            .toMutableList()

        val route = decideRoute(connectivity)
        if (route != QueueRouteDecision.DELIVER_LAN && route != QueueRouteDecision.DELIVER_WAN_RELAY) {
            return DrainReport(
                routeDecision = route,
                expiredIds = expiredIds,
            )
        }

        val candidates = _items.value
            .filter { it.targetFingerprint == targetFingerprint && it.lane == lane && it.state == QueueItemState.PENDING }
            .sortedBy { it.createdAtMillis }

        val delivered = mutableListOf<String>()
        val integrityFailed = mutableListOf<String>()
        val deliveryFailed = mutableListOf<String>()
        val deferred = mutableListOf<String>()

        var laneBlocked = false
        for (item in candidates) {
            // Skip if cancelled while an earlier item was in flight.
            if (_items.value.none { it.queueId == item.queueId }) continue

            if (laneBlocked) {
                deferred.add(item.queueId)
                continue
            }

            if (item.isExpiredAt(nowMillis())) {
                store.delete(item.queueId)
                refreshFromList(_items.value.filterNot { it.queueId == item.queueId })
                expiredIds.add(item.queueId)
                continue
            }

            val integrityError = verifyIntegrityIfApplicable(item)
            if (integrityError != null) {
                if (_items.value.any { it.queueId == item.queueId }) {
                    val failed = item.copy(
                        state = QueueItemState.FAILED_INTEGRITY,
                        failureReason = integrityError,
                    )
                    store.upsert(failed)
                    replaceItem(failed)
                    integrityFailed.add(item.queueId)
                }
                continue
            }

            val sending = item.copy(state = QueueItemState.SENDING, failureReason = null)
            store.upsert(sending)
            replaceItem(sending)

            val result = transport.deliver(sending, route)

            // Guard against cancel/cancelAll racing while transport.deliver was suspended:
            // never resurrect a cancelled item in store or state.
            val stillPresent = _items.value.any { it.queueId == item.queueId }
            if (!stillPresent) {
                store.delete(item.queueId)
                continue
            }

            when (result) {
                is QueueDeliveryResult.Delivered -> {
                    store.delete(item.queueId)
                    refreshFromList(_items.value.filterNot { it.queueId == item.queueId })
                    delivered.add(item.queueId)
                }

                is QueueDeliveryResult.RetryLater -> {
                    val pendingAgain = item.copy(
                        state = QueueItemState.PENDING,
                        failureReason = result.reason,
                    )
                    store.upsert(pendingAgain)
                    replaceItem(pendingAgain)
                    deferred.add(item.queueId)
                    // Preserve strict FIFO ordering inside this lane while never blocking the other lane.
                    laneBlocked = true
                }

                is QueueDeliveryResult.PermanentFailure -> {
                    val failed = item.copy(
                        state = QueueItemState.FAILED_DELIVERY,
                        failureReason = result.reason,
                    )
                    store.upsert(failed)
                    replaceItem(failed)
                    deliveryFailed.add(item.queueId)
                }
            }
        }

        return DrainReport(
            routeDecision = route,
            deliveredIds = delivered,
            expiredIds = expiredIds,
            integrityFailedIds = integrityFailed,
            deliveryFailedIds = deliveryFailed,
            deferredIds = deferred,
        )
    }

    /**
     * Drains [QueueLane.CONTROL] first and [QueueLane.DATA] second for [targetFingerprint].
     * Because the lanes are drained independently, a blocked or slow file transfer in DATA
     * never blocks clipboard clips or Handoff links in CONTROL.
     */
    suspend fun drainForPeer(targetFingerprint: String, connectivity: PeerConnectivity): DrainReport {
        val controlReport = drainLane(targetFingerprint, QueueLane.CONTROL, connectivity)
        val dataReport = drainLane(targetFingerprint, QueueLane.DATA, connectivity)
        return DrainReport(
            routeDecision = controlReport.routeDecision,
            deliveredIds = controlReport.deliveredIds + dataReport.deliveredIds,
            expiredIds = controlReport.expiredIds + dataReport.expiredIds,
            integrityFailedIds = controlReport.integrityFailedIds + dataReport.integrityFailedIds,
            deliveryFailedIds = controlReport.deliveryFailedIds + dataReport.deliveryFailedIds,
            deferredIds = controlReport.deferredIds + dataReport.deferredIds,
        )
    }

    /** Cancels and removes a single queued item. Returns true if the item existed. */
    suspend fun cancel(queueId: String): Boolean {
        val existed = _items.value.any { it.queueId == queueId }
        if (!existed) return false
        store.delete(queueId)
        refreshFromList(_items.value.filterNot { it.queueId == queueId })
        return true
    }

    /**
     * Cancels all queued items for [targetFingerprint], or across all peers when null.
     * Returns the number of removed items.
     */
    suspend fun cancelAll(targetFingerprint: String? = null): Int {
        val current = _items.value
        val toRemove = if (targetFingerprint == null) {
            current
        } else {
            current.filter { it.targetFingerprint == targetFingerprint }
        }
        if (toRemove.isEmpty()) return 0

        if (targetFingerprint == null) {
            store.clear()
            _items.value = emptyList()
        } else {
            store.deleteForTarget(targetFingerprint)
            refreshFromList(current.filterNot { it.targetFingerprint == targetFingerprint })
        }
        return toRemove.size
    }

    fun pendingCount(targetFingerprint: String? = null, lane: QueueLane? = null): Int = _items.value.count { item ->
        item.state == QueueItemState.PENDING &&
            (targetFingerprint == null || item.targetFingerprint == targetFingerprint) &&
            (lane == null || item.lane == lane)
    }

    fun itemsForPeer(targetFingerprint: String, lane: QueueLane? = null): List<OfflineQueueItem> = _items.value.filter { item ->
        item.targetFingerprint == targetFingerprint && (lane == null || item.lane == lane)
    }

    private suspend fun verifyIntegrityIfApplicable(item: OfflineQueueItem): String? {
        if (item.lane != QueueLane.DATA) return null
        if (item.expectedMtimeMillis == null && item.expectedByteSize == null) return null
        val checker = integrityChecker ?: return null

        val snapshot = checker.inspect(item.payloadRef)
        if (!snapshot.exists) {
            return "Source file was deleted before delivery"
        }
        if (item.expectedByteSize != null && snapshot.byteSize != item.expectedByteSize) {
            return "Source file was modified (expected ${item.expectedByteSize} bytes, found ${snapshot.byteSize} bytes)"
        }
        if (item.expectedMtimeMillis != null && snapshot.mtimeMillis != item.expectedMtimeMillis) {
            return "Source file was modified after queueing (mtime changed)"
        }
        return null
    }

    private fun replaceItem(updated: OfflineQueueItem) {
        refreshFromList(_items.value.map { if (it.queueId == updated.queueId) updated else it })
    }

    private fun refreshFromList(list: List<OfflineQueueItem>) {
        _items.value = list.sortedBy { it.createdAtMillis }
    }
}
