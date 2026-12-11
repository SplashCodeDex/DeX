package com.dexstudios.dex.platform

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.dexstudios.dex.auth.AuthState
import com.dexstudios.dex.core.data.BatteryAlertPrefsStore
import com.dexstudios.dex.core.data.ClipboardHistoryDataStore
import com.dexstudios.dex.core.data.DataStoreEntitlementStorage
import com.dexstudios.dex.core.data.NativeClipboardPrivacyDto
import com.dexstudios.dex.core.data.NativeClipboardSnapshotDto
import com.dexstudios.dex.core.data.NotificationPrefsStore
import com.dexstudios.dex.core.data.WalkAwayProximityMode
import com.dexstudios.dex.core.domain.battery.BatteryAlert
import com.dexstudios.dex.core.domain.battery.BatteryAlertKind
import com.dexstudios.dex.core.domain.clipboard.ClipboardPolicyReason
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.handoff.HandoffKind
import com.dexstudios.dex.core.domain.handoff.ParsedHandoff
import com.dexstudios.dex.core.network.DeviceConfig
import com.dexstudios.dex.core.network.HardwareTelemetry
import com.dexstudios.dex.core.network.services.BatteryMonitorService
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.network.services.MediaContinuityService
import com.dexstudios.dex.core.network.services.NotificationMirrorService
import com.dexstudios.dex.core.network.storage.DataStoreClipboardHistoryStore
import com.dexstudios.dex.core.network.storage.DataStoreEntitlementStore
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.NotifPostPayload
import com.dexstudios.dex.core.protocol.ProximityStatePayload
import com.dexstudios.dex.core.protocol.TelemetryPayload
import com.dexstudios.dex.overlay.BannerNotification
import com.dexstudios.dex.overlay.DesktopAlertOverlayBridge
import com.dexstudios.dex.overlay.OverlayManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Test
import java.net.URI
import java.nio.file.Files
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DesktopContinuityBridgesTest {
    private val tempDir = Files.createTempDirectory("dex_continuity_bridges_test")

    @After
    fun tearDown() {
        AuthState.updateTokens(emptyMap())
        tempDir.toFile().deleteRecursively()
    }

    private fun newDataStore(name: String) = PreferenceDataStoreFactory.createWithPath(
        produceFile = { tempDir.resolve("$name.preferences_pb").toString().toPath() },
    )

    private object StubBatteryHardware : HardwareTelemetry {
        override fun getBatteryLevel(): Int = 72
        override fun isCharging(): Boolean = false
        override fun hasBattery(): Boolean = true
        override fun getWifiInfo(): Pair<String?, Int> = "Office" to -60
    }

    @Test
    fun `DesktopHandoffLauncher allows http https geo mailto and blocks unsafe schemes`() {
        val browsed = mutableListOf<URI>()
        val mailed = mutableListOf<URI>()
        val launcher = DesktopHandoffLauncher(
            browseHandler = { uri ->
                if (uri.scheme == "geo") {
                    false
                } else {
                    browsed.add(uri)
                    true
                }
            },
            mailHandler = { uri ->
                mailed.add(uri)
                true
            },
        )

        assertTrue(launcher.openRawHandoff("https://youtu.be/abc?t=30"))
        assertTrue(launcher.openValidatedHandoff(ParsedHandoff("geo:0,0?q=Tokyo+Tower", HandoffKind.MAP)))
        assertEquals(2, browsed.size)
        assertTrue(browsed[1].toString().startsWith("https://www.google.com/maps/search/"))

        assertFalse(launcher.openValidatedHandoff(ParsedHandoff("file:///etc/passwd", HandoffKind.WEB)))
        assertFalse(launcher.openRawHandoff("javascript:alert(1)"))
        assertFalse(launcher.openRawHandoff("cmd://calc"))

        assertTrue(launcher.openEmailChip("user@dexstudios.dev"))
        assertFalse(launcher.openEmailChip("bad\nemail@dexstudios.dev"))
        assertEquals(listOf(URI("mailto:user@dexstudios.dev")), mailed)
    }

    @Test
    fun `DesktopClipboardBridge forwards sensitive metadata and persists image blobs safely`() = runTest {
        val ds = newDataStore("bridge_clip")
        val entStore = DataStoreEntitlementStore(DataStoreEntitlementStorage(ds))
        val gate = FeatureGate(entStore)

        val hub = ClipboardHubService(
            historyStore = DataStoreClipboardHistoryStore(ClipboardHistoryDataStore(ds)),
            featureGate = gate,
        ).apply {
            hydrate()
            outboundSender = { _, _ -> true }
        }

        var nextSnap: NativeClipboardSnapshotDto? = NativeClipboardSnapshotDto(
            kind = "text",
            text = "vault-secret",
            sourceProcess = "1Password",
            privacy = NativeClipboardPrivacyDto(
                excludeFromMonitor = true,
                canIncludeInHistory = false,
                canUploadToCloud = false,
            ),
            sequenceNumber = 1L,
        )

        val bridge = DesktopClipboardBridge(
            blobDir = tempDir.resolve("clip_blobs").toFile(),
            nativeReader = { nextSnap },
            nativeTextWriter = { true },
            nativePngWriter = { true },
            awtReader = { null },
            awtTextWriter = { false },
            awtPngWriter = { false },
        )

        val sensitiveRes = bridge.processLocalClipboardChange(hub)
        assertNotNull(sensitiveRes)
        assertEquals(ClipboardPolicyReason.SENSITIVE_CONTENT, sensitiveRes.decision.reason)
        assertFalse(sensitiveRes.syncedToPeer)

        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 7, 8, 9)
        nextSnap = NativeClipboardSnapshotDto(
            kind = "image",
            pngBytes = pngBytes.map { it.toInt() and 0xFF },
            sourceProcess = "SnippingTool",
            privacy = NativeClipboardPrivacyDto(
                excludeFromMonitor = false,
                canIncludeInHistory = true,
                canUploadToCloud = true,
            ),
            sequenceNumber = 2L,
        )
        val imgRes = bridge.processLocalClipboardChange(hub)
        assertNotNull(imgRes)
        assertTrue(imgRes.syncedToPeer)
        assertTrue(imgRes.savedToHistory)
        assertContentEquals(pngBytes, bridge.loadImageBlobBytes(imgRes.item?.blobRef))
    }

    @Test
    fun `DesktopContinuityCoordinator starts and stops rotating BLE beacon strictly via FeatureGate`() = runTest {
        val ds = newDataStore("continuity")
        val entStore = DataStoreEntitlementStore(DataStoreEntitlementStorage(ds))
        val gate = FeatureGate(entStore)
        val deviceConfig = DeviceConfig(ds, backgroundScope)
        val notifService = NotificationMirrorService(NotificationPrefsStore(ds), gate).apply { hydrate() }
        val batteryService = BatteryMonitorService(BatteryAlertPrefsStore(ds), StubBatteryHardware).apply { hydrate() }
        val mediaService = MediaContinuityService(featureGate = gate)

        AuthState.updateTokens(mapOf("phone-1" to "shared-secret-token"))

        var startCalls = 0
        var stopCalls = 0
        val coordinator = DesktopContinuityCoordinator(
            scope = backgroundScope,
            deviceConfig = deviceConfig,
            featureGate = gate,
            batteryMonitorService = batteryService,
            notificationMirrorService = notifService,
            mediaContinuityService = mediaService,
            startBleBeaconFn = { _, _, _ ->
                startCalls++
                "0000dex0-0000-1000-8000-00805f9b34fb"
            },
            stopBleBeaconFn = {
                stopCalls++
                true
            },
            nowSeconds = { 1000L },
        )

        // Free tier must NOT start rotating BLE beacon
        assertNull(coordinator.refreshBleBeaconNow())
        assertEquals(0, startCalls)

        // Pro tier starts beacon when walkAwayEnabled + BLE_WITH_LAN_FALLBACK
        entStore.setTier(EntitlementTier.PRO)
        val uuid = coordinator.refreshBleBeaconNow()
        assertNotNull(uuid)
        assertEquals(1, startCalls)

        // Switching walk-away mode to LAN_ONLY stops active BLE beacon
        notifService.setWalkAwayMode(WalkAwayProximityMode.LAN_ONLY)
        assertNull(coordinator.refreshBleBeaconNow())
        assertEquals(1, stopCalls)
        coordinator.stop()
    }

    @Test
    fun `DesktopAlertOverlayBridge surfaces notifications, honors walk-away hold and DND, and triggers panel callback`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val testScope = TestScope(testDispatcher)

        val ds = newDataStore("alert_bridge")
        val entStore = DataStoreEntitlementStore(DataStoreEntitlementStorage(ds))
        entStore.setTier(EntitlementTier.PRO)
        val gate = FeatureGate(entStore)

        val overlayManager = OverlayManager(scope = testScope, soundService = null)
        val notifService = NotificationMirrorService(NotificationPrefsStore(ds), gate, nowMillis = { 50_000L }).apply {
            hydrate()
        }
        val batteryService = BatteryMonitorService(
            prefsStore = BatteryAlertPrefsStore(ds),
            hardwareTelemetry = StubBatteryHardware,
            nowMillis = { 50_000L },
        ).apply { hydrate() }

        var openedPanel = false
        val bridge = DesktopAlertOverlayBridge(
            scope = testScope,
            overlayManager = overlayManager,
            notificationMirrorService = notifService,
            batteryMonitorService = batteryService,
            onOpenNotificationsPanel = { openedPanel = true },
        )
        bridge.start()

        // 1. Incoming phone notification pops banner and clicking action opens Notifications panel
        notifService.handleNotifPost(
            "phone-1",
            NotifPostPayload(key = "msg-1", packageName = "org.telegram", appName = "Telegram", title = "Sam", body = "Check this", timestampMs = 50_000L),
        )
        testScope.advanceTimeBy(100L)
        assertEquals(1, overlayManager.actionAlerts.value.size)
        val banner = overlayManager.actionAlerts.value.first() as BannerNotification
        banner.onActionClick?.invoke()
        assertTrue(openedPanel)

        // 2. Walk-away AWAY clears active notification popups
        notifService.handleNotifPost(
            "phone-1",
            NotifPostPayload(key = "msg-2", packageName = "org.telegram", appName = "Telegram", title = "Alex", body = "Ping", timestampMs = 51_000L),
        )
        testScope.advanceTimeBy(100L)
        notifService.handleProximityState("phone-1", ProximityStatePayload(FieldNames.PROXIMITY_AWAY, FieldNames.REASON_BLE))
        testScope.advanceTimeBy(100L)
        assertTrue(overlayManager.actionAlerts.value.isEmpty(), "Walk-away hold must clear mirrored popups")

        // 3. Battery alert spawns banner when DND is off, suppressed when DND is on
        val lowAlert: BatteryAlert? = batteryService.onRemoteTelemetry(
            "phone-1",
            "Pixel 9",
            TelemetryPayload(battery = 15, isCharging = false, hasBattery = true, deviceRole = FieldNames.ROLE_PHONE),
        )
        assertEquals(BatteryAlertKind.LOW_BATTERY, lowAlert?.kind)
        testScope.advanceTimeBy(100L)
        assertEquals(1, overlayManager.actionAlerts.value.size)

        overlayManager.setDoNotDisturb(true)
        batteryService.onRemoteTelemetry(
            "phone-1",
            "Pixel 9",
            TelemetryPayload(battery = 85, isCharging = true, hasBattery = true, deviceRole = FieldNames.ROLE_PHONE),
        )
        testScope.advanceTimeBy(100L)
        // Only the prior low-battery banner exists; unplug alert was suppressed under DND
        assertEquals(1, overlayManager.actionAlerts.value.size)

        bridge.stop()
    }
}
