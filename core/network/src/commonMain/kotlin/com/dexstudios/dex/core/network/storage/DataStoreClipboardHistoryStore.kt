package com.dexstudios.dex.core.network.storage

import com.dexstudios.dex.core.data.ClipboardHistoryDataStore
import com.dexstudios.dex.core.data.ClipboardHistoryPrefs
import com.dexstudios.dex.core.data.StoredClipboardItem
import com.dexstudios.dex.core.data.StoredSmartChip
import com.dexstudios.dex.core.domain.clipboard.ClipboardHistoryItem
import com.dexstudios.dex.core.domain.clipboard.ClipboardHistoryStore
import com.dexstudios.dex.core.domain.clipboard.ClipboardItemKind
import com.dexstudios.dex.core.domain.clipboard.ParcelCarrier
import com.dexstudios.dex.core.domain.clipboard.SmartChipKind
import com.dexstudios.dex.core.domain.clipboard.SmartContextChip
import kotlinx.coroutines.flow.StateFlow

/**
 * Domain [ClipboardHistoryStore] adapter backed by [ClipboardHistoryDataStore] in `:core:data`
 * (with optional `native/dex-store` acceleration).
 */
class DataStoreClipboardHistoryStore(val backing: ClipboardHistoryDataStore) : ClipboardHistoryStore {

    val prefs: StateFlow<ClipboardHistoryPrefs>
        get() = backing.prefs

    suspend fun hydratePrefs(): ClipboardHistoryPrefs = backing.hydratePrefs()

    override suspend fun loadAll(): List<ClipboardHistoryItem> = backing.loadAllItems().map { it.toDomain() }

    override suspend fun upsert(item: ClipboardHistoryItem) {
        backing.upsertItem(item.toStored())
    }

    override suspend fun upsertAll(items: List<ClipboardHistoryItem>) {
        backing.upsertAllItems(items.map { it.toStored() })
    }

    override suspend fun delete(id: String) {
        backing.deleteItem(id)
    }

    override suspend fun deleteAll(ids: Collection<String>) {
        backing.deleteAllItems(ids)
    }

    override suspend fun clear() {
        backing.clearItems()
    }

    private fun StoredClipboardItem.toDomain(): ClipboardHistoryItem = ClipboardHistoryItem(
        id = id,
        kind = if (kind.equals(ClipboardItemKind.IMAGE.name, ignoreCase = true)) {
            ClipboardItemKind.IMAGE
        } else {
            ClipboardItemKind.TEXT
        },
        text = text,
        mimeType = mimeType,
        blobRef = blobRef,
        byteSize = byteSize,
        sourceDeviceFingerprint = sourceDeviceFingerprint,
        sourceDeviceAlias = sourceDeviceAlias,
        sourceApp = sourceApp,
        createdAtMillis = createdAtMillis,
        expiresAtMillis = expiresAtMillis,
        pinned = pinned,
        pinOrder = pinOrder,
        chips = chips.mapNotNull { it.toDomainOrNull() },
    )

    private fun StoredSmartChip.toDomainOrNull(): SmartContextChip? {
        val parsedKind = runCatching { SmartChipKind.valueOf(kind) }.getOrNull() ?: return null
        val parsedCarrier = carrier?.let { runCatching { ParcelCarrier.valueOf(it) }.getOrNull() }
        return SmartContextChip(
            kind = parsedKind,
            label = label,
            value = value,
            carrier = parsedCarrier,
            actionUri = actionUri,
        )
    }

    private fun ClipboardHistoryItem.toStored(): StoredClipboardItem = StoredClipboardItem(
        id = id,
        kind = kind.name,
        text = text,
        mimeType = mimeType,
        blobRef = blobRef,
        byteSize = byteSize,
        sourceDeviceFingerprint = sourceDeviceFingerprint,
        sourceDeviceAlias = sourceDeviceAlias,
        sourceApp = sourceApp,
        createdAtMillis = createdAtMillis,
        expiresAtMillis = expiresAtMillis,
        pinned = pinned,
        pinOrder = pinOrder,
        chips = chips.map {
            StoredSmartChip(
                kind = it.kind.name,
                label = it.label,
                value = it.value,
                carrier = it.carrier?.name,
                actionUri = it.actionUri,
            )
        },
    )
}
