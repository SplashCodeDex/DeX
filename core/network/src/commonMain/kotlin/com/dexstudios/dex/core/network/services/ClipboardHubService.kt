package com.dexstudios.dex.core.network.services

import co.touchlab.kermit.Logger
import com.dexstudios.dex.core.data.ClipboardHistoryPrefs
import com.dexstudios.dex.core.domain.clipboard.ClipboardCaptureContext
import com.dexstudios.dex.core.domain.clipboard.ClipboardHistoryEngine
import com.dexstudios.dex.core.domain.clipboard.ClipboardHistoryItem
import com.dexstudios.dex.core.domain.clipboard.ClipboardItemKind
import com.dexstudios.dex.core.domain.clipboard.ClipboardPolicyConfig
import com.dexstudios.dex.core.domain.clipboard.ClipboardPolicyDecision
import com.dexstudios.dex.core.domain.clipboard.ClipboardPolicyReason
import com.dexstudios.dex.core.domain.clipboard.ClipboardPrivacyPolicy
import com.dexstudios.dex.core.domain.clipboard.SmartContextChipParser
import com.dexstudios.dex.core.domain.entitlement.FeatureAccessDecision
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.network.ClipboardSyncState
import com.dexstudios.dex.core.network.HashUtils
import com.dexstudios.dex.core.network.storage.DataStoreClipboardHistoryStore
import com.dexstudios.dex.core.protocol.ClipboardPushPayload
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Result of processing an outbound or inbound clipboard clip through [ClipboardHubService]. */
data class ClipboardProcessResult(
    val decision: ClipboardPolicyDecision,
    val syncedToPeer: Boolean,
    val savedToHistory: Boolean,
    val skippedEcho: Boolean = false,
    val item: ClipboardHistoryItem? = null,
)

/**
 * End-to-end Clipboard Hub service (Phase 3):
 * - Handles `clipboard-push` v2 (text + image transfer IDs) and legacy `set-clipboard`.
 * - Enforces [ClipboardPrivacyPolicy] (password-manager sensitive flags, 6–8 digit OTP codes,
 *   per-app exclusions, Incognito mode, and 15 MB image size cap).
 * - Extracts [SmartContextChipParser] action pills and persists via [ClipboardHistoryEngine].
 * - Prevents bounce loops using a content-hash + TTL echo guard.
 */
