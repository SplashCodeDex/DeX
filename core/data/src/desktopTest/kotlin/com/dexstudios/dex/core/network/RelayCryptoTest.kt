package com.dexstudios.dex.core.network

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Plan 032 contract suite for the E2EE relay key schedule: identical derivation on both
 * peers, AEAD round-trips, tamper/truncation/wrong-key fail-closed, and session-key
 * uniqueness per sessionId (one transfer's key never opens another's).
 */
class RelayCryptoTest {

    @Test
    fun `both peers derive the identical session key from token plus session id`() {
        val a = RelayCrypto.deriveSessionKey("pair-token-secret", "session-1")
        val b = RelayCrypto.deriveSessionKey("pair-token-secret", "session-1")

        assertEquals(RelayCrypto.KEY_LENGTH_BYTES, a.size)
        assertContentEquals(a, b, "the key schedule must be deterministic on both peers")
    }

    @Test
    fun `different session ids derive different keys`() {
        val k1 = RelayCrypto.deriveSessionKey("pair-token-secret", "session-1")
        val k2 = RelayCrypto.deriveSessionKey("pair-token-secret", "session-2")
        assertNotEquals(k1.toList(), k2.toList(), "key reuse across sessions is forbidden")
    }

    @Test
    fun `different tokens derive different keys`() {
        val k1 = RelayCrypto.deriveSessionKey("token-a", "session-1")
        val k2 = RelayCrypto.deriveSessionKey("token-b", "session-1")
        assertNotEquals(k1.toList(), k2.toList())
    }

    @Test
    fun `seal-then-open round-trips arbitrary payload sizes`() {
        val key = RelayCrypto.deriveSessionKey("tok", "s-1")
        for (size in listOf(0, 1, 15, 16, 256 * 1024, 1024 * 1024 + 7)) {
            val plain = ByteArray(size) { (it % 251).toByte() }
            val sealed = RelayCrypto.seal(key, plain)
            val opened = RelayCrypto.open(key, sealed)
            assertContentEquals(plain, opened, "round trip failed at $size bytes")
        }
    }

    @Test
    fun `sealing the same plaintext twice yields different ciphertexts (random nonces)`() {
        val key = RelayCrypto.deriveSessionKey("tok", "s-1")
        val plain = "same-plaintext".toByteArray()

        val s1 = RelayCrypto.seal(key, plain)
        val s2 = RelayCrypto.seal(key, plain)

        assertNotEquals(s1.toList(), s2.toList(), "nonce reuse would be catastrophic; nonces must be random")
        assertContentEquals(plain, RelayCrypto.open(key, s1))
        assertContentEquals(plain, RelayCrypto.open(key, s2))
    }

    @Test
    fun `a wrong key fails closed`() {
        val senderKey = RelayCrypto.deriveSessionKey("token-sender", "s-1")
        val attackerKey = RelayCrypto.deriveSessionKey("token-attacker", "s-1")
        val sealed = RelayCrypto.seal(senderKey, "secret-content".toByteArray())

        assertFailsWith<RelayCryptoException> { RelayCrypto.open(attackerKey, sealed) }
    }

    @Test
    fun `tampered ciphertext fails closed`() {
        val key = RelayCrypto.deriveSessionKey("tok", "s-1")
        val sealed = RelayCrypto.seal(key, "integrity-checked".toByteArray())

        sealed[sealed.size / 2] = (sealed[sealed.size / 2] + 1).toByte()

        assertFailsWith<RelayCryptoException> { RelayCrypto.open(key, sealed) }
    }

    @Test
    fun `truncated chunks fail closed`() {
        val key = RelayCrypto.deriveSessionKey("tok", "s-1")
        val sealed = RelayCrypto.seal(key, "some payload".toByteArray())

        val truncated = sealed.copyOf(sealed.size - 5)

        assertFailsWith<RelayCryptoException> { RelayCrypto.open(key, truncated) }
    }

