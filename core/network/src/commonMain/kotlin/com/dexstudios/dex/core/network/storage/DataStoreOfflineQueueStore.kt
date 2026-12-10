package com.dexstudios.dex.core.network.storage

import com.dexstudios.dex.core.data.DataStoreOfflineQueueStorage
import com.dexstudios.dex.core.data.StoredOfflineQueueRecord
import com.dexstudios.dex.core.domain.queue.OfflineQueueItem
import com.dexstudios.dex.core.domain.queue.OfflineQueueItemKind
import com.dexstudios.dex.core.domain.queue.OfflineQueueStore
import com.dexstudios.dex.core.domain.queue.QueueItemState

/**
 * Domain [OfflineQueueStore] adapter backed by [DataStoreOfflineQueueStorage] in `:core:data`.
 */
class DataStoreOfflineQueueStore(private val storage: DataStoreOfflineQueueStorage) : OfflineQueueStore {

    override suspend fun loadAll(): List<OfflineQueueItem> = storage.loadAll().mapNotNull { it.toDomainOrNull() }

    override suspend fun upsert(item: OfflineQueueItem) {
        storage.upsert(item.toStored())
    }

    override suspend fun delete(queueId: String) {
        storage.delete(queueId)
    }

    override suspend fun deleteForTarget(targetFingerprint: String) {
        storage.deleteForTarget(targetFingerprint)
    }

    override suspend fun clear() {
        storage.clear()
    }

    private fun StoredOfflineQueueRecord.toDomainOrNull(): OfflineQueueItem? {
        val parsedKind = runCatching { OfflineQueueItemKind.valueOf(kind) }.getOrNull() ?: return null
        val parsedState = runCatching { QueueItemState.valueOf(state) }.getOrElse { QueueItemState.PENDING }
        return OfflineQueueItem(
            queueId = queueId,
            targetFingerprint = targetFingerprint,
            kind = parsedKind,
            payloadRef = payloadRef,
            displayName = displayName,
            expectedMtimeMillis = expectedMtimeMillis,
            expectedByteSize = expectedByteSize,
            createdAtMillis = createdAtMillis,
            expiresAtMillis = expiresAtMillis,
            state = parsedState,
            failureReason = failureReason,
        )
    }

    private fun OfflineQueueItem.toStored(): StoredOfflineQueueRecord = StoredOfflineQueueRecord(
        queueId = queueId,
        targetFingerprint = targetFingerprint,
        kind = kind.name,
        payloadRef = payloadRef,
        displayName = displayName,
        expectedMtimeMillis = expectedMtimeMillis,
        expectedByteSize = expectedByteSize,
        createdAtMillis = createdAtMillis,
        expiresAtMillis = expiresAtMillis,
        state = state.name,
        failureReason = failureReason,
    )
}
