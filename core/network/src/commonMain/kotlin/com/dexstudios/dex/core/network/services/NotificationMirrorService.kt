package com.dexstudios.dex.core.network.services

import co.touchlab.kermit.Logger
import com.dexstudios.dex.core.data.NotificationPrefs
import com.dexstudios.dex.core.data.NotificationPrefsStore
import com.dexstudios.dex.core.data.StoredDismissedNotification
import com.dexstudios.dex.core.data.WalkAwayProximityMode
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.notifications.CallMediaCoordinator
import com.dexstudios.dex.core.domain.notifications.DismissSource
import com.dexstudios.dex.core.domain.notifications.DismissedNotificationRecord
import com.dexstudios.dex.core.domain.notifications.MirroredNotification
import com.dexstudios.dex.core.domain.notifications.NotificationDismissSender
import com.dexstudios.dex.core.domain.notifications.NotificationHoldState
import com.dexstudios.dex.core.domain.notifications.NotificationMirrorConfig
import com.dexstudios.dex.core.domain.notifications.NotificationMirrorEngine
import com.dexstudios.dex.core.domain.notifications.ProximityReason
import com.dexstudios.dex.core.domain.notifications.ProximityState
import com.dexstudios.dex.core.network.HashUtils
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.NotifDismissPayload
import com.dexstudios.dex.core.protocol.NotifHoldStatePayload
import com.dexstudios.dex.core.protocol.NotifPostPayload
import com.dexstudios.dex.core.protocol.NotifReplyPayload
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import com.dexstudios.dex.core.protocol.ProximityStatePayload
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Inbound `notif-reply` event dispatched to Android's `RemoteInput` handler. */
data class InboundNotificationReply(val senderFingerprint: String, val payload: NotifReplyPayload)

/**
 * Coordinates Phone Notifications mirroring & Walk-Away proximity hiding (Phase 5):
 * - Handles `notif-post`, `notif-update`, `notif-dismiss`, `notif-reply`, `notif-hold-state`,
 *   and `proximity-state` over trusted `/ws` sessions.
 * - Drives [NotificationMirrorEngine] with persisted [NotificationPrefsStore] (per-app mute,
 *   1–30d dismissed history, walk-away toggle/mode).
 * - Triggers incoming-call PC media pause & conditional resume via [CallMediaCoordinator].
 * - Caches app icon Base64 payloads by `iconHash` so repeated updates don't re-send icons.
 */
