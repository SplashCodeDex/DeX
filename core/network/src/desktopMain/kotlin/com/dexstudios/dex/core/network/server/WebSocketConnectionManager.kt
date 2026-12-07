package com.dexstudios.dex.core.network.server

import com.dexstudios.dex.core.network.RegisterDto
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.ConcurrentHashMap

sealed class ConnectionEvent {
    data class Connected(val fingerprint: String) : ConnectionEvent()
    data class Disconnected(val fingerprint: String) : ConnectionEvent()
}

/**
 * A connected control-plane session.
 *
 * [trusted] means the handshake presented proof of trust: the bearer token equaled our
 * googleSub / identityHash (same-account auto-trust) or the fingerprint's paired token.
 * Only trusted sessions receive transfer prompts, hosted-file pushes and roster data;
 * untrusted sessions may only run the pairing handshake until the PIN is proven.
 *
 * [identityToken] records WHICH of our identity tokens the peer presented (when any) so
 * same-email roster membership can be derived without trusting client claims.
 */
class SessionHolder(val session: WebSocketSession, val trusted: Boolean, val identityToken: String?, val mutex: Mutex = Mutex())

object WebSocketConnectionManager {
    private val sessions = ConcurrentHashMap<String, SessionHolder>()

    private val _events = MutableSharedFlow<ConnectionEvent>(extraBufferCapacity = 64)
    val events = _events.asSharedFlow()

    private val _connectedFingerprintsFlow = MutableStateFlow<Set<String>>(emptySet())
    val connectedFingerprintsFlow: StateFlow<Set<String>> = _connectedFingerprintsFlow.asStateFlow()

    private val _trustedFingerprintsFlow = MutableStateFlow<Set<String>>(emptySet())
    val trustedFingerprintsFlow: StateFlow<Set<String>> = _trustedFingerprintsFlow.asStateFlow()

    private fun syncFlows() {
        _connectedFingerprintsFlow.value = sessions.keys.toSet()
        _trustedFingerprintsFlow.value = sessions.filterValues { it.trusted }.keys.toSet()
    }

    /**
     * Registers a session for [fingerprint]. Returns false when an active session for the
     * same fingerprint already exists — the caller must refuse the new connection instead
     * of silently replacing the slot, otherwise any LAN peer that knows a victim's
     * (publicly broadcast) fingerprint could hijack its prompts and pull tokens.
     */
    fun register(fingerprint: String, session: WebSocketSession, trusted: Boolean, identityToken: String? = null): Boolean {
        // Evict dead or cancelled prior sessions so reconnecting peers aren't locked out
        val existing = sessions[fingerprint]
        if (existing != null) {
            val isInactive = runCatching { !existing.session.isActive }.getOrDefault(false)
            if (isInactive) {
                sessions.remove(fingerprint)
            }
        }
        val added = sessions.putIfAbsent(fingerprint, SessionHolder(session, trusted, identityToken)) == null
        if (added) {
            syncFlows()
            if (trusted) {
                _events.tryEmit(ConnectionEvent.Connected(fingerprint))
            }
        }
        return added
    }

    /** Upgrades a session to trusted after the pairing PIN has been proven. */
    fun markTrusted(fingerprint: String, identityToken: String? = null) {
        sessions.computeIfPresent(fingerprint) { _, holder ->
            SessionHolder(holder.session, true, identityToken ?: holder.identityToken, holder.mutex)
        }
        syncFlows()
        _events.tryEmit(ConnectionEvent.Connected(fingerprint))
    }

    /** Downgrades a session to untrusted (peer-initiated revocation); prompts stop flowing. */
    fun markUntrusted(fingerprint: String) {
        sessions.computeIfPresent(fingerprint) { _, holder ->
            if (!holder.trusted) holder else SessionHolder(holder.session, false, null, holder.mutex)
        }
        syncFlows()
    }

