package com.dexstudios.dex.photos

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.dexstudios.dex.core.data.DataStorePhotoBackupIndexStorage
import com.dexstudios.dex.core.domain.entitlement.EntitlementSnapshot
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.InMemoryEntitlementStore
import com.dexstudios.dex.core.domain.photos.BackedUpPhotoRecord
import com.dexstudios.dex.core.domain.photos.BackupBlockedReason
import com.dexstudios.dex.core.domain.photos.InMemoryPhotoBackupIndex
import com.dexstudios.dex.core.domain.photos.NetworkMeteredState
import com.dexstudios.dex.core.network.services.PhotoBackupService
import com.dexstudios.dex.core.network.services.PhotoGalleryService
import com.dexstudios.dex.core.network.services.PhotoThumbBatchCodec
import com.dexstudios.dex.core.network.services.PhotoThumbEntry
import com.dexstudios.dex.core.network.storage.DataStorePhotoBackupIndex
import com.dexstudios.dex.core.protocol.PhotoItemPayload
import com.dexstudios.dex.core.protocol.PhotosBackupAckPayload
import com.dexstudios.dex.core.protocol.PhotosListRequestPayload
import com.dexstudios.dex.core.protocol.PhotosThumbsRequestPayload
import com.dexstudios.dex.network.ClientEngine
import com.dexstudios.dex.network.WebSocketClientService
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.file.Files

class PhonePhotoProviderAndBackupTest {

    private val tempDir = Files.createTempDirectory("dex_photo_test")

    @After
    fun tearDown() {
        tempDir.toFile().deleteRecursively()
    }

    private fun newDataStore(name: String): DataStore<Preferences> = PreferenceDataStoreFactory.createWithPath(
        produceFile = { tempDir.resolve("$name.preferences_pb").toString().toPath() },
    )

    private class FakePhotoMediaSource(private val items: List<PhotoItemPayload>, private val bytesById: Map<String, ByteArray> = emptyMap()) : PhotoMediaSource {
        override suspend fun queryPage(album: String?, offset: Int, limit: Int): List<PhotoItemPayload> {
            val filtered = if (album.isNullOrBlank() || album.equals("all", ignoreCase = true)) {
                items
            } else {
                items.filter { it.album.equals(album, ignoreCase = true) }
            }
            return filtered.drop(offset).take(limit)
        }

        override suspend fun loadThumbnailJpeg(mediaId: String, thumbSizePx: Int): PhotoThumbEntry? {
            if (items.none { it.mediaId == mediaId }) return null
            return PhotoThumbEntry(
                mediaId = mediaId,
                width = thumbSizePx,
                height = thumbSizePx,
                mimeType = "image/jpeg",
                bytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02),
            )
        }

