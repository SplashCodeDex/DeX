package com.dexstudios.dex.core.domain.notifications

import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.NotifDismissPayload
import com.dexstudios.dex.core.protocol.NotifHoldStatePayload
import com.dexstudios.dex.core.protocol.NotifPostPayload
import com.dexstudios.dex.core.protocol.NotifReplyPayload
import com.dexstudios.dex.core.protocol.ProximityStatePayload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class MirroredMessageLine(val sender: String, val text: String, val timestampMillis: Long)

/** One active Android notification mirrored to the desktop overlay/panel. */
data class MirroredNotification(
    val key: String,
    val packageName: String,
    val appName: String,
    val title: String? = null,
    val body: String? = null,
    val timestampMillis: Long,
    val iconHash: String? = null,
    val canReply: Boolean = false,
    val isOngoing: Boolean = false,
    val isIncomingCall: Boolean = false,
    val category: String? = null,
    val messages: List<MirroredMessageLine> = emptyList(),
)

enum class DismissSource {
    LOCAL_PC,
    REMOTE_PHONE,
}

/** One entry in searchable dismissed notification history (retained 1–30 days). */
data class DismissedNotificationRecord(val notification: MirroredNotification, val dismissedAtMillis: Long, val source: DismissSource)

enum class ProximityState(val wireValue: String) {
    NEAR(FieldNames.PROXIMITY_NEAR),
    AWAY(FieldNames.PROXIMITY_AWAY),
    UNKNOWN(FieldNames.PROXIMITY_UNKNOWN),
    ;

    companion object {
        fun fromWire(value: String?): ProximityState = when (value?.lowercase()) {
            FieldNames.PROXIMITY_NEAR -> NEAR
            FieldNames.PROXIMITY_AWAY -> AWAY
            else -> UNKNOWN
        }
    }
}

enum class ProximityReason(val wireValue: String) {
    BLE(FieldNames.REASON_BLE),
    LAN(FieldNames.REASON_LAN),
    TIMEOUT(FieldNames.REASON_TIMEOUT),
    ;

    companion object {
        fun fromWire(value: String?): ProximityReason = when (value?.lowercase()) {
            FieldNames.REASON_BLE -> BLE
            FieldNames.REASON_LAN -> LAN
            else -> TIMEOUT
        }
    }
}

/** Current walk-away notification hold state shown in the desktop panel. */
data class NotificationHoldState(val held: Boolean = false, val reason: ProximityReason = ProximityReason.BLE, val heldCount: Int = 0) {
    fun toPayload(): NotifHoldStatePayload = NotifHoldStatePayload(
        held = held,
        reason = reason.wireValue,
        heldCount = heldCount,
    )
}

/** Outbound transport port sending desktop-initiated dismissals back to Android. */
fun interface NotificationDismissSender {
    suspend fun sendDismiss(payload: NotifDismissPayload): Boolean
}

/**
 * Media bridge port used by [NotificationMirrorEngine] to pause active desktop media when
 * an incoming phone call rings and resume it only if DeX was the one that paused playback.
 */
interface CallMediaCoordinator {
    suspend fun isMediaPlaying(): Boolean

    suspend fun pauseMedia()

    suspend fun resumeMedia()
}

/** Configuration for [NotificationMirrorEngine]. */
data class NotificationMirrorConfig(
    /** Dismissed notification retention in days (clamped to 1..30 days). */
    val dismissedRetentionDays: Int = DEFAULT_RETENTION_DAYS,
    /** Automatically pause PC media while an incoming call notification is ringing. */
    val autoPauseMediaOnIncomingCall: Boolean = true,
    /** Enable walk-away notification hiding (requires Pro via [FeatureGate]). */
    val holdNotificationsWhileAway: Boolean = true,
) {
    val effectiveRetentionDays: Int
        get() = dismissedRetentionDays.coerceIn(MIN_RETENTION_DAYS, MAX_RETENTION_DAYS)

    val retentionMillis: Long
        get() = effectiveRetentionDays * MILLIS_PER_DAY

    companion object {
        const val MIN_RETENTION_DAYS = 1
        const val MAX_RETENTION_DAYS = 30
        const val DEFAULT_RETENTION_DAYS = 7
        const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L
    }
}

