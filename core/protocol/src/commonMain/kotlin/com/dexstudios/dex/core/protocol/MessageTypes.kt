package com.dexstudios.dex.core.protocol

/**
 * DeX wire-contract message types — the single source of truth for every `type` field
 * on the control channel (see docs/PROTOCOL.md).
 *
 * Values are protocol law: a rename here breaks every peer, so desktop, phone, watch,
 * tablet and the relay server must all change in the same release. New message types
 * get a new constant — existing constants are append-only.
 *
 * `*-reply` constants carry request-scoped answers over the WebSocket; replies resolve
 * via `requestId` through DexRequestStore on the desktop side.
 */
object MessageTypes {
    // ---- Pairing ----
    const val PAIR_REQUEST = "pair-request"
    const val PAIR_PROMPT = "pair-prompt"
    const val PAIR_RESPONSE = "pair-response"
    const val PAIR_ACCEPTED = "pair-accepted"
    const val PAIR_CANCELLED = "pair-cancelled"
    const val PIN_DIGIT_ENTERED = "pin-digit-entered"
    const val UNPAIR = "unpair"

    // ---- Trust & identity ----
    const val IDENTITY_CHALLENGE = "identity-challenge"
    const val IDENTITY_PROOF = "identity-proof"
    const val TRUST_CHECK = "trust-check"

    // ---- Transfers & relay ----
    const val PREPARE_UPLOAD = "prepare-upload"
    const val RELAY_TRANSFER = "relay-transfer"
    const val RELAY_STARTED = "relay-started"
    const val RELAY_ERROR = "relay-error"
    const val RELAY_OFFER = "relay-offer"

    // ---- NAT punch rendezvous ----
    const val RESOLVE_ENDPOINT = "resolve-endpoint"
    const val ENDPOINT_INFO = "endpoint-info"
    const val PEER_ENDPOINT = "peer-endpoint"

    // ---- Discovery, roster & telemetry ----
    const val DEVICE_ROSTER = "device-roster"
    const val PUBLIC_ADDRESS = "public-address"
    const val TELEMETRY = "telemetry"

    // ---- Clipboard & wallpaper ----
    const val SET_CLIPBOARD = "set-clipboard"
    const val WALLPAPER_UPDATED = "wallpaper-updated"

    // ---- Screen mirroring ----
    const val MIRROR_START = "mirror-start"
    const val MIRROR_STOP = "mirror-stop"
    const val MIRROR_CONFIG = "mirror-config"

    // ---- File explorer (phone shared folders browsed by the PC) ----
    const val LIST_SHARED_FOLDERS = "list-shared-folders"
    const val LIST_SHARED_FOLDERS_REPLY = "list-shared-folders-reply"
    const val BROWSE_FOLDER = "browse-folder"
    const val BROWSE_REPLY = "browse-reply"
    const val PULL_FILES = "pull-files"
    const val PULL_CANCEL = "pull-cancel"
    const val PULL_PROGRESS = "pull-progress"
    const val PULL_REPLY = "pull-reply"
    const val GRANT_SHARED_FOLDER = "grant-shared-folder"
    const val GRANT_SHARED_FOLDER_REPLY = "grant-shared-folder-reply"
    const val GRANT_REPLY = "grant-reply"

    /** Generic request-scoped reply carrier used by several explorer flows. */
    const val REPLY = "reply"

    // ---- Capability negotiation ----
    const val HELLO_CAPS = "hello-caps"

    // ---- Clipboard Hub v2 ----
    const val CLIPBOARD_PUSH = "clipboard-push"

    // ---- Full Handoff ----
    const val HANDOFF_OPEN = "handoff-open"

    // ---- Phone notifications & proximity ----
    const val NOTIF_POST = "notif-post"
    const val NOTIF_UPDATE = "notif-update"
    const val NOTIF_DISMISS = "notif-dismiss"
    const val NOTIF_REPLY = "notif-reply"
    const val NOTIF_HOLD_STATE = "notif-hold-state"
    const val PROXIMITY_STATE = "proximity-state"

    // ---- Photos & auto photo backup ----
    const val PHOTOS_LIST = "photos-list"
    const val PHOTOS_LIST_REPLY = "photos-list-reply"
    const val PHOTOS_THUMBS = "photos-thumbs"
    const val PHOTOS_BACKUP_MANIFEST = "photos-backup-manifest"
    const val PHOTOS_BACKUP_ACK = "photos-backup-ack"

