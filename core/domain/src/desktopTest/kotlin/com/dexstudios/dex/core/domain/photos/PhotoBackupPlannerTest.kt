package com.dexstudios.dex.core.domain.photos

import com.dexstudios.dex.core.domain.entitlement.EntitlementSnapshot
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.InMemoryEntitlementStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotoBackupPlannerTest {

    @Test
    fun `sanitizes windows reserved names illegal chars and path traversal`() {
        assertEquals("_CON.jpg", PhotoBackupPlanner.sanitizeFileName("CON.jpg"))
        assertEquals("_CON .tar.gz", PhotoBackupPlanner.sanitizeFileName("CON .tar.gz"))
        assertEquals("_NUL   .a.b", PhotoBackupPlanner.sanitizeFileName("NUL   .a.b"))
        assertEquals("_aux.png", PhotoBackupPlanner.sanitizeFileName("aux.png"))
        assertEquals("_NUL", PhotoBackupPlanner.sanitizeFileName("NUL"))
        assertEquals("_COM1.mp4", PhotoBackupPlanner.sanitizeFileName("COM1.mp4"))
        assertEquals("_lpt9.heic", PhotoBackupPlanner.sanitizeFileName("lpt9.heic"))
        assertEquals("photo_12_30_00.jpg", PhotoBackupPlanner.sanitizeFileName("photo:12:30:00.jpg"))
        assertEquals("secret.jpg", PhotoBackupPlanner.sanitizeFileName("../../etc/secret.jpg"))
        assertEquals("trailing.jpg", PhotoBackupPlanner.sanitizeFileName("trailing.jpg...   "))
        assertEquals("photo.jpg", PhotoBackupPlanner.sanitizeFileName("...", fallbackExt = "jpg"))
    }

    @Test
    fun `plans YYYY MM folders with collision numbering and blake3 deduplication`() = runTest {
        // 2026-07-15 UTC (epochDay = 20649 -> 2026/07)
        val july2026 = 20_649L * 86_400_000L + 3_600_000L
        val existing = BackedUpPhotoRecord(
            mediaId = "m-1",
            size = 1000L,
            modifiedAtMs = july2026,
            blake3 = "hash-already-backed-up",
            relativePath = "2026/07/IMG_0001.jpg",
        )
        val index = InMemoryPhotoBackupIndex(listOf(existing))
        val gate = FeatureGate(InMemoryEntitlementStore(EntitlementSnapshot(tier = EntitlementTier.PRO)))
        val planner = PhotoBackupPlanner(index = index, featureGate = gate)

        val candidates = listOf(
            // Exact already-backed-up match -> skipped
            BackupCandidate("m-1", "IMG_0001.jpg", "image/jpeg", 1000L, july2026, july2026, "hash-already-backed-up"),
            // Different mediaId, identical BLAKE3 + size -> skipped as duplicate content
            BackupCandidate("m-dup", "IMG_COPY.jpg", "image/jpeg", 1000L, july2026, july2026, "HASH-ALREADY-BACKED-UP"),
            // New photo colliding with existing 2026/07/IMG_0001.jpg -> numbered _1
            BackupCandidate("m-2", "IMG_0001.jpg", "image/jpeg", 2000L, july2026, july2026, "hash-2"),
            // Another new photo colliding in the same batch (case-insensitive NTFS) -> numbered _2
            BackupCandidate("m-3", "img_0001.JPG", "image/jpeg", 3000L, july2026, july2026, "hash-3"),
            // Windows reserved name -> sanitized to _CON.jpg
            BackupCandidate("m-4", "CON.jpg", "image/jpeg", 4000L, july2026, july2026, "hash-4"),
        )

        val plan = planner.plan(candidates, PhotoBackupPolicy(), NetworkMeteredState.UNMETERED_WIFI)

        assertFalse(plan.isBlocked)
        assertNull(plan.blockedReason)
        assertEquals(
            listOf(
                "2026/07/IMG_0001_1.jpg",
                "2026/07/img_0001_2.JPG",
                "2026/07/_CON.jpg",
            ),
            plan.toBackup.map { it.relativePath },
        )
        assertEquals(
            listOf(BackupSkipReason.ALREADY_BACKED_UP, BackupSkipReason.DUPLICATE_CONTENT),
            plan.skipped.map { it.reason },
        )
    }

    @Test
    fun `enforces pro entitlement and wifi-only policy and remains non-destructive`() = runTest {
        val entitlementStore = InMemoryEntitlementStore(EntitlementSnapshot(tier = EntitlementTier.FREE))
        val index = InMemoryPhotoBackupIndex(
            listOf(
                BackedUpPhotoRecord("m-deleted-on-phone", 500L, 100L, "hash-old", "2026/01/old.jpg"),
            ),
        )
        val planner = PhotoBackupPlanner(index = index, featureGate = FeatureGate(entitlementStore))
        val sample = listOf(BackupCandidate("m-new", "pic.jpg", "image/jpeg", 1024L, 1_700_000_000_000L, 1_700_000_000_000L, "hash-new"))

        // Free tier -> blocked with PRO_REQUIRED.
        assertEquals(BackupBlockedReason.PRO_REQUIRED, planner.plan(sample).blockedReason)

        // Pro on metered cellular with wifiOnly=true -> blocked with WIFI_REQUIRED.
        entitlementStore.update(EntitlementSnapshot(tier = EntitlementTier.PRO))
        assertEquals(
            BackupBlockedReason.WIFI_REQUIRED,
            planner.plan(sample, PhotoBackupPolicy(wifiOnly = true), NetworkMeteredState.METERED_CELLULAR).blockedReason,
        )

        // Pro on metered cellular with wifiOnly=false -> allowed.
        val cellularPlan = planner.plan(sample, PhotoBackupPolicy(wifiOnly = false), NetworkMeteredState.METERED_CELLULAR)
        assertFalse(cellularPlan.isBlocked)
        assertEquals(1, cellularPlan.toBackup.size)

        // Non-destructive: even though m-deleted-on-phone is absent from candidates, it stays intact in index.
        assertTrue(index.findByMediaId("m-deleted-on-phone") != null)
    }
}
