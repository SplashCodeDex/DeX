package com.dexstudios.dex.core.network

import com.dexstudios.dex.core.protocol.FieldNames
import kotlinx.coroutines.flow.StateFlow

data class MirrorConfig(
    val width: Int,
    val height: Int,
    val fps: Int,
    val quicStreamPort: Int? = null,
    val codec: String = FieldNames.CODEC_H264,
    val audioEnabled: Boolean = false,
    val audioCodec: String? = null,
    val bitrateBps: Int? = null,
)

interface IMirrorEngine {
    val latestFrame: StateFlow<ByteArray?>
    val config: StateFlow<MirrorConfig?>
    var textSender: ((String) -> Unit)?
    var frameSender: ((ByteArray) -> Unit)?
    fun updateConfig(width: Int, height: Int, fps: Int)
    fun updateStreamConfig(config: MirrorConfig) {
        updateConfig(config.width, config.height, config.fps)
    }
    fun stop()
    fun receiveFrame(frame: ByteArray)

    companion object {
        /** Hard upper bound (4 MiB) on an inbound binary mirror frame before decoding. */
        const val MAX_MIRROR_FRAME_BYTES = 4 * 1024 * 1024
    }
}
