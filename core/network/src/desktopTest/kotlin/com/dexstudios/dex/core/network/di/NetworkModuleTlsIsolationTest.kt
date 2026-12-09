package com.dexstudios.dex.core.network.di

import com.dexstudios.dex.core.network.security.CertificateGenerator
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.runBlocking
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import java.net.InetSocketAddress
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NetworkModuleTlsIsolationTest {

    @Test
    fun `default and WAN HttpClients reject self-signed peer cert while PEER_LAN accepts it`() {
        val ks = CertificateGenerator.getOrCreateKeyStore()
        val pwd = CertificateGenerator.getPassword().toCharArray()
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(ks, pwd)
        }
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, null, SecureRandom())
        }
        val server = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            httpsConfigurator = HttpsConfigurator(sslContext)
            createContext("/ping") { exchange ->
                val bytes = "ok".toByteArray()
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            start()
        }

        runCatching { stopKoin() }
        val koinApp = startKoin {
            modules(commonNetworkModule)
        }
        try {
            val koin = koinApp.koin
            val defaultClient = koin.get<HttpClient>()
            val wanClient = koin.get<HttpClient>(HttpClientQualifiers.WAN)
            val peerLanClient = koin.get<HttpClient>(HttpClientQualifiers.PEER_LAN)

            assertSame(wanClient, defaultClient, "unqualified HttpClient must alias strict WAN client")

            val url = "https://127.0.0.1:${server.address.port}/ping"

            val defaultErr = assertFailsWith<Exception> {
                runBlocking { defaultClient.get(url) }
            }
            assertTrue(hasTlsCause(defaultErr), "expected TLS rejection for default client, got $defaultErr")

            val wanErr = assertFailsWith<Exception> {
                runBlocking { wanClient.get(url) }
            }
            assertTrue(hasTlsCause(wanErr), "expected TLS rejection for WAN client, got $wanErr")

            val lanBody = runBlocking { peerLanClient.get(url).bodyAsText() }
            assertEquals("ok", lanBody)
        } finally {
            runCatching { stopKoin() }
            server.stop(0)
        }
    }

    private fun hasTlsCause(t: Throwable): Boolean {
        var cur: Throwable? = t
        while (cur != null) {
            if (cur is GeneralSecurityException || cur is SSLException) return true
            cur = cur.cause
        }
        return false
    }
}
