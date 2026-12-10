package com.dexstudios.dex.core.data

import com.dexstudios.dex.platform.macos.NativeMacBridge
import com.dexstudios.dex.platform.windows.NativeWinBridge
import org.junit.Test
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NativeBridgeBindingsTest {

    @Test
    fun `rotating BLE beacon matches exact cross-platform golden vector from Rust and Swift`() {
        val secret = "dex-paired-session-shared-secret-32b!".encodeToByteArray()
        val uuid = RotatingBleBeacon.deriveServiceUuid(secret, epochSeconds = 1_770_000_000L, windowSeconds = 900L)
        assertEquals("5fff015e-d9b8-46fd-a060-f6a012459b5c", uuid)

        // Verifies current bucket and +/-1 bucket skew, rejects distant buckets and wrong secret
        assertTrue(RotatingBleBeacon.verifyServiceUuid(secret, uuid, nowSeconds = 1_770_000_000L, windowSeconds = 900L, skewBuckets = 1L))
        assertTrue(RotatingBleBeacon.verifyServiceUuid(secret, uuid, nowSeconds = 1_770_000_900L, windowSeconds = 900L, skewBuckets = 1L))
        assertFalse(RotatingBleBeacon.verifyServiceUuid(secret, uuid, nowSeconds = 1_770_002_700L, windowSeconds = 900L, skewBuckets = 1L))
        assertFalse(RotatingBleBeacon.verifyServiceUuid("wrong-secret".encodeToByteArray(), uuid, nowSeconds = 1_770_000_000L))
    }

    @Test
    fun `hashBytesHex and hashFileHex produce consistent 64-char lowercase hex digests`() {
        val data = "dex-photo-backup-test-payload".encodeToByteArray()
        val memHash = NativeBridgeBindings.hashBytesHex(data)
        assertEquals(64, memHash.length)
        assertTrue(memHash.all { it in '0'..'9' || it in 'a'..'f' })

        val tmpFile = Files.createTempFile("dex_hash_test", ".bin").toFile()
        try {
            tmpFile.writeBytes(data)
            val fileHash = NativeBridgeBindings.hashFileHex(tmpFile.absolutePath)
            assertEquals(memHash, fileHash)
        } finally {
            tmpFile.delete()
        }

        assertNull(NativeBridgeBindings.hashFileHex("/nonexistent/path/dex_missing_file.bin"))
    }

    @Test
    fun `native bridge facades degrade safely on Linux CI without crashing`() {
        val os = System.getProperty("os.name", "").lowercase()
        if (!os.contains("win")) {
            assertFalse(NativeWinBridge.isAvailable())
            assertFalse(NativeBridgeBindings.isWinBridgeAvailable)
        }
        if (!os.contains("mac") && !os.contains("darwin")) {
            assertFalse(NativeMacBridge.isAvailable())
            assertFalse(NativeBridgeBindings.isMacBridgeAvailable)
        }

        // Host battery query never throws regardless of native bridge presence
        val battery = NativeBridgeBindings.queryHostBattery()
        assertNotNull(battery)

        // BLE start/stop work gracefully even without OS BLE bridge
        val secret = "test-secret".encodeToByteArray()
        val activeUuid = NativeBridgeBindings.startBleBeacon(secret, epochSeconds = 1_770_000_000L)
        assertNotNull(activeUuid)
        assertEquals(36, activeUuid.length)
        assertTrue(NativeBridgeBindings.stopBleBeacon())
    }
}
