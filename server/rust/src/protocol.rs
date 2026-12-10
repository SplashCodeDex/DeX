//! Canonical wire-contract constants mirrored from `core/protocol`, `core/sync`,
//! and `core/domain`.
//!
//! These values are protocol law: tests verify them directly against the Kotlin
//! source files so drift between the Rust server and KMP clients fails `cargo test`.

use serde_json::Value;

pub mod message_types {
    pub const HELLO_CAPS: &str = "hello-caps";
    pub const DEVICE_ROSTER: &str = "device-roster";
    pub const RELAY_TRANSFER: &str = "relay-transfer";
    pub const RELAY_OFFER: &str = "relay-offer";
    pub const CLIPBOARD_PUSH: &str = "clipboard-push";
    pub const HANDOFF_OPEN: &str = "handoff-open";
    pub const NOTIF_POST: &str = "notif-post";
    pub const NOTIF_UPDATE: &str = "notif-update";
    pub const NOTIF_DISMISS: &str = "notif-dismiss";
    pub const NOTIF_REPLY: &str = "notif-reply";
    pub const NOTIF_HOLD_STATE: &str = "notif-hold-state";
    pub const PROXIMITY_STATE: &str = "proximity-state";
    pub const TELEMETRY: &str = "telemetry";
}

pub mod field_names {
    pub const SESSION_ID: &str = "sessionId";
    pub const STREAM_TOKEN: &str = "streamToken";
    pub const FINGERPRINT: &str = "fingerprint";
    pub const TARGET_FINGERPRINT: &str = "targetFingerprint";
    pub const PEER_FINGERPRINT: &str = "peerFingerprint";
    pub const ALIAS: &str = "alias";
    pub const DEVICE_ROLE: &str = "deviceRole";
    pub const PLATFORM: &str = "platform";
    pub const CAPABILITIES: &str = "capabilities";
    pub const PROTOCOL_VERSION: &str = "protocolVersion";
    pub const ID: &str = "id";
    pub const KIND: &str = "kind";
    pub const TIMESTAMP_MS: &str = "timestampMs";
    pub const BYTE_SIZE: &str = "byteSize";

    pub const ROLE_PHONE: &str = "phone";
    pub const ROLE_TABLET: &str = "tablet";
    pub const ROLE_LAPTOP: &str = "laptop";
    pub const ROLE_DESKTOP: &str = "desktop";
    pub const ROLE_WATCH: &str = "watch";

    pub fn is_known_device_role(role: &str) -> bool {
        matches!(
            role,
            ROLE_PHONE | ROLE_TABLET | ROLE_LAPTOP | ROLE_DESKTOP | ROLE_WATCH
        )
    }
}

pub mod capabilities {
    /// Current capability-negotiated control protocol version — matches `Capabilities.kt`.
    pub const CURRENT_PROTOCOL_VERSION: u32 = 2;

    pub const PHOTOS_BROWSE: &str = "photos.browse";
    pub const PHOTOS_BACKUP: &str = "photos.backup";
    pub const CLIPBOARD_IMAGE: &str = "clipboard.image";
    pub const CLIPBOARD_HISTORY: &str = "clipboard.history";
    pub const QUEUE_OFFLINE: &str = "queue.offline";
    pub const HANDOFF_OPEN: &str = "handoff.open";
    pub const NOTIFICATIONS_MIRROR: &str = "notifications.mirror";
    pub const NOTIFICATIONS_REPLY: &str = "notifications.reply";
    pub const PROXIMITY_BLE: &str = "proximity.ble";
    pub const MIRROR_VIEW: &str = "mirror.view";
    pub const MIRROR_AUDIO: &str = "mirror.audio";
    pub const MEDIA_CONTROL: &str = "media.control";
    pub const MEDIA_PLAY_ON_PHONE: &str = "media.play_on_phone";
    pub const BATTERY_ALERTS: &str = "battery.alerts";
    pub const PEER_PC_TO_PC: &str = "peer.pc_to_pc";

    pub const ALL: [&str; 15] = [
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
    ];

    pub fn is_canonical(cap: &str) -> bool {
        ALL.contains(&cap)
    }

    /// Forward-compatible syntax validation for advertised capability identifiers.
    pub fn is_valid_capability_id(cap: &str) -> bool {
        !cap.is_empty()
            && cap.len() <= 64
            && cap.bytes().all(|b| {
                b.is_ascii_lowercase() || b.is_ascii_digit() || matches!(b, b'.' | b'_' | b'-')
            })
    }
}

pub mod sync_collections {
    pub const DEVICES: &str = "devices";
    pub const HISTORY: &str = "history";
    pub const SETTINGS: &str = "settings";

    pub fn is_legal(collection: &str) -> bool {
        matches!(collection, DEVICES | HISTORY | SETTINGS)
    }
}

