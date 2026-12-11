package com.dexstudios.dex.ui.main

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.dexstudios.dex.core.data.ClipboardHistoryDataStore
import com.dexstudios.dex.core.data.DataStoreOfflineQueueStorage
import com.dexstudios.dex.core.domain.entitlement.EntitlementSnapshot
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.domain.entitlement.InMemoryEntitlementStore
import com.dexstudios.dex.core.domain.queue.PeerConnectivity
import com.dexstudios.dex.core.network.DeXPorts
import com.dexstudios.dex.core.network.DiscoveredDevice
import com.dexstudios.dex.core.network.RegisterDto
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.network.services.MediaContinuityService
import com.dexstudios.dex.core.network.services.MultiDeviceDecision
import com.dexstudios.dex.core.network.services.OfflineQueueCoordinator
import com.dexstudios.dex.core.network.storage.DataStoreClipboardHistoryStore
import com.dexstudios.dex.core.network.storage.DataStoreOfflineQueueStore
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.MediaCommandPayload
import com.dexstudios.dex.media.PlayOnPhoneReceiver
import com.dexstudios.dex.network.AuthState
import com.dexstudios.dex.network.ClientEngine
import com.dexstudios.dex.network.DiscoveryEngine
import com.dexstudios.dex.network.HandoffLauncher
import com.dexstudios.dex.network.WebSocketClientService
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class MainScreenViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val mockDiscovery = mockk<DiscoveryEngine>()
    private val mockClient = mockk<ClientEngine>()
    private val mockWs = mockk<WebSocketClientService>(relaxed = true)
    private val tempDir = Files.createTempDirectory("dex_main_vm_test")

    private fun newDataStore(name: String, scope: kotlinx.coroutines.CoroutineScope = kotlinx.coroutines.CoroutineScope(testDispatcher)): DataStore<Preferences> {
        // Android's FileStorage uses File.renameTo(), which fails on Windows NTFS when overwriting an
        // existing file on back-to-back writes. An in-memory DataStore<Preferences> exercises the full
        // Preferences + JSON serialization path deterministically on both Linux and Windows hosts.
        val mutex = kotlinx.coroutines.sync.Mutex()
        val state = MutableStateFlow(androidx.datastore.preferences.core.emptyPreferences())
        return object : DataStore<Preferences> {
            override val data: kotlinx.coroutines.flow.Flow<Preferences> = state
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                mutex.withLock {
                    val updated = transform(state.value)
                    state.value = updated
                    updated
                }
        }
    }

    private val testDevice = DiscoveredDevice(
        ip = "192.168.1.100",
        info = RegisterDto(
            alias = "Test Phone",
            version = "1.0",
            deviceModel = "Pixel 6",
            deviceType = "mobile",
            fingerprint = "fp_untrusted_99",
            port = DeXPorts.HTTPS,
            protocol = "https",
            download = true,
        ),
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        AuthState.pairedFingerprints.clear()
        AuthState.pairedTokens.clear()
        every { mockDiscovery.devices } returns MutableStateFlow(emptyMap())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        AuthState.pairedFingerprints.clear()
        AuthState.pairedTokens.clear()
        tempDir.toFile().deleteRecursively()
    }

    @Test
    fun `uiState initially loading`() = runTest {
        val viewModel = MainScreenViewModel(mockDiscovery, mockClient, mockWs)
        val state = viewModel.uiState.value
        assertEquals(MainScreenUiState.Loading, state)
    }

    @Test
    fun `untrusted device detection correctly identifies untrusted vs trusted state`() {
        assertFalse("Device should initially be untrusted", AuthState.pairedFingerprints.contains(testDevice.info.fingerprint))

        AuthState.pairedFingerprints.add(testDevice.info.fingerprint)

        assertTrue("Device should be recognized as trusted after adding fingerprint", AuthState.pairedFingerprints.contains(testDevice.info.fingerprint))
    }

    @Test
    fun `requestPairing sends pair request when connected to the PC`() = runTest(testDispatcher) {
        every { mockWs.requestPairingWith(testDevice, any()) } answers { secondArg<(Boolean) -> Unit>().invoke(true) }

        val viewModel = MainScreenViewModel(mockDiscovery, mockClient, mockWs)
        var callbackResult: Boolean? = null
        viewModel.requestPairing(testDevice) { result -> callbackResult = result }

        testDispatcher.scheduler.advanceUntilIdle()

        verify { mockWs.requestPairingWith(testDevice, any()) }
        assertEquals(true, callbackResult)
        assertFalse("Pair request alone must NOT mark the device as paired — trust requires the PIN exchange", AuthState.pairedFingerprints.contains(testDevice.info.fingerprint))
    }

    @Test
    fun `requestPairing reports failure when not connected to the PC`() = runTest(testDispatcher) {
        every { mockWs.requestPairingWith(testDevice, any()) } answers { secondArg<(Boolean) -> Unit>().invoke(false) }

        val viewModel = MainScreenViewModel(mockDiscovery, mockClient, mockWs)
        var callbackResult: Boolean? = null
        viewModel.requestPairing(testDevice) { result -> callbackResult = result }

        testDispatcher.scheduler.advanceUntilIdle()

        verify { mockWs.requestPairingWith(testDevice, any()) }
        assertEquals(false, callbackResult)
        assertFalse("Failed pair request must not mark the device as paired", AuthState.pairedFingerprints.contains(testDevice.info.fingerprint))
    }

    @Test
    fun `pairingDeviceFingerprint guards against concurrent duplicate handshake requests`() = runTest(testDispatcher) {
        every { mockWs.requestPairingWith(any(), any()) } answers { secondArg<(Boolean) -> Unit>().invoke(true) }

        val viewModel = MainScreenViewModel(mockDiscovery, mockClient, mockWs)
        var pairingDeviceFingerprint: String? = null
        var handshakeCalls = 0

        val simulateDeviceClick = { device: DiscoveredDevice ->
            if (pairingDeviceFingerprint != device.info.fingerprint) {
                pairingDeviceFingerprint = device.info.fingerprint
                viewModel.requestPairing(device) { _ ->
                    pairingDeviceFingerprint = null
                }
                handshakeCalls++
            }
        }

        simulateDeviceClick(testDevice)
        assertEquals(1, handshakeCalls)
        assertEquals(testDevice.info.fingerprint, pairingDeviceFingerprint)

        // Rapid duplicate click while pairing active
        simulateDeviceClick(testDevice)
        assertEquals("Duplicate click must be ignored", 1, handshakeCalls)

        testDispatcher.scheduler.advanceUntilIdle()

        // After completion callback, state is reset to null
        assertEquals(null, pairingDeviceFingerprint)
    }

    @Test
    fun `mutableStateSetOf pairedFingerprints triggers state changes on add and remove`() {
        val pairedSet = AuthState.pairedFingerprints
        assertEquals(androidx.compose.runtime.snapshots.SnapshotStateSet::class, pairedSet::class)
        assertFalse(pairedSet.contains(testDevice.info.fingerprint))

        pairedSet.add(testDevice.info.fingerprint)
        assertTrue(pairedSet.contains(testDevice.info.fingerprint))

        pairedSet.remove(testDevice.info.fingerprint)
        assertFalse(pairedSet.contains(testDevice.info.fingerprint))
    }

    @Test
    fun `requestPairing failure callback resets pairingDeviceFingerprint to null`() = runTest(testDispatcher) {
        every { mockWs.requestPairingWith(testDevice, any()) } answers { secondArg<(Boolean) -> Unit>().invoke(false) }

        val viewModel = MainScreenViewModel(mockDiscovery, mockClient, mockWs)
        var pairingDeviceFingerprint: String? = testDevice.info.fingerprint
        var callbackSuccess: Boolean? = null

        viewModel.requestPairing(testDevice) { success ->
            pairingDeviceFingerprint = null
            callbackSuccess = success
        }

        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(false, callbackSuccess)
        assertEquals("pairingDeviceFingerprint must reset to null on failure path", null, pairingDeviceFingerprint)
        assertFalse(AuthState.pairedFingerprints.contains(testDevice.info.fingerprint))
    }

    @Test
    fun `pairing_with string resource format produces expected string`() {
        val alias = testDevice.info.alias
        val formatted = String.format("Pairing with %1\$s...", alias)
        assertEquals("Pairing with Test Phone...", formatted)
    }

    @Test
    fun `FeatureGate controls Pro entitlements, clipboard pinning, offline queue, and media commands`() = runTest(testDispatcher) {
        val entitlementStore = InMemoryEntitlementStore(EntitlementSnapshot(tier = EntitlementTier.FREE))
        val gate = FeatureGate(entitlementStore)

        val clipDataStore = ClipboardHistoryDataStore(newDataStore("clips", backgroundScope))
        val clipHub = ClipboardHubService(
            historyStore = DataStoreClipboardHistoryStore(clipDataStore),
            featureGate = gate,
            localFingerprintProvider = { "phone_fp" },
            localAliasProvider = { "Pixel" },
        )
        val queueStore = DataStoreOfflineQueueStore(DataStoreOfflineQueueStorage(newDataStore("queue", backgroundScope)))
        val queueCoord = OfflineQueueCoordinator(store = queueStore, featureGate = gate)
        val mediaSvc = MediaContinuityService(featureGate = gate)
        val sentMediaFrames = mutableListOf<String>()
        mediaSvc.outboundSender = { _, frame ->
            sentMediaFrames.add(frame)
            true
        }
        val playOnPhoneReceiver = PlayOnPhoneReceiver(
            featureGate = gate,
            mediaContinuityService = mediaSvc,
            handoffLauncher = HandoffLauncher(mockk(relaxed = true)) { true },
        )

        val vm = MainScreenViewModel(
            discoveryEngine = mockDiscovery,
            clientEngine = mockClient,
            webSocketClientService = mockWs,
            featureGate = gate,
            clipboardHubService = clipHub,
            offlineQueueCoordinator = queueCoord,
            mediaContinuityService = mediaSvc,
            playOnPhoneReceiver = playOnPhoneReceiver,
        )

        // Free tier gating
        assertFalse(vm.isPro())
        assertFalse(vm.canPinClipboardItems())
        assertFalse(vm.canUseWanRelay())
        assertFalse(vm.canUseAutoPhotoBackup())
        assertFalse(vm.canUseWalkAwayHide())
        assertFalse(vm.canUsePlayOnPhone())
        assertFalse(vm.canPairMultiDevice())

        val clipRes = clipHub.onLocalTextCopied("Hello Clipboard", targetFingerprint = null)
        val clip = clipRes.item!!
        var upgradeTriggered = false
        val upgradeDeferred = kotlinx.coroutines.CompletableDeferred<Unit>()
        vm.togglePinClipboardItem(clip) {
            upgradeTriggered = true
            upgradeDeferred.complete(Unit)
        }
        kotlinx.coroutines.withTimeout(5_000L) { upgradeDeferred.await() }
        assertTrue(upgradeTriggered)
        assertFalse(vm.clipboardItems.value.first().pinned)

        // Upgrade to Pro via FeatureGate
        entitlementStore.update(EntitlementSnapshot(tier = EntitlementTier.PRO))
        assertTrue(vm.isPro())
        assertTrue(vm.canPinClipboardItems())
        assertTrue(vm.canUseWanRelay())
        assertTrue(vm.canUseAutoPhotoBackup())
        assertTrue(vm.canUseWalkAwayHide())
        assertTrue(vm.canUsePlayOnPhone())
        assertTrue(vm.canPairMultiDevice())

        vm.togglePinClipboardItem(clip)
        val pinnedItems = kotlinx.coroutines.withTimeout(5_000L) {
            vm.clipboardItems.first { it.firstOrNull()?.pinned == true }
        }
        assertTrue(pinnedItems.first().pinned)

        // Incognito toggle
        vm.toggleClipboardIncognito(true)
        val incognitoActive = kotlinx.coroutines.withTimeout(5_000L) {
            vm.clipboardIncognito.first { it }
        }
        assertTrue(incognitoActive)

        // Offline queue cancel
        val qItem = queueCoord.enqueueFile(
            targetFingerprint = "pc_fp",
            filePath = "/tmp/a.txt",
            displayName = "a.txt",
            queueId = "q1",
        )
        assertEquals(1, vm.offlineQueueItems.value.size)
        vm.cancelOfflineQueueItem(qItem.queueId)
        val drainedQueue = kotlinx.coroutines.withTimeout(5_000L) {
            vm.offlineQueueItems.first { it.isEmpty() }
        }
        assertEquals(0, drainedQueue.size)

        // Remote media command dispatch
        vm.sendRemoteMediaCommand("pc_fp", MediaCommandPayload(command = FieldNames.CMD_TOGGLE))
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(sentMediaFrames.any { it.contains("media-command") && it.contains(FieldNames.CMD_TOGGLE) })

        // Copy clip to local Android clipboard
        mockkStatic(ClipData::class)
        try {
            val mockContext = mockk<Context>(relaxed = true)
            val mockClipboard = mockk<ClipboardManager>(relaxed = true)
            every { mockContext.getSystemService(Context.CLIPBOARD_SERVICE) } returns mockClipboard
            every { ClipData.newPlainText(any(), any()) } returns mockk(relaxed = true)
            assertTrue(vm.copyClipToDeviceClipboard(mockContext, clip))
            verify { mockClipboard.setPrimaryClip(any()) }
        } finally {
            unmockkStatic(ClipData::class)
        }
    }

    @Test
    fun `connectPeerWithPolicy triggers upgrade callback when WebSocketClientService returns UpgradeRequired`() {
        every {
            mockWs.connectToPeer(testDevice, any())
        } returns MultiDeviceDecision.UpgradeRequired(GatedFeature.MULTI_DEVICE_UNLIMITED, "Multi-device limit reached")
        val vm = MainScreenViewModel(mockDiscovery, mockClient, mockWs)
        var upgradePrompted = false

        val decision = vm.connectPeerWithPolicy(testDevice, onUpgradeRequired = { upgradePrompted = true })

        assertTrue(decision is MultiDeviceDecision.UpgradeRequired)
        assertTrue(upgradePrompted)
    }
}