class ClipboardHubService(
    private val historyStore: DataStoreClipboardHistoryStore,
    private val featureGate: FeatureGate,
    private val localFingerprintProvider: () -> String = { "" },
    private val localAliasProvider: () -> String = { "" },
    private val nowMillis: () -> Long = { HashUtils.currentTimeMillis() },
    private val echoWindowMillis: Long = DEFAULT_ECHO_WINDOW_MS,
) {
    /** Outbound WS sender (`targetFingerprint == null` means broadcast to all trusted peers). */
    @Volatile
    var outboundSender: (suspend (targetFingerprint: String?, envelopeJson: String) -> Boolean)? = null

    /** Applies an accepted inbound text clip to the local OS clipboard. */
    @Volatile
    var localTextApplier: (suspend (String) -> Unit)? = null

    /** Applies an accepted inbound image clip (`imageTransferId` / `mimeType`) to the local OS clipboard. */
    @Volatile
    var localImageApplier: (suspend (mimeType: String, imageTransferId: String?, byteSize: Long) -> Unit)? = null

    /** Optional offline queue fallback when pushing to an explicitly targeted offline peer. */
    @Volatile
    var offlineQueueCoordinator: OfflineQueueCoordinator? = null

    private val privacyPolicy = ClipboardPrivacyPolicy(
        configProvider = {
            val prefs = historyStore.prefs.value
            ClipboardPolicyConfig(
                excludedApps = prefs.excludedApps,
                maxImageBytes = ClipboardPolicyConfig.DEFAULT_MAX_IMAGE_BYTES,
                blockOtpInHistory = prefs.blockOtpInHistory,
                syncExcludedApps = prefs.syncExcludedApps,
            )
        },
    )

    val engine: ClipboardHistoryEngine = ClipboardHistoryEngine(
        store = historyStore,
        featureGate = featureGate,
        privacyPolicy = privacyPolicy,
        nowMillis = nowMillis,
    )

    val items: StateFlow<List<ClipboardHistoryItem>>
        get() = engine.items

    val incognitoMode: StateFlow<Boolean>
        get() = engine.incognitoMode

    val prefs: StateFlow<ClipboardHistoryPrefs>
        get() = historyStore.prefs

    private val _latestIncomingClip = MutableSharedFlow<ClipboardHistoryItem>(extraBufferCapacity = 32)
    val latestIncomingClip: SharedFlow<ClipboardHistoryItem> = _latestIncomingClip.asSharedFlow()

    private val echoMutex = Mutex()
    private var lastAppliedRemoteHash: String? = null
    private var lastAppliedRemoteAtMs: Long = 0L

    suspend fun hydrate() {
        val loadedPrefs = historyStore.hydratePrefs()
        engine.setIncognito(loadedPrefs.incognitoEnabled)
        engine.hydrate()
    }

    /** Processes a locally copied text clip: checks echo guard + privacy policy, syncs, and records history. */
    suspend fun onLocalTextCopied(text: String, sourceApp: String? = null, isSensitive: Boolean = false, targetFingerprint: String? = null): ClipboardProcessResult {
        val contentHash = HashUtils.sha256("text:$text")
        if (isRecentRemoteEcho(contentHash)) {
            return ClipboardProcessResult(
                decision = ClipboardPolicyDecision(false, false, false, ClipboardPolicyReason.ALLOWED),
                syncedToPeer = false,
                savedToHistory = false,
                skippedEcho = true,
            )
        }

        val now = nowMillis()
        val incognito = engine.incognitoMode.value
        val decision = privacyPolicy.evaluate(
            ClipboardCaptureContext(
                text = text,
                byteSize = text.encodeToByteArray().size.toLong(),
                isSensitive = isSensitive,
                sourceApp = sourceApp,
                isIncognito = incognito,
            ),
        )

        val clipId = HashUtils.generateUUID()
        val payload = ClipboardPushPayload(
            id = clipId,
            kind = FieldNames.KIND_TEXT,
            text = text,
            mime = "text/plain",
            sensitive = isSensitive,
            sourceApp = sourceApp,
            incognito = incognito,
            timestampMs = now,
            byteSize = text.encodeToByteArray().size.toLong(),
        )

        var synced = false
        if (decision.allowSync) {
            val frame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.CLIPBOARD_PUSH, payload)
            synced = outboundSender?.invoke(targetFingerprint, frame) == true
            if (!synced && !targetFingerprint.isNullOrBlank()) {
                offlineQueueCoordinator?.enqueueClipboard(targetFingerprint, payload)
            }
            if (synced) {
                ClipboardSyncState.emitSent(text)
            }
        }

        var saved = false
        var storedItem: ClipboardHistoryItem? = null
        if (decision.allowHistory) {
            val item = ClipboardHistoryItem(
                id = clipId,
                kind = ClipboardItemKind.TEXT,
                text = text,
                mimeType = "text/plain",
                byteSize = text.encodeToByteArray().size.toLong(),
                sourceDeviceFingerprint = localFingerprintProvider(),
                sourceDeviceAlias = localAliasProvider(),
                sourceApp = sourceApp,
                createdAtMillis = now,
                expiresAtMillis = now + historyStore.prefs.value.retentionMillis,
                chips = SmartContextChipParser.parse(text),
            )
            saved = engine.record(item, isSensitive = isSensitive, incognitoOverride = incognito)
            if (saved) storedItem = engine.items.value.firstOrNull { it.id == item.id } ?: item
        }

        return ClipboardProcessResult(
            decision = decision,
            syncedToPeer = synced,
            savedToHistory = saved,
            item = storedItem,
        )
    }

    /** Processes a locally copied image/screenshot clip (v2 transfer ID + 15 MB privacy cap). */
    suspend fun onLocalImageCopied(
        mimeType: String,
        byteSize: Long,
        imageTransferId: String,
        blobRef: String? = null,
        sourceApp: String? = null,
        isSensitive: Boolean = false,
        targetFingerprint: String? = null,
    ): ClipboardProcessResult {
        val contentHash = HashUtils.sha256("img:$mimeType:$imageTransferId:$byteSize")
        if (isRecentRemoteEcho(contentHash)) {
            return ClipboardProcessResult(
                decision = ClipboardPolicyDecision(false, false, false, ClipboardPolicyReason.ALLOWED),
                syncedToPeer = false,
                savedToHistory = false,
                skippedEcho = true,
            )
        }

        val now = nowMillis()
        val incognito = engine.incognitoMode.value
        val decision = privacyPolicy.evaluate(
            ClipboardCaptureContext(
                mimeType = mimeType,
                byteSize = byteSize,
                isSensitive = isSensitive,
                sourceApp = sourceApp,
                isIncognito = incognito,
            ),
        )

        val clipId = HashUtils.generateUUID()
        val payload = ClipboardPushPayload(
            id = clipId,
            kind = FieldNames.KIND_IMAGE,
            mime = mimeType,
            imageTransferId = imageTransferId,
            sensitive = isSensitive,
            sourceApp = sourceApp,
            incognito = incognito,
            timestampMs = now,
            byteSize = byteSize,
        )

        var synced = false
        if (decision.allowSync) {
            val frame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.CLIPBOARD_PUSH, payload)
            synced = outboundSender?.invoke(targetFingerprint, frame) == true
            if (!synced && !targetFingerprint.isNullOrBlank()) {
                offlineQueueCoordinator?.enqueueClipboard(targetFingerprint, payload)
            }
        }

        var saved = false
        var storedItem: ClipboardHistoryItem? = null
        if (decision.allowHistory) {
            val item = ClipboardHistoryItem(
                id = clipId,
                kind = ClipboardItemKind.IMAGE,
                mimeType = mimeType,
                blobRef = blobRef ?: imageTransferId,
                byteSize = byteSize,
                sourceDeviceFingerprint = localFingerprintProvider(),
                sourceDeviceAlias = localAliasProvider(),
                sourceApp = sourceApp,
                createdAtMillis = now,
                expiresAtMillis = now + historyStore.prefs.value.retentionMillis,
            )
            saved = engine.record(item, isSensitive = isSensitive, incognitoOverride = incognito)
            if (saved) storedItem = engine.items.value.firstOrNull { it.id == item.id } ?: item
        }

        return ClipboardProcessResult(
            decision = decision,
            syncedToPeer = synced,
            savedToHistory = saved,
            item = storedItem,
        )
    }

    /**
     * Handles an inbound `clipboard-push` v2 payload from a TRUSTED session.
     * Applies privacy guards (refusing sensitive clips or oversized images), marks the echo
     * guard before touching the OS clipboard, extracts Smart Context Chips, and saves history.
     */
    suspend fun handleInboundPush(senderFingerprint: String, senderAlias: String, payload: ClipboardPushPayload): ClipboardProcessResult {
        val isImage = payload.kind.equals(FieldNames.KIND_IMAGE, ignoreCase = true)
        val byteSize = payload.byteSize ?: payload.text?.encodeToByteArray()?.size?.toLong() ?: 0L
        val effectiveIncognito = payload.incognito || engine.incognitoMode.value

        val decision = privacyPolicy.evaluate(
            ClipboardCaptureContext(
                text = if (isImage) null else payload.text,
                mimeType = if (isImage) payload.mime ?: "image/png" else null,
                byteSize = byteSize,
                isSensitive = payload.sensitive,
                sourceApp = payload.sourceApp,
                isIncognito = effectiveIncognito,
            ),
        )

        if (!decision.allowSync) {
            Logger.i("[ClipboardHub] Dropped inbound clipboard-push from $senderFingerprint: ${decision.reason}")
            return ClipboardProcessResult(decision = decision, syncedToPeer = false, savedToHistory = false)
        }

        val now = payload.timestampMs ?: nowMillis()
        if (!isImage) {
            val text = payload.text.orEmpty()
            markRemoteApplied(HashUtils.sha256("text:$text"))
            localTextApplier?.invoke(text) ?: ClipboardSyncState.applyRemoteText(text)
            ClipboardSyncState.emitReceived(text)
        } else {
            val mime = payload.mime ?: "image/png"
            val transferId = payload.imageTransferId
            markRemoteApplied(HashUtils.sha256("img:$mime:$transferId:$byteSize"))
            localImageApplier?.invoke(mime, transferId, byteSize)
        }

        val safeText = payload.text
        val item = ClipboardHistoryItem(
            id = payload.id.ifBlank { HashUtils.generateUUID() },
            kind = if (isImage) ClipboardItemKind.IMAGE else ClipboardItemKind.TEXT,
            text = if (isImage) null else safeText,
            mimeType = payload.mime ?: if (isImage) "image/png" else "text/plain",
            blobRef = payload.imageTransferId,
            byteSize = byteSize,
            sourceDeviceFingerprint = senderFingerprint,
            sourceDeviceAlias = senderAlias,
            sourceApp = payload.sourceApp,
            createdAtMillis = now,
            expiresAtMillis = now + historyStore.prefs.value.retentionMillis,
            chips = if (!isImage && !safeText.isNullOrBlank()) SmartContextChipParser.parse(safeText) else emptyList(),
        )

        var saved = false
        if (decision.allowHistory) {
            saved = engine.record(item, isSensitive = payload.sensitive, incognitoOverride = effectiveIncognito)
        }
        _latestIncomingClip.tryEmit(item)

        return ClipboardProcessResult(
            decision = decision,
            syncedToPeer = true,
            savedToHistory = saved,
            item = item,
        )
    }

    /** Backward-compatible adapter for legacy `set-clipboard` text frames. */
    suspend fun handleInboundLegacyText(senderFingerprint: String, senderAlias: String, text: String): ClipboardProcessResult = handleInboundPush(
        senderFingerprint = senderFingerprint,
        senderAlias = senderAlias,
        payload = ClipboardPushPayload(
            id = HashUtils.generateUUID(),
            kind = FieldNames.KIND_TEXT,
            text = text,
            mime = "text/plain",
            sensitive = false,
            incognito = false,
            timestampMs = nowMillis(),
            byteSize = text.encodeToByteArray().size.toLong(),
        ),
    )

    suspend fun setIncognito(enabled: Boolean) {
        engine.setIncognito(enabled)
        historyStore.backing.setIncognito(enabled)
    }

    suspend fun addExcludedApp(appId: String) {
        historyStore.backing.addExcludedApp(appId)
    }

    suspend fun removeExcludedApp(appId: String) {
        historyStore.backing.removeExcludedApp(appId)
    }

    suspend fun setExcludedApps(apps: Set<String>) {
        historyStore.backing.setExcludedApps(apps)
    }

    suspend fun setRetention(maxCount: Int, retentionDays: Int) {
        historyStore.backing.setRetention(maxCount, retentionDays)
    }

    suspend fun pin(id: String): FeatureAccessDecision = engine.pin(id)

    suspend fun unpin(id: String): Boolean = engine.unpin(id)

    suspend fun reorderPins(orderedPinnedIds: List<String>): Boolean = engine.reorderPins(orderedPinnedIds)

    fun search(query: String = "", kindFilter: ClipboardItemKind? = null, deviceFingerprint: String? = null): List<ClipboardHistoryItem> = engine.search(query, kindFilter, deviceFingerprint)

    suspend fun delete(id: String): Boolean = engine.delete(id)

    suspend fun clearByAge(maxAgeMillis: Long, keepPinned: Boolean = true): Int = engine.clearByAge(maxAgeMillis, keepPinned)

    suspend fun clearAll(keepPinned: Boolean = true): Int = engine.clearAll(keepPinned)

    private suspend fun markRemoteApplied(hash: String) {
        echoMutex.withLock {
            lastAppliedRemoteHash = hash
            lastAppliedRemoteAtMs = nowMillis()
        }
    }

    private suspend fun isRecentRemoteEcho(hash: String): Boolean = echoMutex.withLock {
        val last = lastAppliedRemoteHash ?: return@withLock false
        val age = nowMillis() - lastAppliedRemoteAtMs
        last == hash && age in 0L..echoWindowMillis
    }

    companion object {
        const val DEFAULT_ECHO_WINDOW_MS = 3_000L
    }
}