pub mod sync_privacy {
    use super::Value;

    /// Mirrors `SyncEngine.FORBIDDEN_PAYLOAD_FIELDS` — content & credential fields that
    /// may NEVER appear in synced metadata records at any nesting depth.
    pub const FORBIDDEN_SYNC_PAYLOAD_FIELDS: [&str; 6] = [
        "imageBase64",
        "token",
        "pairToken",
        "text",
        "content",
        "bytes",
    ];

    /// Bearer identity secrets that must NEVER be advertised or persisted in sync/roster metadata.
    pub const FORBIDDEN_IDENTITY_SECRETS: [&str; 2] = ["identityHash", "googleSub"];

    /// Plaintext / secret fields that must NEVER appear in an E2EE mailbox envelope.
    pub const FORBIDDEN_MAILBOX_FIELDS: [&str; 15] = [
        "imageBase64",
        "token",
        "pairToken",
        "text",
        "content",
        "bytes",
        "identityHash",
        "googleSub",
        "url",
        "body",
        "plaintext",
        "replyText",
        "iconBase64",
        "messages",
        "title",
    ];

    /// Max JSON nesting depth allowed during privacy-law recursive inspection.
    pub const MAX_JSON_INSPECT_DEPTH: usize = 32;

    pub fn is_forbidden_metadata_field(field: &str) -> bool {
        FORBIDDEN_SYNC_PAYLOAD_FIELDS.contains(&field)
            || FORBIDDEN_IDENTITY_SECRETS.contains(&field)
    }

    /// Recursively scans `value` for any key matching `predicate`, failing closed on excessive depth.
    pub fn find_forbidden_field(
        value: &Value,
        predicate: fn(&str) -> bool,
    ) -> Result<Option<&str>, &'static str> {
        find_forbidden_field_inner(value, predicate, 0)
    }

    fn find_forbidden_field_inner(
        value: &Value,
        predicate: fn(&str) -> bool,
        depth: usize,
    ) -> Result<Option<&str>, &'static str> {
        if depth > MAX_JSON_INSPECT_DEPTH {
            return Err("payload nesting exceeds maximum depth");
        }
        match value {
            Value::Object(map) => {
                for (k, v) in map {
                    if predicate(k.as_str()) {
                        return Ok(Some(k.as_str()));
                    }
                    if let Some(found) = find_forbidden_field_inner(v, predicate, depth + 1)? {
                        return Ok(Some(found));
                    }
                }
                Ok(None)
            }
            Value::Array(items) => {
                for item in items {
                    if let Some(found) = find_forbidden_field_inner(item, predicate, depth + 1)? {
                        return Ok(Some(found));
                    }
                }
                Ok(None)
            }
            _ => Ok(None),
        }
    }
}

pub mod sync_endpoints {
    pub const EXCHANGE: &str = "/sync/v1/exchange";
    pub const ROSTER: &str = "/sync/v1/roster";
    pub const ROSTER_PRESENCE: &str = "/sync/v1/roster/presence";
    pub const ROSTER_PRESENCE_ITEM: &str = "/sync/v1/roster/presence/{fingerprint}";
}

pub mod relay_endpoints {
    pub const SESSION: &str = "/relay/v1/session";
    pub const SESSION_DATA: &str = "/relay/v1/session/{session_id}/data";
    pub const SESSION_COMPLETE: &str = "/relay/v1/session/{session_id}/complete";
    pub const SESSION_CLOSE: &str = "/relay/v1/session/{session_id}/close";

    /// Pro WAN Offline-Queue E2EE Control Mailbox endpoints (memory-only, opaque ciphertext).
    pub const MAILBOX_ENQUEUE: &str = "/relay/v1/mailbox/enqueue";
    pub const MAILBOX_DRAIN: &str = "/relay/v1/mailbox/drain";
    pub const MAILBOX_DELETE: &str = "/relay/v1/mailbox/{id}";
}

pub mod sync_limits {
    /// Max records in one exchange response — matches `core/sync/SyncExchange.kt`.
    pub const MAX_RECORDS_PER_RESPONSE: usize = 5_000;
    /// Max deltas accepted in one exchange request — matches `core/sync/SyncExchange.kt`.
    pub const MAX_DELTAS_PER_EXCHANGE: usize = 1_000;
}

