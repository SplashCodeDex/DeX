package com.dexstudios.dex.core.data

import com.dexstudios.dex.core.media.NativeMediaBridge
import java.io.File
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal actual fun actualHmacSha256Raw(secret: ByteArray, data: ByteArray): ByteArray {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(secret, "HmacSHA256"))
    return mac.doFinal(data)
}

actual object NativeBridgeBindings {
    actual val isMediaBridgeAvailable: Boolean
        get() = NativeMediaBridge.isAvailable()

    actual val isStoreBridgeAvailable: Boolean
        get() = NativeStoreBridge.isAvailable()

    actual val isWinBridgeAvailable: Boolean = false

    actual val isMacBridgeAvailable: Boolean = false

    actual fun hashBytesHex(data: ByteArray): String {
        NativeMediaBridge.hashBytesHexOrNull(data)?.takeIf { it.isNotBlank() }?.let { return it }
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
        return bytesToHex(digest)
    }

    actual fun hashFileHex(path: String): String? {
        val file = File(path)
        if (!file.isFile || !file.canRead()) return null
        NativeMediaBridge.hashFileHexOrNull(file.absolutePath)?.takeIf { it.isNotBlank() }?.let { return it }
        return runCatching {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            file.inputStream().use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            bytesToHex(md.digest())
        }.getOrNull()
    }

    actual fun queryHostBattery(): HostBatterySnapshot = HostBatterySnapshot(hasBattery = true)

    actual fun runHostConnectionDoctor(): NativeDoctorReportDto? = null

    actual fun readDesktopClipboard(): NativeClipboardSnapshotDto? = null

    actual fun writeDesktopClipboardText(text: String): Boolean = false

    actual fun writeDesktopClipboardPng(pngBytes: ByteArray): Boolean = false

    actual fun getDesktopMediaState(): NativeMediaSessionDto? = null

    actual fun sendDesktopMediaCommand(action: String, positionMs: Long?, volumePct: Int?): Boolean = false

    actual fun startBleBeacon(secret: ByteArray, epochSeconds: Long, windowSeconds: Long): String? =
        if (secret.isEmpty()) null else RotatingBleBeacon.deriveServiceUuid(secret, epochSeconds, windowSeconds)

    actual fun stopBleBeacon(): Boolean = true

    actual fun listCaptureWindows(): List<NativeCaptureWindowDto> = emptyList()

    private fun bytesToHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[v ushr 4])
            sb.append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    private const val HEX = "0123456789abcdef"
}
