//! In-memory tenant store for the sync host surface (plan 032).
//!
//! Mirrors `server/src/main/kotlin/com/dexstudios/dex/server/sync/SyncHostStore.kt`
//! and `core/sync/SyncRecord.kt`: deterministic HLC-LWW merge, legal collections
//! enforced at the door, monotonic per-tenant delta sequence, and per-tenant
//! record cap that rejects new distinct keys without wedging existing updates.

use std::collections::{BTreeMap, HashMap};
use std::ops::Bound;
use std::sync::{Arc, RwLock};

use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::protocol::{sync_collections, sync_limits};

/// Hard per-tenant record cap across all collections combined.
pub const MAX_RECORDS_PER_TENANT: usize = 20_000;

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
    /// Mirrors Kotlin `SyncRecord.init` invariants so malformed records fail JSON decode.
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
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct SyncExchangeResponse {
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

#[derive(Default)]
pub struct SyncHostStore {
    tenants: RwLock<HashMap<String, Arc<RwLock<TenantState>>>>,
}

impl SyncHostStore {
    pub fn new() -> Self {
        Self::default()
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
        if !sync_collections::is_legal(&incoming.collection) {
            return false;
        }
        let state = self.get_or_create_tenant(tenant);
        let mut guard = state.write().expect("tenant rwlock poisoned");
        Self::merge_locked(&mut guard, incoming)
    }

    pub fn merge_all(&self, tenant: &str, deltas: Vec<SyncRecord>) -> usize {
        if deltas.is_empty()
            || !deltas
                .iter()
                .any(|d| sync_collections::is_legal(&d.collection))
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
        accepted
    }

    fn merge_locked(state: &mut TenantState, incoming: SyncRecord) -> bool {
        if !sync_collections::is_legal(&incoming.collection) {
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

    pub fn snapshot_since(
        &self,
        tenant: &str,
        since: i64,
        limit: usize,
    ) -> (Vec<SyncRecord>, bool) {
        let Some(state) = self.tenant_lock(tenant) else {
            return (Vec::new(), false);
        };
        let guard = state.read().expect("tenant rwlock poisoned");
        if since >= guard.seq {
            return (Vec::new(), false);
        }
        let mut iter = guard
            .by_seq
            .range((Bound::Excluded(since), Bound::Unbounded));
        if limit == 0 {
            return (Vec::new(), iter.next().is_some());
        }
        let est = ((guard.seq - since).clamp(0, limit as i64) as usize).min(guard.record_count);
        let mut result = Vec::with_capacity(est);
        let mut has_more = false;
        for (_, rec) in iter {
            if result.len() >= limit {
                has_more = true;
                break;
            }
            result.push(rec.clone());
        }
        (result, has_more)
    }

    pub fn snapshot_since_default(&self, tenant: &str, since: i64) -> (Vec<SyncRecord>, bool) {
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
        let (since_zero, has_more) = store.snapshot_since_default("sub-a", 0);
        assert_eq!(since_zero, vec![r2, r1_new]);
        assert!(!has_more);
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

        let (p1, m1) = store.snapshot_since("sub-a", 0, 3);
        assert_eq!(p1, items[0..3]);
        assert!(m1);

        let (p2, m2) = store.snapshot_since("sub-a", 3, 3);
        assert_eq!(p2, items[3..6]);
        assert!(m2);

        let (p3, m3) = store.snapshot_since("sub-a", 6, 3);
        assert_eq!(p3, items[6..9]);
        assert!(m3);

        let (p4, m4) = store.snapshot_since("sub-a", 9, 3);
        assert_eq!(p4, items[9..10]);
        assert!(!m4);

        let (empty, more_at_tip) = store.snapshot_since("sub-a", store.current_seq("sub-a"), 3);
        assert!(empty.is_empty());
        assert!(!more_at_tip);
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
                    let (recs, _) = s.snapshot_since("sub-conc", 0, 250);
                    assert!(recs.len() <= 250);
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
}
