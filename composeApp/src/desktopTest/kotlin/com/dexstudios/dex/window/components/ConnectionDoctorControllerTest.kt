package com.dexstudios.dex.window.components

import com.dexstudios.dex.core.domain.diagnostics.DiagnosticPlatform
import com.dexstudios.dex.core.domain.diagnostics.EnvironmentProbePort
import com.dexstudios.dex.core.domain.diagnostics.EnvironmentProbeSnapshot
import com.dexstudios.dex.core.domain.diagnostics.FixActionType
import com.dexstudios.dex.core.network.services.ConnectionDoctorService
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConnectionDoctorControllerTest {

    @Test
    fun `runs diagnostics, summarizes counts, maps fix labels, and invokes fix actions`() = runTest {
        val probe = EnvironmentProbePort {
            EnvironmentProbeSnapshot(
                platform = DiagnosticPlatform.WINDOWS,
                firewallAllowsTcp48424 = false,
                firewallAllowsUdp48423 = true,
                isPublicNetworkProfile = true,
                activeVpnInterfaces = listOf("WireGuard"),
                udpMulticastLoopbackOk = true,
            )
        }
        val launchedActions = mutableListOf<FixActionType>()
        val controller = ConnectionDoctorController(
            doctorService = ConnectionDoctorService(probe),
            systemFixLauncher = { action ->
                launchedActions.add(action)
                true
            },
        )

        val report = controller.runDiagnostics()
        val counts = controller.summarizeCounts(report)
        assertEquals(1, counts.passed)
        assertEquals(2, counts.warnings)
        assertEquals(1, counts.failed)
        assertEquals(0, counts.skipped)

        assertNotNull(controller.labelForFixAction(FixActionType.OPEN_WINDOWS_FIREWALL))
        assertNotNull(controller.labelForFixAction(FixActionType.OPEN_MACOS_LOCAL_NETWORK))
        assertNull(controller.labelForFixAction(FixActionType.REQUEST_NEARBY_WIFI_PERMISSION))
        assertNull(controller.labelForFixAction(FixActionType.NONE))

        assertTrue(controller.performFixAction(FixActionType.OPEN_WINDOWS_FIREWALL))
        assertEquals(listOf(FixActionType.OPEN_WINDOWS_FIREWALL), launchedActions)
        assertEquals("Opened system settings", controller.lastActionFeedback.value)

        assertTrue(controller.performFixAction(FixActionType.RETRY_DISCOVERY))
        assertEquals("Discovery restarted and diagnostics refreshed", controller.lastActionFeedback.value)
        assertFalse(controller.performFixAction(FixActionType.NONE))
    }
}