class NotificationMirrorService(
    private val prefsStore: NotificationPrefsStore,
    private val featureGate: FeatureGate,
    private val callMediaCoordinator: CallMediaCoordinator? = null,
    private val nowMillis: () -> Long = { HashUtils.currentTimeMillis() },
) {
    /** Sends a control frame to [targetFingerprint] (or broadcasts to trusted peers when null). */
    @Volatile
    var outboundSender: (suspend (targetFingerprint: String?, envelopeJson: String) -> Boolean)? = null

    private val ownerMutex = Mutex()
    private val keyOwnerPeer = LinkedHashMap<String, String>()

    val engine: NotificationMirrorEngine = NotificationMirrorEngine(
        featureGate = featureGate,
        dismissSender = NotificationDismissSender { payload ->
            val targetFp = ownerMutex.withLock { keyOwnerPeer[payload.key] }
            val frame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.NOTIF_DISMISS, payload)
            outboundSender?.invoke(targetFp, frame) == true
        },
        callMediaCoordinator = callMediaCoordinator,
        configProvider = {
            val prefs = prefsStore.prefs.value
            NotificationMirrorConfig(
                dismissedRetentionDays = prefs.effectiveRetentionDays,
                autoPauseMediaOnIncomingCall = prefs.autoPauseMediaOnIncomingCall,
                holdNotificationsWhileAway = prefs.walkAwayEnabled && prefs.walkAwayMode != WalkAwayProximityMode.OFF,
            )
        },
        nowMillis = nowMillis,
    )

    val activeNotifications: StateFlow<List<MirroredNotification>>
        get() = engine.activeNotifications

    val visiblePopups: StateFlow<List<MirroredNotification>>
        get() = engine.visiblePopups

    val dismissedHistory: StateFlow<List<DismissedNotificationRecord>>
        get() = engine.dismissedHistory

    val mutedPackages: StateFlow<Set<String>>
        get() = engine.mutedPackages

    val proximityState: StateFlow<ProximityState>
        get() = engine.proximityState

    val holdState: StateFlow<NotificationHoldState>
        get() = engine.holdState

    val prefs: StateFlow<NotificationPrefs>
        get() = prefsStore.prefs

    val persistedDismissedHistory: StateFlow<List<StoredDismissedNotification>>
        get() = prefsStore.dismissedHistory

    private val _iconCache = MutableStateFlow<Map<String, String>>(emptyMap())
    val iconCache: StateFlow<Map<String, String>> = _iconCache.asStateFlow()

    private val _remoteHoldState = MutableStateFlow<NotificationHoldState?>(null)
    val remoteHoldState: StateFlow<NotificationHoldState?> = _remoteHoldState.asStateFlow()

    private val _inboundReplies = MutableSharedFlow<InboundNotificationReply>(extraBufferCapacity = 32)
    val inboundReplies: SharedFlow<InboundNotificationReply> = _inboundReplies.asSharedFlow()

    suspend fun hydrate() {
        prefsStore.hydrate(nowMillis())
        for (pkg in prefsStore.prefs.value.mutedPackages) {
            engine.muteApp(pkg)
        }
    }

    suspend fun handleNotifPost(senderFingerprint: String, payload: NotifPostPayload): Boolean {
        cacheIconIfPresent(payload.iconHash, payload.iconBase64)
        ownerMutex.withLock { keyOwnerPeer[payload.key] = senderFingerprint }
        return engine.onRemoteNotificationPosted(payload)
    }

    suspend fun handleNotifUpdate(senderFingerprint: String, payload: NotifPostPayload): Boolean {
        cacheIconIfPresent(payload.iconHash, payload.iconBase64)
        ownerMutex.withLock { keyOwnerPeer[payload.key] = senderFingerprint }
        return engine.onRemoteNotificationUpdated(payload)
    }

    suspend fun handleRemoteDismiss(payload: NotifDismissPayload): Boolean {
        val activeBefore = engine.activeNotifications.value.firstOrNull { it.key == payload.key }
        val removed = engine.onRemoteDismissed(payload.key)
        ownerMutex.withLock { keyOwnerPeer.remove(payload.key) }
        if (removed && activeBefore != null) {
            persistDismissed(activeBefore, DismissSource.REMOTE_PHONE)
        }
        return removed
    }

    suspend fun dismissFromLocal(key: String): Boolean {
        val activeBefore = engine.activeNotifications.value.firstOrNull { it.key == key }
        val removed = engine.dismissFromLocal(key)
        ownerMutex.withLock { keyOwnerPeer.remove(key) }
        if (removed && activeBefore != null) {
            persistDismissed(activeBefore, DismissSource.LOCAL_PC)
        }
        return removed
    }

    fun dismissPopupOnly(key: String) {
        engine.dismissPopupOnly(key)
    }

    /** Validates replyability and sends `notif-reply` to the peer that owns [key]. */
    suspend fun sendReply(key: String, replyText: String, targetFingerprint: String? = null, requestId: String = HashUtils.generateUUID()): Boolean {
        val payload = engine.prepareReply(key, replyText, requestId) ?: return false
        val peer = targetFingerprint ?: ownerMutex.withLock { keyOwnerPeer[key] }
        val frame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.NOTIF_REPLY, payload)
        return outboundSender?.invoke(peer, frame) == true
    }

    /** Android/client receiver for an inbound `notif-reply` command from a trusted desktop. */
    fun handleInboundReply(senderFingerprint: String, payload: NotifReplyPayload) {
        if (payload.key.isBlank() || payload.replyText.isBlank()) return
        _inboundReplies.tryEmit(InboundNotificationReply(senderFingerprint, payload))
    }

    /** Handles an inbound `notif-hold-state` update from a peer. */
    fun handleInboundHoldState(payload: NotifHoldStatePayload) {
        _remoteHoldState.value = NotificationHoldState(
            held = payload.held,
            reason = ProximityReason.fromWire(payload.reason),
            heldCount = payload.heldCount,
        )
    }

    /**
     * Handles an inbound `proximity-state` frame from the phone, drives [NotificationMirrorEngine],
     * and pushes the resulting `notif-hold-state` back to the peer.
     */
    suspend fun handleProximityState(senderFingerprint: String, payload: ProximityStatePayload): NotificationHoldState {
        val nextHold = engine.onProximityStateChanged(payload)
        val frame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.NOTIF_HOLD_STATE, nextHold.toPayload())
        outboundSender?.invoke(senderFingerprint, frame)
        Logger.i("[Notifications] Proximity ${payload.state} (${payload.reason}) -> held=${nextHold.held}")
        return nextHold
    }

    suspend fun onPeerDisconnected(fingerprint: String) {
        if (fingerprint.isBlank()) return
        ownerMutex.withLock {
            val staleKeys = keyOwnerPeer.entries.filter { it.value == fingerprint }.map { it.key }
            staleKeys.forEach { keyOwnerPeer.remove(it) }
        }
    }

    suspend fun muteApp(packageName: String) {
        prefsStore.mutePackage(packageName)
        engine.muteApp(packageName)
    }

    suspend fun unmuteApp(packageName: String) {
        prefsStore.unmutePackage(packageName)
        engine.unmuteApp(packageName)
    }

    suspend fun setDismissedRetentionDays(days: Int) {
        prefsStore.setDismissedRetentionDays(days)
        prefsStore.purgeExpiredDismissed(nowMillis())
        engine.purgeExpiredHistory()
    }

    suspend fun setWalkAwayEnabled(enabled: Boolean) {
        prefsStore.setWalkAwayEnabled(enabled)
        if (!enabled) {
            engine.updateProximity(ProximityState.NEAR, ProximityReason.BLE)
        }
    }

    suspend fun setWalkAwayMode(mode: WalkAwayProximityMode) {
        prefsStore.setWalkAwayMode(mode)
        if (mode == WalkAwayProximityMode.OFF) {
            engine.updateProximity(ProximityState.NEAR, ProximityReason.BLE)
        }
    }

    suspend fun setAutoPauseOnIncomingCall(enabled: Boolean) {
        prefsStore.setAutoPauseMediaOnIncomingCall(enabled)
    }

    /**
     * Searches dismissed notification history across both active in-memory engine entries
     * and persisted DataStore history (so search continues to work cleanly across restarts).
     */
    fun searchDismissedHistory(query: String = "", packageName: String? = null): List<DismissedNotificationRecord> {
        val cutoff = nowMillis() - prefsStore.prefs.value.retentionMillis
        val fromEngine = engine.searchDismissedHistory(query, packageName)
        val seen = fromEngine.mapTo(HashSet()) { "${it.notification.key}|${it.dismissedAtMillis}" }

        val tokens = query.trim().lowercase().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        val normalizedPkg = packageName?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

        val fromPersisted = prefsStore.dismissedHistory.value
            .asSequence()
            .filter { it.dismissedAtMillis > cutoff }
            .filter { "${it.key}|${it.dismissedAtMillis}" !in seen }
            .filter { rec ->
                if (normalizedPkg != null && rec.packageName.trim().lowercase() != normalizedPkg) return@filter false
                if (tokens.isEmpty()) return@filter true
                val haystack = "${rec.appName} ${rec.packageName} ${rec.title.orEmpty()} ${rec.body.orEmpty()}".lowercase()
                tokens.all { tok -> haystack.contains(tok) }
            }
            .map { rec ->
                val src = runCatching { DismissSource.valueOf(rec.source) }.getOrElse { DismissSource.REMOTE_PHONE }
                DismissedNotificationRecord(
                    notification = MirroredNotification(
                        key = rec.key,
                        packageName = rec.packageName,
                        appName = rec.appName,
                        title = rec.title,
                        body = rec.body,
                        timestampMillis = rec.timestampMillis,
                    ),
                    dismissedAtMillis = rec.dismissedAtMillis,
                    source = src,
                )
            }
            .toList()

        return (fromEngine + fromPersisted).sortedByDescending { it.dismissedAtMillis }
    }

    private fun cacheIconIfPresent(iconHash: String?, iconBase64: String?) {
        val hash = iconHash?.trim().orEmpty()
        val data = iconBase64?.trim().orEmpty()
        if (hash.isEmpty() || data.isEmpty()) return
        _iconCache.update { current ->
            if (current.size >= MAX_CACHED_ICONS && hash !in current) {
                val oldestKey = current.keys.firstOrNull()
                val trimmed = if (oldestKey != null) current - oldestKey else current
                trimmed + (hash to data)
            } else {
                current + (hash to data)
            }
        }
    }

    private suspend fun persistDismissed(notification: MirroredNotification, source: DismissSource) {
        val now = nowMillis()
        prefsStore.appendDismissed(
            StoredDismissedNotification(
                key = notification.key,
                packageName = notification.packageName,
                appName = notification.appName,
                title = notification.title,
                body = notification.body,
                timestampMillis = notification.timestampMillis,
                dismissedAtMillis = now,
                source = source.name,
            ),
            nowMillis = now,
        )
    }

    companion object {
        private const val MAX_CACHED_ICONS = 128
    }
}
