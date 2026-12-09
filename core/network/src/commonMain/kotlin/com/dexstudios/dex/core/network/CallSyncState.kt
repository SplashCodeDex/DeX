package com.dexstudios.dex.core.network

import com.dexstudios.dex.core.domain.call.ActiveCallInfo
import com.dexstudios.dex.core.domain.call.CallAction
import com.dexstudios.dex.core.domain.call.CallActionSender
import com.dexstudios.dex.core.domain.call.CallEngineEvent
import com.dexstudios.dex.core.domain.call.CallNotificationEngine
import com.dexstudios.dex.core.domain.call.CallStateUpdate
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Process-wide hub for live phone call notifications and desktop-to-phone call controls.
 *
 * Mirrors [ClipboardSyncState]: owns the single [CallNotificationEngine] shared by the
 * WebSocket receive path (`WebSocketRoutes`) and the desktop overlay bridge
 * (`CallOverlayBridge`).
 */
object CallSyncState {
    val engine: CallNotificationEngine = CallNotificationEngine()

    val activeCalls: StateFlow<Map<String, ActiveCallInfo>>
        get() = engine.activeCalls

    val events: SharedFlow<CallEngineEvent>
        get() = engine.events

    var actionSender: CallActionSender?
        get() = engine.actionSender
        set(value) {
            engine.actionSender = value
        }

    fun onRemoteCallState(deviceFingerprint: String, deviceAlias: String, update: CallStateUpdate) {
        engine.onRemoteCallState(deviceFingerprint, deviceAlias, update)
    }

    fun onDeviceDisconnected(deviceFingerprint: String) {
        engine.onDeviceDisconnected(deviceFingerprint)
    }

    suspend fun sendAction(deviceFingerprint: String, callId: String, action: CallAction): Boolean = engine.sendAction(deviceFingerprint, callId, action)

    fun reset() {
        engine.reset()
    }
}
