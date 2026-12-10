//! AEAD-encrypted crash-safe local store and full-text search engine for DeX.
//!
//! Shared identically across Windows, macOS, Linux, and Android (16 KB ELF aligned).
//! Stores Clipboard Hub history, Unified Timeline entries, dual-lane Offline Send Queue,
//! Photo Backup deduplication records, and dismissed phone notification history with
//! zero plaintext bytes written to disk (`ChaCha20-Poly1305` via `ring`).

pub mod crypto;
pub mod ffi;
pub mod fts;
pub mod jni_bridge;
pub mod models;
pub mod store;
pub mod wal;

use std::fmt;

pub use crypto::StoreKey;
pub use store::DexStore;

/// Errors returned by `dex-store` operations.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum StoreError {
    Io(String),
    InvalidKey(String),
    Crypto(String),
    Tampered(String),
    CorruptFormat(String),
    InvalidInput(String),
    Serialization(String),
}

impl fmt::Display for StoreError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Io(m) => write!(f, "store I/O error: {m}"),
            Self::InvalidKey(m) => write!(f, "invalid store key: {m}"),
            Self::Crypto(m) => write!(f, "store crypto error: {m}"),
            Self::Tampered(m) => write!(f, "store integrity/tamper error: {m}"),
            Self::CorruptFormat(m) => write!(f, "corrupt store format: {m}"),
            Self::InvalidInput(m) => write!(f, "invalid store input: {m}"),
            Self::Serialization(m) => write!(f, "store serialization error: {m}"),
        }
    }
}

impl std::error::Error for StoreError {}

impl From<std::io::Error> for StoreError {
    fn from(value: std::io::Error) -> Self {
        Self::Io(value.to_string())
    }
}

impl From<serde_json::Error> for StoreError {
    fn from(value: serde_json::Error) -> Self {
        Self::Serialization(value.to_string())
    }
}
