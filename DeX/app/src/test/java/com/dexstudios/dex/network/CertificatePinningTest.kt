package com.dexstudios.dex.network

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.security.auth.x500.X500Principal

/**
 * TOFU pinning: the first cert for a host is trusted and stored; the same cert is
 * trusted on later connections; a *different* cert for the same host is rejected.
 */
class CertificatePinningTest {

    /** In-memory SharedPreferences stand-in so the pins persist across manager calls. */
    private fun fakePrefs(): SharedPreferences {
        val store = mutableMapOf<String, Any?>()
        val editor = mockk<SharedPreferences.Editor>()
        every { editor.putString(any(), any()) } answers {
            store[firstArg()] = secondArg<String?>(); editor
        }
        every { editor.remove(any()) } answers { store.remove(firstArg<String>()); editor }
        every { editor.apply() } returns Unit

        val prefs = mockk<SharedPreferences>()
        every { prefs.getString(any(), any()) } answers {
            store[firstArg()] as? String ?: secondArg()
        }
        every { prefs.edit() } returns editor
        every { prefs.all } answers { store.toMap() }
        return prefs
    }

    private fun manager(prefs: SharedPreferences): PinnedTrustManager {
        val context = mockk<Context>()
        val appContext = mockk<Context>()
        every { context.applicationContext } returns appContext
        every { appContext.getSharedPreferences(any(), any()) } returns prefs
        return PinnedTrustManager(context)
    }

    /** A fake X509 cert whose DER encoding is the given bytes (drives the SHA-256 pin). */
    private fun cert(derBytes: ByteArray, cn: String = "CN=test-device"): X509Certificate {
        val cert = mockk<X509Certificate>()
        every { cert.encoded } returns derBytes
        every { cert.subjectX500Principal } returns X500Principal(cn)
        return cert
    }

    @Test
    fun `first certificate is pinned and trusted`() {
        val mgr = manager(fakePrefs())
        mgr.setExpectedHost("192.168.1.10")
        // Should not throw
        mgr.checkServerTrusted(arrayOf(cert(byteArrayOf(1, 2, 3))), "TLS")
    }

    @Test
    fun `same certificate on reconnect is trusted`() {
        val prefs = fakePrefs()
        val mgr = manager(prefs)
        mgr.setExpectedHost("192.168.1.10")
        val leaf = cert(byteArrayOf(9, 9, 9))
        mgr.checkServerTrusted(arrayOf(leaf), "TLS")  // first use — pins
        mgr.checkServerTrusted(arrayOf(leaf), "TLS")  // reconnect — same pin, OK
    }

    @Test
    fun `changed certificate for same host is rejected`() {
        val prefs = fakePrefs()
        val mgr = manager(prefs)
        mgr.setExpectedHost("192.168.1.10")
        mgr.checkServerTrusted(arrayOf(cert(byteArrayOf(1, 1, 1))), "TLS")  // pin cert A

        try {
            mgr.checkServerTrusted(arrayOf(cert(byteArrayOf(2, 2, 2))), "TLS")  // cert B
            fail("Expected CertificateException for a changed certificate")
        } catch (e: CertificateException) {
            assertTrue(e.message!!.contains("changed"))
        }
    }

    @Test
    fun `empty chain is rejected`() {
        val mgr = manager(fakePrefs())
        try {
            mgr.checkServerTrusted(emptyArray(), "TLS")
            fail("Expected CertificateException for empty chain")
        } catch (e: CertificateException) {
            assertEquals("Empty certificate chain", e.message)
        }
    }

    @Test
    fun `clear drops pins so next connection re-pins`() {
        val prefs = fakePrefs()
        val mgr = manager(prefs)
        mgr.setExpectedHost("192.168.1.10")
        mgr.checkServerTrusted(arrayOf(cert(byteArrayOf(5, 5, 5))), "TLS")  // pin cert A

        mgr.clear()  // user reset the PC — drop pins

        // A new cert must now be accepted (first use again) rather than rejected
        mgr.checkServerTrusted(arrayOf(cert(byteArrayOf(6, 6, 6))), "TLS")
    }

    @Test
    fun `savePinIfAbsent enforces TOFU and rejects conflicting pins for Rust QUIC`() {
        val mgr = manager(fakePrefs())
        val pinA = "a".repeat(64)
        val pinB = "b".repeat(64)

        assertNull(mgr.getPin("192.168.1.20"))
        assertFalse(mgr.savePinIfAbsent("192.168.1.20", "not-a-valid-sha256"))
        assertTrue(mgr.savePinIfAbsent("192.168.1.20", pinA.uppercase()))
        assertEquals(pinA, mgr.getPin("192.168.1.20"))

        // Idempotent when identical
        assertTrue(mgr.savePinIfAbsent("192.168.1.20", pinA))
        // Conflicting pin MUST fail and preserve the original pin
        assertFalse(mgr.savePinIfAbsent("192.168.1.20", pinB))
        assertEquals(pinA, mgr.getPin("192.168.1.20"))
    }

    @Test
    fun `clearHost removes only target host pin`() {
        val mgr = manager(fakePrefs())
        val pinA = "a".repeat(64)
        val pinB = "b".repeat(64)
        assertTrue(mgr.savePinIfAbsent("192.168.1.10", pinA))
        assertTrue(mgr.savePinIfAbsent("192.168.1.11", pinB))

        mgr.clearHost("192.168.1.10")
        assertNull(mgr.getPin("192.168.1.10"))
        assertEquals(pinB, mgr.getPin("192.168.1.11"))
    }

    @Test
    fun `extended trust manager isolates two PCs sharing identical CN=DeX subject`() {
        val mgr = manager(fakePrefs())
        val enginePc1 = mockk<javax.net.ssl.SSLEngine>(relaxed = true)
        val enginePc2 = mockk<javax.net.ssl.SSLEngine>(relaxed = true)
        every { enginePc1.peerHost } returns "192.168.1.10"
        every { enginePc2.peerHost } returns "192.168.1.20"

        val certPc1 = cert(byteArrayOf(10, 20, 30), cn = "CN=DeX")
        val certPc2 = cert(byteArrayOf(40, 50, 60), cn = "CN=DeX")

        // Both PCs share CN=DeX, yet neither collides because X509ExtendedTrustManager keys by peerHost.
        mgr.checkServerTrusted(arrayOf(certPc1), "ECDHE_RSA", enginePc1)
        mgr.checkServerTrusted(arrayOf(certPc2), "ECDHE_RSA", enginePc2)

        // Swapping certPc2 onto PC1 MUST still fail.
        try {
            mgr.checkServerTrusted(arrayOf(certPc2), "ECDHE_RSA", enginePc1)
            fail("Expected CertificateException when PC1 presents PC2's certificate")
        } catch (e: CertificateException) {
            assertTrue(e.message!!.contains("changed"))
        }
    }
}
