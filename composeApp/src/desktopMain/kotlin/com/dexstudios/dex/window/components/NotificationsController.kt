package com.dexstudios.dex.window.components

import com.dexstudios.dex.core.domain.notifications.DismissedNotificationRecord
import com.dexstudios.dex.core.domain.notifications.MirroredNotification
import com.dexstudios.dex.core.domain.notifications.NotificationHoldState
import com.dexstudios.dex.core.domain.notifications.ProximityState
import com.dexstudios.dex.core.network.services.NotificationMirrorService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** One app group inside the Phone Notifications panel. */
data class NotificationAppGroup(
    val packageName: String,
    val appName: String,
    val iconHash: String?,
    val notifications: List<MirroredNotification>,
)

/**
 * Pure Kotlin controller for the Phone Notifications Panel (Deliverable 6):
 * - Groups active notifications by app (`packageName`)
 * - Two-way Dismiss (`dismissFromLocal`)
 * - Inline reply draft state & `sendReply` for `RemoteInput`-capable notifications
 * - Toggleable searchable Dismissed Notification History
 * - Per-app Mute / Unmute
 * - Walk-away pause banner state (`ProximityState.AWAY` / `holdState.held`)
 */
class NotificationsController(
    private val notificationMirrorService: NotificationMirrorService,
) {
    private val _showDismissedHistory = MutableStateFlow(false)
    val showDismissedHistory: StateFlow<Boolean> = _showDismissedHistory.asStateFlow()

    private val _historySearchQuery = MutableStateFlow("")
    val historySearchQuery: StateFlow<String> = _historySearchQuery.asStateFlow()

    private val _replyDrafts = MutableStateFlow<Map<String, String>>(emptyMap())
    val replyDrafts: StateFlow<Map<String, String>> = _replyDrafts.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    val activeNotifications: StateFlow<List<MirroredNotification>> get() = notificationMirrorService.activeNotifications
    val mutedPackages: StateFlow<Set<String>> get() = notificationMirrorService.mutedPackages
    val proximityState: StateFlow<ProximityState> get() = notificationMirrorService.proximityState
    val holdState: StateFlow<NotificationHoldState> get() = notificationMirrorService.holdState
    val iconCache: StateFlow<Map<String, String>> get() = notificationMirrorService.iconCache
    val prefs get() = notificationMirrorService.prefs
    val dismissedHistory get() = notificationMirrorService.dismissedHistory
    val persistedDismissedHistory get() = notificationMirrorService.persistedDismissedHistory

    fun setShowDismissedHistory(show: Boolean) {
        _showDismissedHistory.value = show
    }

    fun updateHistorySearchQuery(query: String) {
        _historySearchQuery.value = query
    }

    fun updateReplyDraft(notificationKey: String, text: String) {
        _replyDrafts.update { it + (notificationKey to text) }
    }

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    /** True when the phone is away / notifications are held by Walk-Away mode. */
    fun isPausedWhileAway(
        proximity: ProximityState = notificationMirrorService.proximityState.value,
        hold: NotificationHoldState = notificationMirrorService.holdState.value,
    ): Boolean = proximity == ProximityState.AWAY || hold.held

    /** Groups active notifications by `packageName`, preserving newest-first app order. */
    fun groupedActiveNotifications(
        active: List<MirroredNotification> = notificationMirrorService.activeNotifications.value,
    ): List<NotificationAppGroup> {
        if (active.isEmpty()) return emptyList()
        return active
            .groupBy { it.packageName.trim().lowercase().ifEmpty { it.appName.lowercase() } }
            .values
            .map { groupList ->
                val sorted = groupList.sortedByDescending { it.timestampMillis }
                val first = sorted.first()
                NotificationAppGroup(
                    packageName = first.packageName,
                    appName = first.appName.ifBlank { first.packageName },
                    iconHash = sorted.firstNotNullOfOrNull { it.iconHash },
                    notifications = sorted,
                )
            }
            .sortedByDescending { it.notifications.first().timestampMillis }
    }

    /** Queries searchable dismissed history (both in-memory and persisted across restarts). */
    fun searchDismissed(query: String = _historySearchQuery.value): List<DismissedNotificationRecord> = notificationMirrorService.searchDismissedHistory(query)

    suspend fun dismissNotification(key: String): Boolean {
        val removed = notificationMirrorService.dismissFromLocal(key)
        if (removed) {
            _replyDrafts.update { it - key }
        }
        return removed
    }

    suspend fun sendInlineReply(key: String): Boolean {
        val draft = _replyDrafts.value[key]?.trim().orEmpty()
        if (draft.isEmpty()) return false
        val sent = notificationMirrorService.sendReply(key = key, replyText = draft)
        if (sent) {
            _replyDrafts.update { it - key }
            _statusBanner.value = "Reply sent"
        } else {
            _statusBanner.value = "Could not send reply — phone may be disconnected"
        }
        return sent
    }

    suspend fun muteApp(packageName: String) {
        notificationMirrorService.muteApp(packageName)
        _statusBanner.value = "Muted notifications from $packageName"
    }

    suspend fun unmuteApp(packageName: String) {
        notificationMirrorService.unmuteApp(packageName)
        _statusBanner.value = "Unmuted $packageName"
    }
}
