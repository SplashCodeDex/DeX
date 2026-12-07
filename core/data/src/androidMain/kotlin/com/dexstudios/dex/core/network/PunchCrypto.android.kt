package com.dexstudios.dex.core.network

import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private const val EC_CURVE = "secp256r1"

private val punchThreadLocalRandom: ThreadLocal<SecureRandom> = ThreadLocal.withInitial { SecureRandom() }
private val punchThreadLocalMac: ThreadLocal<Mac> = ThreadLocal.withInitial { Mac.getInstance("HmacSHA256") }

actual fun actualPunchGenerateKeyPair(): PunchKeyPair {
    val kpg = KeyPairGenerator.getInstance("EC")
    kpg.initialize(ECGenParameterSpec(EC_CURVE))
    val kp = kpg.generateKeyPair()
    return PunchKeyPair(
        publicKeyBytes = kp.public.encoded,
        privateKeyBytes = kp.private.encoded,
    )
}

actual fun actualPunchGenerateSalt(): ByteArray {
    val salt = ByteArray(PunchCrypto.SALT_LENGTH_BYTES)
    punchThreadLocalRandom.get()!!.nextBytes(salt)
    return salt
}

actual fun actualPunchComputeSharedSecret(privateKeyBytes: ByteArray, peerPublicKeyBytes: ByteArray): ByteArray {
    val kf = KeyFactory.getInstance("EC")
    val privKey = kf.generatePrivate(PKCS8EncodedKeySpec(privateKeyBytes))
    val pubKey = kf.generatePublic(X509EncodedKeySpec(peerPublicKeyBytes))
    val ka = KeyAgreement.getInstance("ECDH")
    ka.init(privKey)
    ka.doPhase(pubKey, true)
    return ka.generateSecret()
}

actual fun actualPunchDeriveKeys(sharedSecret: ByteArray, salt: ByteArray): PunchSessionKeys {
    // HKDF-Extract: PRK = HMAC-SHA256(salt, sharedSecret)
    val mac = punchThreadLocalMac.get()!!
    mac.init(SecretKeySpec(salt, "HmacSHA256"))
    val prk = mac.doFinal(sharedSecret)

    // HKDF-Expand for Session Key: T(1) = HMAC-SHA256(PRK, info || 0x01)
    mac.init(SecretKeySpec(prk, "HmacSHA256"))
    mac.update(PunchCrypto.PUNCH_SESSION_INFO.toByteArray(Charsets.UTF_8))
    mac.update(1.toByte())
    val sessionKey = mac.doFinal()
    require(sessionKey.size == PunchCrypto.KEY_LENGTH_BYTES) { "HKDF produced ${sessionKey.size} bytes for session key" }

    // HKDF-Expand for Auth Key: T(1) = HMAC-SHA256(PRK, info || 0x01)
    mac.init(SecretKeySpec(prk, "HmacSHA256"))
    mac.update(PunchCrypto.PUNCH_AUTH_INFO.toByteArray(Charsets.UTF_8))
    mac.update(1.toByte())
    val authKey = mac.doFinal()
    require(authKey.size == PunchCrypto.KEY_LENGTH_BYTES) { "HKDF produced ${authKey.size} bytes for auth key" }

    return PunchSessionKeys(sessionKey = sessionKey, authKey = authKey)
}

actual fun actualPunchComputeAuthProof(authKey: ByteArray, role: String, identitySecret: String, senderPubKey: ByteArray, receiverPubKey: ByteArray): ByteArray {
    val mac = punchThreadLocalMac.get()!!
    mac.init(SecretKeySpec(authKey, "HmacSHA256"))
    mac.update(role.toByteArray(Charsets.UTF_8))
    mac.update(0.toByte())
    mac.update(identitySecret.toByteArray(Charsets.UTF_8))
    mac.update(0.toByte())
    mac.update(senderPubKey)
    mac.update(receiverPubKey)
    return mac.doFinal()
}

actual fun actualPunchVerifyAuthProof(expected: ByteArray, actual: ByteArray): Boolean {
    if (expected.size != actual.size) return false
    return MessageDigest.isEqual(expected, actual)
}
