package com.dexstudios.dex.core.protocol

import kotlinx.serialization.Serializable

/**
 * Canonical `@Serializable` payload DTOs for every control-channel message added across
 * the DeX roadmap. Property names match [FieldNames] 1:1 so raw [ProtocolEnvelope.envelopeOf]
 * frames and typed DTO frames are byte-compatible on the wire.
 *
 * All message families defined here require a TRUSTED `/ws` session.
 */

// ---- Capability negotiation ----

@Serializable
data class HelloCapsPayload(val capabilities: List<String>, val protocolVersion: Int = Capabilities.CURRENT_PROTOCOL_VERSION, val deviceRole: String? = null, val platform: String? = null)

// ---- Clipboard Hub v2 ----

@Serializable
data class ClipboardPushPayload(
    val id: String,
    val kind: String,
    val text: String? = null,
    val mime: String? = null,
    val imageTransferId: String? = null,
    val sensitive: Boolean = false,
    val sourceApp: String? = null,
    val incognito: Boolean = false,
    val timestampMs: Long? = null,
    val byteSize: Long? = null,
)

// ---- Full Handoff ----

@Serializable
data class HandoffOpenPayload(val url: String, val kind: String, val timestampSec: Long? = null, val title: String? = null)

// ---- Phone Notifications & Proximity ----

@Serializable
data class NotificationMessageLinePayload(val sender: String, val text: String, val timestampMs: Long)

@Serializable
data class NotifPostPayload(
    val key: String,
    val packageName: String,
    val appName: String,
    val title: String? = null,
    val body: String? = null,
    val timestampMs: Long,
    val iconHash: String? = null,
    val iconBase64: String? = null,
    val canReply: Boolean = false,
    val isOngoing: Boolean = false,
    val isIncomingCall: Boolean = false,
    val category: String? = null,
    val messages: List<NotificationMessageLinePayload> = emptyList(),
)

@Serializable
data class NotifDismissPayload(val key: String, val packageName: String? = null)

@Serializable
data class NotifReplyPayload(val key: String, val replyText: String, val requestId: String? = null)

@Serializable
data class NotifHoldStatePayload(val held: Boolean, val reason: String, val heldCount: Int = 0)

@Serializable
data class ProximityStatePayload(val state: String, val reason: String, val timestampMs: Long? = null)

// ---- Photos & Auto Photo Backup ----

@Serializable
data class PhotosListRequestPayload(val requestId: String, val album: String? = null, val cursor: String? = null, val limit: Int = 60)

@Serializable
data class PhotoItemPayload(
    val mediaId: String,
    val fileName: String,
    val mimeType: String,
    val size: Long,
    val width: Int = 0,
    val height: Int = 0,
    val takenAtMs: Long,
    val modifiedAtMs: Long,
    val album: String? = null,
    val orientation: Int = 0,
    val durationMs: Long? = null,
)

@Serializable
data class PhotosListReplyPayload(val requestId: String, val items: List<PhotoItemPayload>, val nextCursor: String? = null)

@Serializable
data class PhotosThumbsRequestPayload(val requestId: String, val mediaIds: List<String>, val thumbSizePx: Int = 256, val quicStreamPort: Int? = null, val quicStreamPath: String? = null)

@Serializable
data class PhotoBackupEntryPayload(val mediaId: String, val fileName: String, val mimeType: String, val size: Long, val takenAtMs: Long, val modifiedAtMs: Long, val blake3: String)

@Serializable
data class PhotosBackupManifestPayload(val requestId: String, val entries: List<PhotoBackupEntryPayload>)

@Serializable
data class PhotosBackupAckPayload(val requestId: String, val acceptedIds: List<String> = emptyList(), val skippedIds: List<String> = emptyList(), val failedIds: List<String> = emptyList())

// ---- Two-Way Media Controls & Play on Phone ----

@Serializable
data class MediaStatePayload(
    val sessionId: String? = null,
    val appName: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val albumName: String? = null,
    val albumArtHash: String? = null,
    val playbackState: String = FieldNames.PLAYBACK_STOPPED,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float? = null,
    val canSeek: Boolean = false,
)

@Serializable
data class MediaCommandPayload(val command: String, val sessionId: String? = null, val positionMs: Long? = null, val volume: Float? = null)

@Serializable
data class PlayOnPhoneOfferPayload(
    val sessionId: String,
    val mode: String,
    val title: String? = null,
    val url: String? = null,
    val streamUrl: String? = null,
    val quicStreamPort: Int? = null,
    val mimeType: String? = null,
    val timestampSec: Long? = null,
    val codec: String? = null,
    val audioEnabled: Boolean = true,
    val muteSource: Boolean = true,
)

@Serializable
data class PlayOnPhoneStartPayload(val sessionId: String, val accepted: Boolean, val mode: String, val reason: String? = null)

// ---- Telemetry Extensions ----

@Serializable
data class TelemetryPayload(
    val battery: Int? = null,
    val isCharging: Boolean? = null,
    val hasBattery: Boolean? = null,
    val deviceRole: String? = null,
    val lowAlertThreshold: Int? = null,
    val unplugTargetPct: Int? = null,
    val wifiSsid: String? = null,
    val wifiRssi: Int? = null,
)

// ---- Screen Mirroring Config + QUIC Metadata ----

@Serializable
data class MirrorConfigPayload(
    val width: Int,
    val height: Int,
    val fps: Int,
    val quicStreamPort: Int? = null,
    val codec: String = FieldNames.CODEC_H264,
    val audioEnabled: Boolean = false,
    val audioCodec: String? = null,
    val bitrateBps: Int? = null,
)
