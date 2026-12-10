//! Crash-safe AEAD-encrypted append-only WAL + atomic snapshot persistence.
//!
//! File layout:
//! ```text
//! Header (32 bytes):
//!   [0..8]   magic = b"DEXST01\0"
//!   [8..12]  version = 1u32 LE
//!   [12..16] flags = 0u32 LE
//!   [16..32] file_id = 16 random bytes (bound into every frame's AEAD AAD)
//!
//! Repeating Frame:
//!   [0..4]   body_len: u32 LE  (= 1 + 8 + 12 + ciphertext_and_tag.len())
//!   [4]      frame_kind: u8    (1 = Snapshot, 2 = Mutation)
//!   [5..13]  seq: u64 LE       (strictly monotonic 1, 2, 3, ...)
//!   [13..25] nonce: [u8; 12]
//!   [25..]   ciphertext + 16-byte Poly1305 tag
//! ```
//!
//! Security guarantees:
//! - Every byte of application data is encrypted with `ChaCha20-Poly1305` (zero plaintext on disk).
//! - AAD binds `(magic, version, file_id, frame_kind, seq)` preventing reordering, truncation
//!   replacement, or cross-file frame splicing.
//! - Compaction writes `<path>.compact.tmp`, calls `sync_all()`, and atomically replaces `<path>`.

use std::fs::{self, File, OpenOptions};
use std::io::{Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};

use ring::aead::NONCE_LEN;

use crate::StoreError;
use crate::crypto::{StoreKey, TAG_LEN, open, random_bytes, seal};

pub const FILE_MAGIC: &[u8; 8] = b"DEXST01\0";
pub const FORMAT_VERSION: u32 = 1;
pub const HEADER_LEN: usize = 32;
pub const FRAME_KIND_SNAPSHOT: u8 = 1;
pub const FRAME_KIND_MUTATION: u8 = 2;

const FRAME_PREFIX_FIXED: usize = 1 + 8 + NONCE_LEN; // kind + seq + nonce = 21
const MAX_FRAME_BODY_LEN: usize = 64 * 1024 * 1024; // 64 MiB safety bound

/// One decrypted record replayed from the encrypted WAL.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct WalRecord {
    pub kind: u8,
    pub seq: u64,
    pub payload: Vec<u8>,
}

/// Encrypted append-only WAL file with atomic snapshot compaction.
pub struct EncryptedWal {
    path: PathBuf,
    key: StoreKey,
    file_id: [u8; 16],
    next_seq: u64,
    mutations_since_snapshot: usize,
    file: Option<File>,
}

fn build_aad(file_id: &[u8; 16], flags: u32, kind: u8, seq: u64) -> [u8; 41] {
    let mut aad = [0u8; 41];
    aad[0..8].copy_from_slice(FILE_MAGIC);
    aad[8..12].copy_from_slice(&FORMAT_VERSION.to_le_bytes());
    aad[12..16].copy_from_slice(&flags.to_le_bytes());
    aad[16..32].copy_from_slice(file_id);
    aad[32] = kind;
    aad[33..41].copy_from_slice(&seq.to_le_bytes());
    aad
}

fn encode_header(file_id: &[u8; 16]) -> [u8; HEADER_LEN] {
    let mut hdr = [0u8; HEADER_LEN];
    hdr[0..8].copy_from_slice(FILE_MAGIC);
    hdr[8..12].copy_from_slice(&FORMAT_VERSION.to_le_bytes());
    hdr[12..16].copy_from_slice(&0u32.to_le_bytes());
    hdr[16..32].copy_from_slice(file_id);
    hdr
}

