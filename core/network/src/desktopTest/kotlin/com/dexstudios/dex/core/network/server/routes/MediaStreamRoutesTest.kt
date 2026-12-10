package com.dexstudios.dex.core.network.server.routes

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.dexstudios.dex.auth.AuthState
import com.dexstudios.dex.core.network.DeviceConfig
import com.dexstudios.dex.core.network.quic.NativeQuicBridge
import com.dexstudios.dex.core.network.quic.RustQuicServer
import com.dexstudios.dex.core.network.security.CertificateGenerator
import com.dexstudios.dex.core.network.server.MediaStreamRegistry
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MediaStreamRoutesTest {

    private val tempDir = Files.createTempDirectory("dex_media_stream_routes_test")
    private lateinit var scope: CoroutineScope
    private lateinit var deviceConfig: DeviceConfig
    private val validBearer = "paired-media-token-0123456789abcdef"

    @Before
    fun setUp() {
        runCatching { stopKoin() }
        AuthState.updateFingerprints(emptySet())
        AuthState.updateTokens(emptyMap())
        scope = CoroutineScope(Dispatchers.IO)
        val ds = PreferenceDataStoreFactory.createWithPath(
            produceFile = { tempDir.resolve("device_config.preferences_pb").toString().toPath() },
        )
        deviceConfig = DeviceConfig(ds, scope)
        startKoin { modules(module { single { deviceConfig } }) }
        AuthState.updateTokens(mapOf("phone-fp-1" to validBearer))
    }

    @After
    fun tearDown() {
        AuthState.updateFingerprints(emptySet())
        AuthState.updateTokens(emptyMap())
        runCatching { stopKoin() }
        runBlocking { deviceConfig.flushPersistedWrites() }
        scope.coroutineContext.cancelChildren()
        tempDir.toFile().deleteRecursively()
    }

    @Test
    fun `media stream route enforces Bearer auth, serves full and byte-range 206 responses, and rejects invalid ranges`() = testApplication {
        val sampleBytes = ByteArray(100) { idx -> (idx + 1).toByte() }
        val mediaFile = tempDir.resolve("clip.mp4").toFile().apply { writeBytes(sampleBytes) }
        val registry = MediaStreamRegistry(allowedRoots = listOf(tempDir))
        val path = assertNotNull(registry.registerFile("sess-1", mediaFile.absolutePath, "video/mp4", validBearer))

        application {
            routing {
                mediaStreamRoutes(registry)
            }
        }

        // 1. Missing and wrong bearer -> 401 with WWW-Authenticate: Bearer
        val noAuthGet = client.get(path)
        assertEquals(HttpStatusCode.Unauthorized, noAuthGet.status)
        assertEquals("Bearer", noAuthGet.headers[HttpHeaders.WWWAuthenticate])

        val badAuthHead = client.head(path) {
            header(HttpHeaders.Authorization, "Bearer wrong-token-000000000000")
        }
        assertEquals(HttpStatusCode.Unauthorized, badAuthHead.status)

        // 2. Unknown / malformed token -> 404
        val unknownResp = client.get("/api/dex/media/stream/nonexistent_token_1234567890") {
            header(HttpHeaders.Authorization, "Bearer $validBearer")
        }
        assertEquals(HttpStatusCode.NotFound, unknownResp.status)

        // 3. HEAD returns metadata with Accept-Ranges: bytes
        val headResp = client.head(path) {
            header(HttpHeaders.Authorization, "Bearer $validBearer")
        }
        assertEquals(HttpStatusCode.OK, headResp.status)
        assertEquals("bytes", headResp.headers[HttpHeaders.AcceptRanges])
        assertEquals("100", headResp.headers[HttpHeaders.ContentLength])

        // 4. Full GET -> 200 OK + full content
        val fullResp = client.get(path) {
            header(HttpHeaders.Authorization, "Bearer $validBearer")
        }
        assertEquals(HttpStatusCode.OK, fullResp.status)
        assertContentEquals(sampleBytes, fullResp.readRawBytes())

        // 5. Explicit byte range -> 206 Partial Content
        val rangeResp = client.get(path) {
            header(HttpHeaders.Authorization, "Bearer $validBearer")
            header(HttpHeaders.Range, "bytes=10-25")
        }
        assertEquals(HttpStatusCode.PartialContent, rangeResp.status)
        assertEquals("bytes 10-25/100", rangeResp.headers[HttpHeaders.ContentRange])
        assertContentEquals(sampleBytes.copyOfRange(10, 26), rangeResp.readRawBytes())

        // 6. Open-ended range -> 206 Partial Content
        val openResp = client.get(path) {
            header(HttpHeaders.Authorization, "Bearer $validBearer")
            header(HttpHeaders.Range, "bytes=90-")
        }
        assertEquals(HttpStatusCode.PartialContent, openResp.status)
        assertEquals("bytes 90-99/100", openResp.headers[HttpHeaders.ContentRange])
        assertContentEquals(sampleBytes.copyOfRange(90, 100), openResp.readRawBytes())

        // 7. Suffix range -> 206 Partial Content
        val suffixResp = client.get(path) {
            header(HttpHeaders.Authorization, "Bearer $validBearer")
            header(HttpHeaders.Range, "bytes=-12")
        }
        assertEquals(HttpStatusCode.PartialContent, suffixResp.status)
        assertEquals("bytes 88-99/100", suffixResp.headers[HttpHeaders.ContentRange])
        assertContentEquals(sampleBytes.copyOfRange(88, 100), suffixResp.readRawBytes())

        // 8. Unsatisfiable range -> 416
        val oobResp = client.get(path) {
            header(HttpHeaders.Authorization, "Bearer $validBearer")
            header(HttpHeaders.Range, "bytes=500-600")
        }
        assertEquals(HttpStatusCode.RequestedRangeNotSatisfiable, oobResp.status)
        assertEquals("bytes */100", oobResp.headers[HttpHeaders.ContentRange])

        // 9. Multi-range / malformed -> 400
        val multiResp = client.get(path) {
            header(HttpHeaders.Authorization, "Bearer $validBearer")
            header(HttpHeaders.Range, "bytes=0-5, 10-15")
        }
        assertEquals(HttpStatusCode.BadRequest, multiResp.status)

        // 10. Unregister immediately revokes stream access -> 404
        registry.unregisterSession("sess-1")
        val revokedResp = client.get(path) {
            header(HttpHeaders.Authorization, "Bearer $validBearer")
        }
        assertEquals(HttpStatusCode.NotFound, revokedResp.status)
    }

    @Test
    fun `MediaStreamRegistry enforces root confinement, null-byte rejection, and TTL expiry`() {
        val allowedDir = tempDir.resolve("allowed").toFile().apply { mkdirs() }
        val outsideDir = tempDir.resolve("outside").toFile().apply { mkdirs() }
        val insideFile = File(allowedDir, "movie.mp4").apply { writeText("video-bytes") }
        val outsideFile = File(outsideDir, "secret.txt").apply { writeText("do-not-serve") }

        var fakeNow = 1_000L
        val registry = MediaStreamRegistry(
            allowedRoots = listOf(allowedDir.toPath()),
            ttlMillis = 5_000L,
            nowMillis = { fakeNow },
        )

        // Outside allowed root rejected
        assertNull(registry.registerFile("s-out", outsideFile.absolutePath, "text/plain", validBearer))
        // Traversal / null byte rejected
        assertNull(registry.registerFile("s-null", "${insideFile.absolutePath}\u0000.mp4", "video/mp4", validBearer))
        assertNull(registry.registerFile("s-dir", allowedDir.absolutePath, "video/mp4", validBearer))

        // Inside allowed root succeeds and resolves before TTL
        val path = assertNotNull(registry.registerFile("s-ok", insideFile.absolutePath, "video/mp4", validBearer))
        val token = path.removePrefix(MediaStreamRegistry.STREAM_ROUTE_PREFIX)
        assertNotNull(registry.resolve(token))

        // Past TTL -> expired and removed
        fakeNow = 6_000L
        assertNull(registry.resolve(token))
    }

    @Test
    fun `native QUIC media stream enforces Bearer auth and byte-range 206 across JNI when libdex_quic is loaded`() {
        if (!NativeQuicBridge.isAvailable()) return

        NativeQuicBridge.nativeClearAllPins()
        val payload = ByteArray(256) { i -> (i and 0xFF).toByte() }
        val mediaFile = tempDir.resolve("quic_video.mp4").toFile().apply { writeBytes(payload) }

        val upstream = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                ex.sendResponseHeaders(404, -1)
                ex.close()
            }
            start()
        }

        val ks = CertificateGenerator.getOrCreateKeyStore()
        val quicPort = RustQuicServer.start(
            bindHost = "127.0.0.1",
            port = 0,
            keyStore = ks,
            keyAlias = "dex",
            keyPassword = CertificateGenerator.getPassword().toCharArray(),
            upstreamBaseUrl = "http://127.0.0.1:${upstream.address.port}",
        )
        assertTrue(quicPort > 0)

        val token = "quic_media_tok_0123456789"
        try {
            assertTrue(
                NativeQuicBridge.nativeRegisterMediaFile(
                    token = token,
                    filePath = mediaFile.absolutePath,
                    contentType = "video/mp4",
                    bearerToken = validBearer,
                ),
            )
            val routePath = "/api/dex/media/stream/$token"

            // Missing bearer -> 401
            val unauthed = NativeQuicBridge.nativeOpenDownloadRange("127.0.0.1", quicPort, routePath, 0L, 15L, null)
            assertEquals(401L, unauthed[1])

            // Wrong bearer -> 401
            val wrong = NativeQuicBridge.nativeOpenDownloadRange("127.0.0.1", quicPort, routePath, 0L, 15L, "wrong-bearer-123456")
            assertEquals(401L, wrong[1])

            // Valid bearer + byte range -> 206 + exact slice
            val ok = NativeQuicBridge.nativeOpenDownloadRange("127.0.0.1", quicPort, routePath, 32L, 63L, validBearer)
            assertTrue(ok[0] > 0L, "Expected open handle for 206 response")
            assertEquals(206L, ok[1])
            assertEquals(32L, ok[2])

            val out = ByteArrayOutputStream()
            val buf = ByteArray(1024)
            while (true) {
                val n = NativeQuicBridge.nativeReadDownloadChunk(ok[0], buf)
                assertTrue(n >= 0)
                if (n == 0) break
                out.write(buf, 0, n)
            }
            NativeQuicBridge.nativeCloseDownload(ok[0])
            assertContentEquals(payload.copyOfRange(32, 64), out.toByteArray())

            // Unregister -> falls through to upstream -> 404
            NativeQuicBridge.nativeUnregisterMediaFile(token)
            val gone = NativeQuicBridge.nativeOpenDownloadRange("127.0.0.1", quicPort, routePath, 0L, 15L, validBearer)
            assertEquals(404L, gone[1])
        } finally {
            NativeQuicBridge.nativeUnregisterMediaFile(token)
            NativeQuicBridge.nativeClearAllPins()
            RustQuicServer.stop()
            upstream.stop(0)
        }
    }
}
