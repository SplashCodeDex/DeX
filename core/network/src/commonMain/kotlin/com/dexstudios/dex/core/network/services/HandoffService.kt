package com.dexstudios.dex.core.network.services

import co.touchlab.kermit.Logger
import com.dexstudios.dex.core.data.HandoffRecord
import com.dexstudios.dex.core.domain.handoff.HandoffParseResult
import com.dexstudios.dex.core.domain.handoff.HandoffParser
import com.dexstudios.dex.core.domain.handoff.HandoffRejectReason
import com.dexstudios.dex.core.domain.handoff.ParsedHandoff
import com.dexstudios.dex.core.domain.timeline.TimelineDirection
import com.dexstudios.dex.core.network.HashUtils
import com.dexstudios.dex.core.network.storage.TimelineRepository
import com.dexstudios.dex.core.protocol.HandoffOpenPayload
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Validated inbound Handoff event emitted to desktop/Android platform launchers & UI. */
data class InboundHandoffEvent(val id: String, val senderFingerprint: String, val senderAlias: String, val handoff: ParsedHandoff, val receivedAtMillis: Long)

sealed interface HandoffSendResult {
    data class Sent(val handoff: ParsedHandoff, val record: HandoffRecord) : HandoffSendResult

    data class QueuedOffline(val handoff: ParsedHandoff, val queueId: String, val record: HandoffRecord) : HandoffSendResult

    data class FailedDelivery(val handoff: ParsedHandoff, val reason: String) : HandoffSendResult

    data class Rejected(val reason: HandoffRejectReason, val detail: String) : HandoffSendResult
}

sealed interface HandoffReceiveResult {
    data class Opened(val event: InboundHandoffEvent, val launched: Boolean) : HandoffReceiveResult

    data class Rejected(val reason: HandoffRejectReason, val detail: String) : HandoffReceiveResult
}

/**
 * Full Handoff service (Phase 4):
 * - Outbound: parses & validates URLs/maps/videos (preserving playback timestamps), sends
 *   `handoff-open` over trusted WS (or enqueues into [OfflineQueueCoordinator] when offline),
 *   and logs to [TimelineRepository].
 * - Inbound: ALWAYS validates via [HandoffParser.validateInbound] (strict `http`/`https`/`geo`
 *   allowlist) BEFORE recording to [TimelineRepository], emitting [inboundHandoffs], or
 *   invoking [platformLauncher].
 */
class HandoffService(
    private val timelineRepository: TimelineRepository,
    private val offlineQueueCoordinator: OfflineQueueCoordinator? = null,
    private val nowMillis: () -> Long = { HashUtils.currentTimeMillis() },
) {
    /** Outbound WS sender for a specific trusted peer fingerprint. */
    @Volatile
    var outboundSender: (suspend (targetFingerprint: String, envelopeJson: String) -> Boolean)? = null

    /** Platform launcher opening validated `http`/`https`/`geo` URIs in browser / Maps / video app. */
    @Volatile
    var platformLauncher: (suspend (ParsedHandoff) -> Boolean)? = null

    private val _inboundHandoffs = MutableSharedFlow<InboundHandoffEvent>(extraBufferCapacity = 32)
    val inboundHandoffs: SharedFlow<InboundHandoffEvent> = _inboundHandoffs.asSharedFlow()

    suspend fun sendHandoff(
        targetFingerprint: String,
        targetAlias: String = "",
        rawInput: String,
        title: String? = null,
        overrideTimestampSec: Long? = null,
        enqueueIfOffline: Boolean = true,
    ): HandoffSendResult {
        val parsed = HandoffParser.parse(rawInput, title = title, overrideTimestampSec = overrideTimestampSec)
        if (parsed is HandoffParseResult.Rejected) {
            return HandoffSendResult.Rejected(parsed.reason, parsed.detail)
        }
        val handoff = (parsed as HandoffParseResult.Valid).handoff
        val payload = HandoffParser.toPayload(handoff)
        val envelope = ProtocolEnvelope.envelopeOfPayload(MessageTypes.HANDOFF_OPEN, payload)

        val delivered = outboundSender?.invoke(targetFingerprint, envelope) == true
        if (delivered) {
            val record = timelineRepository.recordHandoff(
                handoff = handoff,
                direction = TimelineDirection.SENT,
                deviceFingerprint = targetFingerprint,
                deviceAlias = targetAlias,
                timestampMillis = nowMillis(),
            )
            return HandoffSendResult.Sent(handoff, record)
        }

        if (enqueueIfOffline && offlineQueueCoordinator != null) {
            val queued = offlineQueueCoordinator.enqueueHandoff(targetFingerprint, payload)
            val record = timelineRepository.recordHandoff(
                handoff = handoff,
                direction = TimelineDirection.SENT,
                deviceFingerprint = targetFingerprint,
                deviceAlias = targetAlias,
                timestampMillis = nowMillis(),
            )
            return HandoffSendResult.QueuedOffline(handoff, queued.queueId, record)
        }

        return HandoffSendResult.FailedDelivery(handoff, "Target device is not connected")
    }

    /**
     * Validates and handles an inbound `handoff-open` payload from a TRUSTED peer.
     * NEVER launches or records rejected/unsafe schemes (`file://`, `javascript:`, `cmd:`, etc.).
     */
    suspend fun handleInboundHandoff(senderFingerprint: String, senderAlias: String, payload: HandoffOpenPayload): HandoffReceiveResult {
        val validated = HandoffParser.validateInbound(payload)
        if (validated is HandoffParseResult.Rejected) {
            Logger.w("[Handoff] Rejected unsafe inbound handoff from $senderFingerprint: ${validated.reason} (${validated.detail})")
            return HandoffReceiveResult.Rejected(validated.reason, validated.detail)
        }

        val handoff = (validated as HandoffParseResult.Valid).handoff
        val now = nowMillis()
        val id = HashUtils.generateUUID()

        timelineRepository.recordHandoff(
            handoff = handoff,
            direction = TimelineDirection.RECEIVED,
            deviceFingerprint = senderFingerprint,
            deviceAlias = senderAlias,
            id = id,
            timestampMillis = now,
        )

        val event = InboundHandoffEvent(
            id = id,
            senderFingerprint = senderFingerprint,
            senderAlias = senderAlias,
            handoff = handoff,
            receivedAtMillis = now,
        )
        _inboundHandoffs.tryEmit(event)

        val launched = runCatching { platformLauncher?.invoke(handoff) ?: false }.getOrDefault(false)
        return HandoffReceiveResult.Opened(event = event, launched = launched)
    }
}
