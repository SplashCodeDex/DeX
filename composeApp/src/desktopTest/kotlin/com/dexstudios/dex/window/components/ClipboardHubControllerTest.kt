package com.dexstudios.dex.window.components

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.dexstudios.dex.core.data.ClipboardHistoryDataStore
import com.dexstudios.dex.core.data.DataStoreEntitlementStorage
import com.dexstudios.dex.core.data.DataStoreOfflineQueueStorage
import com.dexstudios.dex.core.data.HandoffHistoryStore
import com.dexstudios.dex.core.domain.clipboard.SmartChipKind
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureAccessDecision
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.network.services.HandoffSendResult
import com.dexstudios.dex.core.network.services.HandoffService
import com.dexstudios.dex.core.network.services.OfflineQueueCoordinator
import com.dexstudios.dex.core.network.storage.DataStoreClipboardHistoryStore
import com.dexstudios.dex.core.network.storage.DataStoreEntitlementStore
import com.dexstudios.dex.core.network.storage.DataStoreOfflineQueueStore
import com.dexstudios.dex.core.network.storage.TimelineRepository
import com.dexstudios.dex.core.protocol.ClipboardPushPayload
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.platform.DesktopClipboardBridge
import com.dexstudios.dex.platform.DesktopHandoffLauncher
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Test
import java.net.URI
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ClipboardHubControllerTest {
    private val tempDir = Files.createTempDirectory("dex_clip_hub_ctrl_test")

    @After
    fun tearDown() {
        tempDir.toFile().deleteRecursively()
    }

    private fun newDataStore(name: String) = PreferenceDataStoreFactory.createWithPath(
        produceFile = { tempDir.resolve("$name.preferences_pb").toString().toPath() },
    )

    @Test
    fun `search, kind filters, pin ordering, Pro gating, smart chips, and handoff work end-to-end`() = runTest {
        val ds = newDataStore("clip_hub")
        val entStore = DataStoreEntitlementStore(DataStoreEntitlementStorage(ds))
        val gate = FeatureGate(entStore)

        var now = 10_000_000L
        val hubService = ClipboardHubService(
            historyStore = DataStoreClipboardHistoryStore(ClipboardHistoryDataStore(ds)),
            featureGate = gate,
            localFingerprintProvider = { "pc-1" },
            localAliasProvider = { "Studio PC" },
            nowMillis = { now },
        ).apply {
            outboundSender = { _, _ -> false }
        }
        hubService.hydrate()

        val writtenTexts = mutableListOf<String>()
        val writtenPngs = mutableListOf<ByteArray>()
        val openedUris = mutableListOf<URI>()
        val mailedUris = mutableListOf<URI>()

        val bridge = DesktopClipboardBridge(
            blobDir = tempDir.resolve("blobs").toFile(),
            nativeReader = { null },
            nativeTextWriter = {
                writtenTexts.add(it)
                true
            },
            nativePngWriter = {
                writtenPngs.add(it)
                true
            },
            awtReader = { null },
            awtTextWriter = { false },
            awtPngWriter = { false },
        )
        val launcher = DesktopHandoffLauncher(
            browseHandler = { uri ->
                openedUris.add(uri)
                true
            },
            mailHandler = { uri ->
                mailedUris.add(uri)
                true
            },
        )
        val offlineQueue = OfflineQueueCoordinator(
            store = DataStoreOfflineQueueStore(DataStoreOfflineQueueStorage(ds)),
            featureGate = gate,
            nowMillis = { now },
        )
        val timelineRepo = TimelineRepository(
            clipboardItemsFlow = hubService.items,
            handoffStore = HandoffHistoryStore(ds),
            localFingerprintProvider = { "pc-1" },
            nowMillis = { now },
        )
        val handoffService = HandoffService(
            timelineRepository = timelineRepo,
            offlineQueueCoordinator = offlineQueue,
            nowMillis = { now },
        )

        val controller = ClipboardHubController(
            clipboardHubService = hubService,
            featureGate = gate,
            clipboardBridge = bridge,
            handoffLauncher = launcher,
            handoffService = handoffService,
        )

        assertFalse(controller.isPro)

        val res1 = hubService.onLocalTextCopied("Check https://dexstudios.dev and email team@dexstudios.dev", sourceApp = "Chrome")
        val item1 = res1.item!!
        now += 60_000L
        val res2 = hubService.onLocalTextCopied("Another plain note", sourceApp = "Notepad")
        val item2 = res2.item!!

        val pngData = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)
        bridge.saveImageBlob("img-1", pngData)
        now += 60_000L
        val resImg = hubService.onLocalImageCopied("image/png", pngData.size.toLong(), "img-1", blobRef = "img-1")
        val imgItem = resImg.item!!

        // Free tier cannot pin
        assertIs<FeatureAccessDecision.UpgradeRequired>(controller.pinItem(item1.id))
        assertTrue(controller.statusBanner.value!!.contains("Pro"))

        // Upgrade to Pro via EntitlementStore -> FeatureGate unlocks pinning & movePin
        entStore.setTier(EntitlementTier.PRO, licenseId = "pro-key")
        assertTrue(controller.isPro)
        assertIs<FeatureAccessDecision.Allowed>(controller.pinItem(item1.id))
        assertIs<FeatureAccessDecision.Allowed>(controller.pinItem(item2.id))

        assertTrue(controller.movePin(item2.id, -1))
        val (pinned, recent) = controller.filteredSections()
        assertEquals(listOf(item2.id, item1.id), pinned.map { it.id })
        assertEquals(listOf(imgItem.id), recent.map { it.id })

        // Filter by kind and search query
        controller.selectKindFilter(ClipboardKindFilter.IMAGES)
        val (pinnedImg, recentImg) = controller.filteredSections()
        assertTrue(pinnedImg.isEmpty())
        assertEquals(1, recentImg.size)

        controller.selectKindFilter(ClipboardKindFilter.TEXT)
        controller.updateSearchQuery("chrome")
        val (pinnedSearch, recentSearch) = controller.filteredSections()
        assertEquals(listOf(item1.id), pinnedSearch.map { it.id })
        assertTrue(recentSearch.isEmpty())

        // Copy text & image items
        assertTrue(controller.copyItem(item1))
        assertEquals(listOf(item1.text!!), writtenTexts)
        assertTrue(controller.copyItem(imgItem))
        assertEquals(1, writtenPngs.size)

        // Execute smart chips safely
        val urlChip = item1.chips.first { it.kind == SmartChipKind.OPEN_URL }
        val emailChip = item1.chips.first { it.kind == SmartChipKind.SEND_EMAIL }
        assertTrue(controller.executeSmartChip(urlChip))
        assertTrue(controller.executeSmartChip(emailChip))
        assertEquals(1, openedUris.size)
        assertEquals(1, mailedUris.size)

        // Send clip as Handoff -> queues offline when peer disconnected
        val handoffResult = controller.sendClipAsHandoff(
            item = hubService.handleInboundPush(
                senderFingerprint = "peer-2",
                senderAlias = "Pixel",
                payload = ClipboardPushPayload(id = "h1", kind = FieldNames.KIND_TEXT, text = "https://youtu.be/xyz?t=12"),
            ).item!!,
            targetFingerprint = "peer-2",
            targetAlias = "Pixel",
        )
        assertIs<HandoffSendResult.QueuedOffline>(handoffResult)

        // Incognito toggle & clearByRange preserves pins
        assertTrue(controller.toggleIncognito())
        assertTrue(controller.incognitoMode.value)
        controller.clearByRange(ClipboardClearRange.ALL_UNPINNED)
        assertEquals(2, hubService.items.value.count { it.pinned })
        assertEquals(0, hubService.items.value.count { !it.pinned })
    }
}
