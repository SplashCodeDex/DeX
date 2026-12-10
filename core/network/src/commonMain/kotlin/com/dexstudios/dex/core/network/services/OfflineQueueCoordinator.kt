package com.dexstudios.dex.core.network.services

import co.touchlab.kermit.Logger
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.queue.DrainReport
import com.dexstudios.dex.core.domain.queue.FileIntegrityChecker
import com.dexstudios.dex.core.domain.queue.OfflineQueueEngine
import com.dexstudios.dex.core.domain.queue.OfflineQueueItem
import com.dexstudios.dex.core.domain.queue.OfflineQueueItemKind
import com.dexstudios.dex.core.domain.queue.OfflineQueueStore
import com.dexstudios.dex.core.domain.queue.OfflineQueueTransport
import com.dexstudios.dex.core.domain.queue.PeerConnectivity
import com.dexstudios.dex.core.domain.queue.QueueDeliveryResult
import com.dexstudios.dex.core.domain.queue.QueueLane
import com.dexstudios.dex.core.domain.queue.QueueRouteDecision
import com.dexstudios.dex.core.network.HashUtils
import com.dexstudios.dex.core.protocol.ClipboardPushPayload
import com.dexstudios.dex.core.protocol.HandoffOpenPayload
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Coordinates the Offline Send Queue (Phase 2) across LAN primary and Pro WAN Cloud Relay paths:
 * - Wraps [OfflineQueueEngine] with persistent [OfflineQueueStore], [FileIntegrityChecker], and [FeatureGate].
 * - Auto-drains dual-lane FIFO (CONTROL before DATA) the moment a peer reconnects on LAN or Pro WAN.
 * - Exposes live [items] and [lastDrainReports] `StateFlow`s for desktop dock & Android UI.
 */
