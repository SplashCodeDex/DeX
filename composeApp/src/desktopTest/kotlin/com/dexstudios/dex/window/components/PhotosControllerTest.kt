package com.dexstudios.dex.window.components

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.dexstudios.dex.auth.AuthState
import com.dexstudios.dex.core.data.DataStoreEntitlementStorage
import com.dexstudios.dex.core.data.DataStorePhotoBackupIndexStorage
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.network.ClientEngine
import com.dexstudios.dex.core.network.DeviceConfig
import com.dexstudios.dex.core.network.DiscoveredDevice
import com.dexstudios.dex.core.network.DiscoveryEngine
import com.dexstudios.dex.core.network.RegisterDto
import com.dexstudios.dex.core.network.services.DesktopPhotoBackupFileWriter
import com.dexstudios.dex.core.network.services.PhotoBackupService
import com.dexstudios.dex.core.network.services.PhotoGalleryService
import com.dexstudios.dex.core.network.services.PhotoThumbBatchCodec
import com.dexstudios.dex.core.network.services.PhotoThumbEntry
import com.dexstudios.dex.core.network.storage.DataStoreEntitlementStore
import com.dexstudios.dex.core.network.storage.DataStorePhotoBackupIndex
import com.dexstudios.dex.core.protocol.PhotoItemPayload
import com.dexstudios.dex.core.protocol.PhotosListReplyPayload
import com.dexstudios.dex.platform.DesktopClipboardBridge
import io.ktor.client.HttpClient
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Test
import java.nio.file.Files
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotosControllerTest {
    private val tempDir = Files.createTempDirectory("dex_photos_ctrl_test")
    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() {
        AuthState.updateFingerprints(emptySet())
        bgScope.cancel()
        tempDir.toFile().deleteRecursively()
    }

    private fun newDataStore(name: String) = PreferenceDataStoreFactory.createWithPath(
        produceFile = { tempDir.resolve("$name.preferences_pb").toString().toPath() },
    )

    @Test
    fun `camera roll loading, album filters, drag staging, lightbox, and Pro auto photo backup work end-to-end`() = runTest {
        val ds = newDataStore("photos")
        val entStore = DataStoreEntitlementStore(DataStoreEntitlementStorage(ds))
        val gate = FeatureGate(entStore)

        val thumbPayload = PhotoThumbBatchCodec.encode(
            listOf(
                PhotoThumbEntry("photo-1", 256, 256, "image/jpeg", byteArrayOf(1, 2, 3)),
                PhotoThumbEntry("shot-1", 256, 256, "image/png", byteArrayOf(4, 5, 6)),
            ),
        )
        val fullImageBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 10, 20, 30, 40)

        val mockHttp = mockk<HttpClient>(relaxed = true)
        val deviceConfig = DeviceConfig(ds, bgScope)
        val discovery = DiscoveryEngine(deviceConfig, emptyList(), mockHttp)
        discovery.addDevice(
            DiscoveredDevice(
                ip = "192.168.1.44",
                info = RegisterDto(
                    alias = "Pixel 9",
                    version = "2.0",
                    deviceModel = "Pixel 9",
                    deviceType = "phone",
                    fingerprint = "phone-1",
                    port = 48424,
                    quicPort = 48423,
                    protocol = "https",
                    download = false,
                ),
            ),
        )
        AuthState.updateFingerprints(setOf("phone-1"))

        val galleryService = PhotoGalleryService(httpClient = mockHttp).apply {
            outboundSender = { _, frame ->
                val obj = Json.parseToJsonElement(frame).jsonObject
                val type = obj["type"]?.jsonPrimitive?.content
                val reqId = obj["data"]!!.jsonObject["requestId"]!!.jsonPrimitive.content
                if (type == "photos-list") {
                    handlePhotosListReply(
                        PhotosListReplyPayload(
                            requestId = reqId,
                            items = listOf(
                                PhotoItemPayload("photo-1", "IMG_001.jpg", "image/jpeg", fullImageBytes.size.toLong(), 1200, 900, 1_770_000_000_000L, 1_770_000_000_000L, album = "Camera"),
                                PhotoItemPayload("shot-1", "Screenshot_01.png", "image/png", fullImageBytes.size.toLong(), 1080, 2400, 1_770_000_050_000L, 1_770_000_050_000L, album = "Screenshots"),
                            ),
                        ),
                    )
                }
                true
            }
            quicFetcher = { _, _, path, _ ->
                when {
                    path.startsWith("/api/dex/photos/thumbs/") -> thumbPayload
                    path == "/api/dex/photos/original/photo-1" -> fullImageBytes
                    path == "/api/dex/photos/original/shot-1" -> fullImageBytes
                    else -> null
                }
            }
        }

        val backupStorage = DataStorePhotoBackupIndexStorage(ds)
        val backupRoot = tempDir.resolve("backup_root").toFile().apply { mkdirs() }
        val backupService = PhotoBackupService(
            index = DataStorePhotoBackupIndex(backupStorage),
            featureGate = gate,
        ).apply {
            fileWriter = DesktopPhotoBackupFileWriter(backupRootProvider = { backupRoot })
        }

        val copiedPngs = mutableListOf<ByteArray>()
        val clipboardBridge = DesktopClipboardBridge(
            blobDir = tempDir.resolve("blobs").toFile(),
            nativeReader = { null },
            nativeTextWriter = { false },
            nativePngWriter = {
                copiedPngs.add(it)
                true
            },
            awtReader = { null },
            awtTextWriter = { false },
            awtPngWriter = { false },
        )

        val controller = PhotosController(
            photoGalleryService = galleryService,
            photoBackupService = backupService,
            featureGate = gate,
            discoveryEngine = discovery,
            clientEngine = ClientEngine(mockHttp, null, deviceConfig),
            backupIndexStorage = backupStorage,
            clipboardBridge = clipboardBridge,
            cacheDir = tempDir.resolve("camera_cache").toFile(),
            isPeerConnectedFn = { it == "phone-1" },
        )

        // Album chips include All, Camera, Screenshots + discovered
        assertEquals(listOf("All", "Camera", "Screenshots"), controller.albumChips())

        // Load Camera Roll
        assertTrue(controller.loadCameraRoll())
        assertEquals(2, controller.photos.value.size)

        // Filter by album
        assertEquals(1, controller.filteredPhotos(album = PhotosController.ALBUM_CAMERA).size)
        assertEquals(1, controller.filteredPhotos(album = PhotosController.ALBUM_SCREENSHOTS).size)

        // Thumbnails loaded via quicFetcher -> drag staging works immediately
        val firstPhoto = controller.photos.value.first()
        val dragFile = controller.getOrStageDragFile(firstPhoto)
        assertNotNull(dragFile)
        assertTrue(dragFile.exists())

        // Lightbox loads full-res bytes & copies to clipboard
        controller.openLightbox(firstPhoto)
        assertContentEquals(fullImageBytes, controller.lightboxBytes.value)
        assertTrue(controller.copyLightboxToClipboard())
        assertEquals(1, copiedPngs.size)
        controller.closeLightbox()
        assertNull(controller.lightboxPhoto.value)

        // Auto Photo Backup gated on Free
        assertFalse(controller.isAutoBackupAllowed)
        assertFalse(controller.setBackupEnabled(true))
        assertFalse(controller.triggerBackupNow())

        // Upgrade to Pro -> Auto Photo Backup persists into YYYY/MM and updates backedUpCount
        entStore.setTier(EntitlementTier.PRO)
        assertTrue(controller.isAutoBackupAllowed)
        assertTrue(controller.setBackupEnabled(true))
        controller.setWifiOnly(true)
        controller.setIncludeVideos(false)
        controller.setBackupRootDir(backupRoot.absolutePath)
        assertEquals(backupRoot.absolutePath, controller.effectiveBackupRoot())

        assertTrue(controller.triggerBackupNow())
        assertEquals(2, controller.backedUpCount.value)
    }
}
