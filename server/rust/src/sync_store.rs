//! Durable or in-memory tenant store for the sync host surface (plan 032).
//!
//! Matches `core/sync/SyncRecord.kt`: deterministic HLC-LWW merge, legal collections
//! enforced at the door, monotonic per-tenant delta sequence, and per-tenant
//! record cap that rejects new distinct keys without wedging existing updates.

use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::fs::{self, OpenOptions};
use std::io::Write;
use std::ops::Bound;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicI64, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, RwLock};

use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::protocol::{capabilities, field_names, sync_collections, sync_limits, sync_privacy};
use crate::punch::{ClockFn, DEFAULT_SWEEP_INTERVAL_MS, system_clock_ms};

/// Hard per-tenant record cap across all collections combined.
pub const MAX_RECORDS_PER_TENANT: usize = 20_000;

/// Multi-device live roster presence defaults (memory-only, strict tenant isolation).
pub const ROSTER_PRESENCE_TTL_MS: i64 = 15 * 60 * 1_000;
pub const MAX_ROSTER_DEVICES_PER_TENANT: usize = 64;
pub const MAX_ROSTER_DEVICES_GLOBAL: usize = 10_000;
pub const MAX_CAPABILITIES_PER_DEVICE: usize = 32;
pub const MAX_ALIAS_LENGTH: usize = 128;
pub const MAX_FINGERPRINT_LENGTH: usize = 256;
pub const MAX_PLATFORM_LENGTH: usize = 64;
pub const MAX_MODEL_LENGTH: usize = 128;

static TMP_COUNTER: AtomicU64 = AtomicU64::new(1);

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct HlcTimestamp {
    pub physical: i64,
    pub counter: i64,
}

impl Ord for HlcTimestamp {
    fn cmp(&self, other: &Self) -> std::cmp::Ordering {
        self.physical
            .cmp(&other.physical)
            .then_with(|| self.counter.cmp(&other.counter))
    }
}

