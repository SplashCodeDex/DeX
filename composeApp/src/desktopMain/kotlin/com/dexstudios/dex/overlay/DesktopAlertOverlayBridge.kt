package com.dexstudios.dex.overlay

import co.touchlab.kermit.Logger
import com.dexstudios.dex.core.designsystem.components.overlay.ToastVariant
import com.dexstudios.dex.core.designsystem.icons.DeXIcons
import com.dexstudios.dex.core.domain.battery.BatteryAlert
import com.dexstudios.dex.core.domain.battery.BatteryAlertKind
import com.dexstudios.dex.core.domain.notifications.MirroredNotification
import com.dexstudios.dex.core.domain.notifications.ProximityState
import com.dexstudios.dex.core.network.services.BatteryMonitorService
import com.dexstudios.dex.core.network.services.HandoffService
import com.dexstudios.dex.core.network.services.NotificationMirrorService
import com.dexstudios.dex.window.components.truncateMiddle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Surfaces Wave 2 incoming Phone Notifications, Two-Way Battery alerts, and inbound Handoff
 * confirmations into [OverlayManager] / `CornerOverlayHost`.
 *
 * Strictly honors:
 * - Do Not Disturb (`overlayManager.isDoNotDisturb.value`): suppresses popup banners & alerts.
 * - Walk-Away Hold (`notificationMirrorService.holdState.value.held` / `ProximityState.AWAY`):
 *   immediately clears active mirrored phone notification banners and holds new ones silently.
 */