    /**
     * Removes [fingerprint]'s slot ONLY when [session] is the connection that owns it.
     *
     * Registration evicts an inactive holder so a reconnecting peer is not locked out, which
     * means the slot can legitimately belong to a NEWER connection by the time the older
     * connection's cleanup runs (its reader loop ends after the eviction, and the `finally`
     * can land arbitrarily later). An unconditional removal would therefore delete the
     * replacement session and silently break its prompts, roster and connection status.
     */
    fun unregister(fingerprint: String, session: WebSocketSession) {
        var owned = false
        sessions.compute(fingerprint) { _, holder ->
            when {
                holder == null -> null

                holder.session === session -> {
                    owned = true
                    null
                }

                else -> holder
            }
        }
        if (owned) {
            syncFlows()
            _events.tryEmit(ConnectionEvent.Disconnected(fingerprint))
        }
    }

    fun isConnected(fingerprint: String): Boolean = sessions.containsKey(fingerprint)

    fun isTrusted(fingerprint: String): Boolean = sessions[fingerprint]?.trusted == true

    fun holderOf(fingerprint: String): SessionHolder? = sessions[fingerprint]

    fun connectedFingerprints(): Set<String> = sessions.keys.toSet()

    fun trustedFingerprints(): Set<String> = sessions.filterValues { it.trusted }.keys.toSet()

    suspend fun sendRequest(fingerprint: String, json: String): Boolean {
        val holder = sessions[fingerprint] ?: return false
        return trySend(holder, json)
    }

    /** Sends only to sessions that completed the trust handshake. */
    suspend fun sendToTrusted(fingerprint: String, json: String): Boolean {
        val holder = sessions[fingerprint] ?: return false
        if (!holder.trusted) return false
        return trySend(holder, json)
    }

    suspend fun broadcastToPaired(json: String): Boolean {
        if (sessions.isEmpty()) return false
        var sentAny = false
        // Session-level proof is mandatory: persistence alone (paired fingerprint on disk)
        // must never qualify a live session whose handshake/identity-proof did not pass —
        // otherwise a reconnecting stranger holding nothing receives clipboard/mirror pushes.
        for ((_, holder) in sessions) {
            if (holder.trusted && trySend(holder, json)) {
                sentAny = true
            }
        }
        return sentAny
    }

    private suspend fun trySend(holder: SessionHolder, json: String): Boolean = try {
        holder.mutex.withLock {
            holder.session.send(Frame.Text(json))
        }
        true
    } catch (_: Exception) {
        false
    }
}

object DexRequestStore {
    /** Unanswered requests older than this are cancelled so vanished peers cannot leak slots. */
    private const val PENDING_TTL_MS = 5 * 60 * 1000L
    private const val SWEEP_INTERVAL_MS = 10_000L

    private val pendingRequests = ConcurrentHashMap<String, CompletableDeferred<JsonObject>>()
    private val requestTimestamps = ConcurrentHashMap<String, Long>()
    private val lastSweepMs = java.util.concurrent.atomic.AtomicLong(0L)

    fun createRequest(requestId: String): CompletableDeferred<JsonObject> {
        sweepExpired()
        val deferred = CompletableDeferred<JsonObject>()
        pendingRequests[requestId] = deferred
        requestTimestamps[requestId] = System.currentTimeMillis()
        return deferred
    }

    fun completeRequest(requestId: String, response: JsonObject) {
        requestTimestamps.remove(requestId)
        pendingRequests.remove(requestId)?.complete(response)
    }

    fun cancelRequest(requestId: String) {
        pendingRequests.remove(requestId)?.cancel()
        requestTimestamps.remove(requestId)
    }

    private fun sweepExpired() {
        if (requestTimestamps.isEmpty()) return
        val now = System.currentTimeMillis()
        val last = lastSweepMs.get()
        if (now - last < SWEEP_INTERVAL_MS || !lastSweepMs.compareAndSet(last, now)) return
        for ((id, ts) in requestTimestamps) {
            if (now - ts > PENDING_TTL_MS) {
                cancelRequest(id)
            }
        }
    }
}
