package com.dexstudios.dex.window.components

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.dexstudios.dex.core.data.ClipboardHistoryDataStore
import com.dexstudios.dex.core.data.DataStoreEntitlementStorage
import com.dexstudios.dex.core.data.HandoffHistoryStore
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.handoff.HandoffKind
import com.dexstudios.dex.core.domain.handoff.ParsedHandoff
import com.dexstudios.dex.core.domain.timeline.TimelineDirection
import com.dexstudios.dex.core.domain.timeline.TimelineEntry
import com.dexstudios.dex.core.domain.timeline.TimelineEntryType
import com.dexstudios.dex.core.network.TransferRecord
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.network.storage.DataStoreClipboardHistoryStore
import com.dexstudios.dex.core.network.storage.DataStoreEntitlementStore
import com.dexstudios.dex.core.network.storage.TimelineRepository
import com.dexstudios.dex.platform.DesktopClipboardBridge
import com.dexstudios.dex.platform.DesktopHandoffLauncher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Test
import java.net.URI
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UnifiedTimelineControllerTest {
    private val tempDir = Files.createTempDirectory("dex_timeline_ctrl_test")

    @After
    fun tearDown() {
        tempDir.toFile().deleteRecursively()
    }

    private fun newDataStore(name: String) = PreferenceDataStoreFactory.createWithPath(
        produceFile = { tempDir.resolve("$name.preferences_pb").toString().toPath() },
    )

    @Test
    fun `category chips, device filter, query, copyEntryText, and openEntry filter and launch safely`() = runTest {
        val ds = newDataStore("timeline")
        val entStore = DataStoreEntitlementStore(DataStoreEntitlementStorage(ds))
        val gate = FeatureGate(entStore)

        val now = 1_770_000_200_000L
        val hubService = ClipboardHubService(
            historyStore = DataStoreClipboardHistoryStore(ClipboardHistoryDataStore(ds)),
            featureGate = gate,
            localFingerprintProvider = { "pc-1" },
            localAliasProvider = { "My PC" },
            nowMillis = { now - 1_000L },
        )
        hubService.hydrate()
        hubService.onLocalTextCopied("hello clipboard clip")

        val transfersFlow = MutableStateFlow(
            listOf(
                TransferRecord(
                    id = "tx-1",
                    name = "report.pdf",
                    size = 2048L,
                    timestamp = now - 2_000L,
                    direction = "received",
                    status = "Completed",
                    peerDevice = "Pixel 9",
                ),
            ),
        )
        val repo = TimelineRepository(
            clipboardItemsFlow = hubService.items,
            handoffStore = HandoffHistoryStore(ds),
            transfersFlow = transfersFlow,
            localFingerprintProvider = { "pc-1" },
            nowMillis = { now },
        )
        repo.recordHandoff(
            handoff = ParsedHandoff(
                url = "https://youtu.be/demo?t=42",
                kind = HandoffKind.VIDEO,
                timestampSec = 42L,
                title = "Demo Video",
            ),
            direction = TimelineDirection.RECEIVED,
            deviceFingerprint = "phone-pixel",
            deviceAlias = "Pixel 9",
            timestampMillis = now,
        )

        val copied = mutableListOf<String>()
        val opened = mutableListOf<URI>()
        val mailed = mutableListOf<URI>()

        val controller = UnifiedTimelineController(
            timelineRepository = repo,
            clipboardBridge = DesktopClipboardBridge(
                blobDir = tempDir.resolve("blobs").toFile(),
                nativeReader = { null },
                nativeTextWriter = {
                    copied.add(it)
                    true
                },
                nativePngWriter = { false },
                awtReader = { null },
                awtTextWriter = { false },
                awtPngWriter = { false },
            ),
            handoffLauncher = DesktopHandoffLauncher(
                browseHandler = {
                    opened.add(it)
                    true
                },
                mailHandler = {
                    mailed.add(it)
                    true
                },
            ),
        )

        val allGroups = controller.snapshotGroups(now)
        assertEquals(1, allGroups.size)
        assertEquals(3, allGroups.single().entries.size)

        val devices = controller.availableDevices(allGroups)
        assertTrue(devices.any { it.first == "phone-pixel" && it.second == "Pixel 9" })

        controller.selectCategory(TimelineCategoryChip.LINKS)
        val linkEntries = controller.snapshotGroups(now).flatMap { it.entries }
        assertEquals(1, linkEntries.size)
        assertEquals(TimelineEntryType.HANDOFF, linkEntries.single().type)

        controller.selectCategory(TimelineCategoryChip.ALL)
        controller.selectDevice("phone-pixel")
        controller.updateQuery("demo")
        val filtered = controller.snapshotGroups(now).flatMap { it.entries }
        assertEquals(1, filtered.size)

        val linkEntry = filtered.single()
        assertTrue(controller.copyEntryText(linkEntry))
        assertEquals(listOf("https://youtu.be/demo?t=42"), copied)
        assertTrue(controller.openEntry(linkEntry))
        assertEquals(listOf(URI("https://youtu.be/demo?t=42")), opened)

        // Unsafe handoff URI is rejected cleanly
        val unsafeEntry = TimelineEntry(
            id = "bad",
            type = TimelineEntryType.HANDOFF,
            title = "Bad",
            subtitle = "file:///etc/passwd",
            direction = TimelineDirection.RECEIVED,
            deviceFingerprint = "phone-pixel",
            deviceAlias = "Pixel 9",
            timestampMillis = now,
            actionUri = "file:///etc/passwd",
        )
        assertFalse(controller.openEntry(unsafeEntry))

        // Email clipboard entry opens mailto handler
        val emailEntry = TimelineEntry(
            id = "mail",
            type = TimelineEntryType.CLIPBOARD,
            title = "team@dexstudios.dev",
            subtitle = "Email",
            direction = TimelineDirection.RECEIVED,
            deviceFingerprint = "phone-pixel",
            deviceAlias = "Pixel 9",
            timestampMillis = now,
            actionUri = "mailto:team@dexstudios.dev",
        )
        assertTrue(controller.openEntry(emailEntry))
        assertEquals(listOf(URI("mailto:team@dexstudios.dev")), mailed)
    }
}