fn encode_frame(
    key: &StoreKey,
    file_id: &[u8; 16],
    kind: u8,
    seq: u64,
    payload: &[u8],
) -> Result<Vec<u8>, StoreError> {
    let aad = build_aad(file_id, 0, kind, seq);
    let (nonce, ct) = seal(key, &aad, payload)?;
    let body_len = FRAME_PREFIX_FIXED + ct.len();
    if body_len > MAX_FRAME_BODY_LEN {
        return Err(StoreError::InvalidInput(format!(
            "WAL frame exceeds max size ({body_len} > {MAX_FRAME_BODY_LEN})"
        )));
    }
    let mut frame = Vec::with_capacity(4 + body_len);
    frame.extend_from_slice(&(body_len as u32).to_le_bytes());
    frame.push(kind);
    frame.extend_from_slice(&seq.to_le_bytes());
    frame.extend_from_slice(&nonce);
    frame.extend_from_slice(&ct);
    Ok(frame)
}

impl EncryptedWal {
    /// Opens an existing encrypted WAL or creates a new one, returning `(wal, replayed_records)`.
    ///
    /// When `recover_torn_tail` is `true`, an incomplete trailing write caused by an unexpected
    /// power loss or process crash is cleanly truncated back to the last authenticated frame;
    /// any corrupted or tampered complete frame ALWAYS returns [`StoreError::Tampered`].
    pub fn open(
        path: impl AsRef<Path>,
        key: StoreKey,
        recover_torn_tail: bool,
    ) -> Result<(Self, Vec<WalRecord>), StoreError> {
        let path = path.as_ref().to_path_buf();
        if let Some(parent) = path.parent()
            && !parent.as_os_str().is_empty()
        {
            fs::create_dir_all(parent)?;
        }

        if !path.exists() || fs::metadata(&path)?.len() == 0 {
            let file_id = random_bytes::<16>()?;
            let mut file = OpenOptions::new()
                .create(true)
                .truncate(true)
                .read(true)
                .write(true)
                .open(&path)?;
            file.write_all(&encode_header(&file_id))?;
            file.sync_all()?;
            return Ok((
                Self {
                    path,
                    key,
                    file_id,
                    next_seq: 1,
                    mutations_since_snapshot: 0,
                    file: Some(file),
                },
                Vec::new(),
            ));
        }

        let mut file = OpenOptions::new().read(true).write(true).open(&path)?;
        let mut raw = Vec::new();
        file.read_to_end(&mut raw)?;

        if raw.len() < HEADER_LEN {
            return Err(StoreError::Tampered(
                "store file shorter than 32-byte header".to_string(),
            ));
        }
        if &raw[0..8] != FILE_MAGIC {
            return Err(StoreError::Tampered(
                "invalid store magic header".to_string(),
            ));
        }
        let version = u32::from_le_bytes([raw[8], raw[9], raw[10], raw[11]]);
        if version != FORMAT_VERSION {
            return Err(StoreError::CorruptFormat(format!(
                "unsupported store format version {version}"
            )));
        }
        let flags = u32::from_le_bytes([raw[12], raw[13], raw[14], raw[15]]);
        if flags != 0 {
            return Err(StoreError::Tampered(format!(
                "unexpected store header flags {flags}"
            )));
        }
        let mut file_id = [0u8; 16];
        file_id.copy_from_slice(&raw[16..32]);

        let mut records = Vec::new();
        let mut offset = HEADER_LEN;
        let mut expected_seq: u64 = 1;
        let mut mutations_since_snapshot = 0usize;
        let mut valid_end = HEADER_LEN;

        while offset < raw.len() {
            if offset + 4 > raw.len() {
                if recover_torn_tail {
                    break;
                }
                return Err(StoreError::Tampered(
                    "truncated WAL frame length prefix".to_string(),
                ));
            }
            let body_len = u32::from_le_bytes([
                raw[offset],
                raw[offset + 1],
                raw[offset + 2],
                raw[offset + 3],
            ]) as usize;

            if !(FRAME_PREFIX_FIXED + TAG_LEN..=MAX_FRAME_BODY_LEN).contains(&body_len) {
                return Err(StoreError::Tampered(format!(
                    "invalid WAL frame length {body_len} at offset {offset}"
                )));
            }
            let frame_end = offset + 4 + body_len;
            if frame_end > raw.len() {
                if recover_torn_tail {
                    break;
                }
                return Err(StoreError::Tampered(format!(
                    "truncated WAL frame at offset {offset}"
                )));
            }

            let body = &raw[offset + 4..frame_end];
            let kind = body[0];
            if kind != FRAME_KIND_SNAPSHOT && kind != FRAME_KIND_MUTATION {
                return Err(StoreError::Tampered(format!(
                    "unknown WAL frame kind {kind} at offset {offset}"
                )));
            }
            let seq = u64::from_le_bytes([
                body[1], body[2], body[3], body[4], body[5], body[6], body[7], body[8],
            ]);
            if seq != expected_seq {
                return Err(StoreError::Tampered(format!(
                    "WAL sequence mismatch: expected {expected_seq}, got {seq}"
                )));
            }
            let mut nonce = [0u8; NONCE_LEN];
            nonce.copy_from_slice(&body[9..9 + NONCE_LEN]);
            let ct = &body[FRAME_PREFIX_FIXED..];
            let aad = build_aad(&file_id, flags, kind, seq);
            let payload = open(&key, &aad, nonce, ct)?;

            if kind == FRAME_KIND_SNAPSHOT {
                records.clear();
                mutations_since_snapshot = 0;
            } else {
                mutations_since_snapshot += 1;
            }
            records.push(WalRecord { kind, seq, payload });

            expected_seq += 1;
            offset = frame_end;
            valid_end = frame_end;
        }

        if valid_end < raw.len() {
            file.set_len(valid_end as u64)?;
            file.sync_data()?;
        }
        file.seek(SeekFrom::End(0))?;

        Ok((
            Self {
                path,
                key,
                file_id,
                next_seq: expected_seq,
                mutations_since_snapshot,
                file: Some(file),
            },
            records,
        ))
    }

