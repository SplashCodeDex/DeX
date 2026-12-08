package com.dexstudios.dex.network

import com.dexstudios.dex.core.domain.discovery.DeviceRegistry
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.ProtocolEnvelope

/**
 * Canonical URL paths and route templates of the DeX wire protocol.
 */
object ApiRoutes {
    // LocalSend v2 compatible routes
    const val PREPARE_UPLOAD = "/api/localsend/v2/prepare-upload"
    const val UPLOAD = "/api/localsend/v2/upload"
    const val INFO = "/api/localsend/v2/info"

    // DeX-specific routes
    const val CLIPBOARD = "/api/dex/clipboard"
    const val DOWNLOAD = "/download"

    /** Full HTTPS URL builder for the LocalSend/DeX routes on a given host. */
    fun httpsUrl(ip: String, port: Int, path: String): String = "https://$ip:$port$path"

    /** Full plain-HTTP URL builder (dedicated pull port fallback, no TLS). */
    fun httpUrl(ip: String, port: Int, path: String): String = "http://$ip:$port$path"
}

/**
 * Prebuilt zero-payload WebSocket frames built from `:core:protocol` constants.
 */
object ProtocolMessages {
    /** `{"type":"pair-request"}` — no data payload. */
    const val PAIR_REQUEST_FRAME = """{"type":"${MessageTypes.PAIR_REQUEST}"}"""

    /** `{"type":"unpair"}` — no data payload. */
    const val UNPAIR_FRAME = """{"type":"${MessageTypes.UNPAIR}"}"""

    /** `{"type":"device-roster","data":{}}` — empty-data roster request. */
    val DEVICE_ROSTER_FRAME: String = ProtocolEnvelope.envelopeOf(MessageTypes.DEVICE_ROSTER)
}

/**
 * WorkManager input-key vocabulary shared by every writer and worker.
 */
object TransferWorkKeys {
    const val IP = "ip"
    const val PORT = "port"
    const val HTTPS_PORT = "httpsPort"
    const val QUIC_PORT = "quicPort"
    const val URIS = "uris"
    const val URI_MANIFEST = "uriManifest"
    const val FILES = "files"
    const val TOTAL_BYTES = "totalBytes"
    const val DEST_DIR_URI = "destDirUri"
    const val FOLDER_TREE_URI = "folderTreeUri"
    const val SOURCE_FINGERPRINT = "sourceFingerprint"
    const val SOURCE_ALIAS = "sourceAlias"
    const val TARGET_FINGERPRINT = "targetFingerprint"
    const val TARGET_ALIAS = "targetAlias"
    const val TARGET_IDENTITY_HASH = "targetIdentityHash"
    const val TARGET_GOOGLE_SUB = "targetGoogleSub"
    const val SESSION_ID = "sessionId"
    const val STREAM_TOKEN = "streamToken"
    const val RELAY_URL = "relayUrl"
    const val PAIRED_TOKEN = "pairedToken"
    const val FILE_NAME = "fileName"
}

/**
 * Broadcast intent actions and extras shared by NotificationHelper,
 * FileTransferReceiver, and the manifest receivers.
 */
object TransferIntents {
    const val ACTION_ACCEPT_TRANSFER = "com.dexstudios.dex.ACCEPT_TRANSFER"
    const val ACTION_REJECT_TRANSFER = "com.dexstudios.dex.REJECT_TRANSFER"

    const val EXTRA_SESSION_ID = "SESSION_ID"
    const val EXTRA_NOTIFICATION_ID = "NOTIFICATION_ID"
    const val EXTRA_FINGERPRINT = "FINGERPRINT"
}

/**
 * Operational constants of the network stack.
 */
object NetConfig {
    // Discovery
    const val MULTICAST_GROUP = "224.0.0.167"
    const val NSD_SERVICE_TYPE = "_dex._udp"
    const val NSD_SERVICE_NAME = "DeX_Android"
    const val NSD_DISCOVERY_TTL_MS = DeviceRegistry.FRESHNESS_MS
    const val DEVICE_CAP = DeviceRegistry.MAX_DEVICES
    const val UDP_PRESENCE_CONNECTED_INTERVAL_MS = 30_000L
    const val UDP_PRESENCE_BURST_INTERVAL_MS = 3_000L
    const val UDP_PRESENCE_IDLE_INTERVAL_MS = 10_000L
    const val UDP_BURST_ROUNDS = 3
    const val MANUAL_PROBE_TIMEOUT_MS = 2_000

    // Timeouts (ms)
    const val PAIR_PROMPT_TIMEOUT_MS = 60_000L
    const val GRANT_WAIT_MS = 180_000L
    const val PENDING_SHARE_TIMEOUT_MS = 10L * 60 * 1000

    // Transfer session tuning
    const val MAX_CONCURRENT_TRANSFERS = 3
    const val MAX_RETRY_ATTEMPTS = 3
    const val MAX_FILE_RETRIES = 2
    const val UI_THROTTLE_MS = 200L
    const val SKIP_TOKEN = "[SKIP]"
}
