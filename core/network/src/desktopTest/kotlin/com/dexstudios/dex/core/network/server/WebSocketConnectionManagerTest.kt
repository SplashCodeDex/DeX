package com.dexstudios.dex.core.network.server

import io.ktor.websocket.Frame
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Runtime trust-gate semantics of the live session registry: handshake trust, PIN-proof
 * upgrade, peer-initiated downgrade, and that sends respect the gate.
 */
class WebSocketConnectionManagerTest {

    private fun freshManager() = WebSocketConnectionManager

    @Test
    fun `register refuses to replace an active fingerprint slot`() {
        val manager = freshManager()
        val first = mockk<io.ktor.websocket.WebSocketSession>(relaxed = true)
        val second = mockk<io.ktor.websocket.WebSocketSession>(relaxed = true)

        assertTrue(manager.register("fp-a", first, trusted = false))
        assertFalse(manager.register("fp-a", second, trusted = true), "hijack must be refused")
        assertEquals(first, manager.holderOf("fp-a")?.session)
        manager.unregister("fp-a", first)
    }

    @Test
    fun `unregister from a connection that no longer owns the slot cannot evict the replacement`() {
        val manager = freshManager()
        val stale = mockk<io.ktor.websocket.WebSocketSession>(relaxed = true)
        val replacement = mockk<io.ktor.websocket.WebSocketSession>(relaxed = true)

        assertTrue(manager.register("fp-ownership", stale, trusted = true))

        // A newer connection may legitimately take the slot once the old one is inactive, and
        // the old reader's delayed cleanup runs afterwards. Its unregister must be a no-op.
        manager.unregister("fp-ownership", replacement)
        assertTrue(manager.isConnected("fp-ownership"), "a foreign unregister must not remove the session")
        assertEquals(stale, manager.holderOf("fp-ownership")?.session)

        manager.unregister("fp-ownership", stale)
        assertFalse(manager.isConnected("fp-ownership"), "the owner's unregister must remove the session")
    }

    @Test
    fun `markTrusted upgrades a registered session and records identity`() {
        val manager = freshManager()
        val session = mockk<io.ktor.websocket.WebSocketSession>(relaxed = true)
        manager.register("fp-b", session, trusted = false, identityToken = null)
        assertFalse(manager.isTrusted("fp-b"))

        manager.markTrusted("fp-b", "sub-123")
        assertTrue(manager.isTrusted("fp-b"))
        assertEquals("sub-123", manager.holderOf("fp-b")?.identityToken)
        manager.unregister("fp-b", session)
    }

    @Test
    fun `markUntrusted revokes prompts and clears recorded identity`() = runTest {
        val manager = freshManager()
        val session = mockk<io.ktor.websocket.WebSocketSession>(relaxed = true)
        manager.register("fp-c", session, trusted = true, identityToken = "sub-xyz")

        manager.markUntrusted("fp-c")
        assertFalse(manager.isTrusted("fp-c"), "downgraded session must lose trusted flag")
        assertNull(manager.holderOf("fp-c")?.identityToken, "identity proof must die with the downgrade")
        assertFalse(manager.sendToTrusted("fp-c", "{}"), "sendToTrusted must refuse downgraded sessions")
        assertTrue(manager.sendRequest("fp-c", "{}"), "pairing channel stays open after downgrade")
        manager.unregister("fp-c", session)
    }

    @Test
    fun `unregistered fingerprints are unknown`() = runTest {
        val manager = freshManager()
        assertFalse(manager.isConnected("never-registered"))
        assertFalse(manager.sendRequest("never-registered", "{}"))
    }

    @Test
    fun `DexRequestStore completes only the matching deferred`() = runTest {
        val deferred = DexRequestStore.createRequest("req-1")
        DexRequestStore.completeRequest("req-1", JsonObject(emptyMap()))
        assertTrue(deferred.isCompleted)

        val cancelled = DexRequestStore.createRequest("req-2")
        DexRequestStore.cancelRequest("req-2")
        assertTrue(cancelled.isCancelled)
    }

    @Test
    fun `broadcastToPaired sends only to trusted sessions and skips untrusted sessions`() = runTest {
        val manager = freshManager()
        val trusted = mockk<io.ktor.websocket.WebSocketSession>(relaxed = true)
        val untrusted = mockk<io.ktor.websocket.WebSocketSession>(relaxed = true)

        assertTrue(manager.register("fp-broadcast-trusted", trusted, trusted = true))
        assertTrue(manager.register("fp-broadcast-untrusted", untrusted, trusted = false))
        try {
            val payload = """{"type":"set-clipboard","data":{"text":"hi"}}"""
            assertTrue(manager.broadcastToPaired(payload))
            io.mockk.coVerify(exactly = 1) { trusted.send(any()) }
            io.mockk.coVerify(exactly = 0) { untrusted.send(any()) }
        } finally {
            manager.unregister("fp-broadcast-trusted", trusted)
            manager.unregister("fp-broadcast-untrusted", untrusted)
        }
    }
}
