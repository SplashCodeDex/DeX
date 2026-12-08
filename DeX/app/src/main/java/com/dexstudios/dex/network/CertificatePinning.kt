package com.dexstudios.dex.network

import android.annotation.SuppressLint
import android.content.Context
import com.dexstudios.dex.core.network.quic.NativeQuicBridge
import timber.log.Timber
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedTrustManager

/**
 * Trust-on-first-use (TOFU) certificate pinning for the self-signed certificates
 * the PC and peer phones present (LocalSend-style ephemeral TLS).
 *
 * Shared as the single pin store across OkHttp HTTPS/WebSocket, Ktor CIO HTTPS,
 * and the Rust HTTP/3 (QUIC) `dex_quic` engine.
 *
 * Extends [X509ExtendedTrustManager] (API 24+, app `minSdk = 33`) so OkHttp and raw
 * [SSLSocket]/[SSLEngine] handshakes supply the exact per-connection remote host
 * directly to [checkServerTrusted], preventing cross-PC pin collisions on the shared
 * `CN=DeX` self-signed subject DN.
 *
 * The pin is the SHA-256 of the leaf certificate's DER encoding (lowercase 64-char hex),
 * persisted in SharedPreferences keyed by normalized host so it survives process restarts.
 * [clearHost] and [clear] drop stored pins from both SharedPreferences and the native
 * Rust QUIC pin cache so the next connection re-pins (e.g. after re-pairing a reset PC).
 */
@SuppressLint("CustomX509TrustManager")
class PinnedTrustManager(context: Context) : X509ExtendedTrustManager() {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Fallback host set by call sites that invoke the 2-arg X509TrustManager overload (e.g. Ktor CIO). */
    @Volatile
    private var expectedHost: String? = null

    fun setExpectedHost(host: String?) {
        expectedHost = host
    }