/**
 * Pure-KMP Phone Notifications & Walk-Away Proximity engine (Phase 5):
 * - Maintains the active mirrored notification feed and visible pop-up toast queue.
 * - Coordinates two-way dismissal without bounce loops.
 * - Filters muted app packages (`muteApp` / `unmuteApp`).
 * - Stores searchable dismissed notification history with configurable 1–30 day retention.
 * - Drives the Pro walk-away hold state machine from [ProximityState] (`near`/`away`/`unknown`),
 *   hiding pop-ups while away and quietly syncing the tray on return without popup spam.
 * - Coordinates incoming-call PC media auto-pause and safe conditional resume.
 */
class NotificationMirrorEngine(
    private val featureGate: FeatureGate,
    private val dismissSender: NotificationDismissSender = NotificationDismissSender { true },
    private val callMediaCoordinator: CallMediaCoordinator? = null,
    private val configProvider: () -> NotificationMirrorConfig = { NotificationMirrorConfig() },
    private val nowMillis: () -> Long,
) {
    private val _activeNotifications = MutableStateFlow<List<MirroredNotification>>(emptyList())
    val activeNotifications: StateFlow<List<MirroredNotification>> = _activeNotifications.asStateFlow()

    private val _visiblePopups = MutableStateFlow<List<MirroredNotification>>(emptyList())
    val visiblePopups: StateFlow<List<MirroredNotification>> = _visiblePopups.asStateFlow()

    private val _dismissedHistory = MutableStateFlow<List<DismissedNotificationRecord>>(emptyList())
    val dismissedHistory: StateFlow<List<DismissedNotificationRecord>> = _dismissedHistory.asStateFlow()

    private val _mutedPackages = MutableStateFlow<Set<String>>(emptySet())
    val mutedPackages: StateFlow<Set<String>> = _mutedPackages.asStateFlow()

    private val _proximityState = MutableStateFlow(ProximityState.NEAR)
    val proximityState: StateFlow<ProximityState> = _proximityState.asStateFlow()

    private val _holdState = MutableStateFlow(NotificationHoldState())
    val holdState: StateFlow<NotificationHoldState> = _holdState.asStateFlow()

    private val heldNotificationKeys = LinkedHashSet<String>()
    private val activeCallKeys = LinkedHashSet<String>()
    private var pausedMediaForCall: Boolean = false

    /** Processes an inbound `notif-post` wire payload. Returns true if accepted (not muted). */
    suspend fun onRemoteNotificationPosted(payload: NotifPostPayload): Boolean = upsertRemoteNotification(payload.toDomain(), isUpdate = false)

    /** Processes an inbound `notif-update` wire payload. Returns true if accepted (not muted). */
    suspend fun onRemoteNotificationUpdated(payload: NotifPostPayload): Boolean = upsertRemoteNotification(payload.toDomain(), isUpdate = true)

    /** Applies an active mirrored notification update directly from domain models. */
    suspend fun upsertRemoteNotification(notification: MirroredNotification, isUpdate: Boolean = false): Boolean {
        if (isPackageMuted(notification.packageName)) return false

        val existing = _activeNotifications.value.firstOrNull { it.key == notification.key }
        val updatedActive = (_activeNotifications.value.filterNot { it.key == notification.key } + notification)
            .sortedByDescending { it.timestampMillis }
        _activeNotifications.value = updatedActive

        if (notification.isIncomingCall) {
            handleIncomingCallActive(notification.key)
        } else if (existing?.isIncomingCall == true) {
            handleIncomingCallCleared(notification.key)
        }

        if (_holdState.value.held) {
            heldNotificationKeys.add(notification.key)
            _holdState.update { it.copy(heldCount = heldNotificationKeys.size) }
            _visiblePopups.value = emptyList()
        } else if (!isUpdate || existing == null) {
            _visiblePopups.update { current ->
                (current.filterNot { it.key == notification.key } + notification)
                    .sortedByDescending { it.timestampMillis }
            }
        } else {
            // In-place update refreshes an already-visible popup without re-raising dismissed popups.
            _visiblePopups.update { current ->
                if (current.any { it.key == notification.key }) {
                    current.map { if (it.key == notification.key) notification else it }
                } else {
                    current
                }
            }
        }

        return true
    }

    /** Hides one popup banner on desktop without dismissing the underlying notification. */
    fun dismissPopupOnly(key: String) {
        _visiblePopups.update { current -> current.filterNot { it.key == key } }
    }

    /**
     * Dismisses a notification initiated from Desktop: removes locally, appends to dismissed
     * history, resumes call-paused media if applicable, and sends `notif-dismiss` to the phone.
     */
    suspend fun dismissFromLocal(key: String): Boolean {
        val removed = removeActiveAndRecord(key, DismissSource.LOCAL_PC) ?: return false
        dismissSender.sendDismiss(
            NotifDismissPayload(
                key = removed.key,
                packageName = removed.packageName,
            ),
        )
        return true
    }

    /**
     * Handles a `notif-dismiss` pushed from Android: removes locally and records in dismissed
     * history without echoing `notif-dismiss` back to the phone.
     */
    suspend fun onRemoteDismissed(key: String): Boolean = removeActiveAndRecord(key, DismissSource.REMOTE_PHONE) != null

    /** Validates and constructs a `notif-reply` wire payload for Android `RemoteInput`. */
    fun prepareReply(key: String, replyText: String, requestId: String? = null): NotifReplyPayload? {
        val trimmed = replyText.trim()
        if (trimmed.isEmpty()) return null
        val active = _activeNotifications.value.firstOrNull { it.key == key } ?: return null
        if (!active.canReply) return null
        return NotifReplyPayload(
            key = key,
            replyText = trimmed,
            requestId = requestId,
        )
    }

    /** Mutes [packageName] and removes any currently visible notifications/popups from it. */
    suspend fun muteApp(packageName: String) {
        val normalized = normalizePackage(packageName)
        if (normalized.isEmpty()) return
        _mutedPackages.update { it + normalized }

        val callKeysToClear = _activeNotifications.value
            .filter { normalizePackage(it.packageName) == normalized && it.isIncomingCall }
            .map { it.key }
        val removedKeys = _activeNotifications.value
            .filter { normalizePackage(it.packageName) == normalized }
            .map { it.key }
            .toSet()

        _activeNotifications.update { list -> list.filterNot { it.key in removedKeys } }
        _visiblePopups.update { list -> list.filterNot { it.key in removedKeys } }
        heldNotificationKeys.removeAll(removedKeys)
        if (_holdState.value.held) {
            _holdState.update { it.copy(heldCount = heldNotificationKeys.size) }
        }
        for (callKey in callKeysToClear) {
            handleIncomingCallCleared(callKey)
        }
    }

    fun unmuteApp(packageName: String) {
        val normalized = normalizePackage(packageName)
        if (normalized.isEmpty()) return
        _mutedPackages.update { it - normalized }
    }

    fun isPackageMuted(packageName: String): Boolean = normalizePackage(packageName) in _mutedPackages.value

    /** Processes an inbound `proximity-state` wire payload. */
    fun onProximityStateChanged(payload: ProximityStatePayload): NotificationHoldState = updateProximity(
        state = ProximityState.fromWire(payload.state),
        reason = ProximityReason.fromWire(payload.reason),
    )

    /**
     * Drives the walk-away hold state machine:
     * - While [ProximityState.AWAY] (and Pro + setting enabled): clears visible pop-ups and
     *   marks notifications as held.
     * - On return to [ProximityState.NEAR] (or [ProximityState.UNKNOWN]): releases hold
     *   quietly without re-triggering pop-ups for items received while away.
     */
    fun updateProximity(state: ProximityState, reason: ProximityReason): NotificationHoldState {
        _proximityState.value = state
        val config = configProvider()
        val walkAwayAllowed = config.holdNotificationsWhileAway &&
            featureGate.isAllowed(GatedFeature.WALK_AWAY_NOTIFICATION_HIDE)

        val nextHold = if (walkAwayAllowed && state == ProximityState.AWAY) {
            _visiblePopups.value = emptyList()
            NotificationHoldState(
                held = true,
                reason = reason,
                heldCount = heldNotificationKeys.size,
            )
        } else {
            // Returning to NEAR (or UNKNOWN) releases hold quietly without popup spam.
            heldNotificationKeys.clear()
            NotificationHoldState(
                held = false,
                reason = reason,
                heldCount = 0,
            )
        }

        _holdState.value = nextHold
        return nextHold
    }

    /** Searches dismissed notification history (automatically pruning expired records first). */
    fun searchDismissedHistory(query: String = "", packageName: String? = null): List<DismissedNotificationRecord> {
        purgeExpiredHistory()
        val tokens = query.trim().lowercase().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        val normalizedPkg = packageName?.let(::normalizePackage)?.takeIf { it.isNotEmpty() }

        return _dismissedHistory.value.filter { record ->
            val n = record.notification
            if (normalizedPkg != null && normalizePackage(n.packageName) != normalizedPkg) return@filter false
            if (tokens.isEmpty()) return@filter true

            val haystack = buildString {
                append(n.appName)
                append(' ')
                append(n.packageName)
                append(' ')
                append(n.title.orEmpty())
                append(' ')
                append(n.body.orEmpty())
                for (msg in n.messages) {
                    append(' ')
                    append(msg.sender)
                    append(' ')
                    append(msg.text)
                }
            }.lowercase()
            tokens.all { token -> haystack.contains(token) }
        }
    }

    /** Removes dismissed history records older than the configured 1–30 day retention window. */
    fun purgeExpiredHistory(): Int {
        val cutoff = nowMillis() - configProvider().retentionMillis
        val before = _dismissedHistory.value.size
        _dismissedHistory.update { list -> list.filter { it.dismissedAtMillis > cutoff } }
        return (before - _dismissedHistory.value.size).coerceAtLeast(0)
    }

    private suspend fun removeActiveAndRecord(key: String, source: DismissSource): MirroredNotification? {
        val target = _activeNotifications.value.firstOrNull { it.key == key } ?: return null
        _activeNotifications.update { list -> list.filterNot { it.key == key } }
        _visiblePopups.update { list -> list.filterNot { it.key == key } }
        if (heldNotificationKeys.remove(key) && _holdState.value.held) {
            _holdState.update { it.copy(heldCount = heldNotificationKeys.size) }
        }

        val record = DismissedNotificationRecord(
            notification = target,
            dismissedAtMillis = nowMillis(),
            source = source,
        )
        _dismissedHistory.update { current ->
            (listOf(record) + current).sortedByDescending { it.dismissedAtMillis }
        }
        purgeExpiredHistory()

        if (target.isIncomingCall || key in activeCallKeys) {
            handleIncomingCallCleared(key)
        }
        return target
    }

    private suspend fun handleIncomingCallActive(key: String) {
        val wasEmpty = activeCallKeys.isEmpty()
        activeCallKeys.add(key)
        if (!wasEmpty || !configProvider().autoPauseMediaOnIncomingCall) return

        val coordinator = callMediaCoordinator ?: return
        if (!pausedMediaForCall && coordinator.isMediaPlaying()) {
            coordinator.pauseMedia()
            pausedMediaForCall = true
        }
    }

    private suspend fun handleIncomingCallCleared(key: String) {
        activeCallKeys.remove(key)
        if (activeCallKeys.isEmpty() && pausedMediaForCall) {
            pausedMediaForCall = false
            callMediaCoordinator?.resumeMedia()
        }
    }

    private fun normalizePackage(pkg: String): String = pkg.trim().lowercase()

    private fun NotifPostPayload.toDomain(): MirroredNotification = MirroredNotification(
        key = key,
        packageName = packageName,
        appName = appName,
        title = title,
        body = body,
        timestampMillis = timestampMs,
        iconHash = iconHash,
        canReply = canReply,
        isOngoing = isOngoing,
        isIncomingCall = isIncomingCall,
        category = category,
        messages = messages.map { MirroredMessageLine(sender = it.sender, text = it.text, timestampMillis = it.timestampMs) },
    )
}
