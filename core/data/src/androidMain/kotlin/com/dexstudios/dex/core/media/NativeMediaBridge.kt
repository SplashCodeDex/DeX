package com.dexstudios.dex.core.media

/**
 * Android JNI bridge matching `native/dex-media/src/jni_bridge.rs`.
 * Degrades cleanly to [isAvailable] == false when `libdex_media.so` is not packaged.
 */
object NativeMediaBridge {
    private val loaded: Boolean by lazy {
        try {
            System.loadLibrary("dex_media")
            nativePing()
        } catch (_: Throwable) {
            false
        }
    }

    fun isAvailable(): Boolean = loaded

    fun hashBytesHexOrNull(data: ByteArray): String? = if (isAvailable()) runCatching { nativeHashBytesHex(data) }.getOrNull() else null

    fun hashFileHexOrNull(path: String): String? = if (isAvailable()) runCatching { nativeHashFileHex(path) }.getOrNull() else null

    @JvmStatic
    external fun nativePing(): Boolean

    @JvmStatic
    external fun nativeHashBytesHex(data: ByteArray): String?

    @JvmStatic
    external fun nativeHashFileHex(path: String): String?

    @JvmStatic
    external fun nativeHasherOpen(): Long

    @JvmStatic
    external fun nativeHasherUpdate(handle: Long, data: ByteArray, len: Int): Boolean

    @JvmStatic
    external fun nativeHasherFinishHex(handle: Long): String?

    @JvmStatic
    external fun nativeInspectAnnexB(codec: Int, data: ByteArray): Long

    @JvmStatic
    external fun nativePacerCreate(minDelayUs: Long, maxDelayUs: Long, targetFps: Int, maxBufferedFrames: Int): Long

    @JvmStatic
    external fun nativePacerPush(handle: Long, seq: Int, ptsUs: Long, arrivalUs: Long, isKeyframe: Boolean, data: ByteArray): Int

    @JvmStatic
    external fun nativePacerPopReady(handle: Long, nowUs: Long): ByteArray?

    @JvmStatic
    external fun nativePacerDestroy(handle: Long)

    @JvmStatic
    external fun nativeMp4Create(path: String, width: Int, height: Int, fps: Int, audioCodec: Int, audioSampleRate: Int, audioChannels: Int): Long

    @JvmStatic
    external fun nativeMp4WriteVideoAnnexB(handle: Long, ptsUs: Long, data: ByteArray): Int

    @JvmStatic
    external fun nativeMp4WriteAudio(handle: Long, ptsUs: Long, data: ByteArray): Int

    @JvmStatic
    external fun nativeMp4Finish(handle: Long): Boolean

    @JvmStatic
    external fun nativeMp4Abort(handle: Long)
}