class OfflineQueueCoordinator(
    private val store: OfflineQueueStore,
    private val featureGate: FeatureGate,
    private val integrityChecker: FileIntegrityChecker? = null,
    private val nowMillis: () -> Long = { HashUtils.currentTimeMillis() },
    transport: OfflineQueueTransport? = null,
) {
    /**
     * Injectable delivery handler used when no custom [OfflineQueueTransport] was passed in the
     * constructor. Desktop and Android assemblies wire LAN WS/QUIC + Pro WAN relay delivery here.
     */
    @Volatile
    var deliveryDelegate: (suspend (OfflineQueueItem, QueueRouteDecision) -> QueueDeliveryResult)? = null

    private val effectiveTransport = transport ?: OfflineQueueTransport { item, route ->
        val delegate = deliveryDelegate
        if (delegate == null) {
            QueueDeliveryResult.RetryLater("No queue transport attached")
        } else {
            runCatching { delegate(item, route) }
                .getOrElse { QueueDeliveryResult.RetryLater(it.message ?: "Delivery error") }
        }
    }

    val engine: OfflineQueueEngine = OfflineQueueEngine(
        store = store,
        transport = effectiveTransport,
        featureGate = featureGate,
        integrityChecker = integrityChecker,
        nowMillis = nowMillis,
    )

    private val drainMutex = Mutex()

    val items: StateFlow<List<OfflineQueueItem>>
        get() = engine.items

    private val _lastDrainReports = MutableStateFlow<Map<String, DrainReport>>(emptyMap())
    val lastDrainReports: StateFlow<Map<String, DrainReport>> = _lastDrainReports.asStateFlow()

    suspend fun hydrate() {
        engine.hydrate()
    }

    suspend fun enqueueFile(
        targetFingerprint: String,
        filePath: String,
        displayName: String = filePath.substringAfterLast('/').substringAfterLast('\\'),
        expectedMtimeMillis: Long? = null,
        expectedByteSize: Long? = null,
        customTtlMillis: Long? = null,
        queueId: String = HashUtils.generateUUID(),
    ): OfflineQueueItem = engine.enqueue(
        queueId = queueId,
        targetFingerprint = targetFingerprint,
        kind = OfflineQueueItemKind.FILE,
        payloadRef = filePath,
        displayName = displayName,
        expectedMtimeMillis = expectedMtimeMillis,
        expectedByteSize = expectedByteSize,
        customTtlMillis = customTtlMillis,
    )

    suspend fun enqueueImage(
        targetFingerprint: String,
        filePath: String,
        displayName: String = filePath.substringAfterLast('/').substringAfterLast('\\'),
        expectedMtimeMillis: Long? = null,
        expectedByteSize: Long? = null,
        customTtlMillis: Long? = null,
        queueId: String = HashUtils.generateUUID(),
    ): OfflineQueueItem = engine.enqueue(
        queueId = queueId,
        targetFingerprint = targetFingerprint,
        kind = OfflineQueueItemKind.IMAGE,
        payloadRef = filePath,
        displayName = displayName,
        expectedMtimeMillis = expectedMtimeMillis,
        expectedByteSize = expectedByteSize,
        customTtlMillis = customTtlMillis,
    )

    suspend fun enqueueClipboard(targetFingerprint: String, payload: ClipboardPushPayload, customTtlMillis: Long? = null, queueId: String = HashUtils.generateUUID()): OfflineQueueItem {
        val frame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.CLIPBOARD_PUSH, payload)
        val preview = payload.text?.trim()?.take(64)?.ifBlank { null } ?: "Clipboard (${payload.kind})"
        return engine.enqueue(
            queueId = queueId,
            targetFingerprint = targetFingerprint,
            kind = OfflineQueueItemKind.CLIPBOARD,
            payloadRef = frame,
            displayName = preview,
            customTtlMillis = customTtlMillis,
        )
    }

    suspend fun enqueueHandoff(targetFingerprint: String, payload: HandoffOpenPayload, customTtlMillis: Long? = null, queueId: String = HashUtils.generateUUID()): OfflineQueueItem {
        val frame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.HANDOFF_OPEN, payload)
        val label = payload.title?.ifBlank { null } ?: payload.url
        return engine.enqueue(
            queueId = queueId,
            targetFingerprint = targetFingerprint,
            kind = OfflineQueueItemKind.HANDOFF,
            payloadRef = frame,
            displayName = label,
            customTtlMillis = customTtlMillis,
        )
    }

    /** Drains pending items for [targetFingerprint] according to [connectivity] and Free/Pro policy. */
    suspend fun drainForPeer(targetFingerprint: String, connectivity: PeerConnectivity): DrainReport = drainMutex.withLock {
        val report = engine.drainForPeer(targetFingerprint, connectivity)
        _lastDrainReports.update { it + (targetFingerprint to report) }
        if (report.deliveredIds.isNotEmpty() || report.integrityFailedIds.isNotEmpty()) {
            Logger.i(
                "[OfflineQueue] Drained $targetFingerprint via ${report.routeDecision}: " +
                    "delivered=${report.deliveredIds.size}, integrityFailed=${report.integrityFailedIds.size}, " +
                    "expired=${report.expiredIds.size}, deferred=${report.deferredIds.size}",
            )
        }
        report
    }

    /** Convenience hook invoked automatically when a trusted peer connects on LAN or WAN relay. */
    suspend fun onPeerConnected(targetFingerprint: String, viaWan: Boolean = false): DrainReport {
        val connectivity = if (viaWan) PeerConnectivity.WAN_RELAY else PeerConnectivity.LAN
        return drainForPeer(targetFingerprint, connectivity)
    }

    suspend fun cancel(queueId: String): Boolean = engine.cancel(queueId)

    suspend fun cancelAll(targetFingerprint: String? = null): Int = engine.cancelAll(targetFingerprint)

    fun pendingCount(targetFingerprint: String? = null, lane: QueueLane? = null): Int = engine.pendingCount(targetFingerprint, lane)

    fun itemsForPeer(targetFingerprint: String, lane: QueueLane? = null): List<OfflineQueueItem> = engine.itemsForPeer(targetFingerprint, lane)
}
