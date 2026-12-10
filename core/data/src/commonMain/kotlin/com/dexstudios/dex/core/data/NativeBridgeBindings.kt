package com.dexstudios.dex.core.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Normalized host battery status matching `dex-win-bridge` / `dex-mac-bridge` JSON schemas. */
@Serializable
data class HostBatterySnapshot(
    @SerialName("has_battery") val hasBattery: Boolean = false,
    val percentage: Int? = null,
    @SerialName("is_charging") val isCharging: Boolean = false,
    @SerialName("ac_online") val acOnline: Boolean = true,
    @SerialName("battery_saver") val batterySaver: Boolean = false,
)

/** Individual check entry returned by `dex-win-bridge` / `dex-mac-bridge` Connection Doctor JSON. */
@Serializable
data class NativeDiagnosticCheckDto(val id: String = "", val title: String = "", val severity: String = "pass", val details: String = "", @SerialName("fix_hint") val fixHint: String = "")

/** Full native Connection Doctor report parsed from `dex-win-bridge` / `dex-mac-bridge`. */
@Serializable
data class NativeDoctorReportDto(val platform: String = "", @SerialName("overall_ok") val overallOk: Boolean = true, val checks: List<NativeDiagnosticCheckDto> = emptyList())

/** Native desktop clipboard privacy flags returned by `dex-win-bridge` / `dex-mac-bridge`. */
@Serializable
data class NativeClipboardPrivacyDto(
    @SerialName("exclude_from_monitor") val excludeFromMonitor: Boolean = false,
    @SerialName("can_include_in_history") val canIncludeInHistory: Boolean = true,
    @SerialName("can_upload_to_cloud") val canUploadToCloud: Boolean = true,
) {
    val isSensitive: Boolean
        get() = excludeFromMonitor || !canIncludeInHistory
}

/** Native desktop clipboard snapshot returned by `dex-win-bridge` / `dex-mac-bridge`. */
@Serializable
data class NativeClipboardSnapshotDto(
    @SerialName("sequence_number") val sequenceNumber: Long = 0L,
    val kind: String = "empty",
    val text: String? = null,
    @SerialName("png_bytes") val pngBytes: List<Int>? = null,
    @SerialName("source_process") val sourceProcess: String? = null,
    val privacy: NativeClipboardPrivacyDto = NativeClipboardPrivacyDto(),
)

/** Native Now Playing media session returned by `dex-win-bridge` / `dex-mac-bridge`. */
@Serializable
data class NativeMediaSessionDto(
    @SerialName("session_id") val sessionId: String = "",
    @SerialName("app_id") val appId: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    @SerialName("duration_ms") val durationMs: Long = 0L,
    @SerialName("position_ms") val positionMs: Long = 0L,
    val status: String = "stopped",
    @SerialName("can_play") val canPlay: Boolean = false,
    @SerialName("can_pause") val canPause: Boolean = false,
    @SerialName("can_next") val canNext: Boolean = false,
    @SerialName("can_previous") val canPrevious: Boolean = false,
    @SerialName("can_seek") val canSeek: Boolean = false,
    @SerialName("volume_pct") val volumePct: Int = 100,
)

/** Capturable desktop window returned by `dex-win-bridge` / `dex-mac-bridge` for Play on Phone. */
@Serializable
data class NativeCaptureWindowDto(val id: String = "", val title: String = "", @SerialName("app_name") val appName: String = "", val width: Int = 0, val height: Int = 0)

/**
 * Privacy-preserving rotating 128-bit BLE service UUID derivation shared across Windows,
 * macOS, and Android (`HMAC-SHA256(shared_secret, "dex-ble-beacon-v1" || bucket_be)`).
 *
 * Byte-for-byte compatible with `native/dex-win-bridge/src/ble.rs` and
 * `native/dex-mac-bridge/Sources/DexMacBridge/BleBeaconBridge.swift`.
 */
object RotatingBleBeacon {
    private val DOMAIN_BYTES = "dex-ble-beacon-v1".encodeToByteArray()
    const val DEFAULT_ROTATION_WINDOW_SECS = 900L

    fun deriveServiceUuidBytes(secret: ByteArray, epochSeconds: Long, windowSeconds: Long = DEFAULT_ROTATION_WINDOW_SECS): ByteArray {
        require(secret.isNotEmpty()) { "BLE beacon secret must not be empty" }
        val window = windowSeconds.coerceAtLeast(1L)
        val bucket = epochSeconds.coerceAtLeast(0L) / window
        return deriveForBucket(secret, bucket)
    }

    fun deriveServiceUuid(secret: ByteArray, epochSeconds: Long, windowSeconds: Long = DEFAULT_ROTATION_WINDOW_SECS): String = formatUuid(deriveServiceUuidBytes(secret, epochSeconds, windowSeconds))