        override fun openOriginalStream(mediaId: String): Pair<PhotoItemPayload, InputStream>? {
            val item = items.firstOrNull { it.mediaId == mediaId } ?: return null
            val bytes = bytesById[mediaId] ?: "photo-bytes-$mediaId".encodeToByteArray()
            return item to ByteArrayInputStream(bytes)
        }
    }

    private val sampleItems = listOf(
        PhotoItemPayload(
            mediaId = "101",
            fileName = "IMG_101.jpg",
            mimeType = "image/jpeg",
            size = 1024L,
            width = 4000,
            height = 3000,
            takenAtMs = 1_770_000_000_000L,
            modifiedAtMs = 1_770_000_000_000L,
            album = "Camera",
        ),
        PhotoItemPayload(
            mediaId = "102",
            fileName = "IMG_102.jpg",
            mimeType = "image/jpeg",
            size = 2048L,
            width = 4000,
            height = 3000,
            takenAtMs = 1_770_000_100_000L,
            modifiedAtMs = 1_770_000_100_000L,
            album = "Camera",
        ),
        PhotoItemPayload(
            mediaId = "103",
            fileName = "CLIP_103.mp4",
            mimeType = "video/mp4",
            size = 4096L,
            width = 1920,
            height = 1080,
            takenAtMs = 1_770_000_200_000L,
            modifiedAtMs = 1_770_000_200_000L,
            album = "Screenshots",
            durationMs = 5000L,
        ),
    )

    @Test
    fun `PhonePhotoProvider paginates MediaStore items, rejects invalid mediaIds, and encodes thumb batch`() = runTest {
        val mockContext = mockk<Context>(relaxed = true)
        val mockWs = mockk<WebSocketClientService>(relaxed = true)
        every { mockWs.sendTrustedMessage(any()) } returns true
        val mockClient = mockk<ClientEngine>(relaxed = true)
        val provider = PhonePhotoProvider(
            context = mockContext,
            webSocketClientService = mockWs,
            clientEngine = mockClient,
            photoGalleryService = PhotoGalleryService(),
            mediaSource = FakePhotoMediaSource(sampleItems),
        )

        val page1 = provider.handlePhotosListRequest(
            senderFingerprint = "pc_fp",
            request = PhotosListRequestPayload(requestId = "req_1", album = null, cursor = null, limit = 2),
        )
        assertEquals(2, page1.items.size)
        assertEquals("2", page1.nextCursor)
        verify { mockWs.sendTrustedMessage(match { it.contains("photos-list-reply") && it.contains("IMG_101.jpg") }) }

        val batchBytes = provider.buildThumbnailBatch(
            PhotosThumbsRequestPayload(
                requestId = "thumb_1",
                mediaIds = listOf("101", "../etc/passwd", "abc", "101", "102"),
                thumbSizePx = 256,
            ),
        )
        val decoded = PhotoThumbBatchCodec.decode(batchBytes)
        assertEquals(listOf("101", "102"), decoded.map { it.mediaId })

        assertNull(provider.openOriginal("../secret"))
        assertNotNull(provider.openOriginal("101"))
    }

    @Test
    fun `PhotoBackupCoordinator enforces FeatureGate Pro and WiFi-only policies`() = runTest {
        val mockContext = mockk<Context>(relaxed = true)
        val mockWs = mockk<WebSocketClientService>(relaxed = true)
        val mockClient = mockk<ClientEngine>(relaxed = true)
        val provider = PhonePhotoProvider(
            context = mockContext,
            webSocketClientService = mockWs,
            clientEngine = mockClient,
            photoGalleryService = PhotoGalleryService(),
            mediaSource = FakePhotoMediaSource(sampleItems),
        )

        val entitlementStore = InMemoryEntitlementStore(EntitlementSnapshot(tier = EntitlementTier.FREE))
        val gate = FeatureGate(entitlementStore)
        val backupIndex = DataStorePhotoBackupIndex(DataStorePhotoBackupIndexStorage(newDataStore("backup_free")))
        val backupService = PhotoBackupService(index = backupIndex, featureGate = gate)
        backupService.updatePrefs { it.copy(enabled = true, wifiOnly = true) }

        var uploads = 0
        val coordinatorFree = PhotoBackupCoordinator(
            featureGate = gate,
            photoBackupIndex = InMemoryPhotoBackupIndex(),
            photoBackupService = backupService,
            photoProvider = provider,
            networkStateProvider = { NetworkMeteredState.UNMETERED_WIFI },
            targetFingerprintProvider = { "pc_fp" },
            originalUploader = { _, _, _, _, _, _, _ ->
                uploads++
                true
            },
        )

        val freeResult = coordinatorFree.runBackupPass()
        assertEquals(BackupBlockedReason.PRO_REQUIRED, freeResult.blockedReason)
        assertEquals(0, uploads)

        // Upgrade to Pro, test Wi-Fi only block on metered cellular
        entitlementStore.update(EntitlementSnapshot(tier = EntitlementTier.PRO))
        val coordinatorMetered = PhotoBackupCoordinator(
            featureGate = gate,
            photoBackupIndex = InMemoryPhotoBackupIndex(),
            photoBackupService = backupService,
            photoProvider = provider,
            networkStateProvider = { NetworkMeteredState.METERED_CELLULAR },
            targetFingerprintProvider = { "pc_fp" },
            originalUploader = { _, _, _, _, _, _, _ ->
                uploads++
                true
            },
        )
        val wifiBlocked = coordinatorMetered.runBackupPass()
        assertEquals(BackupBlockedReason.WIFI_REQUIRED, wifiBlocked.blockedReason)
        assertEquals(0, uploads)
    }

    @Test
    fun `PhotoBackupCoordinator honors photos-backup-ack and deduplicates non-destructively`() = runTest {
        val mockContext = mockk<Context>(relaxed = true)
        val mockWs = mockk<WebSocketClientService>(relaxed = true)
        val mockClient = mockk<ClientEngine>(relaxed = true)
        val provider = PhonePhotoProvider(
            context = mockContext,
            webSocketClientService = mockWs,
            clientEngine = mockClient,
            photoGalleryService = PhotoGalleryService(),
            mediaSource = FakePhotoMediaSource(sampleItems.take(2)),
        )

        val gate = FeatureGate(InMemoryEntitlementStore(EntitlementSnapshot(tier = EntitlementTier.PRO)))
        val serviceIndex = DataStorePhotoBackupIndex(DataStorePhotoBackupIndexStorage(newDataStore("backup_pro")))
        val backupService = PhotoBackupService(index = serviceIndex, featureGate = gate)
        backupService.updatePrefs { it.copy(enabled = true, wifiOnly = true, includeVideos = false) }

        val manifestRequestId = kotlinx.coroutines.CompletableDeferred<String>()
        backupService.outboundSender = { _, frame ->
            val match = Regex("\"requestId\":\"([^\"]+)\"").find(frame)
            match?.groupValues?.get(1)?.let { manifestRequestId.complete(it) }
            true
        }

        val localIndex = InMemoryPhotoBackupIndex()
        val uploadedIds = mutableListOf<String>()
        val coordinator = PhotoBackupCoordinator(
            featureGate = gate,
            photoBackupIndex = localIndex,
            photoBackupService = backupService,
            photoProvider = provider,
            networkStateProvider = { NetworkMeteredState.UNMETERED_WIFI },
            targetFingerprintProvider = { "pc_fp" },
            originalUploader = { _, mediaId, _, _, _, _, _ ->
                uploadedIds.add(mediaId)
                true
            },
            ackWaitTimeoutMs = 2_000L,
        )

        val deferred = async { coordinator.runBackupPass() }
        val sentId = manifestRequestId.await()
        // PC accepts 101, says 102 is already skipped on desktop
        backupService.handleInboundBackupAck(
            "pc_fp",
            PhotosBackupAckPayload(
                requestId = sentId,
                acceptedIds = listOf("101"),
                skippedIds = listOf("102"),
            ),
        )
        val res = deferred.await()

        assertNull(res.blockedReason)
        assertEquals(2, res.scanned)
        assertEquals(1, res.uploaded)
        assertEquals(1, res.skipped)
        assertEquals(listOf("101"), uploadedIds)

        val stored101: BackedUpPhotoRecord? = localIndex.findByMediaId("101")
        val stored102: BackedUpPhotoRecord? = localIndex.findByMediaId("102")
        assertNotNull(stored101)
        assertNotNull(stored102)
        assertFalse(uploadedIds.contains("102"))
    }
}