    // ---- Two-way media controls & Play on Phone ----
    const val MEDIA_STATE = "media-state"
    const val MEDIA_COMMAND = "media-command"
    const val PLAY_ON_PHONE_OFFER = "play-on-phone-offer"
    const val PLAY_ON_PHONE_START = "play-on-phone-start"

    // ---- Phone call notifications & remote controls ----
    const val CALL_STATE = "call-state"
    const val CALL_ACTION = "call-action"
}

/**
 * Canonical envelope + payload field names. The `count` vs `digitCount` mismatch bug
 * (see docs/PROTOCOL.md) is the exact class of drift these constants exist to kill:
 * field names here must never be restated as string literals at call sites.
 */
object FieldNames {
    const val TYPE = "type"
    const val DATA = "data"

    // Envelope payload fields — pairing & identity
    const val ACCEPTED = "accepted"
    const val PIN = "pin"
    const val ALIAS = "alias"
    const val DIGIT_COUNT = "digitCount"
    const val TOKEN = "token"
    const val FINGERPRINT = "fingerprint"
    const val IS_TRUSTED = "isTrusted"
    const val NONCE = "nonce"
    const val MAC = "mac"

    // Transfers & relay
    const val TARGET_FINGERPRINT = "targetFingerprint"
    const val PEER_FINGERPRINT = "peerFingerprint"
    const val SESSION_ID = "sessionId"
    const val REQUEST_ID = "requestId"
    const val STREAM_TOKEN = "streamToken"
    const val RELAY_URL = "relayUrl"
    const val FILE_NAME = "fileName"
    const val SIZE = "size"

    // Telemetry
    const val BATTERY = "battery"
    const val WIFI_SSID = "wifiSsid"
    const val WIFI_RSSI = "wifiRssi"

    // Telemetry / public address
    const val ADDRESS = "address"
    const val IS_CHARGING = "isCharging"
    const val HAS_BATTERY = "hasBattery"
    const val DEVICE_ROLE = "deviceRole"
    const val LOW_ALERT_THRESHOLD = "lowAlertThreshold"
    const val UNPLUG_TARGET_PCT = "unplugTargetPct"

    // Canonical deviceRole values
    const val ROLE_PHONE = "phone"
    const val ROLE_TABLET = "tablet"
    const val ROLE_LAPTOP = "laptop"
    const val ROLE_DESKTOP = "desktop"
    const val ROLE_WATCH = "watch"

    // Pull progress
    const val DONE_FILES = "doneFiles"
    const val TOTAL_FILES = "totalFiles"
    const val SENT_BYTES = "sentBytes"
    const val TOTAL_BYTES = "totalBytes"
    const val CURRENT_FILE = "currentFile"
    const val STATE = "state"
    const val STATE_DONE = "done"
    const val STATE_CANCELLED = "cancelled"
    const val STATE_FAILED = "failed"
    const val STATE_RUNNING = "running"

    // Clipboard (legacy + Hub v2)
    const val TEXT = "text"
    const val IMAGE_BASE64 = "imageBase64"
    const val ID = "id"
    const val KIND = "kind"
    const val KIND_TEXT = "text"
    const val KIND_IMAGE = "image"
    const val MIME = "mime"
    const val IMAGE_TRANSFER_ID = "imageTransferId"
    const val SENSITIVE = "sensitive"
    const val SOURCE_APP = "sourceApp"
    const val INCOGNITO = "incognito"
    const val TIMESTAMP_MS = "timestampMs"
    const val BYTE_SIZE = "byteSize"

    // Capability negotiation (hello-caps)
    const val CAPABILITIES = "capabilities"
    const val PROTOCOL_VERSION = "protocolVersion"
    const val PLATFORM = "platform"

    // Handoff (handoff-open)
    const val URL = "url"
    const val KIND_WEB = "web"
    const val KIND_MAP = "map"
    const val KIND_VIDEO = "video"
    const val TIMESTAMP_SEC = "timestampSec"
    const val TITLE = "title"

