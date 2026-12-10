package com.dexstudios.dex.window.components

import com.dexstudios.dex.core.data.BatteryAlertPrefs
import com.dexstudios.dex.core.data.ClipboardHistoryPrefs
import com.dexstudios.dex.core.data.NotificationPrefs
import com.dexstudios.dex.core.data.PhotoBackupPrefs
import com.dexstudios.dex.core.data.WalkAwayProximityMode
import com.dexstudios.dex.core.domain.entitlement.EntitlementSnapshot
import com.dexstudios.dex.core.domain.entitlement.FeatureAccessDecision
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.network.DeviceConfig
import com.dexstudios.dex.core.network.services.BatteryMonitorService
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.network.services.DesktopPhotoBackupFileWriter
import com.dexstudios.dex.core.network.services.NotificationMirrorService
import com.dexstudios.dex.core.network.services.PhotoBackupService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pure Kotlin controller backing [SettingsPanel] so all Clipboard Hub, Notification,
 * Photo Backup, Walk-Away Proximity, Two-Way Battery Alert, and [FeatureGate] Pro gating
 * behavior is cleanly separated from Compose and deterministically unit-testable.
 */
class SettingsController(
    private val deviceConfig: DeviceConfig,
    private val featureGate: FeatureGate,
    private val clipboardHubService: ClipboardHubService,
    private val notificationMirrorService: NotificationMirrorService,
    private val photoBackupService: PhotoBackupService,
    private val batteryMonitorService: BatteryMonitorService,
) {
    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    val entitlement: StateFlow<EntitlementSnapshot> get() = featureGate.entitlementFlow
    val clipboardPrefs: StateFlow<ClipboardHistoryPrefs> get() = clipboardHubService.prefs
    val incognitoMode: StateFlow<Boolean> get() = clipboardHubService.incognitoMode
    val notificationPrefs: StateFlow<NotificationPrefs> get() = notificationMirrorService.prefs
    val mutedPackages: StateFlow<Set<String>> get() = notificationMirrorService.mutedPackages
    val photoBackupPrefs: StateFlow<PhotoBackupPrefs> get() = photoBackupService.prefs
    val batteryPrefs: StateFlow<BatteryAlertPrefs> get() = batteryMonitorService.prefs

    val isPro: Boolean get() = featureGate.isPro
    val isAutoPhotoBackupAllowed: Boolean get() = featureGate.isAllowed(GatedFeature.AUTO_PHOTO_BACKUP)
    val isWalkAwayHideAllowed: Boolean get() = featureGate.isAllowed(GatedFeature.WALK_AWAY_NOTIFICATION_HIDE)
    val isUnlimitedClipboardAllowed: Boolean get() = featureGate.isAllowed(GatedFeature.CLIPBOARD_HISTORY_UNLIMITED)
    val isMultiDeviceAllowed: Boolean get() = featureGate.isAllowed(GatedFeature.MULTI_DEVICE_UNLIMITED)
    val isPlayOnPhoneAllowed: Boolean get() = featureGate.isAllowed(GatedFeature.PLAY_ON_PHONE)
    val isWanRelayAllowed: Boolean get() = featureGate.isAllowed(GatedFeature.WAN_CLOUD_RELAY)

    fun maxPairedDevicesLimit(): Int? = featureGate.maxSimultaneousPairedDevices()

    fun clipboardHistoryLimit(): Int? = featureGate.clipboardHistoryLimit()

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    // ---- Clipboard Hub ----

    suspend fun setClipboardIncognito(enabled: Boolean) {
        clipboardHubService.setIncognito(enabled)
        _statusBanner.value = if (enabled) {
            "Clipboard Incognito active — clips sync without saving"
        } else {
            "Clipboard history recording resumed"
        }
    }

    suspend fun addExcludedApp(appId: String): Boolean {
        val trimmed = appId.trim()
        if (trimmed.isEmpty()) return false
        clipboardHubService.addExcludedApp(trimmed)
        _statusBanner.value = "Excluded $trimmed from clipboard history"
        return true
    }

    suspend fun removeExcludedApp(appId: String) {
        clipboardHubService.removeExcludedApp(appId)
        _statusBanner.value = "Removed $appId from exclusions"
    }

    suspend fun setClipboardRetention(maxCount: Int, retentionDays: Int) {
        clipboardHubService.setRetention(maxCount, retentionDays)
        _statusBanner.value = "Clipboard retention set to $retentionDays days"
    }

    suspend fun clearClipboardByRange(range: ClipboardClearRange): Int {
        val removed = when (val age = range.maxAgeMillis) {
            null -> clipboardHubService.clearAll(keepPinned = true)
            else -> clipboardHubService.clearByAge(maxAgeMillis = age, keepPinned = true)
        }
        _statusBanner.value = if (removed > 0) {
            "Cleared $removed clip${if (removed == 1) "" else "s"}"
        } else {
            "No clips matched ${range.label.lowercase()}"
        }
        return removed
    }

    // ---- Phone Notifications & Walk-Away Proximity ----

    suspend fun muteNotificationApp(packageName: String): Boolean {
        val trimmed = packageName.trim()
        if (trimmed.isEmpty()) return false
        notificationMirrorService.muteApp(trimmed)
        _statusBanner.value = "Muted notifications from $trimmed"
        return true
    }

    suspend fun unmuteNotificationApp(packageName: String) {
        notificationMirrorService.unmuteApp(packageName)
        _statusBanner.value = "Unmuted $packageName"
    }

    suspend fun setNotificationRetentionDays(days: Int) {
        val clamped = days.coerceIn(NotificationPrefs.MIN_RETENTION_DAYS, NotificationPrefs.MAX_RETENTION_DAYS)
        notificationMirrorService.setDismissedRetentionDays(clamped)
        _statusBanner.value = "Dismissed notification retention set to $clamped day${if (clamped == 1) "" else "s"}"
    }

    suspend fun setAutoPauseOnIncomingCall(enabled: Boolean) {
        notificationMirrorService.setAutoPauseOnIncomingCall(enabled)
    }

    suspend fun setWalkAwayEnabled(enabled: Boolean): FeatureAccessDecision {
        val decision = featureGate.evaluate(GatedFeature.WALK_AWAY_NOTIFICATION_HIDE)
        if (enabled && decision is FeatureAccessDecision.UpgradeRequired) {
            _statusBanner.value = "Walk-away notification hiding requires DeX Pro"
            return decision
        }
        notificationMirrorService.setWalkAwayEnabled(enabled)
        _statusBanner.value = if (enabled) "Walk-away notification hiding enabled" else "Walk-away notification hiding paused"
        return FeatureAccessDecision.Allowed
    }

    suspend fun setWalkAwayMode(mode: WalkAwayProximityMode): FeatureAccessDecision {
        val decision = featureGate.evaluate(GatedFeature.WALK_AWAY_NOTIFICATION_HIDE)
        if (mode != WalkAwayProximityMode.OFF && decision is FeatureAccessDecision.UpgradeRequired) {
            _statusBanner.value = "Walk-away notification hiding requires DeX Pro"
            return decision
        }
        notificationMirrorService.setWalkAwayMode(mode)
        if (mode != WalkAwayProximityMode.OFF && !notificationMirrorService.prefs.value.walkAwayEnabled) {
            notificationMirrorService.setWalkAwayEnabled(true)
        }
        return FeatureAccessDecision.Allowed
    }

    // ---- Photo Backup ----

    fun effectiveBackupRoot(prefs: PhotoBackupPrefs = photoBackupService.prefs.value): String =
        prefs.backupRootDir.ifBlank { DesktopPhotoBackupFileWriter.defaultBackupRoot().absolutePath }

    suspend fun setPhotoBackupEnabled(enabled: Boolean): FeatureAccessDecision {
        val decision = featureGate.evaluate(GatedFeature.AUTO_PHOTO_BACKUP)
        if (enabled && decision is FeatureAccessDecision.UpgradeRequired) {
            _statusBanner.value = "Auto Photo Backup requires DeX Pro"
            return decision
        }
        photoBackupService.updatePrefs { it.copy(enabled = enabled) }
        _statusBanner.value = if (enabled) "Auto Photo Backup enabled" else "Auto Photo Backup paused"
        return FeatureAccessDecision.Allowed
    }

    suspend fun setPhotoBackupWifiOnly(wifiOnly: Boolean): FeatureAccessDecision {
        val decision = featureGate.evaluate(GatedFeature.AUTO_PHOTO_BACKUP)
        if (decision is FeatureAccessDecision.UpgradeRequired) {
            _statusBanner.value = "Auto Photo Backup requires DeX Pro"
            return decision
        }
        photoBackupService.updatePrefs { it.copy(wifiOnly = wifiOnly) }
        return FeatureAccessDecision.Allowed
    }

    suspend fun setPhotoBackupIncludeVideos(includeVideos: Boolean): FeatureAccessDecision {
        val decision = featureGate.evaluate(GatedFeature.AUTO_PHOTO_BACKUP)
        if (decision is FeatureAccessDecision.UpgradeRequired) {
            _statusBanner.value = "Auto Photo Backup requires DeX Pro"
            return decision
        }
        photoBackupService.updatePrefs { it.copy(includeVideos = includeVideos) }
        return FeatureAccessDecision.Allowed
    }

    suspend fun setPhotoBackupRootDir(path: String): FeatureAccessDecision {
        val decision = featureGate.evaluate(GatedFeature.AUTO_PHOTO_BACKUP)
        if (decision is FeatureAccessDecision.UpgradeRequired) {
            _statusBanner.value = "Auto Photo Backup requires DeX Pro"
            return decision
        }
        val normalized = path.trim()
        photoBackupService.updatePrefs { it.copy(backupRootDir = normalized) }
        _statusBanner.value = if (normalized.isEmpty()) {
            "Backup folder reset to default"
        } else {
            "Backup folder updated"
        }
        return FeatureAccessDecision.Allowed
    }

    // ---- Two-Way Battery Alerts ----

    suspend fun setLowBatteryAlertsEnabled(enabled: Boolean) {
        batteryMonitorService.updatePrefs { it.copy(enableLowBatteryAlerts = enabled) }
    }

    suspend fun stepLowBatteryThreshold(deltaPct: Int) {
        batteryMonitorService.updatePrefs { cur ->
            val next = (cur.lowThresholdPct + deltaPct).coerceIn(
                BatteryAlertPrefs.MIN_LOW_THRESHOLD_PCT,
                BatteryAlertPrefs.MAX_LOW_THRESHOLD_PCT,
            )
            cur.copy(lowThresholdPct = next)
        }
    }

    suspend fun setUnplugTargetAlertsEnabled(enabled: Boolean) {
        batteryMonitorService.updatePrefs { it.copy(enableUnplugTargetAlerts = enabled) }
    }

    suspend fun stepUnplugTargetThreshold(deltaPct: Int) {
        batteryMonitorService.updatePrefs { cur ->
            val next = (cur.unplugTargetPct + deltaPct).coerceIn(
                BatteryAlertPrefs.MIN_UNPLUG_TARGET_PCT,
                BatteryAlertPrefs.MAX_UNPLUG_TARGET_PCT,
            )
            cur.copy(unplugTargetPct = next)
        }
    }

    suspend fun setBatteryQuietHours(enabled: Boolean) {
        batteryMonitorService.updatePrefs { it.copy(quietHoursEnabled = enabled) }
    }

    suspend fun stepQuietHoursWindow(deltaStartMinutes: Int = 0, deltaEndMinutes: Int = 0) {
        batteryMonitorService.updatePrefs { cur ->
            val start = wrapMinute(cur.quietHoursStartMinute + deltaStartMinutes)
            val end = wrapMinute(cur.quietHoursEndMinute + deltaEndMinutes)
            cur.copy(quietHoursStartMinute = start, quietHoursEndMinute = end)
        }
    }

    suspend fun setQuietHoursRange(startMinute: Int, endMinute: Int) {
        batteryMonitorService.updatePrefs {
            it.copy(
                quietHoursEnabled = true,
                quietHoursStartMinute = wrapMinute(startMinute),
                quietHoursEndMinute = wrapMinute(endMinute),
            )
        }
    }

    suspend fun resetBatteryDefaults() {
        batteryMonitorService.updatePrefs {
            it.copy(
                lowThresholdPct = BatteryAlertPrefs.DEFAULT_LOW_THRESHOLD_PCT,
                unplugTargetPct = BatteryAlertPrefs.DEFAULT_UNPLUG_TARGET_PCT,
                enableLowBatteryAlerts = true,
                enableUnplugTargetAlerts = true,
                quietHoursEnabled = false,
                quietHoursStartMinute = BatteryAlertPrefs.DEFAULT_QUIET_START_MINUTE,
                quietHoursEndMinute = BatteryAlertPrefs.DEFAULT_QUIET_END_MINUTE,
            )
        }
        _statusBanner.value = "Battery alert thresholds reset to defaults (20% / 80%)"
    }

    fun isClipboardSyncEnabled(): Boolean = deviceConfig.clipboardSyncEnabled

    companion object {
        fun wrapMinute(minute: Int): Int {
            val m = minute % BatteryAlertPrefs.MINUTES_PER_DAY
            return if (m < 0) m + BatteryAlertPrefs.MINUTES_PER_DAY else m
        }

        fun formatMinuteOfDay(minute: Int): String {
            val wrapped = wrapMinute(minute)
            val hh = wrapped / 60
            val mm = wrapped % 60
            return String.format("%02d:%02d", hh, mm)
        }
    }
}
