package com.dexstudios.dex.window.components

import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.queue.DrainReport
import com.dexstudios.dex.core.domain.queue.OfflineQueueItem
import com.dexstudios.dex.core.domain.queue.PeerConnectivity
import com.dexstudios.dex.core.domain.queue.QueueLane
import com.dexstudios.dex.core.domain.queue.QueueRouteDecision
import com.dexstudios.dex.core.network.DiscoveryEngine
import com.dexstudios.dex.core.network.server.WebSocketConnectionManager
import com.dexstudios.dex.core.network.services.OfflineQueueCoordinator
import kotlinx.coroutines.flow.StateFlow

/** Compact UI summary for the dock's "Waiting to send" bar. */
data class OfflineQueueSummary(
    val totalCount: Int,
    val controlCount: Int,
    val dataCount: Int,
    val routeBadge: String,
    val isWanProRequired: Boolean,
)

/**
 * Pure Kotlin controller for the Offline Send Queue ("Waiting to send") bar (Deliverable 3).
 */
class OfflineQueueController(
    private val coordinator: OfflineQueueCoordinator,
    private val featureGate: FeatureGate,
    private val discoveryEngine: DiscoveryEngine? = null,
    private val isPeerConnectedFn: (String) -> Boolean = { WebSocketConnectionManager.isConnected(it) },
) {
    val items: StateFlow<List<OfflineQueueItem>> get() = coordinator.items

    fun summarize(currentItems: List<OfflineQueueItem> = coordinator.items.value): OfflineQueueSummary {
        val controlCount = currentItems.count { it.lane == QueueLane.CONTROL }
        val dataCount = currentItems.count { it.lane == QueueLane.DATA }

        val targetFp = currentItems.firstOrNull()?.targetFingerprint
        val connectivity = targetFp?.let(::resolvePeerConnectivity) ?: PeerConnectivity.OFFLINE
        val route = coordinator.engine.decideRoute(connectivity)
        val badge = when (route) {
            QueueRouteDecision.DELIVER_LAN -> "LAN Ready"
            QueueRouteDecision.DELIVER_WAN_RELAY -> "WAN Relay (Pro)"
            QueueRouteDecision.WAIT_FOR_LAN_PRO_REQUIRED -> "Waiting for Wi-Fi"
            QueueRouteDecision.WAIT_OFFLINE -> if (featureGate.isPro) "Waiting • LAN/WAN" else "Waiting for Wi-Fi"
        }
        return OfflineQueueSummary(
            totalCount = currentItems.size,
            controlCount = controlCount,
            dataCount = dataCount,
            routeBadge = badge,
            isWanProRequired = route == QueueRouteDecision.WAIT_FOR_LAN_PRO_REQUIRED,
        )
    }

    fun resolvePeerConnectivity(targetFingerprint: String): PeerConnectivity {
        val discovered = discoveryEngine?.devices?.value?.get(targetFingerprint)
        if (discovered != null && !discovered.viaWan && !discovered.viaRoster) {
            return PeerConnectivity.LAN
        }
        if (isPeerConnectedFn(targetFingerprint)) {
            return if (discovered?.viaWan == true) PeerConnectivity.WAN_RELAY else PeerConnectivity.LAN
        }
        if (discovered != null && (discovered.viaWan || discovered.viaRoster)) {
            return PeerConnectivity.WAN_RELAY
        }
        return PeerConnectivity.OFFLINE
    }

    suspend fun cancelItem(queueId: String): Boolean = coordinator.cancel(queueId)

    suspend fun cancelAll(targetFingerprint: String? = null): Int = coordinator.cancelAll(targetFingerprint)

    suspend fun retryDrain(targetFingerprint: String): DrainReport {
        val connectivity = resolvePeerConnectivity(targetFingerprint)
        return coordinator.drainForPeer(targetFingerprint, connectivity)
    }
}
