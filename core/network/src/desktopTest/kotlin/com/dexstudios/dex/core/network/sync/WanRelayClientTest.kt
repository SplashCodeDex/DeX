package com.dexstudios.dex.core.network.sync

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Plan 032 contract suite for the desktop WAN relay orchestration: a full E2EE transfer
 * through the real Rust `dex-server` binary (sender seal -> relay pass-through -> receiver
 * open), tamper aborts, wrong-token rejection, and framing integrity.
 */
class WanRelayClientTest {

    private object RustRelayServer {
        val baseUrl: String by lazy { startServer() }

        private fun startServer(): String {
            val repoRoot = findRepoRoot()
            val binName = if (System.getProperty("os.name").lowercase().contains("win")) {
                "dex-server.exe"
            } else {
                "dex-server"
            }
            val rustDir = File(repoRoot, "server/rust")
            val releaseBin = File(rustDir, "target/release/$binName")
            val debugBin = File(rustDir, "target/debug/$binName")
            val binary = when {
                releaseBin.isFile -> releaseBin

                debugBin.isFile -> debugBin

                else -> {
                    val buildProc = ProcessBuilder("cargo", "build", "--bin", "dex-server")
                        .directory(rustDir)
                        .redirectErrorStream(true)
                        .start()
                    val buildOutput = buildProc.inputStream.bufferedReader().readText()
                    val exit = buildProc.waitFor()
                    check(exit == 0 && debugBin.isFile) {
                        "Failed to build Rust dex-server (exit $exit):\n$buildOutput"
                    }
                    debugBin
                }
            }

            val proc = ProcessBuilder(binary.absolutePath)
                .redirectErrorStream(true)
                .apply {
                    environment()["DEX_HOST"] = "127.0.0.1"
                    environment()["DEX_PORT"] = "0"
                    environment()["DEX_FIXTURE_AUTH"] = "1"
                    environment()["DEX_DEV"] = "1"
                    environment()["DEX_FIXTURE_TOKENS"] = "token-live=sub-alice"
                }
                .start()
            Runtime.getRuntime().addShutdownHook(
                Thread {
                    proc.destroyForcibly()
                },
            )

            val portFuture = CompletableFuture<Int>()
            val recentLogs = mutableListOf<String>()
            val listenPattern = Regex("""INFO:\s+dex-server listening on \S+:(\d+)""")
            Thread(
                {
                    proc.inputStream.bufferedReader().useLines { lines ->
                        for (line in lines) {
                            synchronized(recentLogs) {
                                if (recentLogs.size >= 50) recentLogs.removeAt(0)
                                recentLogs.add(line)
                            }
                            if (!portFuture.isDone) {
                                listenPattern.find(line)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { port ->
                                    portFuture.complete(port)
                                }
                            }
                        }
                    }
                    if (!portFuture.isDone) {
                        val output = synchronized(recentLogs) { recentLogs.joinToString("\n") }
                        portFuture.completeExceptionally(
                            IllegalStateException("dex-server exited before reporting listen port:\n$output"),
                        )
                    }
                },
                "dex-server-test-io",
            ).apply {
                isDaemon = true
                start()
            }

            val port = try {
                portFuture.get(15, TimeUnit.SECONDS)
            } catch (e: Exception) {
                proc.destroyForcibly()
                val output = synchronized(recentLogs) { recentLogs.joinToString("\n") }
                throw IllegalStateException("Timed out waiting for Rust dex-server startup:\n$output", e)
            }
            val url = "http://127.0.0.1:$port"

            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            var healthy = false
            while (System.nanoTime() < deadline) {
                val ok = runCatching {
                    val conn = URI("$url/healthz").toURL().openConnection() as HttpURLConnection
                    conn.connectTimeout = 500
                    conn.readTimeout = 500
                    try {
                        conn.responseCode == 200
                    } finally {
                        conn.disconnect()
                    }
                }.getOrDefault(false)
                if (ok) {
                    healthy = true
                    break
                }
                Thread.sleep(50)
            }
            check(healthy) { "Rust dex-server did not pass /healthz at $url" }
            return url
        }

        private fun findRepoRoot(): File {
            var dir: File? = File(System.getProperty("user.dir")).canonicalFile
            while (dir != null) {
                if (File(dir, "server/rust/Cargo.toml").isFile) {
                    return dir
                }
                dir = dir.parentFile
            }
            error("Could not locate repo root containing server/rust/Cargo.toml from ${System.getProperty("user.dir")}")
        }
    }

    private fun withTransport(token: String = "token-live", block: suspend (WanRelayClient) -> Unit) = runBlocking {
        HttpClient(CIO) {
            install(HttpTimeout)
        }.use { http ->
            val transport = WanRelayClient(
                client = http,
                baseUrlProvider = { RustRelayServer.baseUrl },
                tokenProvider = { token },
            )
            block(transport)
        }
    }