impl PartialOrd for HlcTimestamp {
    fn partial_cmp(&self, other: &Self) -> Option<std::cmp::Ordering> {
        Some(self.cmp(other))
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SyncRecord {
    pub collection: String,
    pub key: String,
    pub hlc: HlcTimestamp,
    pub device_id: String,
    #[serde(default)]
    pub payload: Option<Value>,
}

impl SyncRecord {
    /// Mirrors Kotlin `SyncRecord.init` and `SyncEngine` privacy-law invariants so
    /// malformed records or content/secret-bearing payloads fail at the door.
    pub fn validate(&self) -> Result<(), &'static str> {
        if self.collection.trim().is_empty() {
            return Err("collection must be named");
        }
        if self.key.trim().is_empty() {
            return Err("record key must be named");
        }
        if self.device_id.trim().is_empty() {
            return Err("deviceId must be named");
        }
        if let Some(ref payload) = self.payload {
            match sync_privacy::find_forbidden_field(
                payload,
                sync_privacy::is_forbidden_metadata_field,
            ) {
                Ok(None) => {}
                Ok(Some(_)) => {
                    return Err(
                        "privacy law: forbidden content or identity secret field in payload",
                    );
                }
                Err(e) => return Err(e),
            }
        }
        Ok(())
    }

    /// Strict HLC order with `deviceId` tiebreak — matches `SyncRecord.supersedes`.
    pub fn supersedes(&self, other: &SyncRecord) -> bool {
        debug_assert_eq!(self.collection, other.collection);
        debug_assert_eq!(self.key, other.key);
        match self.hlc.cmp(&other.hlc) {
            std::cmp::Ordering::Greater => true,
            std::cmp::Ordering::Less => false,
            std::cmp::Ordering::Equal => self.device_id > other.device_id,
        }
    }
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SyncExchangeRequest {
    pub device_id: String,
    pub deltas: Vec<SyncRecord>,
    #[serde(default)]
    pub since_host_seq: i64,
    #[serde(default)]
    pub host_epoch: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct SyncExchangeResponse {
    pub records: Vec<SyncRecord>,
    pub host_seq: i64,
    pub has_more: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub host_epoch: Option<String>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct SnapshotPage {
    pub records: Vec<SyncRecord>,
    pub host_seq: i64,
    pub has_more: bool,
}

#[derive(Debug, Clone)]
struct Sequenced {
    record: SyncRecord,
    seq: i64,
}

#[derive(Default)]
struct TenantState {
    collections: HashMap<String, HashMap<String, Sequenced>>,
    by_seq: BTreeMap<i64, SyncRecord>,
    seq: i64,
    record_count: usize,
}

#[derive(Serialize, Deserialize)]
struct PersistedEntry {
    seq: i64,
    record: SyncRecord,
}

#[derive(Serialize, Deserialize)]
struct PersistedTenant {
    version: u32,
    tenant: String,
    seq: i64,
    entries: Vec<PersistedEntry>,
}

type TenantMap = HashMap<String, Arc<RwLock<TenantState>>>;

struct SyncPersistence {
    tenants_dir: PathBuf,
}

impl SyncPersistence {
    fn open(data_dir: &Path) -> std::io::Result<(Self, String, TenantMap)> {
        let sync_dir = data_dir.join("sync");
        let tenants_dir = sync_dir.join("tenants");
        fs::create_dir_all(&tenants_dir)?;

        // Fail fast on read-only or misconfigured mounts even when files already exist.
        let probe_path = sync_dir.join(format!(
            ".write_probe.{}.{}",
            std::process::id(),
            TMP_COUNTER.fetch_add(1, Ordering::Relaxed)
        ));
        {
            let mut probe = OpenOptions::new()
                .write(true)
                .create_new(true)
                .open(&probe_path)?;
            probe.write_all(b"ok")?;
            probe.sync_all()?;
        }
        let _ = fs::remove_file(&probe_path);

        let epoch_path = sync_dir.join("epoch");
        let epoch = match fs::read_to_string(&epoch_path) {
            Ok(existing) if !existing.trim().is_empty() => existing.trim().to_string(),
            _ => {
                let fresh = uuid::Uuid::new_v4().to_string();
                atomic_write_file(&epoch_path, fresh.as_bytes())?;
                fresh
            }
        };

        let mut tenants = HashMap::new();
        for entry in fs::read_dir(&tenants_dir)? {
            let entry = entry?;
            let path = entry.path();
            if !path.is_file() {
                continue;
            }
            let Some(name) = path.file_name().and_then(|n| n.to_str()) else {
                continue;
            };
            if !name.ends_with(".json") || name.contains(".tmp.") {
                continue;
            }
            match Self::load_tenant_file(&path) {
                Ok((tenant, state)) => {
                    tenants.insert(tenant, Arc::new(RwLock::new(state)));
                }
                Err(e) => {
                    eprintln!(
                        "WARN: ignoring corrupt sync tenant file {}: {e}",
                        path.display()
                    );
                }
            }
        }

        Ok((Self { tenants_dir }, epoch, tenants))
    }

    fn load_tenant_file(path: &Path) -> Result<(String, TenantState), String> {
        let raw = fs::read_to_string(path).map_err(|e| format!("read error: {e}"))?;
        let persisted: PersistedTenant =
            serde_json::from_str(&raw).map_err(|e| format!("json decode error: {e}"))?;
        if persisted.version != 1 {
            return Err(format!("unsupported version {}", persisted.version));
        }
        if persisted.tenant.trim().is_empty() {
            return Err("empty tenant id".to_string());
        }

        let mut state = TenantState::default();
        let mut max_entry_seq = 0i64;
        for item in persisted.entries {
            if item.seq <= 0 || !sync_collections::is_legal(&item.record.collection) {
                continue;
            }
            if item.record.validate().is_err() {
                continue;
            }
            max_entry_seq = max_entry_seq.max(item.seq);
            let col_map = state
                .collections
                .entry(item.record.collection.clone())
                .or_default();
            if let Some(prev) = col_map.get(&item.record.key) {
                if item.record.supersedes(&prev.record)
                    || (!prev.record.supersedes(&item.record) && item.seq > prev.seq)
                {
                    let old_seq = prev.seq;
                    state.by_seq.remove(&old_seq);
                    state.by_seq.insert(item.seq, item.record.clone());
                    col_map.insert(
                        item.record.key.clone(),
                        Sequenced {
                            record: item.record,
                            seq: item.seq,
                        },
                    );
                }
            } else {
                state.by_seq.insert(item.seq, item.record.clone());
                col_map.insert(
                    item.record.key.clone(),
                    Sequenced {
                        record: item.record,
                        seq: item.seq,
                    },
                );
                state.record_count += 1;
            }
        }
        state.seq = persisted.seq.max(max_entry_seq);
        Ok((persisted.tenant, state))
    }

    fn tenant_path(&self, tenant: &str) -> PathBuf {
        let hash = sha256_hex(tenant.as_bytes());
        self.tenants_dir.join(format!("{hash}.json"))
    }

    fn save_tenant(&self, tenant: &str, state: &TenantState) -> std::io::Result<()> {
        let entries = state
            .by_seq
            .iter()
            .map(|(&seq, rec)| PersistedEntry {
                seq,
                record: rec.clone(),
            })
            .collect();
        let payload = PersistedTenant {
            version: 1,
            tenant: tenant.to_string(),
            seq: state.seq,
            entries,
        };
        let bytes = serde_json::to_vec(&payload).map_err(std::io::Error::other)?;
        atomic_write_file(&self.tenant_path(tenant), &bytes)
    }

    fn remove_tenant(&self, tenant: &str) -> std::io::Result<()> {
        match fs::remove_file(self.tenant_path(tenant)) {
            Ok(()) => Ok(()),
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(()),
            Err(e) => Err(e),
        }
    }
}

fn atomic_write_file(target: &Path, bytes: &[u8]) -> std::io::Result<()> {
    let parent = target
        .parent()
        .ok_or_else(|| std::io::Error::other("target path has no parent"))?;
    fs::create_dir_all(parent)?;
    let base_name = target
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or("sync_file");
    let tmp_name = format!(
        "{base_name}.tmp.{}.{}",
        std::process::id(),
        TMP_COUNTER.fetch_add(1, Ordering::Relaxed)
    );
    let tmp_path = parent.join(tmp_name);

    let write_res = (|| -> std::io::Result<()> {
        let mut f = OpenOptions::new()
            .write(true)
            .create_new(true)
            .open(&tmp_path)?;
        f.write_all(bytes)?;
        f.sync_all()?;
        Ok(())
    })();
    if let Err(e) = write_res {
        let _ = fs::remove_file(&tmp_path);
        return Err(e);
    }

    if let Err(e) = fs::rename(&tmp_path, target) {
        let _ = fs::remove_file(&tmp_path);
        return Err(e);
    }
    Ok(())
}

/// Pure-Rust FIPS 180-4 SHA-256 returning the 32-byte digest.
pub fn sha256_bytes(input: &[u8]) -> [u8; 32] {
    const K: [u32; 64] = [
        0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4,
        0xab1c5ed5, 0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe,
        0x9bdc06a7, 0xc19bf174, 0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f,
        0x4a7484aa, 0x5cb0a9dc, 0x76f988da, 0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7,
        0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967, 0x27b70a85, 0x2e1b2138, 0x4d2c6dfc,
        0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85, 0xa2bfe8a1, 0xa81a664b,
        0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070, 0x19a4c116,
        0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7,
        0xc67178f2,
    ];
    let mut h: [u32; 8] = [
        0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab,
        0x5be0cd19,
    ];

    let bit_len = (input.len() as u64).wrapping_mul(8);
    let mut padded = Vec::with_capacity((input.len() + 9).div_ceil(64) * 64);
    padded.extend_from_slice(input);
    padded.push(0x80);
    while (padded.len() % 64) != 56 {
        padded.push(0);
    }
    padded.extend_from_slice(&bit_len.to_be_bytes());

    for chunk in padded.as_chunks::<64>().0 {
        let mut w = [0u32; 64];
        for i in 0..16 {
            w[i] = u32::from_be_bytes([
                chunk[i * 4],
                chunk[i * 4 + 1],
                chunk[i * 4 + 2],
                chunk[i * 4 + 3],
            ]);
        }
        for i in 16..64 {
            let s0 = w[i - 15].rotate_right(7) ^ w[i - 15].rotate_right(18) ^ (w[i - 15] >> 3);
            let s1 = w[i - 2].rotate_right(17) ^ w[i - 2].rotate_right(19) ^ (w[i - 2] >> 10);
            w[i] = w[i - 16]
                .wrapping_add(s0)
                .wrapping_add(w[i - 7])
                .wrapping_add(s1);
        }

        let [mut a, mut b, mut c, mut d, mut e, mut f, mut g, mut hh] = h;
        for i in 0..64 {
            let s1 = e.rotate_right(6) ^ e.rotate_right(11) ^ e.rotate_right(25);
            let ch = (e & f) ^ ((!e) & g);
            let temp1 = hh
                .wrapping_add(s1)
                .wrapping_add(ch)
                .wrapping_add(K[i])
                .wrapping_add(w[i]);
            let s0 = a.rotate_right(2) ^ a.rotate_right(13) ^ a.rotate_right(22);
            let maj = (a & b) ^ (a & c) ^ (b & c);
            let temp2 = s0.wrapping_add(maj);

            hh = g;
            g = f;
            f = e;
            e = d.wrapping_add(temp1);
            d = c;
            c = b;
            b = a;
            a = temp1.wrapping_add(temp2);
        }

        h[0] = h[0].wrapping_add(a);
        h[1] = h[1].wrapping_add(b);
        h[2] = h[2].wrapping_add(c);
        h[3] = h[3].wrapping_add(d);
        h[4] = h[4].wrapping_add(e);
        h[5] = h[5].wrapping_add(f);
        h[6] = h[6].wrapping_add(g);
        h[7] = h[7].wrapping_add(hh);
    }

    let mut digest = [0u8; 32];
    for (idx, word) in h.iter().enumerate() {
        digest[idx * 4..(idx + 1) * 4].copy_from_slice(&word.to_be_bytes());
    }
    digest
}

/// Pure-Rust FIPS 180-4 SHA-256 returning lowercase 64-char hex.
pub fn sha256_hex(input: &[u8]) -> String {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    let digest = sha256_bytes(input);
    let mut out = String::with_capacity(64);
    for byte in digest {
        out.push(HEX[(byte >> 4) as usize] as char);
        out.push(HEX[(byte & 0x0f) as usize] as char);
    }
    out
}

pub struct SyncHostStore {
    tenants: RwLock<HashMap<String, Arc<RwLock<TenantState>>>>,
    epoch: String,
    persistence: Option<SyncPersistence>,
}

impl Default for SyncHostStore {
    fn default() -> Self {
        Self::new()
    }
}

impl SyncHostStore {
    pub fn new() -> Self {
        Self {
            tenants: RwLock::new(HashMap::new()),
            epoch: uuid::Uuid::new_v4().to_string(),
            persistence: None,
        }
    }

    pub fn open(data_dir: impl AsRef<Path>) -> std::io::Result<Self> {
        let (persistence, epoch, loaded_tenants) = SyncPersistence::open(data_dir.as_ref())?;
        Ok(Self {
            tenants: RwLock::new(loaded_tenants),
            epoch,
            persistence: Some(persistence),
        })
    }

    pub fn epoch(&self) -> &str {
        &self.epoch
    }

    fn tenant_lock(&self, tenant: &str) -> Option<Arc<RwLock<TenantState>>> {
        self.tenants
            .read()
            .expect("tenants rwlock poisoned")
            .get(tenant)
            .cloned()
    }

    fn get_or_create_tenant(&self, tenant: &str) -> Arc<RwLock<TenantState>> {
        if let Some(existing) = self.tenant_lock(tenant) {
            return existing;
        }
        let mut map = self.tenants.write().expect("tenants rwlock poisoned");
        map.entry(tenant.to_string())
            .or_insert_with(|| Arc::new(RwLock::new(TenantState::default())))
            .clone()
    }

    pub fn merge(&self, tenant: &str, incoming: SyncRecord) -> bool {
        if !sync_collections::is_legal(&incoming.collection) || incoming.validate().is_err() {
            return false;
        }
        let state = self.get_or_create_tenant(tenant);
        let mut guard = state.write().expect("tenant rwlock poisoned");
        let changed = Self::merge_locked(&mut guard, incoming);
        if changed
            && let Some(ref persistence) = self.persistence
            && let Err(e) = persistence.save_tenant(tenant, &guard)
        {
            eprintln!("ERROR: failed to persist sync tenant state: {e}");
        }
        changed
    }

    pub fn merge_all(&self, tenant: &str, deltas: Vec<SyncRecord>) -> usize {
        if deltas.is_empty()
            || !deltas
                .iter()
                .any(|d| sync_collections::is_legal(&d.collection) && d.validate().is_ok())
        {
            return 0;
        }
        let state = self.get_or_create_tenant(tenant);
        let mut guard = state.write().expect("tenant rwlock poisoned");
        let mut accepted = 0usize;
        for incoming in deltas {
            if Self::merge_locked(&mut guard, incoming) {
                accepted += 1;
            }
        }
        if accepted > 0
            && let Some(ref persistence) = self.persistence
            && let Err(e) = persistence.save_tenant(tenant, &guard)
        {
            eprintln!("ERROR: failed to persist sync tenant state: {e}");
        }
        accepted
    }

    /// Atomically merges `deltas`, detects host reset/cursor desync against `pre_merge_seq`
    /// and `client_epoch`, persists durable updates if configured, and returns one bounded page.
    pub fn exchange_deltas(
        &self,
        tenant: &str,
        deltas: Vec<SyncRecord>,
        since: i64,
        client_epoch: Option<&str>,
        limit: usize,
    ) -> std::io::Result<SnapshotPage> {
        let epoch_mismatch = client_epoch.is_some_and(|e| !e.is_empty() && e != self.epoch);
        let has_legal = deltas
            .iter()
            .any(|d| sync_collections::is_legal(&d.collection) && d.validate().is_ok());

        if !has_legal {
            let Some(state) = self.tenant_lock(tenant) else {
                return Ok(SnapshotPage {
                    records: Vec::new(),
                    host_seq: 0,
                    has_more: false,
                });
            };
            let guard = state.read().expect("tenant rwlock poisoned");
            let effective_since = if epoch_mismatch || since < 0 || since > guard.seq {
                0
            } else {
                since
            };
            return Ok(Self::snapshot_from_locked(&guard, effective_since, limit));
        }

        let state = self.get_or_create_tenant(tenant);
        let mut guard = state.write().expect("tenant rwlock poisoned");
        let pre_merge_seq = guard.seq;
        let mut accepted = 0usize;
        for incoming in deltas {
            if Self::merge_locked(&mut guard, incoming) {
                accepted += 1;
            }
        }
        if accepted > 0
            && let Some(ref persistence) = self.persistence
        {
            persistence.save_tenant(tenant, &guard)?;
        }
        let effective_since = if epoch_mismatch || since < 0 || since > pre_merge_seq {
            0
        } else {
            since
        };
        Ok(Self::snapshot_from_locked(&guard, effective_since, limit))
    }

    pub fn exchange_deltas_default(
        &self,
        tenant: &str,
        deltas: Vec<SyncRecord>,
        since: i64,
        client_epoch: Option<&str>,
    ) -> std::io::Result<SnapshotPage> {
        self.exchange_deltas(
            tenant,
            deltas,
            since,
            client_epoch,
            sync_limits::MAX_RECORDS_PER_RESPONSE,
        )
    }

    fn merge_locked(state: &mut TenantState, incoming: SyncRecord) -> bool {
        if !sync_collections::is_legal(&incoming.collection) || incoming.validate().is_err() {
            return false;
        }

        let existing = state
            .collections
            .get(&incoming.collection)
            .and_then(|c| c.get(&incoming.key));

        match existing {
            None => {
                if state.record_count >= MAX_RECORDS_PER_TENANT {
                    return false;
                }
                let new_seq = state.seq + 1;
                let col_name = incoming.collection.clone();
                let key = incoming.key.clone();
                state.by_seq.insert(new_seq, incoming.clone());
                state.collections.entry(col_name).or_default().insert(
                    key,
                    Sequenced {
                        record: incoming,
                        seq: new_seq,
                    },
                );
                state.record_count += 1;
                state.seq = new_seq;
                true
            }
            Some(existing) if incoming.supersedes(&existing.record) => {
                let old_seq = existing.seq;
                let new_seq = state.seq + 1;
                let col_name = incoming.collection.clone();
                let key = incoming.key.clone();
                state.by_seq.insert(new_seq, incoming.clone());
                state.by_seq.remove(&old_seq);
                state.collections.entry(col_name).or_default().insert(
                    key,
                    Sequenced {
                        record: incoming,
                        seq: new_seq,
                    },
                );
                state.seq = new_seq;
                true
            }
            Some(_) => false,
        }
    }

    pub fn current_seq(&self, tenant: &str) -> i64 {
        let Some(state) = self.tenant_lock(tenant) else {
            return 0;
        };
        let guard = state.read().expect("tenant rwlock poisoned");
        guard.seq
    }

    fn snapshot_from_locked(
        guard: &TenantState,
        effective_since: i64,
        limit: usize,
    ) -> SnapshotPage {
        if effective_since >= guard.seq {
            return SnapshotPage {
                records: Vec::new(),
                host_seq: guard.seq,
                has_more: false,
            };
        }
        let mut iter = guard
            .by_seq
            .range((Bound::Excluded(effective_since), Bound::Unbounded));
        if limit == 0 {
            return SnapshotPage {
                records: Vec::new(),
                host_seq: effective_since.min(guard.seq),
                has_more: iter.next().is_some(),
            };
        }
        let est =
            ((guard.seq - effective_since).clamp(0, limit as i64) as usize).min(guard.record_count);
        let mut records = Vec::with_capacity(est);
        let mut last_seq = effective_since;
        let mut has_more = false;
        for (&seq, rec) in iter {
            if records.len() >= limit {
                has_more = true;
                break;
            }
            records.push(rec.clone());
            last_seq = seq;
        }
        SnapshotPage {
            records,
            host_seq: if has_more { last_seq } else { guard.seq },
            has_more,
        }
    }

    pub fn snapshot_since(&self, tenant: &str, since: i64, limit: usize) -> SnapshotPage {
        let Some(state) = self.tenant_lock(tenant) else {
            return SnapshotPage {
                records: Vec::new(),
                host_seq: 0,
                has_more: false,
            };
        };
        let guard = state.read().expect("tenant rwlock poisoned");
        let effective_since = if since < 0 || since > guard.seq {
            0
        } else {
            since
        };
        Self::snapshot_from_locked(&guard, effective_since, limit)
    }

    pub fn snapshot_since_default(&self, tenant: &str, since: i64) -> SnapshotPage {
        self.snapshot_since(tenant, since, sync_limits::MAX_RECORDS_PER_RESPONSE)
    }

    pub fn snapshot(&self, tenant: &str) -> Vec<SyncRecord> {
        let Some(state) = self.tenant_lock(tenant) else {
            return Vec::new();
        };
        let guard = state.read().expect("tenant rwlock poisoned");
        guard.by_seq.values().cloned().collect()
    }

    pub fn record(&self, tenant: &str, collection: &str, key: &str) -> Option<SyncRecord> {
        let state = self.tenant_lock(tenant)?;
        let guard = state.read().expect("tenant rwlock poisoned");
        guard
            .collections
            .get(collection)
            .and_then(|c| c.get(key))
            .map(|s| s.record.clone())
    }

    pub fn clear_tenant(&self, tenant: &str) {
        self.tenants
            .write()
            .expect("tenants rwlock poisoned")
            .remove(tenant);
        if let Some(ref persistence) = self.persistence
            && let Err(e) = persistence.remove_tenant(tenant)
        {
            eprintln!("ERROR: failed to remove persisted sync tenant state: {e}");
        }
    }

    /// Projects non-tombstone records in the `"devices"` collection for `tenant` into
    /// offline roster metadata cards (strictly sanitized; never leaks identity secrets).
    pub fn synced_device_cards(&self, tenant: &str) -> Vec<DeviceRosterEntry> {
        let Some(state) = self.tenant_lock(tenant) else {
            return Vec::new();
        };
        let guard = state.read().expect("tenant rwlock poisoned");
        let Some(devices) = guard.collections.get(sync_collections::DEVICES) else {
            return Vec::new();
        };
        let mut cards = Vec::with_capacity(devices.len());
        for (fingerprint, seq_rec) in devices {
            let Some(Value::Object(map)) = seq_rec.record.payload.as_ref() else {
                continue;
            };
            let alias = map
                .get(field_names::ALIAS)
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty() && s.len() <= MAX_ALIAS_LENGTH)
                .unwrap_or(fingerprint.as_str())
                .to_string();

            let raw_role = map
                .get(field_names::DEVICE_ROLE)
                .and_then(Value::as_str)
                .map(|s| s.trim().to_ascii_lowercase());
            let raw_type = map
                .get("deviceType")
                .and_then(Value::as_str)
                .map(|s| s.trim().to_ascii_lowercase());

            let device_role = normalize_device_role(raw_role.as_deref(), raw_type.as_deref())
                .unwrap_or_else(|| field_names::ROLE_DESKTOP.to_string());
            let device_type = raw_type
                .filter(|t| !t.is_empty() && t.len() <= 32)
                .unwrap_or_else(|| default_device_type_for_role(&device_role).to_string());

            let platform = map
                .get(field_names::PLATFORM)
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty() && s.len() <= MAX_PLATFORM_LENGTH)
                .map(str::to_string);

            let device_model = map
                .get("deviceModel")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty() && s.len() <= MAX_MODEL_LENGTH)
                .map(str::to_string);

            let mut cap_set = BTreeSet::new();
            if let Some(Value::Array(arr)) = map.get(field_names::CAPABILITIES) {
                for v in arr {
                    if let Some(cap) = v.as_str().map(str::trim)
                        && capabilities::is_valid_capability_id(cap)
                    {
                        cap_set.insert(cap.to_string());
                        if cap_set.len() >= MAX_CAPABILITIES_PER_DEVICE {
                            break;
                        }
                    }
                }
            }
            let capabilities_vec: Vec<String> = cap_set.into_iter().collect();

            let protocol_version = map
                .get(field_names::PROTOCOL_VERSION)
                .and_then(Value::as_u64)
                .and_then(|v| u32::try_from(v).ok())
                .filter(|&v| v >= 1)
                .unwrap_or(if capabilities_vec.is_empty() {
                    1
                } else {
                    capabilities::CURRENT_PROTOCOL_VERSION
                });

            cards.push(DeviceRosterEntry {
                fingerprint: fingerprint.clone(),
                alias,
                device_type,
                device_role,
                platform,
                device_model,
                protocol_version,
                capabilities: capabilities_vec,
                online: false,
                last_seen_ms: seq_rec.record.hlc.physical,
            });
        }
        cards
    }
}

// -----------------------------------------------------------------------------
// Multi-device live roster & capability metadata (memory-only, tenant-isolated)
// -----------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DeviceRosterEntry {
    pub fingerprint: String,
    pub alias: String,
    pub device_type: String,
    pub device_role: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub platform: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub device_model: Option<String>,
    pub protocol_version: u32,
    #[serde(default)]
    pub capabilities: Vec<String>,
    pub online: bool,
    pub last_seen_ms: i64,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RosterPresenceAnnouncement {
    pub fingerprint: String,
    pub alias: String,
    #[serde(default)]
    pub device_role: Option<String>,
    #[serde(default)]
    pub device_type: Option<String>,
    #[serde(default)]
    pub platform: Option<String>,
    #[serde(default)]
    pub device_model: Option<String>,
    #[serde(default)]
    pub protocol_version: Option<u32>,
    #[serde(default)]
    pub capabilities: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct NormalizedPresence {
    pub fingerprint: String,
    pub alias: String,
    pub device_type: String,
    pub device_role: String,
    pub platform: Option<String>,
    pub device_model: Option<String>,
    pub protocol_version: u32,
    pub capabilities: Vec<String>,
}

#[derive(Debug, Clone, Default)]
pub struct RosterQuery {
    pub roles: Vec<String>,
    pub capability: Option<String>,
    pub online_only: bool,
    pub exclude_fingerprint: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RosterRegisterError {
    TenantCapReached,
    TableFull,
}

fn has_ascii_control(s: &str) -> bool {
    s.bytes().any(|b| b < 0x20 || b == 0x7f)
}

fn normalize_device_role(role: Option<&str>, device_type: Option<&str>) -> Option<String> {
    if let Some(raw) = role {
        let lower = raw.trim().to_ascii_lowercase();
        if field_names::is_known_device_role(&lower) {
            return Some(lower);
        }
        return None;
    }
    if let Some(raw) = device_type {
        let lower = raw.trim().to_ascii_lowercase();
        let mapped = match lower.as_str() {
            "mobile" => field_names::ROLE_PHONE,
            "pc" | "workstation" => field_names::ROLE_DESKTOP,
            other => other,
        };
        if field_names::is_known_device_role(mapped) {
            return Some(mapped.to_string());
        }
    }
    None
}

fn default_device_type_for_role(role: &str) -> &'static str {
    match role {
        field_names::ROLE_DESKTOP | field_names::ROLE_LAPTOP => "desktop",
        field_names::ROLE_PHONE => "phone",
        field_names::ROLE_TABLET => "tablet",
        field_names::ROLE_WATCH => "watch",
        _ => "desktop",
    }
}

impl RosterPresenceAnnouncement {
    pub fn validate_and_normalize(self) -> Result<NormalizedPresence, &'static str> {
        let fingerprint = self.fingerprint.trim().to_string();
        if fingerprint.is_empty()
            || fingerprint.len() > MAX_FINGERPRINT_LENGTH
            || has_ascii_control(&fingerprint)
        {
            return Err("invalid fingerprint");
        }

        let alias = self.alias.trim().to_string();
        if alias.is_empty() || alias.len() > MAX_ALIAS_LENGTH || has_ascii_control(&alias) {
            return Err("invalid alias");
        }

        let device_role =
            normalize_device_role(self.device_role.as_deref(), self.device_type.as_deref())
                .ok_or("deviceRole must be one of phone, tablet, laptop, desktop, watch")?;

        let device_type = match self.device_type.as_deref().map(str::trim) {
            Some(raw) if !raw.is_empty() => {
                let lower = raw.to_ascii_lowercase();
                if lower.len() > 32
                    || !lower.bytes().all(|b| {
                        b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-' || b == b'_'
                    })
                {
                    return Err("invalid deviceType");
                }
                lower
            }
            _ => default_device_type_for_role(&device_role).to_string(),
        };

        let platform = match self.platform.as_deref().map(str::trim) {
            Some(raw) if !raw.is_empty() => {
                if raw.len() > MAX_PLATFORM_LENGTH || has_ascii_control(raw) {
                    return Err("invalid platform");
                }
                Some(raw.to_string())
            }
            _ => None,
        };

        let device_model = match self.device_model.as_deref().map(str::trim) {
            Some(raw) if !raw.is_empty() => {
                if raw.len() > MAX_MODEL_LENGTH || has_ascii_control(raw) {
                    return Err("invalid deviceModel");
                }
                Some(raw.to_string())
            }
            _ => None,
        };

        let protocol_version = self
            .protocol_version
            .unwrap_or(capabilities::CURRENT_PROTOCOL_VERSION);
        if protocol_version == 0 {
            return Err("protocolVersion must be >= 1");
        }

        if self.capabilities.len() > MAX_CAPABILITIES_PER_DEVICE * 2 {
            return Err("too many capabilities announced");
        }
        let mut cap_set = BTreeSet::new();
        for raw_cap in self.capabilities {
            let cap = raw_cap.trim();
            if !capabilities::is_valid_capability_id(cap) {
                return Err("invalid capability identifier");
            }
            cap_set.insert(cap.to_string());
            if cap_set.len() > MAX_CAPABILITIES_PER_DEVICE {
                return Err("too many capabilities announced");
            }
        }

        Ok(NormalizedPresence {
            fingerprint,
            alias,
            device_type,
            device_role,
            platform,
            device_model,
            protocol_version,
            capabilities: cap_set.into_iter().collect(),
        })
    }
}

type RosterKey = (String, String);

#[derive(Debug, Clone)]
struct LiveRosterRecord {
    tenant: String,
    entry: DeviceRosterEntry,
}

#[derive(Default)]
struct RosterState {
    entries: HashMap<RosterKey, LiveRosterRecord>,
    tenant_counts: HashMap<String, usize>,
}

/// Bounded, tenant-isolated, memory-only live roster presence & capability registry.
/// Supports full multi-device parity (`desktop` <-> `desktop`, `phone` <-> `tablet`/`phone`)
/// without ever storing or advertising identity secrets.
pub struct RosterPresenceTable {
    max_devices_per_tenant: usize,
    max_devices_global: usize,
    ttl_ms: i64,
    sweep_interval_ms: i64,
    clock: ClockFn,
    last_sweep_ms: AtomicI64,
    state: Mutex<RosterState>,
}

impl Default for RosterPresenceTable {
    fn default() -> Self {
        Self::new()
    }
}

impl RosterPresenceTable {
    pub fn new() -> Self {
        Self::with_config(
            MAX_ROSTER_DEVICES_PER_TENANT,
            MAX_ROSTER_DEVICES_GLOBAL,
            ROSTER_PRESENCE_TTL_MS,
            DEFAULT_SWEEP_INTERVAL_MS,
            Arc::new(system_clock_ms),
        )
    }

