//! High-performance native media utilities for DeX (Desktop & Android).
//!
//! Provides:
//! - [`hash`]: Streaming SIMD-accelerated BLAKE3 file and buffer hashing for Photo Backup deduplication.
//! - [`nal`]: H.264 (AVC) and H.265 (HEVC) Annex-B NAL parser, AVCC converter, and QUIC packetizer/depacketizer.
//! - [`pacer`]: Adaptive RFC 3550 jitter-estimating frame pacer / jitter buffer for 60–120 fps mirroring.
//! - [`mp4`]: Zero-copy streaming ISO BMFF / MP4 recording muxer (H.264 `avcC` + optional AAC/Opus audio).
//! - [`ffi`] & [`jni_bridge`]: C-ABI (`dex_media_*`) and JNI (`NativeMediaBridge`) bindings.

pub mod ffi;
pub mod hash;
pub mod jni_bridge;
pub mod mp4;
pub mod nal;
pub mod pacer;

use std::fmt;

/// Error type returned by `dex-media` operations.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum MediaError {
    InvalidInput(String),
    Io(String),
    IncompleteConfig(String),
    CorruptData(String),
}

impl fmt::Display for MediaError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::InvalidInput(m) => write!(f, "invalid media input: {m}"),
            Self::Io(m) => write!(f, "media I/O error: {m}"),
            Self::IncompleteConfig(m) => write!(f, "incomplete media codec config: {m}"),
            Self::CorruptData(m) => write!(f, "corrupt media data: {m}"),
        }
    }
}

impl std::error::Error for MediaError {}

impl From<std::io::Error> for MediaError {
    fn from(value: std::io::Error) -> Self {
        Self::Io(value.to_string())
    }
}