    // Phone notifications & proximity
    const val NOTIF_KEY = "key"
    const val PACKAGE_NAME = "packageName"
    const val APP_NAME = "appName"
    const val BODY = "body"
    const val ICON_HASH = "iconHash"
    const val ICON_BASE64 = "iconBase64"
    const val CAN_REPLY = "canReply"
    const val IS_ONGOING = "isOngoing"
    const val IS_INCOMING_CALL = "isIncomingCall"
    const val CATEGORY = "category"
    const val MESSAGES = "messages"
    const val SENDER = "sender"
    const val REPLY_TEXT = "replyText"
    const val HELD = "held"
    const val HELD_COUNT = "heldCount"
    const val REASON = "reason"
    const val PROXIMITY_NEAR = "near"
    const val PROXIMITY_AWAY = "away"
    const val PROXIMITY_UNKNOWN = "unknown"
    const val REASON_BLE = "ble"
    const val REASON_LAN = "lan"
    const val REASON_TIMEOUT = "timeout"

    // Photos & auto backup
    const val ALBUM = "album"
    const val CURSOR = "cursor"
    const val NEXT_CURSOR = "nextCursor"
    const val LIMIT = "limit"
    const val ITEMS = "items"
    const val MEDIA_ID = "mediaId"
    const val MIME_TYPE = "mimeType"
    const val TAKEN_AT_MS = "takenAtMs"
    const val MODIFIED_AT_MS = "modifiedAtMs"
    const val ORIENTATION = "orientation"
    const val DURATION_MS = "durationMs"
    const val MEDIA_IDS = "mediaIds"
    const val THUMB_SIZE_PX = "thumbSizePx"
    const val QUIC_STREAM_PATH = "quicStreamPath"
    const val BLAKE3 = "blake3"
    const val ENTRIES = "entries"
    const val ACCEPTED_IDS = "acceptedIds"
    const val SKIPPED_IDS = "skippedIds"
    const val FAILED_IDS = "failedIds"

    // Media controls & Play on Phone
    const val PLAYBACK_STATE = "playbackState"
    const val PLAYBACK_PLAYING = "playing"
    const val PLAYBACK_PAUSED = "paused"
    const val PLAYBACK_STOPPED = "stopped"
    const val ARTIST = "artist"
    const val ALBUM_NAME = "albumName"
    const val ALBUM_ART_HASH = "albumArtHash"
    const val POSITION_MS = "positionMs"
    const val VOLUME = "volume"
    const val CAN_SEEK = "canSeek"
    const val COMMAND = "command"
    const val CMD_PLAY = "play"
    const val CMD_PAUSE = "pause"
    const val CMD_TOGGLE = "toggle"
    const val CMD_NEXT = "next"
    const val CMD_PREVIOUS = "previous"
    const val CMD_SEEK = "seek"
    const val CMD_SET_VOLUME = "set-volume"
    const val MODE = "mode"
    const val MODE_HANDOFF = "handoff"
    const val MODE_LOCAL_STREAM = "local-stream"
    const val MODE_LIVE_CAPTURE = "live-capture"
    const val STREAM_URL = "streamUrl"
    const val MUTE_SOURCE = "muteSource"

    // Mirror config & QUIC media transport metadata
    const val WIDTH = "width"
    const val HEIGHT = "height"
    const val FPS = "fps"
    const val QUIC_STREAM_PORT = "quicStreamPort"
    const val CODEC = "codec"
    const val CODEC_H264 = "h264"
    const val CODEC_HEVC = "hevc"
    const val AUDIO_ENABLED = "audioEnabled"
    const val AUDIO_CODEC = "audioCodec"
    const val AUDIO_CODEC_OPUS = "opus"
    const val BITRATE_BPS = "bitrateBps"

    // Phone call notifications & remote controls
    const val CALL_ID = "callId"
    const val CALL_STATE = "callState"
    const val CALL_STATE_RINGING = "ringing"
    const val CALL_STATE_ACTIVE = "active"
    const val CALL_STATE_ENDED = "ended"
    const val CALLER_NAME = "callerName"
    const val CALLER_NUMBER = "callerNumber"
    const val CALLER_PHOTO_BASE64 = "callerPhotoBase64"
    const val CALL_ACTION = "action"
    const val CALL_ACTION_ANSWER = "answer"
    const val CALL_ACTION_DECLINE = "decline"
    const val CALL_ACTION_SILENCE = "silence"
    const val CALL_ACTION_END = "end"
    const val AUDIO_ROUTE = "audioRoute"
    const val AUDIO_ROUTE_PHONE = "phone"
    const val AUDIO_ROUTE_BLUETOOTH_PC = "bluetooth_pc"
}
