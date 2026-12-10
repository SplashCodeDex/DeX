package com.dexstudios.dex.core.domain.capability

import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.protocol.Capabilities
import com.dexstudios.dex.core.protocol.HelloCapsPayload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Effective negotiation status for one capability between the local device and a specific peer.
 */
enum class PeerCapabilityStatus {
    /** Supported by both peers and permitted by the local entitlement tier. */
    ENABLED,

    /** The local build or platform does not advertise this capability. */
    UNSUPPORTED_LOCAL,

    /** The remote peer has not advertised this capability (older build or OS limitation). */
    UNSUPPORTED_REMOTE,

    /** Both peers support the wire capability, but the local entitlement requires Pro. */
    REQUIRES_PRO,
}

/** Snapshot of capabilities advertised by one remote peer via `hello-caps`. */
data class PeerCapabilities(
    val fingerprint: String,
    val protocolVersion: Int,
    val deviceRole: String? = null,
    val platform: String? = null,
    val advertised: Set<String> = emptySet(),
    val updatedAtMillis: Long = 0L,
)

/**
 * Computed effective capability matrix for a single remote peer, combining:
 * 1. Local advertised capabilities
 * 2. Remote advertised capabilities from `hello-caps`
 * 3. Local [FeatureGate] entitlement
 */
data class DeviceCapabilityMatrix(val peerFingerprint: String, val localCapabilities: Set<String>, val remoteCapabilities: Set<String>, val statuses: Map<String, PeerCapabilityStatus>) {
    val enabledCapabilities: Set<String>
        get() = statuses.filterValues { it == PeerCapabilityStatus.ENABLED }.keys

    val proLockedCapabilities: Set<String>
        get() = statuses.filterValues { it == PeerCapabilityStatus.REQUIRES_PRO }.keys

    fun isEnabled(capability: String): Boolean = statuses[capability] == PeerCapabilityStatus.ENABLED

    fun statusOf(capability: String): PeerCapabilityStatus = statuses[capability] ?: when {
        capability !in localCapabilities -> PeerCapabilityStatus.UNSUPPORTED_LOCAL
        capability !in remoteCapabilities -> PeerCapabilityStatus.UNSUPPORTED_REMOTE
        else -> PeerCapabilityStatus.ENABLED
    }
}

/** Maps canonical `hello-caps` wire identifiers to their [GatedFeature] entitlement policy. */
object CapabilityFeatureMap {
    private val mapping: Map<String, GatedFeature> = mapOf(
        Capabilities.PHOTOS_BROWSE to GatedFeature.PHOTOS_CAMERA_ROLL,
        Capabilities.PHOTOS_BACKUP to GatedFeature.AUTO_PHOTO_BACKUP,
        Capabilities.CLIPBOARD_IMAGE to GatedFeature.CLIPBOARD_SYNC_BASIC,
        Capabilities.CLIPBOARD_HISTORY to GatedFeature.CLIPBOARD_HISTORY_LIMITED,
        Capabilities.QUEUE_OFFLINE to GatedFeature.OFFLINE_QUEUE_LAN,
        Capabilities.HANDOFF_OPEN to GatedFeature.HANDOFF,
        Capabilities.NOTIFICATIONS_MIRROR to GatedFeature.NOTIFICATIONS_MIRROR,
        Capabilities.NOTIFICATIONS_REPLY to GatedFeature.NOTIFICATIONS_MIRROR,
        Capabilities.PROXIMITY_BLE to GatedFeature.WALK_AWAY_NOTIFICATION_HIDE,
        Capabilities.MIRROR_VIEW to GatedFeature.SCREEN_MIRROR_VIEW,
        Capabilities.MIRROR_AUDIO to GatedFeature.SCREEN_MIRROR_VIEW,
        Capabilities.MEDIA_CONTROL to GatedFeature.MEDIA_NOW_PLAYING,
        Capabilities.MEDIA_PLAY_ON_PHONE to GatedFeature.PLAY_ON_PHONE,
        Capabilities.BATTERY_ALERTS to GatedFeature.BATTERY_ALERTS,
        Capabilities.PEER_PC_TO_PC to GatedFeature.MULTI_DEVICE_UNLIMITED,
    )

