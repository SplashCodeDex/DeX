package com.dexstudios.dex.core.network.server

import co.touchlab.kermit.Logger
import com.dexstudios.dex.core.network.quic.NativeQuicBridge
import com.dexstudios.dex.core.network.services.LocalMediaStreamRegistrar
import java.io.File
import java.nio.file.Path
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/** One authorized local media file entry bound to an unguessable stream token. */
data class RegisteredMediaStream(val token: String, val sessionId: String, val canonicalFile: File, val mimeType: String, val expiresAtMillis: Long)

/**
 * Security-hardened registry for "Play on Phone" local media byte-range streaming.
 *
 * Security invariants:
 * - Never exposes raw filesystem paths on the wire; each registered file receives a
 *   cryptographically random 192-bit URL-safe token.
 * - Resolves `canonicalFile` and verifies it is a regular readable file (rejecting directories,
 *   null bytes, and traversal outside optional [allowedRoots]).
 * - Enforces bounded TTL expiry so abandoned sessions automatically stop serving.
 * - Mirrors registration into Rust `dex-quic` (`NativeQuicBridge.registerMediaFileIfLoaded`)
 *   when the HTTP/3 QUIC server is active.
 */
class MediaStreamRegistry(private val allowedRoots: List<Path> = emptyList(), private val ttlMillis: Long = DEFAULT_TTL_MS, private val nowMillis: () -> Long = { System.currentTimeMillis() }) :
    LocalMediaStreamRegistrar {
    private val byToken = ConcurrentHashMap<String, RegisteredMediaStream>()
    private val tokenBySession = ConcurrentHashMap<String, String>()
    private val secureRandom = SecureRandom()

    override fun registerFile(sessionId: String, localFilePath: String, mimeType: String, bearerToken: String): String? {
        if (sessionId.isBlank() || localFilePath.isBlank() || localFilePath.contains('\u0000')) {
            return null
        }
        val canonical = resolveConfinedCanonicalFile(localFilePath) ?: return null

        // Replace any previous registration for this sessionId.
        unregisterSession(sessionId)

        val token = generateSecureToken()
        val entry = RegisteredMediaStream(
            token = token,
            sessionId = sessionId,
            canonicalFile = canonical,
            mimeType = mimeType.ifBlank { "application/octet-stream" },
            expiresAtMillis = nowMillis() + ttlMillis,
        )
        byToken[token] = entry
        tokenBySession[sessionId] = token

        // Mirror to Rust HTTP/3 QUIC server when bearer meets the >=16 printable ASCII requirement.
        if (bearerToken.length >= 16 && bearerToken.all { it.code in 0x21..0x7E }) {
            NativeQuicBridge.registerMediaFileIfLoaded(
                token = token,
                filePath = canonical.absolutePath,
                contentType = entry.mimeType,
                bearerToken = bearerToken,
            )
        }
        return "$STREAM_ROUTE_PREFIX$token"
    }

    /** Looks up a live, non-expired stream entry by unguessable [token]. */
    fun resolve(token: String): RegisteredMediaStream? {
        if (token.isBlank() || !SAFE_TOKEN_REGEX.matches(token)) return null
        val entry = byToken[token] ?: return null
        if (nowMillis() >= entry.expiresAtMillis) {
            removeToken(token)
            return null
        }
        // Re-verify canonical file is still confined and exists as a regular file.
        val verified = resolveConfinedCanonicalFile(entry.canonicalFile.absolutePath)
        if (verified == null || verified != entry.canonicalFile) {
            removeToken(token)
            return null
        }
        return entry
    }

    override fun unregisterSession(sessionId: String) {
        val token = tokenBySession.remove(sessionId) ?: return
        removeToken(token)
    }

    fun clear() {
        val tokens = byToken.keys.toList()
        byToken.clear()
        tokenBySession.clear()
        tokens.forEach { NativeQuicBridge.unregisterMediaFileIfLoaded(it) }
    }

    private fun removeToken(token: String) {
        val removed = byToken.remove(token)
        if (removed != null) {
            tokenBySession.remove(removed.sessionId, token)
        }
        NativeQuicBridge.unregisterMediaFileIfLoaded(token)
    }

    internal fun resolveConfinedCanonicalFile(rawPath: String): File? {
        if (rawPath.contains('\u0000')) return null
        val canonical = runCatching { File(rawPath).canonicalFile }.getOrNull() ?: return null
        if (!canonical.exists() || !canonical.isFile || !canonical.canRead()) {
            Logger.w("[MediaStreamRegistry] Rejected non-file or unreadable media path")
            return null
        }
        if (allowedRoots.isNotEmpty()) {
            val canonicalPath = canonical.toPath().normalize()
            val insideAllowedRoot = allowedRoots.any { root ->
                val canonicalRoot = runCatching { root.toFile().canonicalFile.toPath().normalize() }.getOrNull()
                canonicalRoot != null && canonicalPath.startsWith(canonicalRoot)
            }
            if (!insideAllowedRoot) {
                Logger.w("[MediaStreamRegistry] Rejected media file outside allowed roots")
                return null
            }
        }
        return canonical
    }

    private fun generateSecureToken(): String {
        val bytes = ByteArray(24)
        secureRandom.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    companion object {
        const val STREAM_ROUTE_PREFIX = "/api/dex/media/stream/"
        const val DEFAULT_TTL_MS = 4L * 60L * 60L * 1000L
        private val SAFE_TOKEN_REGEX = Regex("^[A-Za-z0-9_-]{16,128}$")
    }
}
