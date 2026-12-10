package com.dexstudios.dex.core.data

import com.dexstudios.dex.core.media.NativeMediaBridge
import com.dexstudios.dex.platform.macos.NativeMacBridge
import com.dexstudios.dex.platform.windows.NativeWinBridge
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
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
    private val json = Json { ignoreUnknownKeys = true }

    actual val isMediaBridgeAvailable: Boolean
        get() = NativeMediaBridge.isAvailable()

    actual val isStoreBridgeAvailable: Boolean
        get() = NativeStoreBridge.isAvailable()

    actual val isWinBridgeAvailable: Boolean
        get() = NativeWinBridge.isAvailable()

    actual val isMacBridgeAvailable: Boolean
        get() = NativeMacBridge.isAvailable()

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

    actual fun queryHostBattery(): HostBatterySnapshot {
        if (NativeWinBridge.isAvailable()) {
            val raw = runCatching { NativeWinBridge.nativeGetBatteryStatusJson() }.getOrNull()
            if (!raw.isNullOrBlank()) {
                runCatching { json.decodeFromString<HostBatterySnapshot>(raw) }.getOrNull()?.let { return it }
            }
        }
        if (NativeMacBridge.isAvailable()) {
            val raw = runCatching { NativeMacBridge.nativeGetBatteryStatusJson() }.getOrNull()
            if (!raw.isNullOrBlank()) {
                runCatching { json.decodeFromString<HostBatterySnapshot>(raw) }.getOrNull()?.let { return it }
            }
        }
        return queryLinuxSysfsBatteryFallback()
    }

    actual fun runHostConnectionDoctor(): NativeDoctorReportDto? {
        if (NativeWinBridge.isAvailable()) {
            val raw = runCatching { NativeWinBridge.nativeRunConnectionDoctorJson() }.getOrNull()
            if (!raw.isNullOrBlank()) {
                return runCatching { json.decodeFromString<NativeDoctorReportDto>(raw) }.getOrNull()
            }
        }
        if (NativeMacBridge.isAvailable()) {
            val raw = runCatching { NativeMacBridge.nativeRunConnectionDoctorJson() }.getOrNull()
            if (!raw.isNullOrBlank()) {
                return runCatching { json.decodeFromString<NativeDoctorReportDto>(raw) }.getOrNull()
            }
        }
        return null
    }

    actual fun readDesktopClipboard(): NativeClipboardSnapshotDto? {
        val raw = when {
            NativeWinBridge.isAvailable() -> runCatching { NativeWinBridge.nativeReadClipboardJson() }.getOrNull()
            NativeMacBridge.isAvailable() -> runCatching { NativeMacBridge.nativeReadClipboardJson() }.getOrNull()
            else -> null
        } ?: return null
        return runCatching { json.decodeFromString<NativeClipboardSnapshotDto>(raw) }.getOrNull()
    }

    actual fun writeDesktopClipboardText(text: String): Boolean = when {
        NativeWinBridge.isAvailable() -> runCatching { NativeWinBridge.nativeWriteClipboardText(text) }.getOrDefault(false)
        NativeMacBridge.isAvailable() -> runCatching { NativeMacBridge.nativeWriteClipboardText(text) }.getOrDefault(false)
        else -> false
    }

    actual fun writeDesktopClipboardPng(pngBytes: ByteArray): Boolean = when {
        NativeWinBridge.isAvailable() -> runCatching { NativeWinBridge.nativeWriteClipboardPng(pngBytes) }.getOrDefault(false)
        NativeMacBridge.isAvailable() -> runCatching { NativeMacBridge.nativeWriteClipboardPng(pngBytes) }.getOrDefault(false)
        else -> false
    }

    actual fun getDesktopMediaState(): NativeMediaSessionDto? {
        val raw = when {
            NativeWinBridge.isAvailable() -> runCatching { NativeWinBridge.nativeGetSmtcStateJson() }.getOrNull()
            NativeMacBridge.isAvailable() -> runCatching { NativeMacBridge.nativeGetMediaStateJson() }.getOrNull()
            else -> null
        } ?: return null
        if (raw == "null") return null
        return runCatching { json.decodeFromString<NativeMediaSessionDto>(raw) }.getOrNull()
    }

    actual fun sendDesktopMediaCommand(action: String, positionMs: Long?, volumePct: Int?): Boolean {
        val cmdJson = buildJsonObject {
            put("action", action)
            if (positionMs != null) put("position_ms", positionMs)
            if (volumePct != null) put("volume_pct", volumePct.coerceIn(0, 100))
        }.toString()
        return when {
            NativeWinBridge.isAvailable() -> runCatching { NativeWinBridge.nativeSendSmtcCommandJson(cmdJson) }.getOrDefault(false)
            NativeMacBridge.isAvailable() -> runCatching { NativeMacBridge.nativeSendMediaCommandJson(cmdJson) }.getOrDefault(false)
            else -> false
        }
    }

    actual fun startBleBeacon(secret: ByteArray, epochSeconds: Long, windowSeconds: Long): String? {
        if (secret.isEmpty()) return null
        return when {
            NativeWinBridge.isAvailable() -> runCatching {
                NativeWinBridge.nativeStartBleBeacon(secret, epochSeconds, windowSeconds)
            }.getOrNull()

            NativeMacBridge.isAvailable() -> runCatching {
                NativeMacBridge.nativeStartBleBeacon(secret, epochSeconds, windowSeconds)
            }.getOrNull()

            else -> RotatingBleBeacon.deriveServiceUuid(secret, epochSeconds, windowSeconds)
        }
    }

    actual fun stopBleBeacon(): Boolean = when {
        NativeWinBridge.isAvailable() -> runCatching { NativeWinBridge.nativeStopBleBeacon() }.getOrDefault(false)
        NativeMacBridge.isAvailable() -> runCatching { NativeMacBridge.nativeStopBleBeacon() }.getOrDefault(false)
        else -> true
    }

    actual fun listCaptureWindows(): List<NativeCaptureWindowDto> {
        val raw = when {
            NativeWinBridge.isAvailable() -> runCatching { NativeWinBridge.nativeListCaptureWindowsJson() }.getOrNull()
            NativeMacBridge.isAvailable() -> runCatching { NativeMacBridge.nativeListCaptureWindowsJson() }.getOrNull()
            else -> null
        } ?: return emptyList()
        return runCatching { json.decodeFromString<List<NativeCaptureWindowDto>>(raw) }.getOrDefault(emptyList())
    }

    private fun queryLinuxSysfsBatteryFallback(): HostBatterySnapshot {
        val powerDir = File("/sys/class/power_supply")
        val children = powerDir.listFiles() ?: return HostBatterySnapshot()
        for (entry in children) {
            val typeFile = File(entry, "type")
            val kind = runCatching { typeFile.readText().trim() }.getOrDefault("")
            if (kind.equals("Battery", ignoreCase = true)) {
                val capacity = runCatching { File(entry, "capacity").readText().trim().toIntOrNull() }
                    .getOrNull()
                    ?.takeIf { it in 0..100 }
                val status = runCatching { File(entry, "status").readText().trim() }.getOrDefault("")
                val isCharging = status.equals("Charging", ignoreCase = true)
                val acOnline = isCharging || status.equals("Full", ignoreCase = true)
                return HostBatterySnapshot(
                    hasBattery = true,
                    percentage = capacity,
                    isCharging = isCharging,
                    acOnline = acOnline,
                    batterySaver = false,
                )
            }
        }
        return HostBatterySnapshot()
    }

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