    pub fn with_config(
        max_devices_per_tenant: usize,
        max_devices_global: usize,
        ttl_ms: i64,
        sweep_interval_ms: i64,
        clock: ClockFn,
    ) -> Self {
        Self {
            max_devices_per_tenant,
            max_devices_global,
            ttl_ms,
            sweep_interval_ms,
            clock,
            last_sweep_ms: AtomicI64::new(0),
            state: Mutex::new(RosterState::default()),
        }
    }

    fn is_stale(&self, rec: &LiveRosterRecord, now: i64) -> bool {
        now - rec.entry.last_seen_ms > self.ttl_ms
    }

    fn maybe_sweep(&self, now: i64) {
        let prev = self.last_sweep_ms.load(Ordering::Relaxed);
        if now.saturating_sub(prev) >= self.sweep_interval_ms
            && self
                .last_sweep_ms
                .compare_exchange(prev, now, Ordering::AcqRel, Ordering::Relaxed)
                .is_ok()
        {
            let mut guard = self.state.lock().expect("roster mutex poisoned");
            self.sweep_locked(&mut guard, now);
        }
    }

    pub fn sweep_expired(&self) {
        let now = (self.clock)();
        let mut guard = self.state.lock().expect("roster mutex poisoned");
        self.sweep_locked(&mut guard, now);
    }