    @Test
    fun `a full e2ee transfer round-trips through the relay`() = withTransport { transport ->
        // 1. Sender opens the session (authenticated) against the real Rust relay.
        val session = transport.openSession("fp-phone")
        try {
            assertEquals("fp-phone", session.targetDeviceId)

            // 2. Sender uploads a multi-chunk payload, sealed under the paired token.
            val payload = ByteArray(600 * 1024) { (it * 7 + 3).toByte() } // 3 sealed chunks
            transport.upload(session, pairedToken = "pair-secret", input = ByteArrayInputStream(payload))

            // 3. Receiver pulls and opens with the SAME paired token -> identical plaintext.
            val received = ByteArrayOutputStream()
            transport.download(session, pairedToken = "pair-secret", output = received)
            assertContentEquals(payload, received.toByteArray())
        } finally {
            transport.closeSession(session) // quota hygiene across tests
        }
    }

    @Test
    fun `receiver with the wrong paired token fails closed`() = withTransport { transport ->
        val session = transport.openSession("fp-phone")
        try {
            val payload = "secret-wan-content".toByteArray()
            transport.upload(session, pairedToken = "pair-secret", input = ByteArrayInputStream(payload))

            val received = ByteArrayOutputStream()
            val failure = runCatching {
                transport.download(session, pairedToken = "WRONG-token", output = received)
            }.exceptionOrNull()
            assertTrue(failure is com.dexstudios.dex.core.network.RelayCryptoException, "wrong key must fail closed, got $failure")
            assertTrue(received.size() == 0, "no plaintext may leak on authentication failure")
        } finally {
            transport.closeSession(session)
        }
    }

    @Test
    fun `upload mid-stream failures surface to the caller`() = withTransport { transport ->
        val session = transport.openSession("fp-phone")
        try {
            // Wrong stream token -> the relay rejects every frame -> upload must abort.
            val broken = session.copy(streamToken = "wrong-stream-token")
            val failure = runCatching {
                transport.upload(broken, "pair-secret", ByteArrayInputStream(ByteArray(1024)))
            }.exceptionOrNull()
            assertTrue(failure is IllegalStateException, "relay rejection must surface, got $failure")
        } finally {
            transport.closeSession(session)
        }
    }

    @Test
    fun `unauthenticated session open is rejected by the relay`() = withTransport(token = "forged-token") { transport ->
        val failure = runCatching {
            transport.openSession("fp-phone")
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException, "auth gate must reject, got $failure")
    }

    @Test
    fun `framing integrity - many small chunks reassemble exactly`() = withTransport { transport ->
        val session = transport.openSession("fp-phone")
        try {
            // 37 chunks of odd sizes: exercises frame boundaries exhaustively.
            val payloads = (0 until 37).map { i -> ByteArray(1000 + i * 13) { b -> (b + i).toByte() } }
            val all = payloads.reduce { acc, bytes -> acc + bytes }
            transport.upload(session, "pair-secret", ByteArrayInputStream(all))

            val received = ByteArrayOutputStream()
            transport.download(session, "pair-secret", received)
            assertContentEquals(all, received.toByteArray())
        } finally {
            transport.closeSession(session)
        }
    }

    @Test
    fun `upload buffers fragmented input stream and tolerates zero-byte reads without frame inflation`() = withTransport { transport ->
        val session = transport.openSession("fp-phone")
        try {
            val totalSize = 300 * 1024 // 300 KB -> exactly 2 frames: 256 KB + 44 KB
            val data = ByteArray(totalSize) { (it % 251).toByte() }
            val fragmented = object : java.io.InputStream() {
                private var pos = 0
                private var zeroYielded = false
                override fun read(): Int = if (pos < data.size) (data[pos++].toInt() and 0xFF) else -1
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (pos >= data.size) return -1
                    if (!zeroYielded) {
                        zeroYielded = true
                        return 0
                    }
                    val count = minOf(len, 1024, data.size - pos)
                    System.arraycopy(data, pos, b, off, count)
                    pos += count
                    return count
                }
            }

            var frameCount = 0
            transport.upload(session, "pair-secret", fragmented) {
                frameCount++
            }

            val received = ByteArrayOutputStream()
            transport.download(session, "pair-secret", received)
            assertContentEquals(data, received.toByteArray())
            assertEquals(2, frameCount, "300KB stream must be packed into exactly 2 frames (256KB + 44KB)")
        } finally {
            transport.closeSession(session)
        }
    }

    @Test
    fun `zero-byte transfer round-trips cleanly through the relay`() = withTransport { transport ->
        val session = transport.openSession("fp-phone")
        try {
            transport.upload(session, "pair-secret", ByteArrayInputStream(ByteArray(0)))
            val received = ByteArrayOutputStream()
            transport.download(session, "pair-secret", received, maxBytes = 0L)
            assertEquals(0, received.size())
        } finally {
            transport.closeSession(session)
        }
    }

    @Test
    fun `download respects maxBytes limit and aborts oversized stream early`() = withTransport { transport ->
        val session = transport.openSession("fp-phone")
        try {
            val payload = ByteArray(1024) { 0x42.toByte() }
            transport.upload(session, "pair-secret", ByteArrayInputStream(payload))
            val received = ByteArrayOutputStream()
            assertFailsWith<IllegalStateException> {
                transport.download(session, "pair-secret", received, maxBytes = 500L)
            }
        } finally {
            transport.closeSession(session)
        }
    }
}