    @Test
    fun `empty and oversized-nonce chunks are rejected`() {
        val key = RelayCrypto.deriveSessionKey("tok", "s-1")

        assertFailsWith<RelayCryptoException> { RelayCrypto.open(key, ByteArray(0)) }
        assertFailsWith<RelayCryptoException> { RelayCrypto.open(key, ByteArray(RelayCrypto.NONCE_LENGTH_BYTES)) }
    }

    @Test
    fun `streamed chunks decrypt independently and in order`() {
        val key = RelayCrypto.deriveSessionKey("tok", "s-1")
        val chunks = (0 until 16).map { i -> ByteArray(64 * 1024) { b -> (b + i).toByte() } }

        val sealedChunks = chunks.map { RelayCrypto.seal(key, it) }
        val opened = sealedChunks.map { RelayCrypto.open(key, it) }

        chunks.zip(opened).forEach { (original, roundTripped) ->
            assertContentEquals(original, roundTripped)
        }
        assertTrue(sealedChunks.map { it.toList() }.distinct().size == sealedChunks.size, "every chunk seals uniquely")
    }

    // ------------------------------------------------------------------
    // Frame-sequenced AEAD (replay / reorder / gap defense)
    // ------------------------------------------------------------------

    @Test
    fun `sequenced frames round-trip in order`() {
        val key = RelayCrypto.deriveSessionKey("tok", "s-1")
        val frames = (0 until 8).map { i -> ByteArray(1024) { b -> (b + i).toByte() } }

        val sealed = frames.mapIndexed { i, f -> RelayCrypto.sealFrame(key, i.toLong(), f) }
        val opened = sealed.mapIndexed { i, s -> RelayCrypto.openFrame(key, i.toLong(), s) }

        frames.zip(opened).forEach { (a, b) -> assertContentEquals(a, b) }
    }

    @Test
    fun `a replayed frame at the wrong sequence fails closed`() {
        val key = RelayCrypto.deriveSessionKey("tok", "s-1")
        val sealed0 = RelayCrypto.sealFrame(key, 0L, "frame-zero".toByteArray())
        val sealed1 = RelayCrypto.sealFrame(key, 1L, "frame-one".toByteArray())

        // The attacker relays frame 0 AGAIN in slot 1 (duplicate delivery):
        assertFailsWith<RelayCryptoException> { RelayCrypto.openFrame(key, 1L, sealed0) }
        // And frame 1 replayed in slot 0 (reorder):
        assertFailsWith<RelayCryptoException> { RelayCrypto.openFrame(key, 0L, sealed1) }
    }

    @Test
    fun `a gapped sequence fails closed at the missed frame`() {
        val key = RelayCrypto.deriveSessionKey("tok", "s-1")
        val sealed = RelayCrypto.sealFrame(key, 3L, "frame-three".toByteArray())

        // The receiver expects seq 0 but gets seq 3 (frames 0..2 vanished): fail closed.
        assertFailsWith<RelayCryptoException> { RelayCrypto.openFrame(key, 0L, sealed) }
    }

    @Test
    fun `the same plaintext at different sequences seals differently`() {
        val key = RelayCrypto.deriveSessionKey("tok", "s-1")
        val plain = "same".toByteArray()

        val s0 = RelayCrypto.sealFrame(key, 0L, plain)
        val s1 = RelayCrypto.sealFrame(key, 1L, plain)

        assertNotEquals(s0.toList(), s1.toList(), "seq uniqueness must also diverge ciphertexts")
        assertContentEquals(plain, RelayCrypto.openFrame(key, 0L, s0))
        assertContentEquals(plain, RelayCrypto.openFrame(key, 1L, s1))
    }

