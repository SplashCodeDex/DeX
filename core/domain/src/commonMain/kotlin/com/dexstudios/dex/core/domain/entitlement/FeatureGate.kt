package com.dexstudios.dex.core.domain.entitlement

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Commercial entitlement tier aligned with docs/ROADMAP.md Section 4:
 * - [FREE]: $0 forever — full LAN transfer speed, LocalSend v2 interop, QR/PIN pairing,
 *   basic clipboard sync + privacy guard, limited local clipboard history, local LAN offline
 *   queue, Handoff, Phone Notifications + inline replies, Now Playing controls, view-only
 *   Phone -> PC mirroring, two-way battery alerts, Connection Doctor, local Timeline, and
 *   PC Camera Roll viewing.
 * - [PRO]: $29 one-time — adds Cross-network / Internet Relay & NAT punch transfers, Auto
 *   Photo Backup, Unlimited Clipboard History & Pinned Clips, Offline Queue across WAN,
 *   Play on Phone, Walk-away notification hiding, and Unlimited Multi-Device (PC-to-PC +
 *   unlimited simultaneous paired devices).
 */
enum class EntitlementTier {
    FREE,
    PRO,
}

/**
 * Every product feature whose access policy is evaluated centrally through [FeatureGate].
 * UI and network layers must query [FeatureGate] instead of scattering tier checks.
 */
enum class GatedFeature(val requiredTier: EntitlementTier) {
    // ---- Free ($0 forever) ----
    LAN_TRANSFER(EntitlementTier.FREE),
    LOCALSEND_INTEROP(EntitlementTier.FREE),
    QR_PIN_PAIRING(EntitlementTier.FREE),
    CLIPBOARD_SYNC_BASIC(EntitlementTier.FREE),
    CLIPBOARD_HISTORY_LIMITED(EntitlementTier.FREE),
    OFFLINE_QUEUE_LAN(EntitlementTier.FREE),
    HANDOFF(EntitlementTier.FREE),
    NOTIFICATIONS_MIRROR(EntitlementTier.FREE),
    MEDIA_NOW_PLAYING(EntitlementTier.FREE),
    SCREEN_MIRROR_VIEW(EntitlementTier.FREE),
    BATTERY_ALERTS(EntitlementTier.FREE),
    CONNECTION_DOCTOR(EntitlementTier.FREE),
    TIMELINE_LOCAL(EntitlementTier.FREE),
    PHOTOS_CAMERA_ROLL(EntitlementTier.FREE),

    // ---- Pro ($29 one-time) ----
    WAN_CLOUD_RELAY(EntitlementTier.PRO),
    AUTO_PHOTO_BACKUP(EntitlementTier.PRO),
    CLIPBOARD_HISTORY_UNLIMITED(EntitlementTier.PRO),
    OFFLINE_QUEUE_WAN(EntitlementTier.PRO),
    PLAY_ON_PHONE(EntitlementTier.PRO),
    WALK_AWAY_NOTIFICATION_HIDE(EntitlementTier.PRO),
    MULTI_DEVICE_UNLIMITED(EntitlementTier.PRO),
}

/** Current persisted entitlement state returned by [EntitlementStore]. */
data class EntitlementSnapshot(val tier: EntitlementTier = EntitlementTier.FREE, val licenseId: String? = null, val verifiedAtMillis: Long? = null)

/**
 * Infrastructure port for loading and updating the user's entitlement state.
 * Platform adapters (DataStore / Play Billing / StoreKit / desktop license store) implement
 * this interface outside `core/domain`.
 */
interface EntitlementStore {
    val entitlement: StateFlow<EntitlementSnapshot>

    suspend fun update(snapshot: EntitlementSnapshot)
}

/** Lightweight in-memory [EntitlementStore] suitable for tests and uninitialized defaults. */
class InMemoryEntitlementStore(initial: EntitlementSnapshot = EntitlementSnapshot()) : EntitlementStore {
    private val _entitlement = MutableStateFlow(initial)
    override val entitlement: StateFlow<EntitlementSnapshot> = _entitlement.asStateFlow()

    override suspend fun update(snapshot: EntitlementSnapshot) {
        _entitlement.value = snapshot
    }
}

/** Outcome of checking whether the current entitlement grants access to a feature. */
sealed interface FeatureAccessDecision {
    data object Allowed : FeatureAccessDecision

    data class UpgradeRequired(val feature: GatedFeature, val currentTier: EntitlementTier, val requiredTier: EntitlementTier) : FeatureAccessDecision
}

/**
 * Single policy evaluator for Free vs Pro gating across desktop, mobile, and watch peers.
 */
class FeatureGate(private val store: EntitlementStore) {
    val entitlementFlow: StateFlow<EntitlementSnapshot>
        get() = store.entitlement

    val tier: EntitlementTier
        get() = store.entitlement.value.tier

    val isPro: Boolean
        get() = tier == EntitlementTier.PRO

    fun isAllowed(feature: GatedFeature): Boolean = evaluate(feature) is FeatureAccessDecision.Allowed

    fun evaluate(feature: GatedFeature): FeatureAccessDecision {
        val current = tier
        return if (feature.requiredTier == EntitlementTier.FREE || current == EntitlementTier.PRO) {
            FeatureAccessDecision.Allowed
        } else {
            FeatureAccessDecision.UpgradeRequired(
                feature = feature,
                currentTier = current,
                requiredTier = feature.requiredTier,
            )
        }
    }

    /**
     * Maximum number of non-pinned clipboard history entries retained locally.
     * Free keeps [FREE_CLIPBOARD_HISTORY_LIMIT] recent clips; Pro is unlimited (`null`).
     */
    fun clipboardHistoryLimit(): Int? = if (isAllowed(GatedFeature.CLIPBOARD_HISTORY_UNLIMITED)) {
        null
    } else {
        FREE_CLIPBOARD_HISTORY_LIMIT
    }

    /** Pinned clipboard items are unlocked by Pro alongside unlimited history. */
    fun canPinClipboardItems(): Boolean = isAllowed(GatedFeature.CLIPBOARD_HISTORY_UNLIMITED)

    /**
     * Maximum simultaneous paired devices allowed. Free permits [FREE_MAX_ACTIVE_PAIRS]
     * paired device; Pro unlocks unlimited multi-device pairings (`null`).
     */
    fun maxSimultaneousPairedDevices(): Int? = if (isAllowed(GatedFeature.MULTI_DEVICE_UNLIMITED)) {
        null
    } else {
        FREE_MAX_ACTIVE_PAIRS
    }

    /** PC-to-PC pairing is part of Unlimited Multi-Device (Pro). */
    fun canPairPcToPc(): Boolean = isAllowed(GatedFeature.MULTI_DEVICE_UNLIMITED)

    /** Cross-network relay & NAT punch transfers require Pro. */
    fun canUseWanRelay(): Boolean = isAllowed(GatedFeature.WAN_CLOUD_RELAY)

    companion object {
        const val FREE_CLIPBOARD_HISTORY_LIMIT = 10
        const val FREE_MAX_ACTIVE_PAIRS = 1
    }
}
