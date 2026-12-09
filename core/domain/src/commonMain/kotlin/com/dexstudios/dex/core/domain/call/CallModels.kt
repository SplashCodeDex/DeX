package com.dexstudios.dex.core.domain.call

import com.dexstudios.dex.core.protocol.FieldNames

/** Lifecycle phase of a phone call reported by a trusted mobile peer. */
enum class CallLifecycleState(val wireValue: String) {
    RINGING(FieldNames.CALL_STATE_RINGING),
    ACTIVE(FieldNames.CALL_STATE_ACTIVE),
    ENDED(FieldNames.CALL_STATE_ENDED),
    ;

    companion object {
        fun fromWire(value: String?): CallLifecycleState? = entries.firstOrNull { it.wireValue == value }
    }
}

/** Control command sent from the desktop to a trusted phone for an active or ringing call. */
enum class CallAction(val wireValue: String) {
    ANSWER(FieldNames.CALL_ACTION_ANSWER),
    DECLINE(FieldNames.CALL_ACTION_DECLINE),
    SILENCE(FieldNames.CALL_ACTION_SILENCE),
    END(FieldNames.CALL_ACTION_END),
    ;

    companion object {
        fun fromWire(value: String?): CallAction? = entries.firstOrNull { it.wireValue == value }
    }
}

/** Where call audio will route when answered so the desktop UI stays honest. */
enum class CallAudioRoute(val wireValue: String) {
    PHONE(FieldNames.AUDIO_ROUTE_PHONE),
    BLUETOOTH_PC(FieldNames.AUDIO_ROUTE_BLUETOOTH_PC),
    ;

    companion object {
        fun fromWire(value: String?): CallAudioRoute = entries.firstOrNull { it.wireValue == value } ?: PHONE
    }
}

/** Raw decoded `call-state` payload arriving from a trusted peer. */
data class CallStateUpdate(
    val callId: String,
    val state: CallLifecycleState,
    val callerName: String? = null,
    val callerNumber: String? = null,
    val callerPhotoBase64: String? = null,
    val audioRoute: CallAudioRoute = CallAudioRoute.PHONE,
    val timestampMs: Long? = null,
)

/** Live desktop view of an incoming or active call on a paired phone. */
data class ActiveCallInfo(
    val callKey: String,
    val callId: String,
    val deviceFingerprint: String,
    val deviceAlias: String,
    val callerName: String?,
    val callerNumber: String?,
    val callerPhotoBase64: String?,
    val state: CallLifecycleState,
    val audioRoute: CallAudioRoute,
    val startedAtEpochMs: Long,
    val isSilenced: Boolean = false,
) {
    val displayTitle: String
        get() = callerName?.takeIf { it.isNotBlank() }
            ?: callerNumber?.takeIf { it.isNotBlank() }
            ?: "Unknown Caller"

    val displaySubtitle: String
        get() {
            val number = callerNumber?.takeIf { it.isNotBlank() }
            val hasName = !callerName.isNullOrBlank()
            val statusPrefix = when (state) {
                CallLifecycleState.RINGING -> "Incoming call"
                CallLifecycleState.ACTIVE -> "On call"
                CallLifecycleState.ENDED -> "Call ended"
            }
            return when {
                hasName && number != null -> "$number • $deviceAlias"
                else -> "$statusPrefix • $deviceAlias"
            }
        }

    /** Honest action button label: never claims PC audio unless HFP is actually active. */
    val answerActionLabel: String
        get() = when (audioRoute) {
            CallAudioRoute.BLUETOOTH_PC -> "Answer"
            CallAudioRoute.PHONE -> "Answer on Phone"
        }
}

/** Domain events emitted by [CallNotificationEngine] for UI/sound bridges. */
sealed interface CallEngineEvent {
    data class Ringing(val call: ActiveCallInfo) : CallEngineEvent
    data class Updated(val call: ActiveCallInfo) : CallEngineEvent
    data class Active(val call: ActiveCallInfo) : CallEngineEvent
    data class Silenced(val call: ActiveCallInfo) : CallEngineEvent
    data class Ended(val callKey: String, val callId: String, val deviceFingerprint: String) : CallEngineEvent
}

/** Port for dispatching a `call-action` back to a trusted phone session. */
fun interface CallActionSender {
    suspend fun sendCallAction(deviceFingerprint: String, callId: String, action: CallAction): Boolean
}
