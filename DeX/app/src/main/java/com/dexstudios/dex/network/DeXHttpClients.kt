package com.dexstudios.dex.network

import okhttp3.OkHttpClient
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext

/**
 * Centralized OkHttpClient factory (Plan 045) with explicit named profiles reproducing each
 * call site's exact timeout, redirect, and TLS/pinning configuration.
 */
object DeXHttpClients {
    /** Plain-HTTP fallback client for the PC's dedicated LAN pull port (no TLS on 48426). */
    fun plainPull(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    /** System-CA TLS client for the public WAN relay data plane (content is independently E2EE). */
    fun wanRelay(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    /** TOFU certificate-pinned WebSocket client for LAN/WAN PC control channels. */
    fun pinnedWebSocket(pinnedTrustManager: PinnedTrustManager): OkHttpClient {
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(pinnedTrustManager), SecureRandom())
        }
        return OkHttpClient.Builder()
            .pingInterval(30, TimeUnit.SECONDS)
            .sslSocketFactory(sslContext.socketFactory, pinnedTrustManager)
            .hostnameVerifier { host, session -> pinnedTrustManager.verifyHostname(host, session) }
            .build()
    }
}