    fn sweep_locked(&self, state: &mut RosterState, now: i64) {
        self.last_sweep_ms.store(now, Ordering::Release);
        let ttl_ms = self.ttl_ms;
        let mut stale_tenants = Vec::new();
        state.entries.retain(|_, rec| {
            let stale = now.saturating_sub(rec.entry.last_seen_ms) > ttl_ms;
            if stale {
                stale_tenants.push(rec.tenant.clone());
            }
            !stale
        });
        for tenant in stale_tenants {
            Self::decrement_tenant_locked(&mut state.tenant_counts, &tenant);
        }
    }

    fn increment_tenant_locked(counts: &mut HashMap<String, usize>, tenant: &str) {
        *counts.entry(tenant.to_string()).or_insert(0) += 1;
    }

    fn decrement_tenant_locked(counts: &mut HashMap<String, usize>, tenant: &str) {
        if let Some(count) = counts.get_mut(tenant) {
            if *count <= 1 {
                counts.remove(tenant);
            } else {
                *count -= 1;
            }
        }
    }

    pub fn announce(
        &self,
        tenant: &str,
        presence: NormalizedPresence,
    ) -> Result<DeviceRosterEntry, RosterRegisterError> {
        let now = (self.clock)();
        self.maybe_sweep(now);
        let mut guard = self.state.lock().expect("roster mutex poisoned");
        let key = (tenant.to_string(), presence.fingerprint.clone());

        let mut existing = guard.entries.get(&key).cloned();
        if let Some(ref rec) = existing
            && self.is_stale(rec, now)
        {
            guard.entries.remove(&key);
            Self::decrement_tenant_locked(&mut guard.tenant_counts, &rec.tenant);
            existing = None;
        }

        let is_refresh = existing.is_some();
        let tenant_count = guard.tenant_counts.get(tenant).copied().unwrap_or(0);
        if !is_refresh
            && (tenant_count >= self.max_devices_per_tenant
                || guard.entries.len() >= self.max_devices_global)
        {
            self.sweep_locked(&mut guard, now);
            existing = guard.entries.get(&key).cloned();
            let refresh_after_sweep = existing.is_some();
            let tenant_count = guard.tenant_counts.get(tenant).copied().unwrap_or(0);
            if !refresh_after_sweep && tenant_count >= self.max_devices_per_tenant {
                return Err(RosterRegisterError::TenantCapReached);
            }
            if !refresh_after_sweep && guard.entries.len() >= self.max_devices_global {
                return Err(RosterRegisterError::TableFull);
            }
        }

        if existing.is_none() {
            Self::increment_tenant_locked(&mut guard.tenant_counts, tenant);
        }

        let entry = DeviceRosterEntry {
            fingerprint: presence.fingerprint,
            alias: presence.alias,
            device_type: presence.device_type,
            device_role: presence.device_role,
            platform: presence.platform,
            device_model: presence.device_model,
            protocol_version: presence.protocol_version,
            capabilities: presence.capabilities,
            online: true,
            last_seen_ms: now,
        };
        guard.entries.insert(
            key,
            LiveRosterRecord {
                tenant: tenant.to_string(),
                entry: entry.clone(),
            },
        );
        Ok(entry)
    }

