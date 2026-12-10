package com.dexstudios.dex.core.data

/**
 * Android JNI bridge matching `native/dex-store/src/jni_bridge.rs`.
 * Degrades cleanly to [isAvailable] == false when `libdex_store.so` is not packaged.
 */
object NativeStoreBridge {
    private val loaded: Boolean by lazy {
        try {
            System.loadLibrary("dex_store")
            nativePing()
        } catch (_: Throwable) {
            false
        }
    }

    fun isAvailable(): Boolean = loaded

    @JvmStatic
    external fun nativePing(): Boolean

    @JvmStatic
    external fun nativeGetLastError(): String?

    @JvmStatic
    external fun nativeOpen(path: String, key32: ByteArray): Long

    @JvmStatic
    external fun nativeClose(handle: Long)

    @JvmStatic
    external fun nativeCompact(handle: Long): Boolean

    @JvmStatic
    external fun nativeSetClipboardPolicy(handle: Long, policyJson: String): Boolean

    @JvmStatic
    external fun nativeInsertClipboardItem(handle: Long, itemJson: String, nowMs: Long): String?

    @JvmStatic
    external fun nativeListClipboard(handle: Long, query: String?, nowMs: Long, limit: Int): String?

    @JvmStatic
    external fun nativeSetClipboardPin(handle: Long, id: String, pinned: Boolean): Boolean

    @JvmStatic
    external fun nativeReorderClipboardPins(handle: Long, idsJson: String): Boolean

    @JvmStatic
    external fun nativeUpsertTimeline(handle: Long, entryJson: String): Boolean

    @JvmStatic
    external fun nativeQueryTimeline(handle: Long, queryJson: String): String?

    @JvmStatic
    external fun nativeEnqueueOffline(handle: Long, itemJson: String): Boolean

    @JvmStatic
    external fun nativeNextDrainBatch(handle: Long, targetFingerprint: String, laneCode: Int, nowMs: Long, limit: Int): String?

    @JvmStatic
    external fun nativeVerifyQueueIntegrity(handle: Long, queueId: String): String?

    @JvmStatic
    external fun nativeCancelQueueItem(handle: Long, queueId: String): Boolean

    @JvmStatic
    external fun nativeCancelAllQueue(handle: Long, targetFingerprint: String?): Int

    @JvmStatic
    external fun nativeMarkQueueDelivered(handle: Long, queueId: String): Boolean

    @JvmStatic
    external fun nativeRecordPhotoBackup(handle: Long, recordJson: String): Boolean

    @JvmStatic
    external fun nativeFindPhotoBackup(handle: Long, mediaId: String, byteSize: Long, mtimeMs: Long, blake3Hex: String?): String?

    @JvmStatic
    external fun nativeRecordNotification(handle: Long, notifJson: String): Boolean

    @JvmStatic
    external fun nativeSearchNotifications(handle: Long, query: String?, limit: Int): String?
}