pub mod mailbox_limits {
    /// Hard upper bound per opaque E2EE control ciphertext item (256 KiB).
    pub const MAX_MAILBOX_CIPHERTEXT_BYTES: usize = 256 * 1024;
    /// Hard upper bound on mailbox item TTL (24 hours) — matches `OfflineQueueEngine.CONTROL_TTL_MS`.
    pub const MAX_MAILBOX_TTL_MS: i64 = 24 * 60 * 60 * 1_000;
    /// Default TTL when caller omits `ttlMs`.
    pub const DEFAULT_MAILBOX_TTL_MS: i64 = MAX_MAILBOX_TTL_MS;
    /// Maximum pending items queued for a single `(tenant, recipientFingerprint)`.
    pub const MAX_MAILBOX_ITEMS_PER_RECIPIENT: usize = 128;
    /// Maximum pending items across all recipients of one tenant.
    pub const MAX_MAILBOX_ITEMS_PER_TENANT: usize = 512;
    /// Maximum total buffered ciphertext bytes across one tenant (16 MiB).
    pub const MAX_MAILBOX_BYTES_PER_TENANT: usize = 16 * 1024 * 1024;
    /// Maximum pending items across the entire server.
    pub const MAX_MAILBOX_ITEMS_GLOBAL: usize = 20_000;
    /// Maximum total buffered ciphertext bytes across the entire server (256 MiB).
    pub const MAX_MAILBOX_BYTES_GLOBAL: usize = 256 * 1024 * 1024;
    /// Default number of items returned by `GET /relay/v1/mailbox/drain`.
    pub const DEFAULT_MAILBOX_DRAIN_LIMIT: usize = 32;
    /// Maximum number of items returned in a single drain call.
    pub const MAX_MAILBOX_DRAIN_LIMIT: usize = 128;
    /// Allowed coarse envelope kind tags (never arbitrary plaintext).
    pub const LEGAL_ENVELOPE_KINDS: [&str; 5] =
        ["control", "clipboard", "handoff", "notification", "wake"];

