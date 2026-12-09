package com.dexstudios.dex.core.network.quic

import com.dexstudios.dex.core.network.ClientEngine
import com.dexstudios.dex.core.network.security.CertificateGenerator
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.channels.Channels
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * End-to-end JNI integration test exercising [RustQuicClient] + [RustQuicServer]
 * through [ClientEngine] over real HTTP/3 (QUIC) sockets when `dex_quic` is built.
 */
class RustQuicIntegrationTest {

    @Test
    fun `native HTTP3 upload, download, cert pinning, and Plan 021 loopback protection work across JNI`() = runBlocking {
        if (!NativeQuicBridge.isAvailable()) {
            // Native library not built in this environment — graceful fallback verified.
            val client = RustQuicClient()
            assertFalse(client.available())
            return@runBlocking
        }

        NativeQuicBridge.nativeClearAllPins()

        val uploaded = AtomicReference<ByteArray>(ByteArray(0))
        val downloadPayload = ByteArray(512 * 1024) { idx -> ((idx * 37 + 9) and 0xFF).toByte() }

        val upstream = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        upstream.createContext("/api/localsend/v2/upload") { exchange ->
            val bytes = exchange.requestBody.readAllBytes()
            uploaded.set(bytes)
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.close()
        }
        upstream.createContext("/download/test-file") { exchange ->
            exchange.responseHeaders.add("Content-Type", "application/octet-stream")
            exchange.sendResponseHeaders(200, downloadPayload.size.toLong())
            exchange.responseBody.use { it.write(downloadPayload) }
        }
        upstream.createContext("/local/settings/secret") { exchange ->
            val msg = "secret".toByteArray()
            exchange.sendResponseHeaders(200, msg.size.toLong())
            exchange.responseBody.use { it.write(msg) }
        }
        upstream.start()

        val ks = CertificateGenerator.getOrCreateKeyStore()
        val expectedPin = MessageDigest.getInstance("SHA-256")
            .digest(ks.getCertificate("dex").encoded)
            .joinToString("") { "%02x".format(it) }
        val quicPort = RustQuicServer.start(
            bindHost = "127.0.0.1",
            port = 0,
            keyStore = ks,
            keyAlias = "dex",
            keyPassword = CertificateGenerator.getPassword().toCharArray(),
            upstreamBaseUrl = "http://127.0.0.1:${upstream.address.port}",
        )
        assertTrue(quicPort > 0, "RustQuicServer should bind an ephemeral UDP port")

        val tempPinDir = java.nio.file.Files.createTempDirectory("dex_quic_pin_integration")
        val pinFile = tempPinDir.resolve("cert_pins.json").toFile()

        try {
            val mockHttp = HttpClient(MockEngine { respondOk() })
            val pinStore1 = DesktopCertPinStore(pinFile)
            val quicClient = RustQuicClient(pinStore1)
            val engine = ClientEngine(client = mockHttp, quicClient = quicClient)
            assertTrue(engine.quicAvailable())

            // 1. Streaming upload over HTTP/3 + TOFU pin recording to RAM and disk
            val sendPayload = ByteArray(384 * 1024) { idx -> ((idx * 13 + 3) and 0xFF).toByte() }
            var uploadProgress = 0L
            val uploadOutcome = engine.uploadFileQuic(
                ip = "127.0.0.1",
                port = quicPort,
                sessionId = "sess-1",
                fileId = "file-1",
                fileName = "demo.bin",
                token = "tok-1",
                stream = ByteArrayInputStream(sendPayload),
                fileSize = sendPayload.size.toLong(),
                onProgress = { uploadProgress = it },
            )
            assertTrue(uploadOutcome.ok, "QUIC upload failed with status ${uploadOutcome.httpStatus}")
            assertEquals(200, uploadOutcome.httpStatus)
            assertEquals("h3", engine.lastUploadProtocol())
            assertEquals(sendPayload.size.toLong(), uploadProgress)
            assertContentEquals(sendPayload, uploaded.get())
            assertEquals(expectedPin, NativeQuicBridge.nativeGetHostPin("127.0.0.1"))
            assertEquals(expectedPin, pinStore1.getPin("127.0.0.1"))

            // 2. Simulate process restart: wipe Rust RAM pins and reload from disk store
            NativeQuicBridge.nativeClearAllPins()
            val pinStore2 = DesktopCertPinStore(pinFile)
            assertEquals(expectedPin, pinStore2.getPin("127.0.0.1"))
            val engine2 = ClientEngine(client = mockHttp, quicClient = RustQuicClient(pinStore2))

            // Streaming download over HTTP/3 using reloaded disk pin
            val out = ByteArrayOutputStream()
            var downloadProgress = 0L
            val downloadOutcome = engine2.downloadFileQuic(
                ip = "127.0.0.1",
                port = quicPort,
                fileId = "test-file",
                token = "tok-1",
                output = Channels.newChannel(out),
                onProgress = { downloadProgress = it },
            )
            assertTrue(downloadOutcome.ok, "QUIC download failed with status ${downloadOutcome.httpStatus}")
            assertEquals(200, downloadOutcome.httpStatus)
            assertEquals("h3", downloadOutcome.protocol)
            assertEquals(downloadPayload.size.toLong(), downloadProgress)
            assertContentEquals(downloadPayload, out.toByteArray())
            assertEquals(expectedPin, NativeQuicBridge.nativeGetHostPin("127.0.0.1"))

            // 3. Plan 021 loopback protection: `/local/*` must be blocked with 403 over QUIC
            val blocked = NativeQuicBridge.nativeOpenDownload("127.0.0.1", quicPort, "/local/settings/secret")
            assertEquals(0L, blocked[0])
            assertEquals(403L, blocked[1])

            // 4. Cryptographic pin mismatch MUST reject both upload and download with ERR_CERT_PIN_MISMATCH (-2)
            pinStore2.clearHost("127.0.0.1")
            assertTrue(pinStore2.savePinIfAbsent("127.0.0.1", "0".repeat(64)))
            NativeQuicBridge.nativeClearAllPins()
            val mismatchEngine = ClientEngine(client = mockHttp, quicClient = RustQuicClient(DesktopCertPinStore(pinFile)))
            val rejectedUpload = mismatchEngine.uploadFileQuic(
                ip = "127.0.0.1",
                port = quicPort,
                sessionId = "sess-2",
                fileId = "file-2",
                fileName = "blocked.bin",
                token = "tok-2",
                stream = ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)),
                fileSize = 4L,
            )
            assertFalse(rejectedUpload.ok)
            assertEquals(NativeQuicBridge.ERR_CERT_PIN_MISMATCH, rejectedUpload.httpStatus)

            val rejectedDownload = mismatchEngine.downloadFileQuic(
                ip = "127.0.0.1",
                port = quicPort,
                fileId = "test-file",
                token = "tok-1",
                output = Channels.newChannel(ByteArrayOutputStream()),
            )
            assertFalse(rejectedDownload.ok)
            assertEquals(NativeQuicBridge.ERR_CERT_PIN_MISMATCH, rejectedDownload.httpStatus)
        } finally {
            NativeQuicBridge.nativeClearAllPins()
            RustQuicServer.stop()
            upstream.stop(0)
            tempPinDir.toFile().deleteRecursively()
        }
    }
}
