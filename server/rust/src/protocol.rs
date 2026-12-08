//! Canonical wire-contract constants mirrored from `core/protocol` and `core/sync`.
//!
//! These values are protocol law: tests verify them directly against the Kotlin
//! source files so drift between the Rust server and KMP clients fails `cargo test`.

pub mod field_names {
    pub const SESSION_ID: &str = "sessionId";
    pub const STREAM_TOKEN: &str = "streamToken";
}

pub mod sync_collections {
    pub const DEVICES: &str = "devices";
    pub const HISTORY: &str = "history";
    pub const SETTINGS: &str = "settings";

    pub fn is_legal(collection: &str) -> bool {
        matches!(collection, DEVICES | HISTORY | SETTINGS)
    }
}

pub mod sync_endpoints {
    pub const EXCHANGE: &str = "/sync/v1/exchange";
}

pub mod sync_limits {
    /// Max records in one exchange response — matches `core/sync/SyncExchange.kt`.
    pub const MAX_RECORDS_PER_RESPONSE: usize = 5_000;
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
        assert!(msg_types.contains(&format!("SESSION_ID = \"{}\"", field_names::SESSION_ID)));
        assert!(msg_types.contains(&format!("STREAM_TOKEN = \"{}\"", field_names::STREAM_TOKEN)));

        let sync_record = std::fs::read_to_string(
            root.join("core/sync/src/commonMain/kotlin/com/dexstudios/dex/core/sync/SyncRecord.kt"),
        )
        .expect("core/sync SyncRecord.kt must exist");
        assert!(sync_record.contains(&format!("DEVICES = \"{}\"", sync_collections::DEVICES)));
        assert!(sync_record.contains(&format!("HISTORY = \"{}\"", sync_collections::HISTORY)));
        assert!(sync_record.contains(&format!("SETTINGS = \"{}\"", sync_collections::SETTINGS)));

        let sync_exchange =
            std::fs::read_to_string(root.join(
                "core/sync/src/commonMain/kotlin/com/dexstudios/dex/core/sync/SyncExchange.kt",
            ))
            .expect("core/sync SyncExchange.kt must exist");
        assert!(sync_exchange.contains(&format!("EXCHANGE = \"{}\"", sync_endpoints::EXCHANGE)));
        assert!(sync_exchange.contains("MAX_RECORDS_PER_RESPONSE = 5_000"));
    }
}
