package com.dexstudios.dex.network

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.dexstudios.dex.ProcessTextSendActivity
import com.dexstudios.dex.core.data.BatteryAlertPrefsStore
import com.dexstudios.dex.core.domain.capability.CapabilityRegistry
import com.dexstudios.dex.core.domain.diagnostics.DiagnosticCheckId
import com.dexstudios.dex.core.domain.diagnostics.DiagnosticPlatform
import com.dexstudios.dex.core.domain.diagnostics.DiagnosticSeverity
import com.dexstudios.dex.core.domain.diagnostics.FixActionType
import com.dexstudios.dex.core.domain.entitlement.EntitlementSnapshot
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.InMemoryEntitlementStore
import com.dexstudios.dex.core.network.AndroidEnvironmentProbePort
import com.dexstudios.dex.core.network.HardwareTelemetry
import com.dexstudios.dex.core.network.services.BatteryMonitorService
import com.dexstudios.dex.core.network.services.ConnectionDoctorService
import com.dexstudios.dex.core.network.services.MediaContinuityService
import com.dexstudios.dex.core.protocol.HandoffOpenPayload
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ContinuityHandlersAndProbeTest {

    private val tempDir = Files.createTempDirectory("dex_continuity_probe_test")

    @After
    fun tearDown() {
        tempDir.toFile().deleteRecursively()
    }

    @Test
    fun `ClipboardSyncManager evaluateClip filters EXTRA_IS_SENSITIVE, flags OTP, and caps 15MB images`() {
        assertEquals(
            ClipboardCaptureOutcome.IgnoredSensitive,
            ClipboardSyncManager.evaluateClip(
                text = "my-secret-password",
                uriString = null,
                mimeType = null,
                byteSize = 18L,
                isSensitive = true,
            ),
        )

        assertEquals(
            ClipboardCaptureOutcome.IgnoredEmpty,
            ClipboardSyncManager.evaluateClip(
                text = "   ",
                uriString = null,
                mimeType = null,
                byteSize = 0L,
                isSensitive = false,
            ),
        )

        val otpOutcome = ClipboardSyncManager.evaluateClip(
            text = "Your verification code is 482910",
            uriString = null,
            mimeType = null,
            byteSize = 32L,
            isSensitive = false,
        )
        assertTrue(otpOutcome is ClipboardCaptureOutcome.Text)
        assertTrue((otpOutcome as ClipboardCaptureOutcome.Text).isOtp)

        val imgOk = ClipboardSyncManager.evaluateClip(
            text = null,
            uriString = "content://media/external/images/media/7",
            mimeType = "image/png",
            byteSize = 1_024_000L,
            isSensitive = false,
        )
        assertTrue(imgOk is ClipboardCaptureOutcome.Image)

        assertEquals(
            ClipboardCaptureOutcome.IgnoredOversizedImage,
            ClipboardSyncManager.evaluateClip(
                text = null,
                uriString = "content://media/external/images/media/8",
                mimeType = "image/png",
                byteSize = 20L * 1024L * 1024L,
                isSensitive = false,
            ),
        )
    }

    @Test
    fun `HandoffLauncher strictly enforces http, https, geo allowlist and rejects unsafe schemes`() {
        assertNotNull(HandoffLauncher.validateSafeHandoffUrl("https://www.youtube.com/watch?v=abc&t=42"))
        assertNotNull(HandoffLauncher.validateSafeHandoffUrl("geo:37.7749,-122.4194?q=Coffee"))
        assertNull(HandoffLauncher.validateSafeHandoffUrl("file:///etc/passwd"))
        assertNull(HandoffLauncher.validateSafeHandoffUrl("javascript:alert(1)"))
        assertNull(HandoffLauncher.validateSafeHandoffUrl("intent://scan/#Intent;end"))
        assertNull(HandoffLauncher.validateSafeHandoffUrl("\\\\server\\share\\evil.exe"))

        var launchedIntents = 0
        val launcher = HandoffLauncher(mockk<Context>(relaxed = true)) {
            launchedIntents++
            true
        }
        assertFalse(launcher.handleInbound(HandoffOpenPayload(url = "file:///etc/passwd", kind = "web")))
        assertFalse(launcher.handleInbound(HandoffOpenPayload(url = "javascript:alert(1)", kind = "web")))
        assertEquals(0, launchedIntents)

        mockkStatic(Uri::class)
        mockkConstructor(Intent::class)
        try {
            every { Uri.parse(any()) } returns mockk(relaxed = true)
            every { anyConstructed<Intent>().addFlags(any()) } answers { self as Intent }
            every { anyConstructed<Intent>().addCategory(any()) } answers { self as Intent }
            assertTrue(launcher.handleInbound(HandoffOpenPayload(url = "https://example.com/article", kind = "web")))
            assertEquals(1, launchedIntents)
        } finally {
            unmockkStatic(Uri::class)
            unmockkConstructor(Intent::class)
        }
    }

    @Test
    fun `AndroidEnvironmentProbePort and ConnectionDoctorService detect missing permissions and Play-safe intents`() = runTest {
        val probe = AndroidEnvironmentProbePort(
            wifiConnectedProvider = { false },
            nearbyWifiGrantedProvider = { false },
            batteryRestrictedProvider = { true },
            udpMulticastProbeProvider = { true },
        )
        val doctor = ConnectionDoctorService(probe = probe)
        val report = doctor.runDiagnostics()

        assertEquals(DiagnosticPlatform.ANDROID, report.platform)
        assertEquals(DiagnosticSeverity.FAIL, report.overallSeverity)

        val wifi = report.checks.first { it.id == DiagnosticCheckId.ANDROID_WIFI_CONNECTED }
        assertEquals(DiagnosticSeverity.FAIL, wifi.severity)
        assertEquals(FixActionType.OPEN_WIFI_SETTINGS, wifi.fixAction)

        val nearby = report.checks.first { it.id == DiagnosticCheckId.ANDROID_NEARBY_WIFI_PERMISSION }
        assertEquals(DiagnosticSeverity.FAIL, nearby.severity)
        assertEquals(FixActionType.REQUEST_NEARBY_WIFI_PERMISSION, nearby.fixAction)

        val battery = report.checks.first { it.id == DiagnosticCheckId.ANDROID_BATTERY_SETTINGS }
        assertEquals(DiagnosticSeverity.WARNING, battery.severity)
        assertEquals(FixActionType.OPEN_ANDROID_BATTERY_SETTINGS, battery.fixAction)

        // Verify Play-Store-safe Intent action (never ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
        assertEquals(
            Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
            AndroidConnectionDoctorProbe.STANDARD_BATTERY_SETTINGS_ACTION,
        )
        assertFalse(
            AndroidConnectionDoctorProbe.STANDARD_BATTERY_SETTINGS_ACTION ==
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        )
        mockkConstructor(Intent::class)
        try {
            every { anyConstructed<Intent>().addFlags(any()) } answers { self as Intent }
            val batteryIntent = AndroidConnectionDoctorProbe.buildStandardBatterySettingsIntent()
            assertNotNull(batteryIntent)
            verify { anyConstructed<Intent>().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        } finally {
            unmockkConstructor(Intent::class)
        }
    }

    @Test
    fun `MessageHandler trust gate blocks Wave 1-2 frames when untrusted and routes when trusted`() = runTest {
        val gate = FeatureGate(InMemoryEntitlementStore(EntitlementSnapshot(tier = EntitlementTier.PRO)))
        val capRegistry = CapabilityRegistry(localCapabilities = setOf("lan-transfer"), featureGate = gate, nowMillis = { 1_000L })
        val ds = androidx.datastore.preferences.core.PreferenceDataStoreFactory.createWithPath(
            produceFile = { tempDir.resolve("bat.preferences_pb").toString().toPath() },
        )
        val batterySvc = BatteryMonitorService(
            prefsStore = BatteryAlertPrefsStore(ds),
            hardwareTelemetry = object : HardwareTelemetry {
                override fun getBatteryLevel(): Int = 80
                override fun getWifiInfo(): Pair<String?, Int> = "HomeWiFi" to -50
            },
        )
        val mediaSvc = MediaContinuityService(featureGate = gate)

        var trusted = false
        val handler = MessageHandler(
            deviceConfig = mockk(relaxed = true),
            context = mockk(relaxed = true),
            notificationHelper = mockk(relaxed = true),
            fileShareManager = mockk(relaxed = true),
            capabilityRegistry = capRegistry,
            mediaContinuityService = mediaSvc,
            batteryMonitorService = batterySvc,
        ).apply {
            peerFingerprintProvider = { "pc_fp_1" }
            peerAliasProvider = { "Work Laptop" }
            isPeerTrustedProvider = { trusted }
        }

        val mediaFrame = """{"type":"media-state","data":{"title":"Song","playbackState":"playing"}}"""
        val telemetryFrame = """{"type":"telemetry","data":{"battery":18,"isCharging":false,"hasBattery":true,"deviceRole":"laptop"}}"""

        // Untrusted session drops Wave 1-2 frames
        handler.handleMessage(mediaFrame, "192.168.1.50", 48424)
        handler.handleMessage(telemetryFrame, "192.168.1.50", 48424)
        assertTrue(mediaSvc.remoteMediaStates.value.isEmpty())
        assertTrue(batterySvc.peerBatteries.value.isEmpty())

        // Trusted session processes both
        trusted = true
        handler.handleMessage(mediaFrame, "192.168.1.50", 48424)
        handler.handleMessage(telemetryFrame, "192.168.1.50", 48424)
        assertEquals("Song", mediaSvc.remoteMediaStates.value["pc_fp_1"]?.title)
        assertEquals(18, batterySvc.peerBatteries.value["pc_fp_1"]?.batteryPct)
        assertEquals("Work Laptop", batterySvc.peerBatteries.value["pc_fp_1"]?.deviceAlias)
    }

    @Test
    fun `buildTelemetryPayload carries Phase 4 charging, role, and threshold fields`() {
        val raw = buildTelemetryPayload(
            battery = 22,
            ssid = "Office",
            rssi = -60,
            isCharging = true,
            hasBattery = true,
            deviceRole = "phone",
            lowAlertThreshold = 20,
            unplugTargetPct = 80,
        )!!
        val data = Json.parseToJsonElement(raw).jsonObject["data"]!!.jsonObject
        assertEquals("true", data["isCharging"]!!.jsonPrimitive.content)
        assertEquals("true", data["hasBattery"]!!.jsonPrimitive.content)
        assertEquals("phone", data["deviceRole"]!!.jsonPrimitive.content)
        assertEquals(20, data["lowAlertThreshold"]!!.jsonPrimitive.content.toInt())
        assertEquals(80, data["unplugTargetPct"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `ProcessTextSendActivity extractProcessText handles EXTRA_PROCESS_TEXT and EXTRA_TEXT`() {
        val mockIntent = mockk<Intent>()
        every { mockIntent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT) } returns "  https://example.com  "
        every { mockIntent.getStringExtra(Intent.EXTRA_TEXT) } returns null
        assertEquals("https://example.com", ProcessTextSendActivity.extractProcessText(mockIntent))

        val fallbackIntent = mockk<Intent>()
        every { fallbackIntent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT) } returns null
        every { fallbackIntent.getStringExtra(Intent.EXTRA_TEXT) } returns "  selected text  "
        assertEquals("selected text", ProcessTextSendActivity.extractProcessText(fallbackIntent))

        assertNull(ProcessTextSendActivity.extractProcessText(null))
    }
}