    pub fn remove(&self, tenant: &str, fingerprint: &str) -> bool {
        let now = (self.clock)();
        self.maybe_sweep(now);
        let mut guard = self.state.lock().expect("roster mutex poisoned");
        let key = (tenant.to_string(), fingerprint.to_string());
        let Some(removed) = guard.entries.remove(&key) else {
            return false;
        };
        Self::decrement_tenant_locked(&mut guard.tenant_counts, &removed.tenant);
        !self.is_stale(&removed, now)
    }

    pub fn list_online(&self, tenant: &str) -> Vec<DeviceRosterEntry> {
        let now = (self.clock)();
        self.maybe_sweep(now);
        let mut guard = self.state.lock().expect("roster mutex poisoned");
        let mut stale_keys = Vec::new();
        let mut live = Vec::new();
        for (key, rec) in &guard.entries {
            if key.0 != tenant {
                continue;
            }
            if self.is_stale(rec, now) {
                stale_keys.push(key.clone());
            } else {
                live.push(rec.entry.clone());
            }
        }
        for key in stale_keys {
            if let Some(removed) = guard.entries.remove(&key) {
                Self::decrement_tenant_locked(&mut guard.tenant_counts, &removed.tenant);
            }
        }
        live
    }

    /// Combines live presence (`online: true`) with synced `"devices"` cards (`online: false`)
    /// for `tenant` and applies role/capability/online/exclude filters.
    pub fn merged_roster(
        &self,
        tenant: &str,
        synced_cards: Vec<DeviceRosterEntry>,
        query: &RosterQuery,
    ) -> Vec<DeviceRosterEntry> {
        let mut by_fp: HashMap<String, DeviceRosterEntry> = HashMap::new();
        for card in synced_cards {
            by_fp.insert(card.fingerprint.clone(), card);
        }
        for mut live in self.list_online(tenant) {
            if let Some(synced) = by_fp.get(&live.fingerprint) {
                if live.platform.is_none() {
                    live.platform = synced.platform.clone();
                }
                if live.device_model.is_none() {
                    live.device_model = synced.device_model.clone();
                }
            }
            by_fp.insert(live.fingerprint.clone(), live);
        }

        let mut results: Vec<DeviceRosterEntry> = by_fp
            .into_values()
            .filter(|entry| {
                if query.online_only && !entry.online {
                    return false;
                }
                if let Some(ref excluded) = query.exclude_fingerprint
                    && entry.fingerprint == *excluded
                {
                    return false;
                }
                if !query.roles.is_empty() && !query.roles.iter().any(|r| r == &entry.device_role) {
                    return false;
                }
                if let Some(ref cap) = query.capability
                    && !entry.capabilities.iter().any(|c| c == cap)
                {
                    return false;
                }
                true
            })
            .collect();

        results.sort_by(|a, b| {
            b.online
                .cmp(&a.online)
                .then_with(|| b.last_seen_ms.cmp(&a.last_seen_ms))
                .then_with(|| a.fingerprint.cmp(&b.fingerprint))
        });
        results
    }

