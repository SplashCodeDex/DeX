package com.dexstudios.dex.core.network

import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// HashUtils Android actuals: java.security / javax.crypto standard implementations.

private val HEX_LOWER = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f')
private val threadLocalSha256: ThreadLocal<MessageDigest> = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-256") }
private val threadLocalHmacSha256: ThreadLocal<Mac> = ThreadLocal.withInitial { Mac.getInstance("HmacSHA256") }

private fun toHexLower(bytes: ByteArray): String {
    val chars = CharArray(bytes.size * 2)
    for (i in bytes.indices) {
        val v = bytes[i].toInt() and 0xFF
        chars[i * 2] = HEX_LOWER[v ushr 4]
        chars[i * 2 + 1] = HEX_LOWER[v and 0x0F]
    }
    return String(chars)
}

actual fun actualSha256(input: String): String {
    val md = threadLocalSha256.get()!!
    md.reset()
    val digest = md.digest(input.toByteArray())
    return toHexLower(digest)
}

actual fun actualGenerateUUID(): String = UUID.randomUUID().toString()

actual fun actualCurrentTimeMillis(): Long = System.currentTimeMillis()

actual fun actualHmacSha256Base64(secret: String, data: ByteArray): String {
    val mac = threadLocalHmacSha256.get()!!
    mac.init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
    return Base64.getEncoder().encodeToString(mac.doFinal(data))
}