    @Test
    fun `thread-local cipher reuse remains safe across repeated opens and after authentication failure`() {
        val key = RelayCrypto.deriveSessionKey("tok-reuse", "session-reuse")
        val plain = ByteArray(4096) { i -> (i * 13 + 5).toByte() }
        val valid = RelayCrypto.sealFrame(key, 7L, plain)

        // (a) Opening the same sealed frame twice on the same thread succeeds.
        assertContentEquals(plain, RelayCrypto.openFrame(key, 7L, valid))
        assertContentEquals(plain, RelayCrypto.openFrame(key, 7L, valid))

        // (b) Failing with RelayCryptoException on a tampered frame does not poison ThreadLocal Cipher.
        val tampered = valid.copyOf()
        tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 0xFF).toByte()
        assertFailsWith<RelayCryptoException> { RelayCrypto.openFrame(key, 7L, tampered) }

        // Sealing and opening new frames immediately afterwards on the same thread succeeds.
        val nextPlain = "after-auth-failure".toByteArray()
        val nextSealed = RelayCrypto.sealFrame(key, 8L, nextPlain)
        assertContentEquals(nextPlain, RelayCrypto.openFrame(key, 8L, nextSealed))
        assertContentEquals(plain, RelayCrypto.openFrame(key, 7L, valid))
    }

    @Test
    fun `HashUtils sha256 matches standard lowercase test vectors`() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            HashUtils.sha256(""),
        )
        assertEquals(
            "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
            HashUtils.sha256("hello"),
        )
    }

    @Test
    fun `sealFrameInto and openFrameInto support non-zero offsets and remain wire-compatible`() {
        val key = RelayCrypto.deriveSessionKey("tok-into", "session-into")
        val payload = ByteArray(1024) { i -> ((i * 19 + 3) and 0xFF).toByte() }
        val src = ByteArray(64 + payload.size) { 0x5A.toByte() }
        payload.copyInto(src, destinationOffset = 20)

        val sealedFrame = ByteArray(128 + RelayCrypto.NONCE_LENGTH_BYTES + payload.size + RelayCrypto.TAG_LENGTH_BYTES)
        val sealedLen = RelayCrypto.sealFrameInto(
            key = key,
            seq = 42L,
            plaintext = src,
            plaintextOffset = 20,
            plaintextLength = payload.size,
            out = sealedFrame,
            outOffset = 4,
        )
        assertEquals(RelayCrypto.NONCE_LENGTH_BYTES + payload.size + RelayCrypto.TAG_LENGTH_BYTES, sealedLen)

        // Wire compatibility with allocating openFrame.
        val exactSealed = sealedFrame.copyOfRange(4, 4 + sealedLen)
        assertContentEquals(payload, RelayCrypto.openFrame(key, 42L, exactSealed))

        // Open directly from non-zero offset into non-zero destination offset.
        val openedBuf = ByteArray(payload.size + 32)
        val plainLen = RelayCrypto.openFrameInto(
            key = key,
            seq = 42L,
            sealed = sealedFrame,
            sealedOffset = 4,
            sealedLength = sealedLen,
            out = openedBuf,
            outOffset = 10,
        )
        assertEquals(payload.size, plainLen)
        assertContentEquals(payload, openedBuf.copyOfRange(10, 10 + plainLen))

        // Seal via legacy sealFrame -> decrypt zero-copy with openFrameInto.
        val legacySealed = RelayCrypto.sealFrame(key, 99L, payload)
        val plainLen2 = RelayCrypto.openFrameInto(key = key, seq = 99L, sealed = legacySealed, out = openedBuf, outOffset = 0)
        assertEquals(payload.size, plainLen2)
        assertContentEquals(payload, openedBuf.copyOfRange(0, plainLen2))

        // Wrong sequence and truncated/tampered frames fail closed with RelayCryptoException.
        assertFailsWith<RelayCryptoException> {
            RelayCrypto.openFrameInto(key, 41L, sealedFrame, 4, sealedLen, openedBuf, 0)
        }
        assertFailsWith<RelayCryptoException> {
            RelayCrypto.openFrameInto(key, 42L, sealedFrame, 4, RelayCrypto.NONCE_LENGTH_BYTES + 1, openedBuf, 0)
        }
        assertFailsWith<IllegalArgumentException> {
            RelayCrypto.sealFrameInto(key, 0L, payload, 0, payload.size, ByteArray(10), 0)
        }
    }
}