    pub fn size(&self) -> usize {
        self.state
            .lock()
            .expect("roster mutex poisoned")
            .entries
            .len()
    }

    pub fn tenant_count(&self, tenant: &str) -> usize {
        self.state
            .lock()
            .expect("roster mutex poisoned")
            .tenant_counts
            .get(tenant)
            .copied()
            .unwrap_or(0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    use std::collections::HashSet;

    fn mk_record(
        collection: &str,
        key: &str,
        physical: i64,
        device_id: &str,
        alias: Option<&str>,
    ) -> SyncRecord {
        SyncRecord {
            collection: collection.to_string(),
            key: key.to_string(),
            hlc: HlcTimestamp {
                physical,
                counter: 0,
            },
            device_id: device_id.to_string(),
            payload: alias.map(|a| json!({ "alias": a })),
        }
    }

    #[test]
    fn superseding_key_removes_old_seq_without_duplicates() {
        let store = SyncHostStore::new();
        let r1 = mk_record("settings", "k1", 100, "dev-a", Some("v1"));
        let r2 = mk_record("settings", "k2", 200, "dev-a", Some("v2"));
        let r1_new = mk_record("settings", "k1", 300, "dev-a", Some("v1-new"));

        assert!(store.merge("sub-a", r1));
        assert!(store.merge("sub-a", r2.clone()));
        assert!(store.merge("sub-a", r1_new.clone()));

        assert_eq!(store.current_seq("sub-a"), 3);
        assert_eq!(store.snapshot("sub-a"), vec![r2.clone(), r1_new.clone()]);
        let page = store.snapshot_since_default("sub-a", 0);
        assert_eq!(page.records, vec![r2, r1_new]);
        assert_eq!(page.host_seq, 3);
        assert!(!page.has_more);
    }

    #[test]
    fn snapshot_since_paginates_ascending_and_handles_tip() {
        let store = SyncHostStore::new();
        let items: Vec<_> = (1..=10)
            .map(|i| {
                mk_record(
                    "settings",
                    &format!("k-{i}"),
                    i * 100,
                    "dev-a",
                    Some(&format!("v-{i}")),
                )
            })
            .collect();
        assert_eq!(store.merge_all("sub-a", items.clone()), 10);

        let p1 = store.snapshot_since("sub-a", 0, 3);
        assert_eq!(p1.records, items[0..3]);
        assert_eq!(p1.host_seq, 3);
        assert!(p1.has_more);

        let p2 = store.snapshot_since("sub-a", p1.host_seq, 3);
        assert_eq!(p2.records, items[3..6]);
        assert_eq!(p2.host_seq, 6);
        assert!(p2.has_more);

        let p3 = store.snapshot_since("sub-a", p2.host_seq, 3);
        assert_eq!(p3.records, items[6..9]);
        assert_eq!(p3.host_seq, 9);
        assert!(p3.has_more);

        let p4 = store.snapshot_since("sub-a", p3.host_seq, 3);
        assert_eq!(p4.records, items[9..10]);
        assert_eq!(p4.host_seq, 10);
        assert!(!p4.has_more);

        let tip = store.snapshot_since("sub-a", store.current_seq("sub-a"), 3);
        assert!(tip.records.is_empty());
        assert_eq!(tip.host_seq, 10);
        assert!(!tip.has_more);
    }

    #[test]
    fn snapshot_since_chains_host_seq_cleanly_across_superseded_seq_holes() {
        let store = SyncHostStore::new();
        // seq 1: k1, seq 2: k2, seq 3: k3, seq 4: k1 (supersedes seq 1 -> hole at seq 1), seq 5: k4
        assert!(store.merge(
            "sub-h",
            mk_record("settings", "k1", 100, "dev-a", Some("old"))
        ));
        assert!(store.merge(
            "sub-h",
            mk_record("settings", "k2", 200, "dev-a", Some("v2"))
        ));
        assert!(store.merge(
            "sub-h",
            mk_record("settings", "k3", 300, "dev-a", Some("v3"))
        ));
        assert!(store.merge(
            "sub-h",
            mk_record("settings", "k1", 400, "dev-a", Some("new"))
        ));
        assert!(store.merge(
            "sub-h",
            mk_record("settings", "k4", 500, "dev-a", Some("v4"))
        ));

        // Live seqs in BTreeMap are [2, 3, 4, 5]. Page size 2 must return seqs [2, 3] with host_seq=3.
        let p1 = store.snapshot_since("sub-h", 0, 2);
        assert_eq!(
            p1.records
                .iter()
                .map(|r| r.key.as_str())
                .collect::<Vec<_>>(),
            vec!["k2", "k3"]
        );
        assert_eq!(p1.host_seq, 3);
        assert!(p1.has_more);

        // Chaining since=p1.host_seq returns [4, 5] with host_seq=5 and has_more=false.
        let p2 = store.snapshot_since("sub-h", p1.host_seq, 2);
        assert_eq!(
            p2.records
                .iter()
                .map(|r| r.key.as_str())
                .collect::<Vec<_>>(),
            vec!["k1", "k4"]
        );
        assert_eq!(p2.host_seq, 5);
        assert!(!p2.has_more);
    }

    #[test]
    fn enforces_max_records_per_tenant_while_allowing_existing_updates() {
        let store = SyncHostStore::new();
        let batch_size = 1_000;
        for b in 0..(MAX_RECORDS_PER_TENANT / batch_size) {
            let batch: Vec<_> = (0..batch_size)
                .map(|offset| {
                    let idx = b * batch_size + offset;
                    mk_record(
                        "settings",
                        &format!("key-{idx}"),
                        1_000 + idx as i64,
                        "dev-a",
                        Some(&format!("v-{idx}")),
                    )
                })
                .collect();
            assert_eq!(store.merge_all("sub-cap", batch), batch_size);
        }

        let overflow = mk_record(
            "settings",
            "key-overflow",
            50_000,
            "dev-a",
            Some("overflow"),
        );
        assert!(!store.merge("sub-cap", overflow));
        assert!(
            store
                .record("sub-cap", "settings", "key-overflow")
                .is_none()
        );

        let update_existing = mk_record("settings", "key-0", 99_999, "dev-a", Some("updated"));
        assert!(store.merge("sub-cap", update_existing.clone()));
        assert_eq!(
            store.record("sub-cap", "settings", "key-0"),
            Some(update_existing)
        );
    }

    #[test]
    fn supports_concurrent_merge_all_and_snapshot_since() {
        let store = Arc::new(SyncHostStore::new());
        let distinct_keys = 100usize;
        let mut handles = Vec::new();
        for writer_id in 0..4usize {
            let s = Arc::clone(&store);
            handles.push(std::thread::spawn(move || {
                for round in 1..=20i64 {
                    let deltas: Vec<_> = (0..50usize)
                        .map(|j| {
                            let k = (writer_id * 25 + j) % distinct_keys;
                            mk_record(
                                "settings",
                                &format!("k-{k}"),
                                round * 1_000 + writer_id as i64,
                                &format!("dev-{writer_id}"),
                                Some(&format!("w{writer_id}-r{round}")),
                            )
                        })
                        .collect();
                    s.merge_all("sub-conc", deltas);
                }
            }));
        }
        for _ in 0..2 {
            let s = Arc::clone(&store);
            handles.push(std::thread::spawn(move || {
                for _ in 0..100 {
                    let page = s.snapshot_since("sub-conc", 0, 250);
                    assert!(page.records.len() <= 250);
                }
            }));
        }
        for h in handles {
            h.join().unwrap();
        }
        let snap = store.snapshot("sub-conc");
        assert_eq!(snap.len(), distinct_keys);
        let uniq: HashSet<_> = snap.iter().map(|r| r.key.as_str()).collect();
        assert_eq!(uniq.len(), distinct_keys);
    }

    #[test]
    fn sha256_hex_matches_nist_abc_vector() {
        assert_eq!(
            sha256_hex(b"abc"),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
    }

    #[test]
    fn persistence_round_trips_epoch_records_seq_and_clear_across_reopen() {
        let base = std::env::temp_dir().join(format!(
            "dex_sync_store_test_{}_{}",
            std::process::id(),
            TMP_COUNTER.fetch_add(1, Ordering::Relaxed)
        ));
        let _ = fs::remove_dir_all(&base);

        let epoch1;
        {
            let store = SyncHostStore::open(&base).unwrap();
            epoch1 = store.epoch().to_string();
            assert!(!epoch1.is_empty());

            let r1 = mk_record("settings", "theme", 100, "dev-a", Some("dark"));
            let r2 = mk_record("devices", "fp-1", 200, "dev-a", Some("Desktop"));
            let r3 = mk_record("history", "h-1", 300, "dev-b", Some("file.zip"));
            let page = store
                .exchange_deltas("sub-persist", vec![r1, r2, r3], 0, None, 100)
                .unwrap();
            assert_eq!(page.host_seq, 3);
            assert_eq!(page.records.len(), 3);

            assert!(store.merge(
                "sub-cleared",
                mk_record("settings", "tmp", 1, "d", Some("x"))
            ));
            store.clear_tenant("sub-cleared");
        }

        // Reopen on the same directory: epoch, records, seq, and cleared state must survive.
        let reopened = SyncHostStore::open(&base).unwrap();
        assert_eq!(reopened.epoch(), epoch1);
        assert_eq!(reopened.current_seq("sub-persist"), 3);
        assert_eq!(reopened.current_seq("sub-cleared"), 0);
        assert_eq!(reopened.snapshot("sub-persist").len(), 3);
        assert_eq!(
            reopened
                .record("sub-persist", "devices", "fp-1")
                .and_then(|r| r.payload),
            Some(json!({ "alias": "Desktop" }))
        );

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn privacy_law_rejects_forbidden_fields_at_any_depth() {
        let store = SyncHostStore::new();
        for forbidden in [
            "imageBase64",
            "token",
            "pairToken",
            "text",
            "content",
            "bytes",
            "identityHash",
            "googleSub",
        ] {
            let mut nested_obj = serde_json::Map::new();
            nested_obj.insert(forbidden.to_string(), json!("secret"));
            let rec = SyncRecord {
                collection: "devices".to_string(),
                key: format!("fp-{forbidden}"),
                hlc: HlcTimestamp {
                    physical: 1_000,
                    counter: 0,
                },
                device_id: "dev-a".to_string(),
                payload: Some(
                    json!({ "alias": "PC", "nested": [{ "inner": Value::Object(nested_obj) }] }),
                ),
            };
            assert!(
                rec.validate().is_err(),
                "expected privacy law rejection for {forbidden}"
            );
            assert!(!store.merge("sub-priv", rec));
            assert!(
                store
                    .record("sub-priv", "devices", &format!("fp-{forbidden}"))
                    .is_none()
            );
        }
    }

    #[test]
    fn multi_device_roster_supports_pc_to_pc_and_phone_to_tablet_with_tenant_isolation() {
        let now = Arc::new(AtomicI64::new(10_000));
        let clk = Arc::clone(&now);
        let roster = RosterPresenceTable::with_config(
            16,
            100,
            60_000,
            60_000,
            Arc::new(move || clk.load(Ordering::Relaxed)),
        );
        let sync_store = SyncHostStore::new();

        // Synced offline laptop + tombstoned old phone under sub-alice
        assert!(sync_store.merge(
            "sub-alice",
            SyncRecord {
                collection: "devices".to_string(),
                key: "fp-win-pc".to_string(),
                hlc: HlcTimestamp {
                    physical: 5_000,
                    counter: 0,
                },
                device_id: "fp-win-pc".to_string(),
                payload: Some(json!({
                    "alias": "Windows Rig",
                    "deviceType": "desktop",
                    "deviceRole": "desktop",
                    "platform": "windows",
                    "deviceModel": "Custom PC",
                    "protocolVersion": 2,
                    "capabilities": ["peer.pc_to_pc", "queue.offline", "clipboard.image"]
                })),
            }
        ));
        assert!(sync_store.merge(
            "sub-alice",
            SyncRecord {
                collection: "devices".to_string(),
                key: "fp-retired".to_string(),
                hlc: HlcTimestamp {
                    physical: 6_000,
                    counter: 0,
                },
                device_id: "fp-retired".to_string(),
                payload: None, // tombstone must never appear
            }
        ));

        // Live announcements: macOS laptop (PC-to-PC), Android phone, Android tablet
        let mac = RosterPresenceAnnouncement {
            fingerprint: "fp-mac-book".to_string(),
            alias: "MacBook Pro".to_string(),
            device_role: Some("laptop".to_string()),
            device_type: Some("desktop".to_string()),
            platform: Some("macos".to_string()),
            device_model: Some("MacBookPro18,1".to_string()),
            protocol_version: Some(2),
            capabilities: vec![
                capabilities::PEER_PC_TO_PC.to_string(),
                capabilities::QUEUE_OFFLINE.to_string(),
                capabilities::BATTERY_ALERTS.to_string(),
                capabilities::PEER_PC_TO_PC.to_string(), // duplicate deduplicated
            ],
        }
        .validate_and_normalize()
        .unwrap();
        let phone = RosterPresenceAnnouncement {
            fingerprint: "fp-pixel".to_string(),
            alias: "Pixel 9".to_string(),
            device_role: Some("phone".to_string()),
            device_type: None,
            platform: Some("android".to_string()),
            device_model: Some("Pixel 9 Pro".to_string()),
            protocol_version: Some(2),
            capabilities: vec![
                capabilities::CLIPBOARD_IMAGE.to_string(),
                capabilities::HANDOFF_OPEN.to_string(),
                capabilities::QUEUE_OFFLINE.to_string(),
            ],
        }
        .validate_and_normalize()
        .unwrap();
        let tablet = RosterPresenceAnnouncement {
            fingerprint: "fp-tab".to_string(),
            alias: "Galaxy Tab".to_string(),
            device_role: Some("tablet".to_string()),
            device_type: None,
            platform: Some("android".to_string()),
            device_model: None,
            protocol_version: Some(2),
            capabilities: vec![
                capabilities::CLIPBOARD_IMAGE.to_string(),
                capabilities::HANDOFF_OPEN.to_string(),
            ],
        }
        .validate_and_normalize()
        .unwrap();

        roster.announce("sub-alice", mac).unwrap();
        roster.announce("sub-alice", phone).unwrap();
        roster.announce("sub-alice", tablet).unwrap();

        // Bob announces same fingerprint "fp-mac-book" — strictly isolated!
        let bob_pc = RosterPresenceAnnouncement {
            fingerprint: "fp-mac-book".to_string(),
            alias: "Bob Desktop".to_string(),
            device_role: Some("desktop".to_string()),
            device_type: None,
            platform: Some("windows".to_string()),
            device_model: None,
            protocol_version: Some(2),
            capabilities: vec![capabilities::PEER_PC_TO_PC.to_string()],
        }
        .validate_and_normalize()
        .unwrap();
        roster.announce("sub-bob", bob_pc).unwrap();

        // Alice PC-to-PC filter (desktop + laptop) returns live MacBook + offline Windows PC, excludes Bob & retired.
        let pc_peers = roster.merged_roster(
            "sub-alice",
            sync_store.synced_device_cards("sub-alice"),
            &RosterQuery {
                roles: vec!["desktop".to_string(), "laptop".to_string()],
                capability: Some(capabilities::PEER_PC_TO_PC.to_string()),
                online_only: false,
                exclude_fingerprint: None,
            },
        );
        assert_eq!(pc_peers.len(), 2);
        assert_eq!(pc_peers[0].fingerprint, "fp-mac-book");
        assert!(pc_peers[0].online);
        assert_eq!(pc_peers[0].alias, "MacBook Pro");
        assert_eq!(pc_peers[0].capabilities.len(), 3);
        assert_eq!(pc_peers[1].fingerprint, "fp-win-pc");
        assert!(!pc_peers[1].online);

        // Alice Phone-to-Phone/Tablet filter returns phone + tablet (excluding self fp-pixel -> only tablet).
        let mobile_peers = roster.merged_roster(
            "sub-alice",
            sync_store.synced_device_cards("sub-alice"),
            &RosterQuery {
                roles: vec!["phone".to_string(), "tablet".to_string()],
                capability: Some(capabilities::HANDOFF_OPEN.to_string()),
                online_only: true,
                exclude_fingerprint: Some("fp-pixel".to_string()),
            },
        );
        assert_eq!(mobile_peers.len(), 1);
        assert_eq!(mobile_peers[0].fingerprint, "fp-tab");
        assert_eq!(mobile_peers[0].device_role, "tablet");

        // Bob only sees Bob's own desktop; deleting Alice's fingerprint as Bob does not touch Alice.
        let bob_roster = roster.merged_roster(
            "sub-bob",
            sync_store.synced_device_cards("sub-bob"),
            &RosterQuery::default(),
        );
        assert_eq!(bob_roster.len(), 1);
        assert_eq!(bob_roster[0].alias, "Bob Desktop");
        assert!(roster.remove("sub-bob", "fp-mac-book"));
        assert!(!roster.remove("sub-bob", "fp-pixel"));
        assert_eq!(roster.tenant_count("sub-alice"), 3);
        assert_eq!(roster.tenant_count("sub-bob"), 0);
    }

    #[test]
    fn roster_enforces_ttl_eviction_per_tenant_cap_and_reclaim() {
        let now = Arc::new(AtomicI64::new(1_000));
        let clk = Arc::clone(&now);
        let roster = RosterPresenceTable::with_config(
            2,
            3,
            5_000,
            60_000,
            Arc::new(move || clk.load(Ordering::Relaxed)),
        );

        let mk = |fp: &str| {
            RosterPresenceAnnouncement {
                fingerprint: fp.to_string(),
                alias: fp.to_string(),
                device_role: Some("desktop".to_string()),
                device_type: None,
                platform: None,
                device_model: None,
                protocol_version: Some(2),
                capabilities: vec![capabilities::PEER_PC_TO_PC.to_string()],
            }
            .validate_and_normalize()
            .unwrap()
        };

        assert!(roster.announce("sub-a", mk("fp-1")).is_ok());
        assert!(roster.announce("sub-a", mk("fp-2")).is_ok());
        assert_eq!(
            roster.announce("sub-a", mk("fp-3")).err(),
            Some(RosterRegisterError::TenantCapReached)
        );
        // Refreshing existing device succeeds even at cap.
        assert!(roster.announce("sub-a", mk("fp-1")).is_ok());

        // Third global slot taken by sub-b; fourth fails with TableFull.
        assert!(roster.announce("sub-b", mk("fp-b1")).is_ok());
        assert_eq!(
            roster.announce("sub-c", mk("fp-c1")).err(),
            Some(RosterRegisterError::TableFull)
        );

        // Advance clock past TTL while at global cap (3/3):
        // announcing sub-c triggers forced global sweep reclaiming all 3 stale entries.
        now.fetch_add(5_001, Ordering::Relaxed);
        assert!(roster.announce("sub-c", mk("fp-c1")).is_ok());
        assert_eq!(roster.size(), 1);
        assert!(roster.list_online("sub-a").is_empty());

        // Advance clock again -> read-time lazy eviction clears sub-c between sweeps.
        now.fetch_add(5_001, Ordering::Relaxed);
        assert!(roster.list_online("sub-c").is_empty());
        assert_eq!(roster.size(), 0);
    }
}
