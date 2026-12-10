package com.dexstudios.dex.core.data

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Optional `native/dex-store` FTS5 + encrypted WAL accelerator for [ClipboardHistoryDataStore].
 *
 * When [NativeStoreBridge.isAvailable] is false or [storeHandle] is 0, all calls are safe no-ops
 * and [ClipboardHistoryDataStore] falls back seamlessly to pure DataStore.
 */
class NativeStoreClipboardAccelerator(private val storeHandleProvider: () -> Long) : ClipboardStoreAccelerator {
    private val json = Json { ignoreUnknownKeys = true }

    override val isAvailable: Boolean
        get() = NativeStoreBridge.isAvailable() && storeHandleProvider() > 0L

    override suspend fun syncPolicy(prefs: ClipboardHistoryPrefs) {
        val handle = storeHandleProvider()
        if (!NativeStoreBridge.isAvailable() || handle <= 0L) return
        val policyJson = buildJsonObject {
            put("max_items", prefs.maxRetentionCount)
            put("default_ttl_ms", prefs.retentionMillis)
            putJsonArray("excluded_apps") {
                prefs.excludedApps.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
            }
            put("incognito_enabled", prefs.incognitoEnabled)
        }.toString()
        runCatching { NativeStoreBridge.nativeSetClipboardPolicy(handle, policyJson) }
    }

    override suspend fun onItemUpserted(item: StoredClipboardItem) {
        val handle = storeHandleProvider()
        if (!NativeStoreBridge.isAvailable() || handle <= 0L) return
        val itemJson = buildJsonObject {
            put("id", item.id)
            put("kind", if (item.kind.equals("IMAGE", ignoreCase = true)) "image" else "text")
            item.text?.let { put("text", it) }
            item.mimeType?.let { put("mime", it) }
            item.blobRef?.let { put("blob_path", it) }
            put("source_device", item.sourceDeviceFingerprint)
            item.sourceApp?.let { put("source_app", it) }
            put("created_at_ms", item.createdAtMillis)
            item.expiresAtMillis?.let { put("expires_at_ms", it) }
            put("pinned", item.pinned)
            put("pin_order", item.pinOrder)
            put("sensitive", false)
            put("incognito", false)
        }.toString()
        runCatching { NativeStoreBridge.nativeInsertClipboardItem(handle, itemJson, item.createdAtMillis) }
    }

    override suspend fun onPinsReordered(orderedPinnedIds: List<String>) {
        val handle = storeHandleProvider()
        if (!NativeStoreBridge.isAvailable() || handle <= 0L) return
        runCatching {
            NativeStoreBridge.nativeReorderClipboardPins(handle, json.encodeToString(orderedPinnedIds))
        }
    }

    override suspend fun searchIds(query: String, nowMillis: Long, limit: Int): List<String>? {
        val handle = storeHandleProvider()
        if (!NativeStoreBridge.isAvailable() || handle <= 0L) return null
        val raw = runCatching {
            NativeStoreBridge.nativeListClipboard(handle, query.ifBlank { null }, nowMillis, limit.coerceAtLeast(1))
        }.getOrNull() ?: return null
        return runCatching {
            json.parseToJsonElement(raw).jsonArray.mapNotNull { elem ->
                elem.jsonObject["id"]?.jsonPrimitive?.contentOrNull
            }
        }.getOrNull()
    }
}
