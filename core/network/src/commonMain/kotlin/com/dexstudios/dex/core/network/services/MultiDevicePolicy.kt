package com.dexstudios.dex.core.network.services

import com.dexstudios.dex.core.domain.entitlement.FeatureAccessDecision
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.protocol.FieldNames

/** Normalized device role classification supporting full PC-to-PC and mobile-to-mobile parity. */
enum class PeerDeviceRole(val wireValue: String) {
    DESKTOP(FieldNames.ROLE_DESKTOP),
    LAPTOP(FieldNames.ROLE_LAPTOP),
    PHONE(FieldNames.ROLE_PHONE),
    TABLET(FieldNames.ROLE_TABLET),
    WATCH(FieldNames.ROLE_WATCH),
    UNKNOWN("unknown"),
    ;

    val isDesktopClass: Boolean
        get() = this == DESKTOP || this == LAPTOP

    val isMobileClass: Boolean
        get() = this == PHONE || this == TABLET

    companion object {
        fun fromWire(deviceType: String?, deviceRole: String? = null): PeerDeviceRole {
            val candidate = (deviceRole?.takeIf { it.isNotBlank() } ?: deviceType).orEmpty().trim().lowercase()
            return when (candidate) {
                FieldNames.ROLE_DESKTOP, "pc", "windows", "macos", "linux" -> DESKTOP
                FieldNames.ROLE_LAPTOP -> LAPTOP
                FieldNames.ROLE_PHONE, "mobile", "android", "ios" -> PHONE
                FieldNames.ROLE_TABLET, "ipad" -> TABLET
                FieldNames.ROLE_WATCH, "wearos", "watchos" -> WATCH
                else -> UNKNOWN
            }
        }
    }
}

/** Verdict returned by [MultiDevicePolicy] before pairing or connecting a peer. */
sealed interface MultiDeviceDecision {
    data object Allowed : MultiDeviceDecision

    data class UpgradeRequired(val feature: GatedFeature, val reason: String) : MultiDeviceDecision
}

/**
 * First-class multi-device policy enforcing:
 * - PC-to-PC (`desktop`/`laptop` <-> `desktop`/`laptop`) pairing & continuity (Pro feature).
 * - Phone-to-Phone & Phone-to-Tablet parity (same trusted-session lifecycle and feature set).
 * - Simultaneous paired device cap on Free (1 active pair) vs unlimited on Pro via [FeatureGate].
 */
class MultiDevicePolicy(private val featureGate: FeatureGate) {
    fun isPcToPc(localRole: PeerDeviceRole, remoteRole: PeerDeviceRole): Boolean = localRole.isDesktopClass && remoteRole.isDesktopClass

    fun isMobileToMobile(localRole: PeerDeviceRole, remoteRole: PeerDeviceRole): Boolean = localRole.isMobileClass && remoteRole.isMobileClass

    /**
     * Evaluates whether pairing [targetFingerprint] with [remoteRole] is permitted under
     * the current Free/Pro entitlement tier. Already-paired devices are always allowed to
     * reconnect or re-pair.
     */
    fun evaluatePairingAllowed(localRole: PeerDeviceRole, remoteRole: PeerDeviceRole, currentPairedFingerprints: Set<String>, targetFingerprint: String): MultiDeviceDecision {
        // Reconnecting / re-pairing an already-paired peer never triggers a paywall.
        if (targetFingerprint.isNotBlank() && targetFingerprint in currentPairedFingerprints) {
            return MultiDeviceDecision.Allowed
        }

        if (isPcToPc(localRole, remoteRole) && !featureGate.canPairPcToPc()) {
            return MultiDeviceDecision.UpgradeRequired(
                feature = GatedFeature.MULTI_DEVICE_UNLIMITED,
                reason = "PC-to-PC pairing requires DeX Pro (Unlimited Multi-Device).",
            )
        }

        val maxPairs = featureGate.maxSimultaneousPairedDevices()
        if (maxPairs != null && currentPairedFingerprints.size >= maxPairs) {
            return MultiDeviceDecision.UpgradeRequired(
                feature = GatedFeature.MULTI_DEVICE_UNLIMITED,
                reason = "Free plan supports $maxPairs paired device. Upgrade to DeX Pro for unlimited devices.",
            )
        }

        return MultiDeviceDecision.Allowed
    }

    /** Evaluates whether a peer session can connect directly (supports PC-to-PC and Phone-to-Phone). */
    fun canConnectPeer(localRole: PeerDeviceRole, remoteRole: PeerDeviceRole, currentPairedFingerprints: Set<String>, targetFingerprint: String): MultiDeviceDecision = evaluatePairingAllowed(
        localRole = localRole,
        remoteRole = remoteRole,
        currentPairedFingerprints = currentPairedFingerprints,
        targetFingerprint = targetFingerprint,
    )

    /** Checks any additional Pro feature gate directly through the shared [FeatureGate]. */
    fun evaluateFeature(feature: GatedFeature): FeatureAccessDecision = featureGate.evaluate(feature)
}