    fun gatedFeatureFor(capability: String): GatedFeature? = mapping[capability]
}

/**
 * Tracks `hello-caps` advertisements from trusted peers and computes [DeviceCapabilityMatrix]
 * snapshots so UI and network layers only enable features supported by both sides and
 * authorized by [FeatureGate].
 */
class CapabilityRegistry(private val localCapabilities: Set<String>, private val featureGate: FeatureGate, private val nowMillis: () -> Long) {
    private val _peerCapabilities = MutableStateFlow<Map<String, PeerCapabilities>>(emptyMap())
    val peerCapabilities: StateFlow<Map<String, PeerCapabilities>> = _peerCapabilities.asStateFlow()

    /** Records or replaces a trusted peer's `hello-caps` advertisement. */
    fun recordRemoteCapabilities(
        fingerprint: String,
        capabilities: Collection<String>,
        protocolVersion: Int = Capabilities.CURRENT_PROTOCOL_VERSION,
        deviceRole: String? = null,
        platform: String? = null,
    ) {
        if (fingerprint.isBlank()) return
        val normalized = capabilities.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        val record = PeerCapabilities(
            fingerprint = fingerprint,
            protocolVersion = protocolVersion,
            deviceRole = deviceRole,
            platform = platform,
            advertised = normalized,
            updatedAtMillis = nowMillis(),
        )
        _peerCapabilities.update { it + (fingerprint to record) }
    }

    /** Records a decoded [HelloCapsPayload] received on a trusted `/ws` session. */
    fun recordRemoteHello(fingerprint: String, payload: HelloCapsPayload) {
        recordRemoteCapabilities(
            fingerprint = fingerprint,
            capabilities = payload.capabilities,
            protocolVersion = payload.protocolVersion,
            deviceRole = payload.deviceRole,
            platform = payload.platform,
        )
    }

    /** Removes a disconnected or unpaired peer's capability snapshot. */
    fun removePeer(fingerprint: String) {
        _peerCapabilities.update { it - fingerprint }
    }

    fun clear() {
        _peerCapabilities.value = emptyMap()
    }

    /** Builds the `hello-caps` payload this peer sends immediately after trust is established. */
    fun buildLocalHelloPayload(deviceRole: String? = null, platform: String? = null): HelloCapsPayload = HelloCapsPayload(
        capabilities = localCapabilities.sorted(),
        protocolVersion = Capabilities.CURRENT_PROTOCOL_VERSION,
        deviceRole = deviceRole,
        platform = platform,
    )

    /** Computes the live [DeviceCapabilityMatrix] for [fingerprint] against current entitlements. */
    fun matrixFor(fingerprint: String): DeviceCapabilityMatrix {
        val remote = _peerCapabilities.value[fingerprint]?.advertised.orEmpty()
        val universe = Capabilities.ALL + localCapabilities + remote
        val statuses = buildMap {
            for (cap in universe) {
                val status = when {
                    cap !in localCapabilities -> PeerCapabilityStatus.UNSUPPORTED_LOCAL

                    cap !in remote -> PeerCapabilityStatus.UNSUPPORTED_REMOTE

                    else -> {
                        val gated = CapabilityFeatureMap.gatedFeatureFor(cap)
                        if (gated != null && !featureGate.isAllowed(gated)) {
                            PeerCapabilityStatus.REQUIRES_PRO
                        } else {
                            PeerCapabilityStatus.ENABLED
                        }
                    }
                }
                put(cap, status)
            }
        }
        return DeviceCapabilityMatrix(
            peerFingerprint = fingerprint,
            localCapabilities = localCapabilities,
            remoteCapabilities = remote,
            statuses = statuses,
        )
    }

    fun isFeatureNegotiated(fingerprint: String, capability: String): Boolean = matrixFor(fingerprint).isEnabled(capability)
}
