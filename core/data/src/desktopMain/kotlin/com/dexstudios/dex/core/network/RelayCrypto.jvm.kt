package com.dexstudios.dex.core.network

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

// RelayCrypto JVM actuals (plan 032): javax.crypto only — AES-256-GCM AEAD + HKDF via
// the standard extract-then-expand construction over HMAC-SHA256 (RFC 5869).

private const val GCM_TAG_BITS = 128

private val threadLocalRandom: ThreadLocal<SecureRandom> = ThreadLocal.withInitial { SecureRandom() }
private val threadLocalCipher: ThreadLocal<Cipher> = ThreadLocal.withInitial { Cipher.getInstance("AES/GCM/NoPadding") }
private val threadLocalMac: ThreadLocal<Mac> = ThreadLocal.withInitial { Mac.getInstance("HmacSHA256") }
private val threadLocalNonce: ThreadLocal<ByteArray> = ThreadLocal.withInitial { ByteArray(RelayCrypto.NONCE_LENGTH_BYTES) }
private val threadLocalAad: ThreadLocal<ByteArray> = ThreadLocal.withInitial { ByteArray(8) }

private fun fillSeqAad(aad: ByteArray, seq: Long) {
    aad[0] = (seq ushr 56).toByte()
    aad[1] = (seq ushr 48).toByte()
    aad[2] = (seq ushr 40).toByte()
    aad[3] = (seq ushr 32).toByte()
    aad[4] = (seq ushr 24).toByte()
    aad[5] = (seq ushr 16).toByte()
    aad[6] = (seq ushr 8).toByte()
    aad[7] = seq.toByte()
}

actual fun actualDeriveRelaySessionKey(ikm: String, salt: String, info: String): ByteArray {
    // HKDF-Extract: PRK = HMAC-SHA256(salt, IKM)
    val mac = threadLocalMac.get()
    mac.init(SecretKeySpec(salt.toByteArray(Charsets.UTF_8), "HmacSHA256"))
    val prk = mac.doFinal(ikm.toByteArray(Charsets.UTF_8))

    // HKDF-Expand: T(1) = HMAC-SHA256(PRK, info || 0x01), returning exactly 32 bytes
    // (a single block — no iteration needed for a 256-bit key).
    mac.init(SecretKeySpec(prk, "HmacSHA256"))
    mac.update(info.toByteArray(Charsets.UTF_8))
    mac.update(1.toByte())
    val okm = mac.doFinal()
    require(okm.size == RelayCrypto.KEY_LENGTH_BYTES) { "HKDF produced ${okm.size} bytes" }
    return okm
}

private fun sealInternal(key: ByteArray, seq: Long?, plaintext: ByteArray): ByteArray {
    require(key.size == RelayCrypto.KEY_LENGTH_BYTES) { "relay session key must be 256-bit" }
    val nonce = threadLocalNonce.get()
    threadLocalRandom.get().nextBytes(nonce)
    val cipher = threadLocalCipher.get()
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
    if (seq != null) {
        val aad = threadLocalAad.get()
        fillSeqAad(aad, seq)
        cipher.updateAAD(aad)
    }
    // Wire layout: [nonce || ciphertext+tag] written directly into one buffer.
    val out = ByteArray(RelayCrypto.NONCE_LENGTH_BYTES + cipher.getOutputSize(plaintext.size))
    System.arraycopy(nonce, 0, out, 0, RelayCrypto.NONCE_LENGTH_BYTES)
    val written = cipher.doFinal(plaintext, 0, plaintext.size, out, RelayCrypto.NONCE_LENGTH_BYTES)
    val total = RelayCrypto.NONCE_LENGTH_BYTES + written
    return if (total == out.size) out else out.copyOf(total)
}

