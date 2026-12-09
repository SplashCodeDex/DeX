package com.dexstudios.dex.core.network.quic

import co.touchlab.kermit.Logger
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions

/**
 * Persistent Trust-On-First-Use (TOFU) SHA-256 leaf-certificate pin store for Desktop
 * HTTP/3 (QUIC) peers, mirroring Android's `PinnedTrustManager` and Rust's `normalize_host`.
 *
 * Pins are persisted synchronously as JSON at `~/.dex/security/cert_pins.json` using atomic
 * temp-file writes so pinned peer identities survive process restarts without leaving
 * partial files on crashes.
 */
class DesktopCertPinStore(private val storageFile: File = DEFAULT_PIN_FILE) {

    private val lock = Any()
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }
    private val mapSerializer = MapSerializer(String.serializer(), String.serializer())
    private val pins = LinkedHashMap<String, String>()

    init {
        loadFromDisk()
    }

    private fun loadFromDisk() {
        synchronized(lock) {
            pins.clear()
            if (!storageFile.isFile) return
            runCatching {
                val raw = storageFile.readText(Charsets.UTF_8)
                if (raw.isBlank()) return@runCatching
                val decoded = json.decodeFromString(mapSerializer, raw)
                for ((rawHost, rawPin) in decoded) {
                    val host = normalizeHost(rawHost)
                    val pin = rawPin.trim().lowercase()
                    if (host.isNotEmpty() && isValidSha256Hex(pin)) {
                        pins[host] = pin
                    }
                }
            }.onFailure { e ->
                Logger.w("[$TAG] Failed to load persisted cert pins from ${storageFile.absolutePath}; starting empty: ${e.message}")
                pins.clear()
            }
        }
    }

    /** Returns the stored lowercase 64-char SHA-256 hex pin for [host], or `null` if unpinned. */
    fun getPin(host: String): String? {
        val norm = normalizeHost(host)
        if (norm.isEmpty()) return null
        synchronized(lock) {
            return pins[norm]
        }
    }

    /**
     * Atomically records a TOFU pin learned over Rust QUIC if no pin exists for [host] yet.
     *
     * Returns `true` if the pin was newly stored or already matched [sha256Hex]; returns `false`
     * if [host] is blank, [sha256Hex] is invalid, or a DIFFERENT pin is already stored for [host].
     */
    fun savePinIfAbsent(host: String, sha256Hex: String): Boolean {
        val normHost = normalizeHost(host)
        val normalizedPin = sha256Hex.trim().lowercase()
        if (normHost.isEmpty() || !isValidSha256Hex(normalizedPin)) return false

        synchronized(lock) {
            val existing = pins[normHost]
            return when {
                existing == null -> {
                    pins[normHost] = normalizedPin
                    persistLocked()
                    Logger.i("[$TAG] TLS/QUIC: pinned certificate for $normHost (${normalizedPin.take(12)}...)")
                    true
                }

                existing.equals(normalizedPin, ignoreCase = true) -> true

                else -> {
                    Logger.w(
                        "[$TAG] TLS/QUIC: pin conflict for $normHost " +
                            "(stored ${existing.take(12)}..., observed ${normalizedPin.take(12)}...)",
                    )
                    false
                }
            }
        }
    }

    /** Drops the stored pin for a single [host] from both disk and Rust QUIC. */
    fun clearHost(host: String) {
        val normHost = normalizeHost(host)
        if (normHost.isEmpty()) return
        synchronized(lock) {
            if (pins.remove(normHost) != null) {
                persistLocked()
            }
        }
        NativeQuicBridge.clearHostPinIfLoaded(normHost)
        Logger.i("[$TAG] Cleared pinned certificate for $normHost")
    }

    /** Drops every stored pin so the next connection re-pins (trust-on-first-use again). */
    fun clearAll() {
        synchronized(lock) {
            pins.clear()
            val deleted = runCatching {
                !storageFile.exists() || Files.deleteIfExists(storageFile.toPath())
            }.getOrDefault(false)
            if (!deleted && storageFile.exists()) {
                persistLocked()
            }
        }
        NativeQuicBridge.clearAllPinsIfLoaded()
        Logger.i("[$TAG] Cleared all pinned certificates")
    }

    private fun persistLocked() {
        val parent = storageFile.absoluteFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val targetDir = parent?.toPath() ?: storageFile.toPath().toAbsolutePath().parent
        val tmpPath = Files.createTempFile(targetDir, "${storageFile.name}.", ".tmp")
        try {
            val encoded = json.encodeToString(mapSerializer, pins.toMap())
            Files.writeString(tmpPath, encoded, Charsets.UTF_8)
            runCatching {
                Files.setPosixFilePermissions(tmpPath, PosixFilePermissions.fromString("rw-------"))
            }
            try {
                Files.move(tmpPath, storageFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmpPath, storageFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            runCatching { Files.deleteIfExists(tmpPath) }
            Logger.w("[$TAG] Failed to persist cert pins to ${storageFile.absolutePath}: ${e.message}")
        }
    }

    companion object {
        private const val TAG = "DesktopCertPinStore"

        val DEFAULT_PIN_FILE: File
            get() = File(File(System.getProperty("user.home"), ".dex/security"), "cert_pins.json")

        internal fun normalizeHost(host: String): String =
            host.trim().removePrefix("[").removeSuffix("]").lowercase()

        internal fun isValidSha256Hex(hex: String): Boolean =
            hex.length == 64 && hex.all { it in '0'..'9' || it in 'a'..'f' }
    }
}
