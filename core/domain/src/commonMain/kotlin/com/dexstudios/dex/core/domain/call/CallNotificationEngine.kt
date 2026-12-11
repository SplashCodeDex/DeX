package com.dexstudios.dex.core.domain.call

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Platform-neutral state machine tracking incoming and active phone calls across
 * trusted paired peers.
 *
 * Design invariants:
 * - Enforces bounded tracking ([MAX_TRACKED_CALLS]) and photo size caps ([MAX_PHOTO_BASE64_CHARS])
 *   so a misbehaving peer cannot exhaust desktop memory.
 * - Handles Android's two-stage ringing broadcasts seamlessly: a follow-up `RINGING` update for
 *   the same `(deviceFingerprint, callId)` merges caller name/number/photo in place without
 *   resetting `isSilenced` or emitting a duplicate ringing event.
 * - Clearing all calls on peer disconnect prevents ghost ringing overlays if the phone leaves LAN.
 */
class CallNotificationEngine(private val clockMs: () -> Long = { currentTimeMillis() }, @Volatile var actionSender: CallActionSender? = null) {
    private val _activeCalls = MutableStateFlow<Map<String, ActiveCallInfo>>(emptyMap())
    val activeCalls: StateFlow<Map<String, ActiveCallInfo>> = _activeCalls.asStateFlow()

    private val _events = MutableSharedFlow<CallEngineEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<CallEngineEvent> = _events.asSharedFlow()

    /** Applies a validated `call-state` update from a trusted device. */
    fun onRemoteCallState(deviceFingerprint: String, deviceAlias: String, update: CallStateUpdate) {
        val cleanId = update.callId.trim()
        if (deviceFingerprint.isBlank() || cleanId.isBlank()) return

        val key = callKeyOf(deviceFingerprint, cleanId)
        val sanitizedPhoto = update.callerPhotoBase64
            ?.takeIf { it.isNotBlank() && it.length <= MAX_PHOTO_BASE64_CHARS }
        val cleanName = update.callerName?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_CALLER_TEXT_CHARS)
        val cleanNumber = update.callerNumber?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_CALLER_TEXT_CHARS)
        val alias = deviceAlias.trim().ifEmpty { "Phone" }

        when (update.state) {
            CallLifecycleState.ENDED -> {
                var removed: ActiveCallInfo? = null
                _activeCalls.update { current ->
                    removed = current[key]
                    if (removed == null) current else current - key
                }
                if (removed != null) {
                    _events.tryEmit(CallEngineEvent.Ended(key, cleanId, deviceFingerprint))
                }
            }

            CallLifecycleState.RINGING, CallLifecycleState.ACTIVE -> {
                var emittedEvent: CallEngineEvent? = null
                _activeCalls.update { current ->
                    val existing = current[key]
                    if (existing == null && current.size >= MAX_TRACKED_CALLS) {
                        return@update current
                    }

                    val merged = ActiveCallInfo(
                        callKey = key,
                        callId = cleanId,
                        deviceFingerprint = deviceFingerprint,
                        deviceAlias = alias,
                        callerName = cleanName ?: existing?.callerName,
                        callerNumber = cleanNumber ?: existing?.callerNumber,
                        callerPhotoBase64 = sanitizedPhoto ?: existing?.callerPhotoBase64,
                        state = update.state,
                        audioRoute = update.audioRoute,
                        startedAtEpochMs = existing?.startedAtEpochMs ?: (update.timestampMs ?: clockMs()),
                        isSilenced = if (update.state == CallLifecycleState.ACTIVE) true else (existing?.isSilenced ?: false),
                    )

                    emittedEvent = when {
                        existing == null && update.state == CallLifecycleState.RINGING -> CallEngineEvent.Ringing(merged)

                        existing == null && update.state == CallLifecycleState.ACTIVE -> CallEngineEvent.Active(merged)

                        existing != null && existing.state != CallLifecycleState.ACTIVE && update.state == CallLifecycleState.ACTIVE ->
                            CallEngineEvent.Active(merged)

                        else -> CallEngineEvent.Updated(merged)
                    }

                    current + (key to merged)
                }
                emittedEvent?.let { _events.tryEmit(it) }
            }
        }
    }

    /** Clears any active or ringing calls owned by [deviceFingerprint] after socket disconnect. */
    fun onDeviceDisconnected(deviceFingerprint: String) {
        if (deviceFingerprint.isBlank()) return
        val removed = mutableListOf<ActiveCallInfo>()
        _activeCalls.update { current ->
            removed.clear()
            val remaining = LinkedHashMap<String, ActiveCallInfo>(current.size)
            for ((k, v) in current) {
                if (v.deviceFingerprint == deviceFingerprint) {
                    removed.add(v)
                } else {
                    remaining[k] = v
                }
            }
            if (removed.isEmpty()) current else remaining
        }
        for (call in removed) {
            _events.tryEmit(CallEngineEvent.Ended(call.callKey, call.callId, call.deviceFingerprint))
        }
    }

    /** Marks a ringing call silenced locally and forwards the action to the phone. */
    suspend fun sendAction(deviceFingerprint: String, callId: String, action: CallAction): Boolean {
        val key = callKeyOf(deviceFingerprint, callId)
        val tracked = _activeCalls.value[key] ?: return false

        if (action == CallAction.SILENCE && !tracked.isSilenced) {
            var updatedCall: ActiveCallInfo? = null
            _activeCalls.update { current ->
                val cur = current[key] ?: return@update current
                val next = cur.copy(isSilenced = true)
                updatedCall = next
                current + (key to next)
            }
            updatedCall?.let { _events.tryEmit(CallEngineEvent.Silenced(it)) }
        }

        val sender = actionSender ?: return false
        return sender.sendCallAction(deviceFingerprint, callId, action)
    }

    /** Resets all tracked calls (intended for test teardown). */
    fun reset() {
        _activeCalls.value = emptyMap()
    }

    companion object {
        const val MAX_TRACKED_CALLS = 8
        const val MAX_PHOTO_BASE64_CHARS = 96_000
        const val MAX_CALLER_TEXT_CHARS = 128

        fun callKeyOf(deviceFingerprint: String, callId: String): String = "$deviceFingerprint:$callId"

        private fun currentTimeMillis(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()
    }
}
