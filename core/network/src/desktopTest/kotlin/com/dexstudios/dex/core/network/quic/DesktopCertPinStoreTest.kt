package com.dexstudios.dex.core.network.quic

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopCertPinStoreTest {

    @Test
    fun `savePinIfAbsent enforces TOFU, normalizes IPv6 hosts, and persists across restarts`() {
        val dir = Files.createTempDirectory("dex_pin_store_test")
        try {
            val file = dir.resolve("cert_pins.json").toFile()
            val pinA = "a".repeat(64)
            val pinB = "b".repeat(64)

            val store1 = DesktopCertPinStore(file)
            assertNull(store1.getPin("192.168.1.10"))
            assertFalse(store1.savePinIfAbsent("192.168.1.10", "not-valid-hex"))
            assertFalse(store1.savePinIfAbsent("   ", pinA))

            assertTrue(store1.savePinIfAbsent("[FE80::1]", pinA.uppercase()))
            assertEquals(pinA, store1.getPin("fe80::1"))
            assertTrue(store1.savePinIfAbsent("fe80::1", pinA))
            assertFalse(store1.savePinIfAbsent("FE80::1", pinB))
            assertEquals(pinA, store1.getPin("[fe80::1]"))

            // Simulate process restart: new store instance reading the same file.
            val store2 = DesktopCertPinStore(file)
            assertEquals(pinA, store2.getPin("fe80::1"))
            assertFalse(store2.savePinIfAbsent("fe80::1", pinB))

            // clearHost drops only the targeted host and persists the removal.
            assertTrue(store2.savePinIfAbsent("192.168.1.20", pinB))
            store2.clearHost("[FE80::1]")
            val store3 = DesktopCertPinStore(file)
            assertNull(store3.getPin("fe80::1"))
            assertEquals(pinB, store3.getPin("192.168.1.20"))

            store3.clearAll()
            val store4 = DesktopCertPinStore(file)
            assertNull(store4.getPin("192.168.1.20"))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `corrupt pin file degrades safely to empty store`() {
        val dir = Files.createTempDirectory("dex_pin_corrupt_test")
        try {
            val file = dir.resolve("cert_pins.json").toFile()
            file.writeText("{not valid json", Charsets.UTF_8)

            val store = DesktopCertPinStore(file)
            assertNull(store.getPin("127.0.0.1"))
            val pin = "c".repeat(64)
            assertTrue(store.savePinIfAbsent("127.0.0.1", pin))
            assertEquals(pin, DesktopCertPinStore(file).getPin("127.0.0.1"))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