    pub fn mutations_since_snapshot(&self) -> usize {
        self.mutations_since_snapshot
    }

    /// Appends one authenticated encrypted mutation record and fsyncs data to disk.
    pub fn append_mutation(&mut self, payload: &[u8]) -> Result<u64, StoreError> {
        let seq = self.next_seq;
        let frame = encode_frame(&self.key, &self.file_id, FRAME_KIND_MUTATION, seq, payload)?;
        let file = self
            .file
            .as_mut()
            .ok_or_else(|| StoreError::Io("WAL file handle is closed".to_string()))?;
        file.seek(SeekFrom::End(0))?;
        file.write_all(&frame)?;
        file.sync_data()?;
        self.next_seq += 1;
        self.mutations_since_snapshot += 1;
        Ok(seq)
    }

    /// Atomically rewrites the WAL to a single encrypted snapshot with a fresh `file_id`.
    /// Drops the existing file handle prior to `fs::rename` so Windows NTFS does not fail
    /// with `ERROR_SHARING_VIOLATION`.
    pub fn compact(&mut self, snapshot_payload: &[u8]) -> Result<(), StoreError> {
        let new_file_id = random_bytes::<16>()?;
        let tmp_path = self.path.with_extension("compact.tmp");
        let frame = encode_frame(
            &self.key,
            &new_file_id,
            FRAME_KIND_SNAPSHOT,
            1,
            snapshot_payload,
        )?;
        {
            let mut tmp = OpenOptions::new()
                .create(true)
                .truncate(true)
                .write(true)
                .open(&tmp_path)?;
            tmp.write_all(&encode_header(&new_file_id))?;
            tmp.write_all(&frame)?;
            tmp.sync_all()?;
        }

        // Flush and close existing handle BEFORE atomic replacement (required on Windows NTFS).
        if let Some(existing) = self.file.take() {
            let _ = existing.sync_all();
            drop(existing);
        }

        if let Err(err) = fs::rename(&tmp_path, &self.path) {
            let _ = fs::remove_file(&tmp_path);
            // Best-effort restore of previous file handle so the store remains usable.
            if let Ok(mut restored) = OpenOptions::new().read(true).write(true).open(&self.path) {
                let _ = restored.seek(SeekFrom::End(0));
                self.file = Some(restored);
            }
            return Err(err.into());
        }

        let mut reopened = OpenOptions::new().read(true).write(true).open(&self.path)?;
        reopened.seek(SeekFrom::End(0))?;
        self.file = Some(reopened);
        self.file_id = new_file_id;
        self.next_seq = 2;
        self.mutations_since_snapshot = 0;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_wal_path(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("dex-wal-test-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let p = dir.join(name);
        let _ = fs::remove_file(&p);
        p
    }

    #[test]
    fn wal_encrypts_reloads_compacts_and_rejects_tampering() {
        let path = temp_wal_path("store1.dexdb");
        let key = StoreKey::from_bytes([0x7A; 32]);

        {
            let (mut wal, initial) = EncryptedWal::open(&path, key.clone(), true).unwrap();
            assert!(initial.is_empty());
            wal.append_mutation(b"secret-clip-one").unwrap();
            wal.append_mutation(b"secret-clip-two").unwrap();
        }

        // Plaintext MUST NOT appear anywhere on disk.
        let disk_bytes = fs::read(&path).unwrap();
        assert!(!disk_bytes.windows(15).any(|w| w == b"secret-clip-one"));
        assert!(!disk_bytes.windows(15).any(|w| w == b"secret-clip-two"));

        // Reload succeeds and replays both records.
        let (mut wal, recs) = EncryptedWal::open(&path, key.clone(), true).unwrap();
        assert_eq!(recs.len(), 2);
        assert_eq!(recs[0].payload, b"secret-clip-one");
        assert_eq!(recs[1].payload, b"secret-clip-two");

        // Compact replaces log with a single snapshot.
        wal.compact(b"compacted-snapshot").unwrap();
        drop(wal);

        let (_, recs2) = EncryptedWal::open(&path, key.clone(), true).unwrap();
        assert_eq!(recs2.len(), 1);
        assert_eq!(recs2[0].kind, FRAME_KIND_SNAPSHOT);
        assert_eq!(recs2[0].payload, b"compacted-snapshot");

        // Flip a byte inside the encrypted ciphertext -> MUST fail with Tampered!
        let mut tampered = fs::read(&path).unwrap();
        let last_idx = tampered.len() - 1;
        tampered[last_idx] ^= 0x80;
        fs::write(&path, &tampered).unwrap();
        let err = EncryptedWal::open(&path, key.clone(), true).err().unwrap();
        assert!(matches!(err, StoreError::Tampered(_)));

        let _ = fs::remove_file(&path);
    }

    #[test]
    fn wal_recovers_from_torn_tail_crash_write() {
        let path = temp_wal_path("torn_tail.dexdb");
        let key = StoreKey::from_bytes([0x33; 32]);

        {
            let (mut wal, _) = EncryptedWal::open(&path, key.clone(), true).unwrap();
            wal.append_mutation(b"committed-record").unwrap();
        }

        // Simulate power-loss torn write: header says 100 bytes coming, only 12 written.
        let mut f = OpenOptions::new().append(true).open(&path).unwrap();
        f.write_all(&100u32.to_le_bytes()).unwrap();
        f.write_all(&[0xDE, 0xAD, 0xBE, 0xEF, 1, 2, 3, 4]).unwrap();
        drop(f);

        // Strict mode rejects torn tail; crash-recovery mode truncates back to last good frame.
        assert!(matches!(
            EncryptedWal::open(&path, key.clone(), false),
            Err(StoreError::Tampered(_))
        ));
        let (mut wal, recs) = EncryptedWal::open(&path, key.clone(), true).unwrap();
        assert_eq!(recs.len(), 1);
        assert_eq!(recs[0].payload, b"committed-record");

        // Subsequent appends continue cleanly with monotonic sequence numbers.
        wal.append_mutation(b"after-recovery").unwrap();
        drop(wal);
        let (_, recs2) = EncryptedWal::open(&path, key, false).unwrap();
        assert_eq!(recs2.len(), 2);
        assert_eq!(recs2[1].payload, b"after-recovery");

        let _ = fs::remove_file(&path);
    }
}
