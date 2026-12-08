package com.dexstudios.dex.core.network.quic

import co.touchlab.kermit.Logger
import java.security.KeyStore
import java.security.PrivateKey
import java.util.concurrent.atomic.AtomicLong

/**
 * Lifecycle wrapper for the embedded Rust HTTP/3 (QUIC) server (`DeXPorts.QUIC = 48423`).
 *
 * Uses the exact TLS certificate and private key from `CertificateGenerator` and forwards
 * only the LAN-safe transfer allowlist (`/api/localsend/v2/*`, `/download/*`) to the
 * desktop's loopback Ktor listener (`127.0.0.1:28425`).
 */
object RustQuicServer {
    private const val TAG = "RustQuicServer"

    private val handle = AtomicLong(0L)

    @Volatile
    var boundPort: Int = 0
        private set

    val isRunning: Boolean
        get() = handle.get() > 0L

    /**
     * Starts the HTTP/3 QUIC listener using credentials from [keyStore].
     * Returns the bound UDP port (> 0) or 0 if native QUIC is unavailable or failed to bind.
     */
    fun start(
        bindHost: String,
        port: Int,
        keyStore: KeyStore,
        keyAlias: String,
        keyPassword: CharArray,
        upstreamBaseUrl: String,
    ): Int {
        if (!NativeQuicBridge.isAvailable()) return 0
        if (isRunning) return boundPort

        val chain = keyStore.getCertificateChain(keyAlias)
            ?.map { it.encoded }
            ?.toTypedArray()
            ?: return 0
        val privateKey = keyStore.getKey(keyAlias, keyPassword) as? PrivateKey ?: return 0
        val keyDer = privateKey.encoded ?: return 0

        return startRaw(bindHost, port, chain, keyDer, upstreamBaseUrl)
    }

    /** Direct DER entry point (also used by contract tests with ephemeral certificates). */
    fun startRaw(
        bindHost: String,
        port: Int,
        certChainDer: Array<ByteArray>,
        privateKeyPkcs8Der: ByteArray,
        upstreamBaseUrl: String,
    ): Int {
        if (!NativeQuicBridge.isAvailable()) return 0
        if (isRunning) return boundPort

        val res = NativeQuicBridge.nativeStartServer(
            bindHost = bindHost,
            port = port,
            certChain = certChainDer,
            privateKeyPkcs8Der = privateKeyPkcs8Der,
            upstreamBaseUrl = upstreamBaseUrl,
        )
        if (res.size < 2 || res[0] <= 0L) {
            Logger.w("[$TAG] Failed to start Rust HTTP/3 QUIC server on $bindHost:$port")
            return 0
        }
        handle.set(res[0])
        boundPort = res[1].toInt()
        Logger.i("[$TAG] Rust HTTP/3 QUIC server listening on UDP $bindHost:$boundPort -> $upstreamBaseUrl")
        return boundPort
    }

    fun stop() {
        val h = handle.getAndSet(0L)
        boundPort = 0
        if (h > 0L) {
            NativeQuicBridge.nativeStopServer(h)
        }
    }
}