    /**
     * OkHttp hostname verifier: confirm the leaf matches the pin for [host].
     * The self-signed cert's CN won't match the LAN IP, so instead of CN matching we
     * delegate the trust decision to the TOFU pin check keyed strictly by [host].
     */
    fun verifyHostname(host: String, session: SSLSession): Boolean {
        val leaf = runCatching { session.peerCertificates.firstOrNull() as? X509Certificate }
            .getOrNull() ?: return false
        return runCatching { verifyChainForHost(arrayOf(leaf), host) }.isSuccess
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        // Client certificates are not used by this app.
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {
        // Client certificates are not used by this app.
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) {
        // Client certificates are not used by this app.
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        verifyChainForHost(chain, expectedHost)
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {
        val socketHost = (socket as? SSLSocket)?.handshakeSession?.peerHost?.takeIf { it.isNotBlank() }
            ?: socket?.inetAddress?.hostAddress?.takeIf { it.isNotBlank() }
            ?: expectedHost
        verifyChainForHost(chain, socketHost)
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) {
        val engineHost = engine?.peerHost?.takeIf { it.isNotBlank() }
            ?: engine?.handshakeSession?.peerHost?.takeIf { it.isNotBlank() }
            ?: expectedHost
        verifyChainForHost(chain, engineHost)
    }

    private fun verifyChainForHost(chain: Array<out X509Certificate>?, peerHost: String?) {
        if (chain.isNullOrEmpty()) throw CertificateException("Empty certificate chain")
        val leaf = chain[0]
        val pin = sha256Hex(leaf.encoded)

        // Prefer the per-connection peer host; fall back to the cert CN only when no host is available.
        val rawHost = peerHost?.takeIf { it.isNotBlank() } ?: leaf.subjectX500Principal?.name ?: "unknown"
        val host = normalizeHost(rawHost)
        val key = "$KEY_PREFIX$host"

        synchronized(PIN_LOCK) {
            val stored = prefs.getString(key, null) ?: prefs.getString("$KEY_PREFIX$rawHost", null)

            when {
                stored == null -> {
                    // First use: pin it
                    prefs.edit().putString(key, pin).apply()
                    Timber.i("TLS: pinned certificate for %s (%s…)", host, pin.take(12))
                }
                stored.equals(pin, ignoreCase = true) -> {
                    // Matches the pinned cert — trusted
                }
                else -> {
                    Timber.w(
                        "TLS: certificate for %s CHANGED (pinned %s…, got %s…)",
                        host,
                        stored.take(12),
                        pin.take(12),
                    )
                    throw CertificateException(
                        "Certificate for $host changed. The device may have been reset, " +
                            "or someone on the network is intercepting the connection. " +
                            "Re-pair the device to trust the new certificate.",
                    )
                }
            }
        }
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    /** Returns the stored lowercase 64-char SHA-256 hex pin for [host], or `null` if unpinned. */
    fun getPin(host: String): String? {
        val norm = normalizeHost(host)
        synchronized(PIN_LOCK) {
            return (prefs.getString("$KEY_PREFIX$norm", null) ?: prefs.getString("$KEY_PREFIX$host", null))
                ?.trim()
                ?.lowercase()
                ?.takeIf { isValidSha256Hex(it) }
        }
    }

    /**
     * Atomically records a TOFU pin learned over Rust QUIC if no pin exists for [host] yet.
     *
     * Returns `true` if the pin was newly stored or already matched [sha256Hex]; returns `false`
     * if [sha256Hex] is invalid or a DIFFERENT pin is already stored for [host] (MITM / conflict).
     */
    fun savePinIfAbsent(host: String, sha256Hex: String): Boolean {
        val normalizedPin = sha256Hex.trim().lowercase()
        if (!isValidSha256Hex(normalizedPin)) return false
        val normHost = normalizeHost(host)
        val key = "$KEY_PREFIX$normHost"
        synchronized(PIN_LOCK) {
            val existing = prefs.getString(key, null) ?: prefs.getString("$KEY_PREFIX$host", null)
            return when {
                existing == null -> {
                    prefs.edit().putString(key, normalizedPin).apply()
                    Timber.i("TLS/QUIC: pinned certificate for %s (%s…)", normHost, normalizedPin.take(12))
                    true
                }
                existing.equals(normalizedPin, ignoreCase = true) -> true
                else -> {
                    Timber.w(
                        "TLS/QUIC: pin conflict for %s (stored %s…, observed %s…)",
                        normHost,
                        existing.take(12),
                        normalizedPin.take(12),
                    )
                    false
                }
            }
        }
    }

    /** Drops the stored pin for a single [host] from both SharedPreferences and Rust QUIC. */
    fun clearHost(host: String) {
        val normHost = normalizeHost(host)
        synchronized(PIN_LOCK) {
            prefs.edit()
                .remove("$KEY_PREFIX$normHost")
                .remove("$KEY_PREFIX$host")
                .apply()
        }
        NativeQuicBridge.clearHostPinIfLoaded(normHost)
        Timber.i("TLS: cleared pinned certificate for %s", normHost)
    }

    /** Drop every stored pin so the next connection re-pins (trust-on-first-use again). */
    fun clear() {
        synchronized(PIN_LOCK) {
            prefs.edit().also { editor ->
                prefs.all.keys.filter { it.startsWith(KEY_PREFIX) }.forEach { editor.remove(it) }
                editor.apply()
            }
        }
        NativeQuicBridge.clearAllPinsIfLoaded()
        Timber.i("TLS: cleared all pinned certificates")
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val PREFS = "dex_cert_pins"
        private const val KEY_PREFIX = "pin_"
        private val PIN_LOCK = Any()

        internal fun normalizeHost(host: String): String =
            host.trim().removePrefix("[").removeSuffix("]").lowercase()

        internal fun isValidSha256Hex(hex: String): Boolean =
            hex.length == 64 && hex.all { it in '0'..'9' || it in 'a'..'f' }
    }
}