    /** Constant-time verification within `±skewBuckets` of [nowSeconds]. */
    fun verifyServiceUuid(secret: ByteArray, candidateUuid: String, nowSeconds: Long, windowSeconds: Long = DEFAULT_ROTATION_WINDOW_SECS, skewBuckets: Long = 1L): Boolean {
        if (secret.isEmpty()) return false
        val normalized = candidateUuid.trim().lowercase()
        val window = windowSeconds.coerceAtLeast(1L)
        val center = nowSeconds.coerceAtLeast(0L) / window
        val skew = skewBuckets.coerceAtLeast(0L)
        val start = (center - skew).coerceAtLeast(0L)
        val end = if (Long.MAX_VALUE - center < skew) Long.MAX_VALUE else center + skew
        var matched = false
        var bucket = start
        while (true) {
            val expected = formatUuid(deriveForBucket(secret, bucket))
            if (constantTimeEquals(expected, normalized)) {
                matched = true
            }
            if (bucket == end) break
            bucket++
        }
        return matched
    }

    private fun deriveForBucket(secret: ByteArray, bucket: Long): ByteArray {
        val message = ByteArray(DOMAIN_BYTES.size + 8)
        DOMAIN_BYTES.copyInto(message, 0)
        for (i in 0 until 8) {
            message[DOMAIN_BYTES.size + i] = ((bucket ushr ((7 - i) * 8)) and 0xFFL).toByte()
        }
        val tag = actualHmacSha256Raw(secret, message)
        val uuid = tag.copyOfRange(0, 16)
        uuid[6] = ((uuid[6].toInt() and 0x0F) or 0x40).toByte()
        uuid[8] = ((uuid[8].toInt() and 0x3F) or 0x80).toByte()
        return uuid
    }

    internal fun formatUuid(b: ByteArray): String {
        require(b.size == 16) { "UUID requires 16 bytes" }
        val sb = StringBuilder(36)
        for (i in 0 until 16) {
            if (i == 4 || i == 6 || i == 8 || i == 10) sb.append('-')
            val v = b[i].toInt() and 0xFF
            sb.append(HEX[v ushr 4])
            sb.append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].code xor b[i].code)
        }
        return diff == 0
    }

    private const val HEX = "0123456789abcdef"
}

internal expect fun actualHmacSha256Raw(secret: ByteArray, data: ByteArray): ByteArray

/**
 * Unified, safe optional native bindings facade for `dex-media`, `dex-store`,
 * `dex-win-bridge`, and `dex-mac-bridge`.
 *
 * Every method degrades gracefully to pure-Kotlin/JVM fallbacks whenever native shared
 * libraries (`.so`/`.dll`/`.dylib`) are absent on CI, tests, or unsupported platforms.
 */
expect object NativeBridgeBindings {
    val isMediaBridgeAvailable: Boolean
    val isStoreBridgeAvailable: Boolean
    val isWinBridgeAvailable: Boolean
    val isMacBridgeAvailable: Boolean

    /** Hashes [data] with native BLAKE3 (`dex-media`) when loaded, else SHA-256 hex fallback. */
    fun hashBytesHex(data: ByteArray): String

    /** Hashes the file at [path] with native streaming BLAKE3 when loaded, else streaming SHA-256 hex. */
    fun hashFileHex(path: String): String?

    /** Reads host battery status (native Windows/macOS bridge or `/sys/class/power_supply` fallback). */
    fun queryHostBattery(): HostBatterySnapshot

    /** Runs native Connection Doctor probes when available, or returns null for JVM/Android fallback. */
    fun runHostConnectionDoctor(): NativeDoctorReportDto?

    /** Reads desktop clipboard snapshot including privacy markers and source app when native bridge is loaded. */
    fun readDesktopClipboard(): NativeClipboardSnapshotDto?

    /** Writes UTF-8 text to the desktop clipboard via native bridge when available. */
    fun writeDesktopClipboardText(text: String): Boolean

    /** Writes PNG bytes to the desktop clipboard via native bridge when available. */
    fun writeDesktopClipboardPng(pngBytes: ByteArray): Boolean

    /** Reads active desktop media session (SMTC / macOS Now Playing) when native bridge is loaded. */
    fun getDesktopMediaState(): NativeMediaSessionDto?

    /** Sends a media transport command (`play`, `pause`, `toggle_play_pause`, `next`, `previous`, `seek`, `set_volume`). */
    fun sendDesktopMediaCommand(action: String, positionMs: Long? = null, volumePct: Int? = null): Boolean

    /** Starts advertising the rotating BLE beacon via native bridge; returns active service UUID or null. */
    fun startBleBeacon(secret: ByteArray, epochSeconds: Long, windowSeconds: Long = RotatingBleBeacon.DEFAULT_ROTATION_WINDOW_SECS): String?

    /** Stops active BLE beacon advertising. */
    fun stopBleBeacon(): Boolean

    /** Lists capturable desktop windows for Play on Phone when native bridge is loaded. */
    fun listCaptureWindows(): List<NativeCaptureWindowDto>
}
