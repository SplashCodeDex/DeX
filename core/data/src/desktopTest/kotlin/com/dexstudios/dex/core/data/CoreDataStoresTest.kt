package com.dexstudios.dex.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Test
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreDataStoresTest {

    private val tempDir = Files.createTempDirectory("dex_core_data_stores_test")

    @After
    fun tearDown() {
        tempDir.toFile().deleteRecursively()
    }

    private fun newDataStore(name: String): DataStore<Preferences> = PreferenceDataStoreFactory.createWithPath(
        produceFile = { tempDir.resolve("$name.preferences_pb").toString().toPath() },
    )

    // ---- DataStoreEntitlementStorage ----

    @Test
    fun `entitlement storage round-trips Free and Pro tiers and degrades corrupt entries to FREE`() = runTest {
        val ds = newDataStore("entitlement")
        val storage = DataStoreEntitlementStorage(ds)

        assertEquals(StoredEntitlementRecord.TIER_FREE, storage.hydrate().tier)

        val pro = StoredEntitlementRecord(
            tier = StoredEntitlementRecord.TIER_PRO,
            licenseId = "lic-pro-42",
            verifiedAtMillis = 1_770_000_000_000L,
        )
        storage.save(pro)
        assertEquals(pro, storage.state.value)

        // Simulated restart over the same DataStore
        val restarted = DataStoreEntitlementStorage(ds)
        assertEquals(pro, restarted.hydrate())

        // Corrupt JSON degrades safely to FREE
        ds.edit { it[DataStoreEntitlementStorage.KEY_ENTITLEMENT] = "{corrupt" }
        assertEquals(StoredEntitlementRecord.TIER_FREE, DataStoreEntitlementStorage(ds).hydrate().tier)
    }

    // ---- DataStoreOfflineQueueStorage ----

    @Test
    fun `offline queue storage supports upsert, delete, deleteForTarget, and tolerates corrupt entries`() = runTest {
        val ds = newDataStore("offline_queue")
        val storage = DataStoreOfflineQueueStorage(ds)

        val item1 = StoredOfflineQueueRecord(
            queueId = "q.1/a",
            targetFingerprint = "peer-a",
            kind = "HANDOFF",
            payloadRef = "https://example.com",
            createdAtMillis = 100L,
            expiresAtMillis = 200L,
        )
        val item2 = StoredOfflineQueueRecord(
            queueId = "q-2",
            targetFingerprint = "peer-b",
            kind = "FILE",
            payloadRef = "/tmp/video.mp4",
            expectedMtimeMillis = 55L,
            expectedByteSize = 999L,
            createdAtMillis = 150L,
            expiresAtMillis = 500L,
        )
        storage.upsert(item1)
        storage.upsert(item2)

        // Inject a corrupt entry alongside valid items
        ds.edit { it[stringPreferencesKey("offline_queue.v1.deadbeef")] = "not-json" }

        val loaded = storage.loadAll()
        assertEquals(listOf("q.1/a", "q-2"), loaded.map { it.queueId })

        storage.deleteForTarget("peer-a")
        assertEquals(listOf("q-2"), storage.loadAll().map { it.queueId })

        storage.clear()
        assertTrue(storage.loadAll().isEmpty())
    }

    // ---- ClipboardHistoryDataStore ----

    @Test
    fun `clipboard history data store persists items, pins order, exclusions, incognito, and retention`() = runTest {
        val ds = newDataStore("clipboard")
        val store = ClipboardHistoryDataStore(ds)

        store.setIncognito(true)
        store.addExcludedApp("1Password.exe")
        store.addExcludedApp("KeePassXC")
        store.setRetention(maxCount = 9_999, retentionDays = 400) // clamped to max

        val hydratedPrefs = ClipboardHistoryDataStore(ds).hydratePrefs()
        assertTrue(hydratedPrefs.incognitoEnabled)
        assertEquals(setOf("1Password.exe", "KeePassXC"), hydratedPrefs.excludedApps)
        assertEquals(ClipboardHistoryPrefs.MAX_RETENTION_COUNT, hydratedPrefs.maxRetentionCount)
        assertEquals(ClipboardHistoryPrefs.MAX_RETENTION_DAYS, hydratedPrefs.retentionDays)

        store.removeExcludedApp("1password.exe")
        assertEquals(setOf("KeePassXC"), store.prefs.value.excludedApps)

        val recent = StoredClipboardItem(
            id = "clip-1",
            kind = "TEXT",
            text = "hello",
            sourceDeviceFingerprint = "fp-1",
            createdAtMillis = 500L,
        )
        val pinB = StoredClipboardItem(
            id = "clip-pin-b",
            kind = "TEXT",
            text = "second pin",
            sourceDeviceFingerprint = "fp-1",
            createdAtMillis = 100L,
            pinned = true,
            pinOrder = 1,
        )
        val pinA = StoredClipboardItem(
            id = "clip-pin-a",
            kind = "TEXT",
            text = "first pin",
            sourceDeviceFingerprint = "fp-1",
            createdAtMillis = 200L,
            pinned = true,
            pinOrder = 0,
        )
        store.upsertAllItems(listOf(recent, pinB, pinA))

        val loaded = ClipboardHistoryDataStore(ds).loadAllItems()
        assertEquals(listOf("clip-pin-a", "clip-pin-b", "clip-1"), loaded.map { it.id })

        store.deleteItem("clip-1")
        assertEquals(listOf("clip-pin-a", "clip-pin-b"), store.loadAllItems().map { it.id })
    }

    // ---- DataStorePhotoBackupIndexStorage ----

    @Test
    fun `photo backup index persists mediaId, blake3 hash, occupied paths, and prefs across restart`() = runTest {
        val ds = newDataStore("photo_backup")
        val storage = DataStorePhotoBackupIndexStorage(ds)

        storage.updatePrefs { it.copy(enabled = true, wifiOnly = true, includeVideos = false, backupRootDir = "/backups/photos") }
        val rec = StoredPhotoBackupRecord(
            mediaId = "media-101",
            size = 4096L,
            modifiedAtMs = 1_770_000_000L,
            blake3 = "ABCD1234",
            relativePath = "2026/04/IMG_0001.jpg",
            backedUpAtMs = 1_770_000_100L,
        )
        storage.recordBackedUp(rec)

        val restarted = DataStorePhotoBackupIndexStorage(ds)
        val prefs = restarted.hydratePrefs()
        assertTrue(prefs.enabled)
        assertFalse(prefs.includeVideos)
        assertEquals("/backups/photos", prefs.backupRootDir)

        assertEquals(rec.copy(blake3 = "abcd1234"), restarted.findByMediaId("media-101"))
        assertEquals("media-101", restarted.findByBlake3("ABCD1234")?.mediaId)
        assertEquals(setOf("2026/04/IMG_0001.jpg"), restarted.allOccupiedPaths())
    }

    // ---- HandoffHistoryStore ----

    @Test
    fun `handoff history store persists newest-first and deletes cleanly`() = runTest {
        val ds = newDataStore("handoff")
        val store = HandoffHistoryStore(ds)

        store.record(
            HandoffRecord(
                id = "h1",
                url = "https://youtu.be/abc?t=45",
                kind = "video",
                timestampSec = 45L,
                title = "Demo",
                direction = "SENT",
                deviceFingerprint = "phone-1",
                deviceAlias = "Pixel",
                timestampMillis = 1_000L,
            ),
        )
        store.record(
            HandoffRecord(
                id = "h2",
                url = "https://example.com",
                kind = "web",
                direction = "RECEIVED",
                deviceFingerprint = "phone-1",
                deviceAlias = "Pixel",
                timestampMillis = 2_000L,
            ),
        )

        val restarted = HandoffHistoryStore(ds)
        assertEquals(listOf("h2", "h1"), restarted.hydrate().map { it.id })

        restarted.delete("h2")
        assertEquals(listOf("h1"), restarted.records.value.map { it.id })
    }

    // ---- NotificationPrefsStore ----

    @Test
    fun `notification prefs store clamps retention 1-30d, normalizes muted apps, and prunes expired dismissed items`() = runTest {
        val ds = newDataStore("notifications")
        val store = NotificationPrefsStore(ds)

        store.mutePackage("Com.Example.Chat")
        store.setDismissedRetentionDays(99) // clamps to 30
        store.setWalkAwayMode(WalkAwayProximityMode.LAN_ONLY)

        val hydrated = NotificationPrefsStore(ds)
        hydrated.hydrate(nowMillis = 100L * NotificationPrefs.MILLIS_PER_DAY)
        assertEquals(setOf("com.example.chat"), hydrated.prefs.value.mutedPackages)
        assertEquals(30, hydrated.prefs.value.dismissedRetentionDays)
        assertEquals(WalkAwayProximityMode.LAN_ONLY, hydrated.prefs.value.walkAwayMode)

        hydrated.setDismissedRetentionDays(0) // clamps to 1
        assertEquals(1, hydrated.prefs.value.dismissedRetentionDays)

        val now = 10L * NotificationPrefs.MILLIS_PER_DAY
        hydrated.appendDismissed(
            StoredDismissedNotification(
                key = "old",
                packageName = "com.chat",
                appName = "Chat",
                title = "Old",
                timestampMillis = now - 3 * NotificationPrefs.MILLIS_PER_DAY,
                dismissedAtMillis = now - 2 * NotificationPrefs.MILLIS_PER_DAY,
                source = "REMOTE_PHONE",
            ),
            nowMillis = now,
        )
        hydrated.appendDismissed(
            StoredDismissedNotification(
                key = "fresh",
                packageName = "com.chat",
                appName = "Chat",
                title = "Fresh",
                timestampMillis = now - 10_000L,
                dismissedAtMillis = now - 1_000L,
                source = "LOCAL_PC",
            ),
            nowMillis = now,
        )

        assertEquals(listOf("fresh"), hydrated.dismissedHistory.value.map { it.key })
        hydrated.unmutePackage("com.example.chat")
        assertTrue(hydrated.prefs.value.mutedPackages.isEmpty())
    }

    // ---- BatteryAlertPrefsStore ----

    @Test
    fun `battery alert prefs store persists thresholds and quiet hours with safe bounds`() = runTest {
        val ds = newDataStore("battery_prefs")
        val store = BatteryAlertPrefsStore(ds)

        assertEquals(20, store.hydrate().lowThresholdPct)
        assertEquals(80, store.prefs.value.unplugTargetPct)

        store.setLowThreshold(15)
        store.setUnplugTarget(85)
        store.setQuietHours(enabled = true, startMinute = 23 * 60, endMinute = 6 * 60 + 30)

        val restarted = BatteryAlertPrefsStore(ds).hydrate()
        assertEquals(15, restarted.lowThresholdPct)
        assertEquals(85, restarted.unplugTargetPct)
        assertTrue(restarted.quietHoursEnabled)
        assertEquals(23 * 60, restarted.quietHoursStartMinute)
        assertEquals(6 * 60 + 30, restarted.quietHoursEndMinute)

        // Out-of-range inputs are safely clamped
        store.update { it.copy(lowThresholdPct = 1, unplugTargetPct = 150, hysteresisPct = 99) }
        assertEquals(BatteryAlertPrefs.MIN_LOW_THRESHOLD_PCT, store.prefs.value.lowThresholdPct)
        assertEquals(BatteryAlertPrefs.MAX_UNPLUG_TARGET_PCT, store.prefs.value.unplugTargetPct)
        assertEquals(BatteryAlertPrefs.MAX_HYSTERESIS_PCT, store.prefs.value.hysteresisPct)
    }
}
