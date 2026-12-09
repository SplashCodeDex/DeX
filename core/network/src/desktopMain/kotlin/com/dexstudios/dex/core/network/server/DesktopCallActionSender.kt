package com.dexstudios.dex.core.network.server

import com.dexstudios.dex.core.domain.call.CallAction
import com.dexstudios.dex.core.domain.call.CallActionSender
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import kotlinx.serialization.json.put

/**
 * Desktop adapter for [CallActionSender]: encodes canonical `call-action` frames and
 * transmits them ONLY over sessions that proved trust ([WebSocketConnectionManager.sendToTrusted]).
 */
object DesktopCallActionSender : CallActionSender {
    override suspend fun sendCallAction(deviceFingerprint: String, callId: String, action: CallAction): Boolean {
        val frame = ProtocolEnvelope.envelopeOf(MessageTypes.CALL_ACTION) {
            put(FieldNames.CALL_ID, callId)
            put(FieldNames.CALL_ACTION, action.wireValue)
        }
        return WebSocketConnectionManager.sendToTrusted(deviceFingerprint, frame)
    }
}
