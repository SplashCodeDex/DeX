package com.dexstudios.dex.window.components

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.dexstudios.dex.core.data.BatteryAlertPrefs
import com.dexstudios.dex.core.data.BatteryAlertPrefsStore
import com.dexstudios.dex.core.data.ClipboardHistoryDataStore
import com.dexstudios.dex.core.data.DataStoreEntitlementStorage
import com.dexstudios.dex.core.data.DataStorePhotoBackupIndexStorage
import com.dexstudios.dex.core.data.NotificationPrefsStore
import com.dexstudios.dex.core.data.WalkAwayProximityMode
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureAccessDecision
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.network.DeviceConfig
import com.dexstudios.dex.core.network.HardwareTelemetry
import com.dexstudios.dex.core.network.services.BatteryMonitorService
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.network.services.NotificationMirrorService
import com.dexstudios.dex.core.network.services.PhotoBackupService
import com.dexstudios.dex.core.network.storage.DataStoreClipboardHistoryStore
import com.dexstudios.dex.core.network.storage.DataStoreEntitlementStore
import com.dexstudios.dex.core.network.storage.DataStorePhotoBackupIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Test
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SettingsControllerTest {
    private val tempDir = Files.createTempDirectory("dex_settings_ctrl_test")
    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() {
        bgScope.cancel()
        tempDir.toFile().deleteRecursively()
    }

    private fun newDataStore(name: String) = PreferenceDataStoreFactory.createWithPath(
        produceFile = { tempDir.resolve("$name.preferences_pb").toString().toPath() },
    )

    private object StubHardwareTelemetry : HardwareTelemetry {
        override fun getBatteryLevel(): Int = 85
        override fun isCharging(): Boolean = false
        override fun hasBattery(): Boolean = true
        override fun getWifiInfo(): Pair<String?, Int> = "HomeWiFi" to -55
    }

    @Test
    fun `clipboard, notification mute-retention, walk-away, photo backup, battery thresholds, and FeatureGate Pro rules work`() = runTest {
        val ds = newDataStore("settings")
        val entStore = DataStoreEntitlementStore(DataStoreEntitlementStorage(ds))
        val gate = FeatureGate(entStore)

        val deviceConfig = DeviceConfig(ds, bgScope)
        val clipHub = ClipboardHubService(
            historyStore = DataStoreClipboardHistoryStore(ClipboardHistoryDataStore(ds)),
            featureGate = gate,
        ).apply { hydrate() }
        val notifService = NotificationMirrorService(
            prefsStore = NotificationPrefsStore(ds),
            featureGate = gate,
        ).apply { hydrate() }
        val backupService = PhotoBackupService(
            index = DataStorePhotoBackupIndex(DataStorePhotoBackupIndexStorage(ds)),
            featureGate = gate,
        ).apply { hydrate() }
        val batteryService = BatteryMonitorService(
            prefsStore = BatteryAlertPrefsStore(ds),
            hardwareTelemetry = StubHardwareTelemetry,
        ).apply { hydrate() }

        val controller = SettingsController(
            deviceConfig = deviceConfig,
            featureGate = gate,
            clipboardHubService = clipHub,
            notificationMirrorService = notifService,
            photoBackupService = backupService,
            batteryMonitorService = batteryService,
        )

        // Clipboard Hub settings
        controller.setClipboardIncognito(true)
        assertTrue(controller.incognitoMode.value)
        assertTrue(controller.addExcludedApp("1Password.exe"))
        assertTrue("1Password.exe" in controller.clipboardPrefs.value.excludedApps)
        controller.removeExcludedApp("1Password.exe")
        assertFalse("1Password.exe" in controller.clipboardPrefs.value.excludedApps)
        controller.setClipboardRetention(maxCount = 250, retentionDays = 14)
        assertEquals(14, controller.clipboardPrefs.value.retentionDays)
        assertEquals(250, controller.clipboardPrefs.value.maxRetentionCount)
        assertEquals(0, controller.clearClipboardByRange(ClipboardClearRange.OLDER_THAN_24_HOURS))

        // Notification mute + 1..30d retention clamp
        assertTrue(controller.muteNotificationApp("com.example.chat"))
        assertTrue("com.example.chat" in controller.mutedPackages.value)
        controller.unmuteNotificationApp("com.example.chat")
        assertFalse("com.example.chat" in controller.mutedPackages.value)

        controller.setNotificationRetentionDays(99)
        assertEquals(30, controller.notificationPrefs.value.effectiveRetentionDays)
        controller.setNotificationRetentionDays(0)
        assertEquals(1, controller.notificationPrefs.value.effectiveRetentionDays)
        controller.setAutoPauseOnIncomingCall(false)
        assertFalse(controller.notificationPrefs.value.autoPauseMediaOnIncomingCall)

        // Walk-Away & Photo Backup Pro-gated via FeatureGate on Free tier
        assertFalse(controller.isPro)
        assertIs<FeatureAccessDecision.UpgradeRequired>(controller.setWalkAwayEnabled(true))
        assertIs<FeatureAccessDecision.UpgradeRequired>(controller.setPhotoBackupEnabled(true))
        assertIs<FeatureAccessDecision.UpgradeRequired>(controller.setPhotoBackupWifiOnly(false))

        // Upgrade to Pro -> FeatureGate unlocks Walk-Away & Photo Backup
        entStore.setTier(EntitlementTier.PRO, licenseId = "pro-99")
        assertTrue(controller.isPro)
        assertIs<FeatureAccessDecision.Allowed>(controller.setWalkAwayEnabled(true))
        assertIs<FeatureAccessDecision.Allowed>(controller.setWalkAwayMode(WalkAwayProximityMode.LAN_ONLY))
        assertEquals(WalkAwayProximityMode.LAN_ONLY, controller.notificationPrefs.value.walkAwayMode)

        assertIs<FeatureAccessDecision.Allowed>(controller.setPhotoBackupEnabled(true))
        assertIs<FeatureAccessDecision.Allowed>(controller.setPhotoBackupWifiOnly(false))
        assertIs<FeatureAccessDecision.Allowed>(controller.setPhotoBackupIncludeVideos(false))
        assertIs<FeatureAccessDecision.Allowed>(controller.setPhotoBackupRootDir("/tmp/dex_backup"))
        assertEquals("/tmp/dex_backup", controller.effectiveBackupRoot())

        // Battery thresholds: clamping & reset defaults (20% / 80%)
        controller.stepLowBatteryThreshold(-50)
        assertEquals(BatteryAlertPrefs.MIN_LOW_THRESHOLD_PCT, controller.batteryPrefs.value.lowThresholdPct)
        controller.stepUnplugTargetThreshold(+50)
        assertEquals(BatteryAlertPrefs.MAX_UNPLUG_TARGET_PCT, controller.batteryPrefs.value.unplugTargetPct)
        controller.setQuietHoursRange(23 * 60, 7 * 60)
        assertTrue(controller.batteryPrefs.value.quietHoursEnabled)
        assertEquals("23:00", SettingsController.formatMinuteOfDay(controller.batteryPrefs.value.quietHoursStartMinute))

        controller.resetBatteryDefaults()
        assertEquals(20, controller.batteryPrefs.value.lowThresholdPct)
        assertEquals(80, controller.batteryPrefs.value.unplugTargetPct)
        assertFalse(controller.batteryPrefs.value.quietHoursEnabled)
    }
}
