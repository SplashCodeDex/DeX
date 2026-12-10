package com.dexstudios.dex.window.components

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.dexstudios.dex.core.data.DataStoreEntitlementStorage
import com.dexstudios.dex.core.data.DataStoreOfflineQueueStorage
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.queue.FileIntegrityChecker
import com.dexstudios.dex.core.domain.queue.FileIntegritySnapshot
import com.dexstudios.dex.core.domain.queue.PeerConnectivity
import com.dexstudios.dex.core.domain.queue.QueueDeliveryResult
import com.dexstudios.dex.core.network.DeviceConfig
import com.dexstudios.dex.core.network.DiscoveredDevice
import com.dexstudios.dex.core.network.DiscoveryEngine
import com.dexstudios.dex.core.network.RegisterDto
import com.dexstudios.dex.core.network.services.OfflineQueueCoordinator
import com.dexstudios.dex.core.network.storage.DataStoreEntitlementStore
import com.dexstudios.dex.core.network.storage.DataStoreOfflineQueueStore
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.HandoffOpenPayload
import io.ktor.client.HttpClient
import io.mockk.mockk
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
import kotlin.test.assertTrue

class OfflineQueueControllerTest {
    private val tempDir = Files.createTempDirectory("dex_offline_queue_ctrl_test")
    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() {
        bgScope.cancel()
        tempDir.toFile().deleteRecursively()
    }

    private fun newDataStore(name: String) = PreferenceDataStoreFactory.createWithPath(
        produceFile = { tempDir.resolve("$name.preferences_pb").toString().toPath() },
    )

    @Test
    fun `summarize separates control vs data lanes and reflects Free vs Pro WAN route gating`() = runTest {
        val ds = newDataStore("queue_ctrl")
        val entStore = DataStoreEntitlementStore(DataStoreEntitlementStorage(ds))
        val gate = FeatureGate(entStore)

        val discoveryEngine = DiscoveryEngine(
            deviceConfig = DeviceConfig(ds, bgScope),
            discoveryServices = emptyList(),
            httpClient = mockk<HttpClient>(relaxed = true),
        )

        val deliveredIds = mutableListOf<String>()
        val coordinator = OfflineQueueCoordinator(
            store = DataStoreOfflineQueueStore(DataStoreOfflineQueueStorage(ds)),
            featureGate = gate,
            integrityChecker = FileIntegrityChecker {
                FileIntegritySnapshot(exists = true, mtimeMillis = 100L, byteSize = 256L)
            },
            nowMillis = { 5_000L },
        ).apply {
            deliveryDelegate = { item, _ ->
                deliveredIds.add(item.queueId)
                QueueDeliveryResult.Delivered
            }
        }

        val controller = OfflineQueueController(
            coordinator = coordinator,
            featureGate = gate,
            discoveryEngine = discoveryEngine,
            isPeerConnectedFn = { false },
        )

        coordinator.enqueueHandoff(
            targetFingerprint = "peer-wan",
            payload = HandoffOpenPayload("https://example.com", FieldNames.KIND_WEB),
            queueId = "q-handoff",
        )
        coordinator.enqueueFile(
            targetFingerprint = "peer-wan",
            filePath = "/tmp/doc.pdf",
            displayName = "doc.pdf",
            expectedMtimeMillis = 100L,
            expectedByteSize = 256L,
            queueId = "q-file",
        )

        // Offline peer on Free
        val offlineSummary = controller.summarize()
        assertEquals(2, offlineSummary.totalCount)
        assertEquals(1, offlineSummary.controlCount)
        assertEquals(1, offlineSummary.dataCount)
        assertEquals("Waiting for Wi-Fi", offlineSummary.routeBadge)
        assertFalse(offlineSummary.isWanProRequired)

        // Peer discovered over WAN on Free -> Waiting for Wi-Fi + Pro required flag
        discoveryEngine.addDevice(
            DiscoveredDevice(
                ip = "198.51.100.10",
                info = RegisterDto(
                    alias = "Pixel WAN",
                    version = "2.0",
                    deviceModel = "Pixel",
                    deviceType = "phone",
                    fingerprint = "peer-wan",
                    port = 48424,
                    protocol = "https",
                    download = false,
                ),
                viaWan = true,
            ),
        )
        assertEquals(PeerConnectivity.WAN_RELAY, controller.resolvePeerConnectivity("peer-wan"))
        val freeWanSummary = controller.summarize()
        assertEquals("Waiting for Wi-Fi", freeWanSummary.routeBadge)
        assertTrue(freeWanSummary.isWanProRequired)

        // Upgrade to Pro -> WAN Relay (Pro)
        entStore.setTier(EntitlementTier.PRO)
        val proWanSummary = controller.summarize()
        assertEquals("WAN Relay (Pro)", proWanSummary.routeBadge)
        assertFalse(proWanSummary.isWanProRequired)

        // Cancel single item, then retryDrain remaining item
        assertTrue(controller.cancelItem("q-file"))
        assertEquals(1, controller.items.value.size)

        val report = controller.retryDrain("peer-wan")
        assertEquals(listOf("q-handoff"), deliveredIds)
        assertEquals(1, report.deliveredIds.size)
        assertEquals(0, controller.items.value.size)

        // Enqueue and cancelAll
        coordinator.enqueueHandoff(
            targetFingerprint = "peer-wan",
            payload = HandoffOpenPayload("https://example.com/2", FieldNames.KIND_WEB),
            queueId = "q-2",
        )
        assertEquals(1, controller.cancelAll("peer-wan"))
        assertTrue(controller.items.value.isEmpty())
    }
}
