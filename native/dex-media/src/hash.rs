//! Streaming BLAKE3 hashing for DeX Photo Backup deduplication and content integrity.

use std::fs::File;
use std::io::{self, Read};
use std::path::Path;
use std::time::UNIX_EPOCH;

const FILE_HASH_BUFFER_BYTES: usize = 256 * 1024;

/// Result of hashing a file on disk without loading it completely into memory.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FileHashResult {
    pub blake3_bytes: [u8; 32],
    pub blake3_hex: String,
    pub byte_size: u64,
    pub mtime_ms: i64,
}

/// Incremental streaming BLAKE3 hasher.
#[derive(Clone, Default)]
pub struct Blake3Hasher {
    inner: blake3::Hasher,
}

impl Blake3Hasher {
    pub fn new() -> Self {
        Self {
            inner: blake3::Hasher::new(),
        }
    }

    /// Feeds a chunk of bytes into the streaming hasher.
    pub fn update(&mut self, data: &[u8]) {
        self.inner.update(data);
    }

    /// Finalizes the digest as 32 raw bytes without consuming or resetting the hasher.
    pub fn finalize_bytes(&self) -> [u8; 32] {
        *self.inner.finalize().as_bytes()
    }

    /// Finalizes the digest as lowercase 64-character hex.
    pub fn finalize_hex(&self) -> String {
        self.inner.finalize().to_hex().to_string()
    }

    /// Resets the hasher back to its initial empty state for reuse.
    pub fn reset(&mut self) {
        self.inner.reset();
    }
}

/// One-shot BLAKE3 digest as 32 raw bytes.
pub fn hash_bytes(data: &[u8]) -> [u8; 32] {
    *blake3::hash(data).as_bytes()
}

/// One-shot BLAKE3 digest as lowercase 64-character hexadecimal.
pub fn hash_bytes_hex(data: &[u8]) -> String {
    blake3::hash(data).to_hex().to_string()
}

/// Streams a file in 256 KiB chunks and returns its BLAKE3 hash, byte size, and mtime (ms).
pub fn hash_file(path: &Path) -> io::Result<FileHashResult> {
    let mut file = File::open(path)?;
    let meta = file.metadata()?;
    let mtime_ms = meta
        .modified()
        .ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_millis().min(i64::MAX as u128) as i64)
        .unwrap_or(0);

    let mut hasher = blake3::Hasher::new();
    let mut buf = vec![0u8; FILE_HASH_BUFFER_BYTES];
    let mut total: u64 = 0;

    loop {
        let n = file.read(&mut buf)?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
        total += n as u64;
    }

    let hash = hasher.finalize();
    Ok(FileHashResult {
        blake3_bytes: *hash.as_bytes(),
        blake3_hex: hash.to_hex().to_string(),
        byte_size: total,
        mtime_ms,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn official_pattern(len: usize) -> Vec<u8> {
        (0..len).map(|i| (i % 251) as u8).collect()
    }

    #[test]
    fn official_blake3_test_vectors() {
        // Official BLAKE3 test vectors from the BLAKE3 specification.
        assert_eq!(
            hash_bytes_hex(b""),
            "af1349b9f5f9a1a6a0404dea36dcc9499bcb25c9adc112b7cc9a93cae41f3262"
        );
        assert_eq!(
            hash_bytes_hex(&official_pattern(1)),
            "2d3adedff11b61f14c886e35afa036736dcd87a74d27b5c1510225d0f592e213"
        );
        assert_eq!(
            hash_bytes_hex(&official_pattern(64)),
            "4eed7141ea4a5cd4b788606bd23f46e212af9cacebacdc7d1f4c6dc7f2511b98"
        );
        assert_eq!(
            hash_bytes_hex(&official_pattern(1024)),
            "42214739f095a406f3fc83deb889744ac00df831c10daa55189b5d121c855af7"
        );
        assert_eq!(
            hash_bytes_hex(&official_pattern(1025)),
            "d00278ae47eb27b34faecf67b4fe263f82d5412916c1ffd97c8cb7fb814b8444"
        );
        assert_eq!(
            hash_bytes_hex(&official_pattern(2048)),
            "e776b6028c7cd22a4d0ba182a8bf62205d2ef576467e838ed6f2529b85fba24a"
        );
    }

    #[test]
    fn streaming_hasher_matches_oneshot_across_chunk_boundaries() {
        let data = official_pattern(70_000);
        let expected = hash_bytes_hex(&data);

        let mut hasher = Blake3Hasher::new();
        for chunk in data.chunks(313) {
            hasher.update(chunk);
        }
        assert_eq!(hasher.finalize_hex(), expected);
        assert_eq!(hasher.finalize_bytes(), hash_bytes(&data));

        hasher.reset();
        assert_eq!(hasher.finalize_hex(), hash_bytes_hex(b""));
    }

    #[test]
    fn hash_file_streams_large_payload() {
        let dir = std::env::temp_dir().join(format!("dex-media-hash-test-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let file_path = dir.join("sample_photo.bin");
        let payload = official_pattern(600_000);
        std::fs::write(&file_path, &payload).unwrap();

        let res = hash_file(&file_path).unwrap();
        assert_eq!(res.byte_size, payload.len() as u64);
        assert_eq!(res.blake3_hex, hash_bytes_hex(&payload));
        assert!(res.mtime_ms > 0);

        let _ = std::fs::remove_dir_all(&dir);
    }
}