class DesktopAlertOverlayBridge(
    private val scope: CoroutineScope,
    private val overlayManager: OverlayManager,
    private val notificationMirrorService: NotificationMirrorService,
    private val batteryMonitorService: BatteryMonitorService,
    private val handoffService: HandoffService? = null,
    @Volatile
    var onOpenNotificationsPanel: (() -> Unit)? = null,
) {
    private var popupsJob: Job? = null
    private var holdJob: Job? = null
    private var batteryJob: Job? = null
    private var handoffJob: Job? = null

    private val shownBannerByNotifKey = LinkedHashMap<String, NotificationId>()
    private val seenPopupTimestamps = LinkedHashMap<String, Long>()

    fun start() {
        startNotificationPopupCollector()
        startHoldStateCollector()
        startBatteryAlertCollector()
        startHandoffCollector()
    }

    fun stop() {
        popupsJob?.cancel()
        holdJob?.cancel()
        batteryJob?.cancel()
        handoffJob?.cancel()
        popupsJob = null
        holdJob = null
        batteryJob = null
        handoffJob = null
        clearMirroredNotificationBanners()
    }

    private fun startHoldStateCollector() {
        holdJob?.cancel()
        holdJob = scope.launch {
            notificationMirrorService.holdState.collect { hold ->
                if (hold.held) {
                    clearMirroredNotificationBanners()
                }
            }
        }
    }

    private fun startNotificationPopupCollector() {
        popupsJob?.cancel()
        popupsJob = scope.launch {
            notificationMirrorService.visiblePopups.collect { popups ->
                val activeKeys = popups.map { it.key }.toSet()

                // Dismiss banners whose mirrored notifications disappeared or were dismissed remotely
                val staleKeys = shownBannerByNotifKey.keys.filterNot { it in activeKeys }
                for (staleKey in staleKeys) {
                    shownBannerByNotifKey.remove(staleKey)?.let { bannerId ->
                        overlayManager.dismiss(bannerId, wasUserAction = false)
                    }
                }

                // Honor DND and Walk-Away Hold strictly
                val isHeld = notificationMirrorService.holdState.value.held ||
                    notificationMirrorService.proximityState.value == ProximityState.AWAY
                if (isHeld || overlayManager.isDoNotDisturb.value) {
                    if (isHeld) clearMirroredNotificationBanners()
                    return@collect
                }

                for (notif in popups) {
                    val lastTs = seenPopupTimestamps[notif.key]
                    if (lastTs == notif.timestampMillis && notif.key in shownBannerByNotifKey) continue
                    seenPopupTimestamps[notif.key] = notif.timestampMillis
                    if (seenPopupTimestamps.size > MAX_SEEN_KEYS) {
                        seenPopupTimestamps.keys.firstOrNull()?.let { seenPopupTimestamps.remove(it) }
                    }

                    val existingBannerId = shownBannerByNotifKey[notif.key]
                    val title = notif.title?.takeIf { it.isNotBlank() } ?: notif.appName
                    val subtitle = formatNotificationBody(notif)
                    val badge = if (notif.isIncomingCall) "Incoming Call" else notif.appName

                    if (existingBannerId != null) {
                        overlayManager.updateBanner(
                            id = existingBannerId,
                            title = title.truncateMiddle(42),
                            subtitle = subtitle,
                            badgeText = badge,
                        )
                    } else {
                        val id = overlayManager.showBanner(
                            title = title.truncateMiddle(42),
                            subtitle = subtitle,
                            badgeText = badge,
                            iconResource = DeXIcons.Notifications,
                            priority = if (notif.isIncomingCall) NotificationPriority.High else NotificationPriority.Normal,
                            autoDismissTimeoutMs = if (notif.isIncomingCall) 15_000L else 6_000L,
                            onActionClick = {
                                notificationMirrorService.dismissPopupOnly(notif.key)
                                onOpenNotificationsPanel?.invoke()
                            },
                            playSound = true,
                        )
                        if (id != "deduped") {
                            shownBannerByNotifKey[notif.key] = id
                        }
                    }
                }
            }
        }
    }

    private fun startBatteryAlertCollector() {
        batteryJob?.cancel()
        batteryJob = scope.launch {
            batteryMonitorService.alerts.collect { alert ->
                handleBatteryAlert(alert)
            }
        }
    }

    private fun startHandoffCollector() {
        val service = handoffService ?: return
        handoffJob?.cancel()
        handoffJob = scope.launch {
            service.inboundHandoffs.collect { event ->
                if (overlayManager.isDoNotDisturb.value) return@collect
                val label = event.handoff.title?.takeIf { it.isNotBlank() } ?: event.handoff.url
                val from = event.senderAlias.ifBlank { "Paired device" }
                overlayManager.showToast(
                    message = "Opened from $from: ${label.truncateMiddle(36)}",
                    variant = ToastVariant.Info,
                    iconResource = DeXIcons.Share,
                    autoDismissTimeoutMs = 3_500L,
                    playSound = false,
                )
            }
        }
    }

    private fun handleBatteryAlert(alert: BatteryAlert) {
        if (overlayManager.isDoNotDisturb.value) {
            Logger.i("[DesktopAlertOverlayBridge] Suppressed battery alert during DND (${alert.deviceAlias} ${alert.batteryPct}%)")
            return
        }
        when (alert.kind) {
            BatteryAlertKind.LOW_BATTERY -> {
                overlayManager.showBanner(
                    title = "${alert.deviceAlias} battery low (${alert.batteryPct}%)",
                    subtitle = "Reached low-battery threshold (${alert.thresholdPct}%)",
                    badgeText = "Battery",
                    iconResource = DeXIcons.Battery1,
                    priority = NotificationPriority.High,
                    autoDismissTimeoutMs = 7_000L,
                    playSound = true,
                )
            }

            BatteryAlertKind.UNPLUG_TARGET_REACHED -> {
                overlayManager.showBanner(
                    title = "${alert.deviceAlias} charged to ${alert.batteryPct}%",
                    subtitle = "Unplug target (${alert.thresholdPct}%) reached",
                    badgeText = "Battery",
                    iconResource = DeXIcons.BatteryCharging,
                    priority = NotificationPriority.Normal,
                    autoDismissTimeoutMs = 6_000L,
                    playSound = true,
                )
            }
        }
    }

    private fun clearMirroredNotificationBanners() {
        val ids = shownBannerByNotifKey.values.toList()
        shownBannerByNotifKey.clear()
        ids.forEach { overlayManager.dismiss(it, wasUserAction = false) }
    }

    private fun formatNotificationBody(notif: MirroredNotification): String? {
        val lastLine = notif.messages.lastOrNull()
        val raw = when {
            lastLine != null -> "${lastLine.sender}: ${lastLine.text}"
            !notif.body.isNullOrBlank() -> notif.body
            else -> null
        }
        return raw?.replace('\n', ' ')?.trim()?.takeIf { it.isNotEmpty() }?.truncateMiddle(72)
    }

    companion object {
        private const val MAX_SEEN_KEYS = 256
    }
}