    pub fn is_legal_envelope_kind(kind: &str) -> bool {
        LEGAL_ENVELOPE_KINDS.contains(&kind)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::Path;

    #[test]
    fn wire_constants_match_kotlin_sources() {
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("../..");
        let msg_types = std::fs::read_to_string(root.join(
            "core/protocol/src/commonMain/kotlin/com/dexstudios/dex/core/protocol/MessageTypes.kt",
        ))
        .expect("core/protocol MessageTypes.kt must exist");

        // Message types mirrored from MessageTypes.kt
        for (const_name, wire_val) in [
            ("HELLO_CAPS", message_types::HELLO_CAPS),
            ("DEVICE_ROSTER", message_types::DEVICE_ROSTER),
            ("RELAY_TRANSFER", message_types::RELAY_TRANSFER),
            ("RELAY_OFFER", message_types::RELAY_OFFER),
            ("CLIPBOARD_PUSH", message_types::CLIPBOARD_PUSH),
            ("HANDOFF_OPEN", message_types::HANDOFF_OPEN),
            ("NOTIF_POST", message_types::NOTIF_POST),
            ("NOTIF_UPDATE", message_types::NOTIF_UPDATE),
            ("NOTIF_DISMISS", message_types::NOTIF_DISMISS),
            ("NOTIF_REPLY", message_types::NOTIF_REPLY),
            ("NOTIF_HOLD_STATE", message_types::NOTIF_HOLD_STATE),
            ("PROXIMITY_STATE", message_types::PROXIMITY_STATE),
            ("TELEMETRY", message_types::TELEMETRY),
        ] {
            assert!(
                msg_types.contains(&format!("{const_name} = \"{wire_val}\"")),
                "MessageTypes.kt drift for {const_name}"
            );
        }

        // Field names mirrored from FieldNames in MessageTypes.kt
        for (const_name, wire_val) in [
            ("SESSION_ID", field_names::SESSION_ID),
            ("STREAM_TOKEN", field_names::STREAM_TOKEN),
            ("FINGERPRINT", field_names::FINGERPRINT),
            ("TARGET_FINGERPRINT", field_names::TARGET_FINGERPRINT),
            ("PEER_FINGERPRINT", field_names::PEER_FINGERPRINT),
            ("ALIAS", field_names::ALIAS),
            ("DEVICE_ROLE", field_names::DEVICE_ROLE),
            ("PLATFORM", field_names::PLATFORM),
            ("CAPABILITIES", field_names::CAPABILITIES),
            ("PROTOCOL_VERSION", field_names::PROTOCOL_VERSION),
            ("ID", field_names::ID),
            ("KIND", field_names::KIND),
            ("TIMESTAMP_MS", field_names::TIMESTAMP_MS),
            ("BYTE_SIZE", field_names::BYTE_SIZE),
            ("ROLE_PHONE", field_names::ROLE_PHONE),
            ("ROLE_TABLET", field_names::ROLE_TABLET),
            ("ROLE_LAPTOP", field_names::ROLE_LAPTOP),
            ("ROLE_DESKTOP", field_names::ROLE_DESKTOP),
            ("ROLE_WATCH", field_names::ROLE_WATCH),
        ] {
            assert!(
                msg_types.contains(&format!("{const_name} = \"{wire_val}\"")),
                "FieldNames drift for {const_name}"
            );
        }

        // Canonical capability IDs & protocol version mirrored from Capabilities.kt
        let caps_kt = std::fs::read_to_string(root.join(
            "core/protocol/src/commonMain/kotlin/com/dexstudios/dex/core/protocol/Capabilities.kt",
        ))
        .expect("core/protocol Capabilities.kt must exist");
        assert!(caps_kt.contains(&format!(
            "CURRENT_PROTOCOL_VERSION = {}",
            capabilities::CURRENT_PROTOCOL_VERSION
        )));
        for (const_name, cap_val) in [
            ("PHOTOS_BROWSE", capabilities::PHOTOS_BROWSE),
            ("PHOTOS_BACKUP", capabilities::PHOTOS_BACKUP),
            ("CLIPBOARD_IMAGE", capabilities::CLIPBOARD_IMAGE),
            ("CLIPBOARD_HISTORY", capabilities::CLIPBOARD_HISTORY),
            ("QUEUE_OFFLINE", capabilities::QUEUE_OFFLINE),
            ("HANDOFF_OPEN", capabilities::HANDOFF_OPEN),
            ("NOTIFICATIONS_MIRROR", capabilities::NOTIFICATIONS_MIRROR),
            ("NOTIFICATIONS_REPLY", capabilities::NOTIFICATIONS_REPLY),
            ("PROXIMITY_BLE", capabilities::PROXIMITY_BLE),
            ("MIRROR_VIEW", capabilities::MIRROR_VIEW),
            ("MIRROR_AUDIO", capabilities::MIRROR_AUDIO),
            ("MEDIA_CONTROL", capabilities::MEDIA_CONTROL),
            ("MEDIA_PLAY_ON_PHONE", capabilities::MEDIA_PLAY_ON_PHONE),
            ("BATTERY_ALERTS", capabilities::BATTERY_ALERTS),
            ("PEER_PC_TO_PC", capabilities::PEER_PC_TO_PC),
        ] {
            assert!(
                caps_kt.contains(&format!("{const_name} = \"{cap_val}\"")),
                "Capabilities.kt drift for {const_name}"
            );
            assert!(capabilities::is_canonical(cap_val));
            assert!(capabilities::is_valid_capability_id(cap_val));
        }

        // Sync collections mirrored from SyncRecord.kt
        let sync_record = std::fs::read_to_string(
            root.join("core/sync/src/commonMain/kotlin/com/dexstudios/dex/core/sync/SyncRecord.kt"),
        )
        .expect("core/sync SyncRecord.kt must exist");
        assert!(sync_record.contains(&format!("DEVICES = \"{}\"", sync_collections::DEVICES)));
        assert!(sync_record.contains(&format!("HISTORY = \"{}\"", sync_collections::HISTORY)));
        assert!(sync_record.contains(&format!("SETTINGS = \"{}\"", sync_collections::SETTINGS)));

        // Sync endpoints & limits mirrored from SyncExchange.kt
        let sync_exchange =
            std::fs::read_to_string(root.join(
                "core/sync/src/commonMain/kotlin/com/dexstudios/dex/core/sync/SyncExchange.kt",
            ))
            .expect("core/sync SyncExchange.kt must exist");
        assert!(sync_exchange.contains(&format!("EXCHANGE = \"{}\"", sync_endpoints::EXCHANGE)));
        assert!(sync_exchange.contains("MAX_RECORDS_PER_RESPONSE = 5_000"));
        assert!(sync_exchange.contains("MAX_DELTAS_PER_EXCHANGE = 1_000"));

        // Privacy law forbidden fields mirrored from SyncEngine.kt
        let sync_engine = std::fs::read_to_string(
            root.join("core/sync/src/commonMain/kotlin/com/dexstudios/dex/core/sync/SyncEngine.kt"),
        )
        .expect("core/sync SyncEngine.kt must exist");
        for field in sync_privacy::FORBIDDEN_SYNC_PAYLOAD_FIELDS {
            assert!(
                sync_engine.contains(&format!("\"{field}\"")),
                "SyncEngine.kt FORBIDDEN_PAYLOAD_FIELDS drift for {field}"
            );
        }

        // Offline queue control TTL (24h) mirrored from OfflineQueueEngine.kt
        let offline_queue = std::fs::read_to_string(root.join(
            "core/domain/src/commonMain/kotlin/com/dexstudios/dex/core/domain/queue/OfflineQueueEngine.kt",
        ))
        .expect("core/domain OfflineQueueEngine.kt must exist");
        assert!(offline_queue.contains("CONTROL_TTL_MS = 24L * 60L * 60L * 1000L"));
        assert_eq!(mailbox_limits::MAX_MAILBOX_TTL_MS, 24 * 60 * 60 * 1_000);
    }
}
