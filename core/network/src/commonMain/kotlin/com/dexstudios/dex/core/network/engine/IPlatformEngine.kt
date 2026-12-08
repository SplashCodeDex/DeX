package com.dexstudios.dex.core.network.engine

import com.dexstudios.dex.core.network.DeXPorts
import com.dexstudios.dex.core.network.PullFileDto
import kotlinx.serialization.json.JsonObject

interface IPlatformEngine {
    fun showPairingRequestNotification(alias: String)
    fun cancelPairingNotification()
    fun showIncomingFileNotification(sessionId: String, notificationId: Int, fileCount: Int)

    /**
     * Legacy WPF parity: when the desktop issues a PIN for a phone to type, a system toast
     * announced "Enter PIN {pin} on {alias}". Default no-op so platform backends without a
     * notification surface stay silent.
     */
    fun showPairingPinNotification(pin: String, alias: String) {}

    fun setClipboardText(text: String)

    fun downloadBatch(senderIp: String, port: Int, tcpFallbackPort: Int, files: List<PullFileDto>, fingerprint: String, sourceAlias: String, quicPort: Int = DeXPorts.QUIC)
    fun downloadWanRelay(sessionId: String, streamToken: String, relayUrl: String, fileName: String, totalBytes: Long, fingerprint: String, sourceAlias: String) {}

    fun handleFileExplorerRequest(type: String, data: JsonObject)

    fun handleMirrorStart()
    fun handleMirrorStop()
}