private fun openInternal(key: ByteArray, seq: Long?, sealed: ByteArray): ByteArray {
    require(key.size == RelayCrypto.KEY_LENGTH_BYTES) { "relay session key must be 256-bit" }
    if (sealed.size <= RelayCrypto.NONCE_LENGTH_BYTES) {
        if (seq == null) {
            throw RelayCryptoException("sealed chunk too short (${sealed.size} bytes)")
        } else {
            throw RelayCryptoException("sealed frame too short (${sealed.size} bytes)")
        }
    }
    val cipher = threadLocalCipher.get()
    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, sealed, 0, RelayCrypto.NONCE_LENGTH_BYTES))
    if (seq != null) {
        val aad = threadLocalAad.get()
        fillSeqAad(aad, seq)
        cipher.updateAAD(aad)
    }
    return try {
        cipher.doFinal(sealed, RelayCrypto.NONCE_LENGTH_BYTES, sealed.size - RelayCrypto.NONCE_LENGTH_BYTES)
    } catch (e: Exception) {
        // AEAD failure covers tamper, truncation, reorder, and wrong key uniformly — fail closed.
        if (seq == null) {
            throw RelayCryptoException("chunk failed authentication: ${e.javaClass.simpleName}")
        } else {
            throw RelayCryptoException("frame failed authentication (seq=$seq): ${e.javaClass.simpleName}")
        }
    }
}

actual fun actualRelaySeal(key: ByteArray, plaintext: ByteArray): ByteArray = sealInternal(key, null, plaintext)

actual fun actualRelayOpen(key: ByteArray, sealed: ByteArray): ByteArray = openInternal(key, null, sealed)

actual fun actualRelaySealFrame(key: ByteArray, seq: Long, plaintext: ByteArray): ByteArray = sealInternal(key, seq, plaintext)

actual fun actualRelayOpenFrame(key: ByteArray, seq: Long, sealed: ByteArray): ByteArray = openInternal(key, seq, sealed)

actual fun actualRelaySealFrameInto(key: ByteArray, seq: Long, plaintext: ByteArray, plaintextOffset: Int, plaintextLength: Int, out: ByteArray, outOffset: Int): Int {
    require(key.size == RelayCrypto.KEY_LENGTH_BYTES) { "relay session key must be 256-bit" }
    require(plaintextOffset >= 0 && plaintextLength >= 0 && plaintextOffset <= plaintext.size - plaintextLength) {
        "plaintext range out of bounds"
    }
    require(outOffset >= 0) { "output offset must be non-negative" }
    val nonce = threadLocalNonce.get()
    threadLocalRandom.get().nextBytes(nonce)
    val cipher = threadLocalCipher.get()
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
    val aad = threadLocalAad.get()
    fillSeqAad(aad, seq)
    cipher.updateAAD(aad)
    val needed = RelayCrypto.NONCE_LENGTH_BYTES + cipher.getOutputSize(plaintextLength)
    require(outOffset <= out.size - needed) { "output buffer too small" }
    System.arraycopy(nonce, 0, out, outOffset, RelayCrypto.NONCE_LENGTH_BYTES)
    val written = cipher.doFinal(plaintext, plaintextOffset, plaintextLength, out, outOffset + RelayCrypto.NONCE_LENGTH_BYTES)
    return RelayCrypto.NONCE_LENGTH_BYTES + written
}

actual fun actualRelayOpenFrameInto(key: ByteArray, seq: Long, sealed: ByteArray, sealedOffset: Int, sealedLength: Int, out: ByteArray, outOffset: Int): Int {
    require(key.size == RelayCrypto.KEY_LENGTH_BYTES) { "relay session key must be 256-bit" }
    require(sealedOffset >= 0 && sealedLength >= 0 && sealedOffset <= sealed.size - sealedLength) {
        "sealed range out of bounds"
    }
    require(outOffset >= 0) { "output offset must be non-negative" }
    if (sealedLength <= RelayCrypto.NONCE_LENGTH_BYTES) {
        throw RelayCryptoException("sealed frame too short ($sealedLength bytes)")
    }
    val plainNeeded = (sealedLength - RelayCrypto.NONCE_LENGTH_BYTES - RelayCrypto.TAG_LENGTH_BYTES).coerceAtLeast(0)
    require(outOffset <= out.size - plainNeeded) { "output buffer too small" }
    val cipher = threadLocalCipher.get()
    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, sealed, sealedOffset, RelayCrypto.NONCE_LENGTH_BYTES))
    val aad = threadLocalAad.get()
    fillSeqAad(aad, seq)
    cipher.updateAAD(aad)
    return try {
        cipher.doFinal(
            sealed,
            sealedOffset + RelayCrypto.NONCE_LENGTH_BYTES,
            sealedLength - RelayCrypto.NONCE_LENGTH_BYTES,
            out,
            outOffset,
        )
    } catch (e: Exception) {
        throw RelayCryptoException("frame failed authentication (seq=$seq): ${e.javaClass.simpleName}")
    }
}
