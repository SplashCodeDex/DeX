package com.dexstudios.dex.core.protocol

/**
 * Canonical capability identifiers exchanged in `hello-caps` immediately after a `/ws`
 * session proves trust (see docs/PROTOCOL.md).
 *
 * Values are append-only protocol law: peers intersect their local advertised set with the
 * remote peer's advertised set so older builds and platform-constrained devices (e.g., iOS
 * without Android notification mirroring) never expose unsupported controls.
 */
object Capabilities {
    /** Current capability-negotiated control protocol version. */
    const val CURRENT_PROTOCOL_VERSION = 2

    const val PHOTOS_BROWSE = "photos.browse"
    const val PHOTOS_BACKUP = "photos.backup"
    const val CLIPBOARD_IMAGE = "clipboard.image"
    const val CLIPBOARD_HISTORY = "clipboard.history"
    const val QUEUE_OFFLINE = "queue.offline"
    const val HANDOFF_OPEN = "handoff.open"
    const val NOTIFICATIONS_MIRROR = "notifications.mirror"
    const val NOTIFICATIONS_REPLY = "notifications.reply"
    const val PROXIMITY_BLE = "proximity.ble"
    const val MIRROR_VIEW = "mirror.view"
    const val MIRROR_AUDIO = "mirror.audio"
    const val MEDIA_CONTROL = "media.control"
    const val MEDIA_PLAY_ON_PHONE = "media.play_on_phone"
    const val BATTERY_ALERTS = "battery.alerts"
    const val PEER_PC_TO_PC = "peer.pc_to_pc"

    /** Every canonical capability identifier defined by this protocol revision. */
    val ALL: Set<String> = setOf(
        PHOTOS_BROWSE,
        PHOTOS_BACKUP,
        CLIPBOARD_IMAGE,
        CLIPBOARD_HISTORY,
        QUEUE_OFFLINE,
        HANDOFF_OPEN,
        NOTIFICATIONS_MIRROR,
        NOTIFICATIONS_REPLY,
        PROXIMITY_BLE,
        MIRROR_VIEW,
        MIRROR_AUDIO,
        MEDIA_CONTROL,
        MEDIA_PLAY_ON_PHONE,
        BATTERY_ALERTS,
        PEER_PC_TO_PC,
    )
}
