//! Core `DexStore` engine uniting the AEAD-encrypted WAL, in-memory full-text index,
//! Clipboard Hub history, Unified Timeline, Offline Send Queue, Photo Backup dedup index,
//! and dismissed notification history.

use std::collections::{BTreeMap, HashMap, HashSet};
use std::path::Path;

use serde::{Deserialize, Serialize};

use crate::StoreError;
use crate::crypto::StoreKey;
use crate::fts::FtsIndex;
use crate::models::{
    CONTROL_QUEUE_TTL_MS, ClipboardInsertOutcome, ClipboardItem, ClipboardKind, ClipboardPolicy,
    DATA_QUEUE_TTL_MS, FileIntegrityResult, NotificationRecord, PhotoBackupRecord, QueueItem,
    QueueItemState, QueueLane, TimelineDayGroup, TimelineEntry, TimelineQuery, format_day_key,
    is_likely_otp, normalize_app_id, verify_queue_file_integrity,
};
use crate::wal::{EncryptedWal, FRAME_KIND_SNAPSHOT};

const AUTO_COMPACT_THRESHOLD: usize = 256;
const NS_CLIP: &str = "clip:";
const NS_TIMELINE: &str = "tl:";
const NS_NOTIF: &str = "notif:";

#[derive(Debug, Default, Serialize, Deserialize)]
struct StoreState {
    clipboard_policy: ClipboardPolicy,
    clipboard_items: HashMap<String, ClipboardItem>,
    timeline_entries: HashMap<String, TimelineEntry>,
    offline_queue: HashMap<String, QueueItem>,
    photo_backups_by_media: HashMap<String, PhotoBackupRecord>,
    photo_backups_by_hash: HashMap<String, String>,
    notifications: HashMap<String, NotificationRecord>,
}

#[derive(Debug, Serialize, Deserialize)]
enum StoreMutation {
    SetClipboardPolicy(ClipboardPolicy),
    UpsertClipboardItem(ClipboardItem),
    DeleteClipboardItems(Vec<String>),
    SetClipboardPin {
        id: String,
        pinned: bool,
        pin_order: i64,
    },
    ReorderClipboardPins(Vec<String>),
    UpsertTimelineEntry(TimelineEntry),
    DeleteTimelineEntry(String),
    UpsertQueueItem(QueueItem),
    UpdateQueueState {
        queue_id: String,
        state: QueueItemState,
    },
    BatchUpdateQueueState {
        queue_ids: Vec<String>,
        state: QueueItemState,
    },
    DeleteQueueItems(Vec<String>),
    UpsertPhotoBackup(PhotoBackupRecord),
    UpsertNotification(NotificationRecord),
    DeleteNotifications(Vec<String>),
}

/// Encrypted local persistence engine with instant full-text search.
pub struct DexStore {
    wal: EncryptedWal,
    state: StoreState,
    fts: FtsIndex,
}

impl DexStore {
    /// Opens or creates an encrypted `DexStore` at `path` using a 256-bit `StoreKey`.
    pub fn open(path: impl AsRef<Path>, key: StoreKey) -> Result<Self, StoreError> {
        Self::open_with_options(path, key, true)
    }

    /// Opens an encrypted `DexStore` with explicit torn-tail crash recovery toggle.
    pub fn open_with_options(
        path: impl AsRef<Path>,
        key: StoreKey,
        recover_torn_tail: bool,
    ) -> Result<Self, StoreError> {
        let (wal, records) = EncryptedWal::open(path, key, recover_torn_tail)?;
        let mut state = StoreState::default();

        for rec in records {
            if rec.kind == FRAME_KIND_SNAPSHOT {
                state = serde_json::from_slice(&rec.payload).map_err(|e| {
                    StoreError::CorruptFormat(format!("invalid snapshot JSON: {e}"))
                })?;
            } else {
                let mutation: StoreMutation =
                    serde_json::from_slice(&rec.payload).map_err(|e| {
                        StoreError::CorruptFormat(format!("invalid mutation JSON: {e}"))
                    })?;
                apply_mutation(&mut state, mutation);
            }
        }

        let mut store = Self {
            wal,
            state,
            fts: FtsIndex::new(),
        };
        store.rebuild_fts();
        Ok(store)
    }

    fn rebuild_fts(&mut self) {
        self.fts.clear();
        for item in self.state.clipboard_items.values() {
            index_clipboard_item(&mut self.fts, item);
        }
        for entry in self.state.timeline_entries.values() {
            index_timeline_entry(&mut self.fts, entry);
        }
        for notif in self.state.notifications.values() {
            index_notification(&mut self.fts, notif);
        }
    }

    fn commit(&mut self, mutation: StoreMutation) -> Result<(), StoreError> {
        let bytes = serde_json::to_vec(&mutation)?;
        self.wal.append_mutation(&bytes)?;
        self.apply_and_index(mutation);
        if self.wal.mutations_since_snapshot() >= AUTO_COMPACT_THRESHOLD {
            self.compact()?;
        }
        Ok(())
    }

    fn apply_and_index(&mut self, mutation: StoreMutation) {
        match &mutation {
            StoreMutation::UpsertClipboardItem(item) => {
                index_clipboard_item(&mut self.fts, item);
            }
            StoreMutation::DeleteClipboardItems(ids) => {
                for id in ids {
                    self.fts.remove(&format!("{NS_CLIP}{id}"));
                }
            }
            StoreMutation::UpsertTimelineEntry(entry) => {
                index_timeline_entry(&mut self.fts, entry);
            }
            StoreMutation::DeleteTimelineEntry(id) => {
                self.fts.remove(&format!("{NS_TIMELINE}{id}"));
            }
            StoreMutation::UpsertNotification(notif) => {
                index_notification(&mut self.fts, notif);
            }
            StoreMutation::DeleteNotifications(ids) => {
                for id in ids {
                    self.fts.remove(&format!("{NS_NOTIF}{id}"));
                }
            }
            _ => {}
        }
        apply_mutation(&mut self.state, mutation);
    }

    /// Atomically compacts the WAL into a single encrypted snapshot file.
    pub fn compact(&mut self) -> Result<(), StoreError> {
        let bytes = serde_json::to_vec(&self.state)?;
        self.wal.compact(&bytes)
    }

    // -------------------------------------------------------------------------
    // Clipboard Hub
    // -------------------------------------------------------------------------

    pub fn clipboard_policy(&self) -> &ClipboardPolicy {
        &self.state.clipboard_policy
    }

    pub fn set_clipboard_policy(&mut self, policy: ClipboardPolicy) -> Result<(), StoreError> {
        self.commit(StoreMutation::SetClipboardPolicy(policy))
    }

    /// Inserts a clipboard clip if it passes DeX's automatic privacy guards
    /// (incognito, sensitive password flag, 2FA/OTP detection, and excluded apps).
    pub fn insert_clipboard_item(
        &mut self,
        mut item: ClipboardItem,
        now_ms: i64,
    ) -> Result<ClipboardInsertOutcome, StoreError> {
        if self.state.clipboard_policy.incognito_enabled || item.incognito {
            return Ok(ClipboardInsertOutcome::SkippedIncognito);
        }
        if item.sensitive {
            return Ok(ClipboardInsertOutcome::SkippedSensitive);
        }
        if item.kind == ClipboardKind::Text && item.text.as_deref().is_some_and(is_likely_otp) {
            return Ok(ClipboardInsertOutcome::SkippedOtp);
        }
        if let Some(src_app) = item.source_app.as_deref() {
            let norm_src = normalize_app_id(src_app);
            if self
                .state
                .clipboard_policy
                .excluded_apps
                .iter()
                .any(|ex| normalize_app_id(ex) == norm_src)
            {
                return Ok(ClipboardInsertOutcome::SkippedExcludedApp);
            }
        }

        if item.expires_at_ms.is_none()
            && let Some(ttl) = self.state.clipboard_policy.default_ttl_ms
        {
            item.expires_at_ms = Some(item.created_at_ms.saturating_add(ttl));
        }

        self.commit(StoreMutation::UpsertClipboardItem(item))?;
        self.evict_clipboard_limits(now_ms)?;
        Ok(ClipboardInsertOutcome::Stored)
    }

    fn evict_clipboard_limits(&mut self, now_ms: i64) -> Result<usize, StoreError> {
        let mut to_remove: Vec<String> = self
            .state
            .clipboard_items
            .values()
            .filter(|i| !i.pinned && i.expires_at_ms.is_some_and(|exp| exp <= now_ms))
            .map(|i| i.id.clone())
            .collect();

        let removed_set: HashSet<&str> = to_remove.iter().map(String::as_str).collect();
        let mut unpinned: Vec<&ClipboardItem> = self
            .state
            .clipboard_items
            .values()
            .filter(|i| !i.pinned && !removed_set.contains(i.id.as_str()))
            .collect();

        let max_items = self.state.clipboard_policy.max_items;
        if unpinned.len() > max_items {
            // Keep newest unpinned clips; evict oldest first.
            unpinned.sort_by(|a, b| {
                b.created_at_ms
                    .cmp(&a.created_at_ms)
                    .then_with(|| b.id.cmp(&a.id))
            });
            for excess in unpinned.into_iter().skip(max_items) {
                to_remove.push(excess.id.clone());
            }
        }

        if to_remove.is_empty() {
            return Ok(0);
        }
        let count = to_remove.len();
        self.commit(StoreMutation::DeleteClipboardItems(to_remove))?;
        Ok(count)
    }

    pub fn evict_expired_clipboard(&mut self, now_ms: i64) -> Result<usize, StoreError> {
        self.evict_clipboard_limits(now_ms)
    }

    pub fn set_clipboard_pin(&mut self, id: &str, pinned: bool) -> Result<bool, StoreError> {
        if !self.state.clipboard_items.contains_key(id) {
            return Ok(false);
        }
        let next_order = if pinned {
            self.state
                .clipboard_items
                .values()
                .filter(|i| i.pinned)
                .map(|i| i.pin_order)
                .max()
                .unwrap_or(-1)
                + 1
        } else {
            0
        };
        self.commit(StoreMutation::SetClipboardPin {
            id: id.to_string(),
            pinned,
            pin_order: next_order,
        })?;
        Ok(true)
    }

    pub fn reorder_clipboard_pins(&mut self, ordered_ids: &[String]) -> Result<(), StoreError> {
        self.commit(StoreMutation::ReorderClipboardPins(ordered_ids.to_vec()))
    }

    pub fn delete_clipboard_item(&mut self, id: &str) -> Result<bool, StoreError> {
        if !self.state.clipboard_items.contains_key(id) {
            return Ok(false);
        }
        self.commit(StoreMutation::DeleteClipboardItems(vec![id.to_string()]))?;
        Ok(true)
    }

    /// Clears clipboard items created at or after `since_ms` (or all items if `None`),
    /// optionally preserving pinned clips.
    pub fn clear_clipboard_since(
        &mut self,
        since_ms: Option<i64>,
        include_pinned: bool,
    ) -> Result<usize, StoreError> {
        let ids: Vec<String> = self
            .state
            .clipboard_items
            .values()
            .filter(|i| include_pinned || !i.pinned)
            .filter(|i| since_ms.is_none_or(|cutoff| i.created_at_ms >= cutoff))
            .map(|i| i.id.clone())
            .collect();
        if ids.is_empty() {
            return Ok(0);
        }
        let n = ids.len();
        self.commit(StoreMutation::DeleteClipboardItems(ids))?;
        Ok(n)
    }

    /// Returns pinned items (by `pin_order ASC`) above recent items (by `created_at_ms DESC`),
    /// filtered by optional FTS `query`.
    pub fn list_clipboard(
        &self,
        query: Option<&str>,
        now_ms: i64,
        limit: usize,
    ) -> Vec<ClipboardItem> {
        let allowed_ids: Option<HashSet<String>> =
            query.map(str::trim).filter(|q| !q.is_empty()).map(|q| {
                self.fts
                    .search(q, Some(NS_CLIP))
                    .into_iter()
                    .filter_map(|doc_id| doc_id.strip_prefix(NS_CLIP).map(ToOwned::to_owned))
                    .collect()
            });

        let mut items: Vec<ClipboardItem> = self
            .state
            .clipboard_items
            .values()
            .filter(|i| i.pinned || i.expires_at_ms.is_none_or(|exp| exp > now_ms))
            .filter(|i| allowed_ids.as_ref().is_none_or(|set| set.contains(&i.id)))
            .cloned()
            .collect();

        items.sort_by(|a, b| match (a.pinned, b.pinned) {
            (true, false) => std::cmp::Ordering::Less,
            (false, true) => std::cmp::Ordering::Greater,
            (true, true) => a
                .pin_order
                .cmp(&b.pin_order)
                .then_with(|| b.created_at_ms.cmp(&a.created_at_ms)),
            (false, false) => b
                .created_at_ms
                .cmp(&a.created_at_ms)
                .then_with(|| b.id.cmp(&a.id)),
        });

        if limit > 0 && items.len() > limit {
            items.truncate(limit);
        }
        items
    }

    // -------------------------------------------------------------------------
    // Unified Searchable Timeline
    // -------------------------------------------------------------------------

    pub fn upsert_timeline_entry(&mut self, entry: TimelineEntry) -> Result<(), StoreError> {
        self.commit(StoreMutation::UpsertTimelineEntry(entry))
    }

    pub fn delete_timeline_entry(&mut self, id: &str) -> Result<bool, StoreError> {
        if !self.state.timeline_entries.contains_key(id) {
            return Ok(false);
        }
        self.commit(StoreMutation::DeleteTimelineEntry(id.to_string()))?;
        Ok(true)
    }

    /// Queries Unified Timeline entries with FTS, kind, and device filters, returning day-grouped
    /// sections (`YYYY-MM-DD`, newest day first).
    pub fn query_timeline_grouped(&self, query: &TimelineQuery) -> Vec<TimelineDayGroup> {
        let matched_ids: Option<HashSet<String>> = query
            .search
            .as_deref()
            .map(str::trim)
            .filter(|q| !q.is_empty())
            .map(|q| {
                self.fts
                    .search(q, Some(NS_TIMELINE))
                    .into_iter()
                    .filter_map(|doc_id| doc_id.strip_prefix(NS_TIMELINE).map(ToOwned::to_owned))
                    .collect()
            });

        let mut filtered: Vec<TimelineEntry> = self
            .state
            .timeline_entries
            .values()
            .filter(|e| query.kind.is_none_or(|k| e.kind == k))
            .filter(|e| query.device_id.as_deref().is_none_or(|d| e.device_id == d))
            .filter(|e| matched_ids.as_ref().is_none_or(|set| set.contains(&e.id)))
            .cloned()
            .collect();

        filtered.sort_by(|a, b| {
            b.timestamp_ms
                .cmp(&a.timestamp_ms)
                .then_with(|| b.id.cmp(&a.id))
        });

        let offset = query.offset.unwrap_or(0);
        let iter = filtered.into_iter().skip(offset);
        let page: Vec<TimelineEntry> = match query.limit {
            Some(lim) if lim > 0 => iter.take(lim).collect(),
            _ => iter.collect(),
        };

        let mut groups: BTreeMap<String, Vec<TimelineEntry>> = BTreeMap::new();
        for entry in page {
            let day = format_day_key(entry.timestamp_ms, query.tz_offset_secs);
            groups.entry(day).or_default().push(entry);
        }

        groups
            .into_iter()
            .rev()
            .map(|(day_key, entries)| TimelineDayGroup { day_key, entries })
            .collect()
    }

    // -------------------------------------------------------------------------
    // Offline Send Queue (Dual-Lane Control / Data FIFO)
    // -------------------------------------------------------------------------

    pub fn enqueue_offline(&mut self, mut item: QueueItem) -> Result<(), StoreError> {
        if item.expires_at_ms <= 0 {
            let ttl = match item.lane {
                QueueLane::Control => CONTROL_QUEUE_TTL_MS,
                QueueLane::Data => DATA_QUEUE_TTL_MS,
            };
            item.expires_at_ms = item.created_at_ms.saturating_add(ttl);
        }
        self.commit(StoreMutation::UpsertQueueItem(item))
    }

    /// Returns FIFO pending items for optional `(target_fingerprint, lane)` excluding expired items.
    pub fn list_offline_queue(
        &self,
        target_fingerprint: Option<&str>,
        lane: Option<QueueLane>,
        now_ms: i64,
    ) -> Vec<QueueItem> {
        let mut items: Vec<QueueItem> = self
            .state
            .offline_queue
            .values()
            .filter(|i| i.state == QueueItemState::Pending && i.expires_at_ms > now_ms)
            .filter(|i| target_fingerprint.is_none_or(|fp| i.target_fingerprint == fp))
            .filter(|i| lane.is_none_or(|l| i.lane == l))
            .cloned()
            .collect();
        items.sort_by(|a, b| {
            a.created_at_ms
                .cmp(&b.created_at_ms)
                .then_with(|| a.queue_id.cmp(&b.queue_id))
        });
        items
    }

    /// Prunes expired offline queue items and returns the next FIFO batch for `(target, lane)`.
    pub fn next_drain_batch(
        &mut self,
        target_fingerprint: &str,
        lane: QueueLane,
        now_ms: i64,
        limit: usize,
    ) -> Result<Vec<QueueItem>, StoreError> {
        let expired: Vec<String> = self
            .state
            .offline_queue
            .values()
            .filter(|i| i.expires_at_ms <= now_ms)
            .map(|i| i.queue_id.clone())
            .collect();
        if !expired.is_empty() {
            self.commit(StoreMutation::DeleteQueueItems(expired))?;
        }
        let mut batch = self.list_offline_queue(Some(target_fingerprint), Some(lane), now_ms);
        if limit > 0 && batch.len() > limit {
            batch.truncate(limit);
        }
        Ok(batch)
    }

    /// Verifies disk `mtime + byte_size` integrity of a queued file before draining.
    /// Marks missing or modified files as [`QueueItemState::FailedIntegrity`] so modified
    /// files are never silently transmitted.
    pub fn verify_queue_item_integrity(
        &mut self,
        queue_id: &str,
    ) -> Result<FileIntegrityResult, StoreError> {
        let Some(item) = self.state.offline_queue.get(queue_id) else {
            return Err(StoreError::InvalidInput(format!(
                "unknown queue_id {queue_id}"
            )));
        };
        let res = verify_queue_file_integrity(item);
        if matches!(
            res,
            FileIntegrityResult::Missing | FileIntegrityResult::Modified { .. }
        ) {
            self.commit(StoreMutation::UpdateQueueState {
                queue_id: queue_id.to_string(),
                state: QueueItemState::FailedIntegrity,
            })?;
        }
        Ok(res)
    }

    pub fn update_queue_state(
        &mut self,
        queue_id: &str,
        state: QueueItemState,
    ) -> Result<bool, StoreError> {
        if !self.state.offline_queue.contains_key(queue_id) {
            return Ok(false);
        }
        self.commit(StoreMutation::UpdateQueueState {
            queue_id: queue_id.to_string(),
            state,
        })?;
        Ok(true)
    }

    pub fn cancel_queue_item(&mut self, queue_id: &str) -> Result<bool, StoreError> {
        self.update_queue_state(queue_id, QueueItemState::Cancelled)
    }

    /// Atomically cancels all pending/in-flight queued items (for one target device or globally).
    pub fn cancel_all_queue(
        &mut self,
        target_fingerprint: Option<&str>,
    ) -> Result<usize, StoreError> {
        let ids: Vec<String> = self
            .state
            .offline_queue
            .values()
            .filter(|i| matches!(i.state, QueueItemState::Pending | QueueItemState::InFlight))
            .filter(|i| target_fingerprint.is_none_or(|fp| i.target_fingerprint == fp))
            .map(|i| i.queue_id.clone())
            .collect();
        if ids.is_empty() {
            return Ok(0);
        }
        let count = ids.len();
        self.commit(StoreMutation::BatchUpdateQueueState {
            queue_ids: ids,
            state: QueueItemState::Cancelled,
        })?;
        Ok(count)
    }

    /// Resets any crashed `InFlight` offline queue items back to `Pending` atomically.
    pub fn recover_in_flight_queue(&mut self) -> Result<usize, StoreError> {
        let ids: Vec<String> = self
            .state
            .offline_queue
            .values()
            .filter(|i| i.state == QueueItemState::InFlight)
            .map(|i| i.queue_id.clone())
            .collect();
        if ids.is_empty() {
            return Ok(0);
        }
        let count = ids.len();
        self.commit(StoreMutation::BatchUpdateQueueState {
            queue_ids: ids,
            state: QueueItemState::Pending,
        })?;
        Ok(count)
    }

    // -------------------------------------------------------------------------
    // Photo Backup Dedup Index
    // -------------------------------------------------------------------------

    pub fn record_photo_backup(&mut self, record: PhotoBackupRecord) -> Result<(), StoreError> {
        self.commit(StoreMutation::UpsertPhotoBackup(record))
    }

    pub fn lookup_photo_backup_by_media_id(&self, media_id: &str) -> Option<&PhotoBackupRecord> {
        self.state.photo_backups_by_media.get(media_id)
    }

    pub fn lookup_photo_backup_by_blake3(&self, blake3_hex: &str) -> Option<&PhotoBackupRecord> {
        let key = blake3_hex.trim().to_ascii_lowercase();
        let media_id = self.state.photo_backups_by_hash.get(&key)?;
        self.state.photo_backups_by_media.get(media_id)
    }

    /// Checks whether a photo/video is already backed up either by unchanged `(media_id, size, mtime)`
    /// or by matching `blake3_hex` content digest. Returns the existing `backed_up_path` if found.
    pub fn find_existing_photo_backup(
        &self,
        media_id: &str,
        byte_size: u64,
        mtime_ms: i64,
        blake3_hex: Option<&str>,
    ) -> Option<String> {
        if let Some(rec) = self.state.photo_backups_by_media.get(media_id)
            && rec.byte_size == byte_size
            && rec.mtime_ms == mtime_ms
        {
            return Some(rec.backed_up_path.clone());
        }
        if let Some(hash) = blake3_hex
            && let Some(rec) = self.lookup_photo_backup_by_blake3(hash)
        {
            return Some(rec.backed_up_path.clone());
        }
        None
    }

    // -------------------------------------------------------------------------
    // Dismissed Notification History
    // -------------------------------------------------------------------------

    pub fn record_dismissed_notification(
        &mut self,
        notif: NotificationRecord,
    ) -> Result<(), StoreError> {
        self.commit(StoreMutation::UpsertNotification(notif))
    }

    pub fn search_notifications(
        &self,
        query: Option<&str>,
        limit: usize,
    ) -> Vec<NotificationRecord> {
        let matched: Option<HashSet<String>> =
            query.map(str::trim).filter(|q| !q.is_empty()).map(|q| {
                self.fts
                    .search(q, Some(NS_NOTIF))
                    .into_iter()
                    .filter_map(|doc_id| doc_id.strip_prefix(NS_NOTIF).map(ToOwned::to_owned))
                    .collect()
            });

        let mut list: Vec<NotificationRecord> = self
            .state
            .notifications
            .values()
            .filter(|n| matched.as_ref().is_none_or(|set| set.contains(&n.id)))
            .cloned()
            .collect();
        list.sort_by(|a, b| {
            b.dismissed_at_ms
                .cmp(&a.dismissed_at_ms)
                .then_with(|| b.id.cmp(&a.id))
        });
        if limit > 0 && list.len() > limit {
            list.truncate(limit);
        }
        list
    }

    pub fn prune_notifications(
        &mut self,
        now_ms: i64,
        retention_days: u32,
    ) -> Result<usize, StoreError> {
        let clamped_days = i64::from(retention_days.clamp(1, 30));
        let cutoff = now_ms.saturating_sub(clamped_days * 24 * 60 * 60 * 1000);
        let stale: Vec<String> = self
            .state
            .notifications
            .values()
            .filter(|n| n.dismissed_at_ms < cutoff)
            .map(|n| n.id.clone())
            .collect();
        if stale.is_empty() {
            return Ok(0);
        }
        let n = stale.len();
        self.commit(StoreMutation::DeleteNotifications(stale))?;
        Ok(n)
    }
}

fn index_clipboard_item(fts: &mut FtsIndex, item: &ClipboardItem) {
    let doc_id = format!("{NS_CLIP}{}", item.id);
    fts.upsert(
        &doc_id,
        &[
            item.text.as_deref().unwrap_or(""),
            item.source_app.as_deref().unwrap_or(""),
            item.source_device.as_deref().unwrap_or(""),
            item.mime.as_deref().unwrap_or(""),
        ],
    );
}

fn index_timeline_entry(fts: &mut FtsIndex, entry: &TimelineEntry) {
    let doc_id = format!("{NS_TIMELINE}{}", entry.id);
    fts.upsert(&doc_id, &[&entry.title, &entry.body, &entry.device_name]);
}

fn index_notification(fts: &mut FtsIndex, notif: &NotificationRecord) {
    let doc_id = format!("{NS_NOTIF}{}", notif.id);
    fts.upsert(&doc_id, &[&notif.app_name, &notif.title, &notif.body]);
}

fn apply_mutation(state: &mut StoreState, mutation: StoreMutation) {
    match mutation {
        StoreMutation::SetClipboardPolicy(policy) => {
            state.clipboard_policy = policy;
        }
        StoreMutation::UpsertClipboardItem(item) => {
            state.clipboard_items.insert(item.id.clone(), item);
        }
        StoreMutation::DeleteClipboardItems(ids) => {
            for id in ids {
                state.clipboard_items.remove(&id);
            }
        }
        StoreMutation::SetClipboardPin {
            id,
            pinned,
            pin_order,
        } => {
            if let Some(item) = state.clipboard_items.get_mut(&id) {
                item.pinned = pinned;
                item.pin_order = pin_order;
            }
        }
        StoreMutation::ReorderClipboardPins(ordered_ids) => {
            let mut assigned: HashSet<String> = HashSet::new();
            let mut next_order: i64 = 0;
            for id in ordered_ids {
                if let Some(item) = state.clipboard_items.get_mut(&id)
                    && item.pinned
                    && assigned.insert(id)
                {
                    item.pin_order = next_order;
                    next_order += 1;
                }
            }
            let mut remaining: Vec<(i64, String)> = state
                .clipboard_items
                .values()
                .filter(|i| i.pinned && !assigned.contains(&i.id))
                .map(|i| (i.pin_order, i.id.clone()))
                .collect();
            remaining.sort();
            for (_, id) in remaining {
                if let Some(item) = state.clipboard_items.get_mut(&id) {
                    item.pin_order = next_order;
                    next_order += 1;
                }
            }
        }
        StoreMutation::UpsertTimelineEntry(entry) => {
            state.timeline_entries.insert(entry.id.clone(), entry);
        }
        StoreMutation::DeleteTimelineEntry(id) => {
            state.timeline_entries.remove(&id);
        }
        StoreMutation::UpsertQueueItem(item) => {
            state.offline_queue.insert(item.queue_id.clone(), item);
        }
        StoreMutation::UpdateQueueState {
            queue_id,
            state: st,
        } => {
            if let Some(item) = state.offline_queue.get_mut(&queue_id) {
                item.state = st;
            }
        }
        StoreMutation::BatchUpdateQueueState {
            queue_ids,
            state: st,
        } => {
            for queue_id in queue_ids {
                if let Some(item) = state.offline_queue.get_mut(&queue_id) {
                    item.state = st;
                }
            }
        }
        StoreMutation::DeleteQueueItems(ids) => {
            for id in ids {
                state.offline_queue.remove(&id);
            }
        }
        StoreMutation::UpsertPhotoBackup(mut record) => {
            record.blake3_hex = record.blake3_hex.trim().to_ascii_lowercase();
            if let Some(prev) = state.photo_backups_by_media.get(&record.media_id)
                && prev.blake3_hex != record.blake3_hex
                && state
                    .photo_backups_by_hash
                    .get(&prev.blake3_hex)
                    .is_some_and(|mid| mid == &record.media_id)
            {
                state.photo_backups_by_hash.remove(&prev.blake3_hex);
            }
            state
                .photo_backups_by_hash
                .insert(record.blake3_hex.clone(), record.media_id.clone());
            state
                .photo_backups_by_media
                .insert(record.media_id.clone(), record);
        }
        StoreMutation::UpsertNotification(notif) => {
            state.notifications.insert(notif.id.clone(), notif);
        }
        StoreMutation::DeleteNotifications(ids) => {
            for id in ids {
                state.notifications.remove(&id);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use std::path::PathBuf;
    use std::time::UNIX_EPOCH;

    use super::*;
    use crate::models::TimelineKind;

    fn temp_store_path(tag: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("dex-store-tests-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let p = dir.join(format!("{tag}.dexdb"));
        let _ = std::fs::remove_file(&p);
        p
    }

    fn test_key() -> StoreKey {
        StoreKey::derive(b"unit-test-secret", b"dex-store-salt", b"v1").unwrap()
    }

    fn text_clip(id: &str, text: &str, ts: i64) -> ClipboardItem {
        ClipboardItem {
            id: id.to_string(),
            kind: ClipboardKind::Text,
            text: Some(text.to_string()),
            mime: Some("text/plain".to_string()),
            blob_path: None,
            source_device: Some("PC-1".to_string()),
            source_app: Some("Chrome.exe".to_string()),
            created_at_ms: ts,
            expires_at_ms: None,
            pinned: false,
            pin_order: 0,
            sensitive: false,
            incognito: false,
        }
    }

    #[test]
    fn clipboard_privacy_guards_pins_reordering_fts_and_retention() {
        let path = temp_store_path("clipboard");
        let mut store = DexStore::open(&path, test_key()).unwrap();

        store
            .set_clipboard_policy(ClipboardPolicy {
                max_items: 2,
                default_ttl_ms: Some(10_000),
                excluded_apps: vec!["1Password.exe".to_string()],
                incognito_enabled: false,
            })
            .unwrap();

        // Sensitive, OTP, excluded app, and incognito clips MUST be skipped.
        let mut sens = text_clip("s1", "hunter2-password", 1000);
        sens.sensitive = true;
        assert_eq!(
            store.insert_clipboard_item(sens, 1000).unwrap(),
            ClipboardInsertOutcome::SkippedSensitive
        );

        assert_eq!(
            store
                .insert_clipboard_item(text_clip("otp1", "482 910", 1000), 1000)
                .unwrap(),
            ClipboardInsertOutcome::SkippedOtp
        );

        let mut excl = text_clip("ex1", "vault-note", 1000);
        excl.source_app = Some(r"C:\Program Files\1Password\1Password.exe".to_string());
        assert_eq!(
            store.insert_clipboard_item(excl, 1000).unwrap(),
            ClipboardInsertOutcome::SkippedExcludedApp
        );

        let mut incog = text_clip("in1", "private-link", 1000);
        incog.incognito = true;
        assert_eq!(
            store.insert_clipboard_item(incog, 1000).unwrap(),
            ClipboardInsertOutcome::SkippedIncognito
        );

        // Insert 3 normal clips with max_items = 2; pin c1 first so it survives eviction!
        assert_eq!(
            store
                .insert_clipboard_item(
                    text_clip("c1", "Pinned shipping address 42 Elm", 1000),
                    1000
                )
                .unwrap(),
            ClipboardInsertOutcome::Stored
        );
        assert!(store.set_clipboard_pin("c1", true).unwrap());
        assert_eq!(
            store
                .insert_clipboard_item(text_clip("c2", "Old note alpha", 2000), 2000)
                .unwrap(),
            ClipboardInsertOutcome::Stored
        );
        assert_eq!(
            store
                .insert_clipboard_item(text_clip("c3", "Second note beta", 3000), 3000)
                .unwrap(),
            ClipboardInsertOutcome::Stored
        );
        assert_eq!(
            store
                .insert_clipboard_item(text_clip("c4", "Newest note gamma", 4000), 4000)
                .unwrap(),
            ClipboardInsertOutcome::Stored
        );

        // c2 should be evicted by max_items=2; c1 (pinned), c4, c3 remain.
        let list = store.list_clipboard(None, 4000, 10);
        let ids: Vec<&str> = list.iter().map(|i| i.id.as_str()).collect();
        assert_eq!(ids, vec!["c1", "c4", "c3"]);

        // Pin c3 too and reorder pins so c3 comes before c1.
        store.set_clipboard_pin("c3", true).unwrap();
        store
            .reorder_clipboard_pins(&["c3".to_string(), "c1".to_string()])
            .unwrap();
        let reordered = store.list_clipboard(None, 4000, 10);
        assert_eq!(
            reordered.iter().map(|i| i.id.as_str()).collect::<Vec<_>>(),
            vec!["c3", "c1", "c4"]
        );

        // FTS substring search matches pinned shipping clip.
        let hits = store.list_clipboard(Some("ship"), 4000, 10);
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].id, "c1");

        // Expiry at t=20_000 evicts unpinned c4 while pinned c3 & c1 remain.
        assert_eq!(store.evict_expired_clipboard(20_000).unwrap(), 1);
        let after_exp = store.list_clipboard(None, 20_000, 10);
        assert_eq!(after_exp.len(), 2);

        // Reopen from encrypted disk file and confirm full persistence + FTS rebuild.
        drop(store);
        let reopened = DexStore::open(&path, test_key()).unwrap();
        let hits2 = reopened.list_clipboard(Some("elm"), 20_000, 10);
        assert_eq!(hits2.len(), 1);
        assert_eq!(hits2[0].id, "c1");

        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn unified_timeline_day_grouping_filtering_and_fts() {
        let path = temp_store_path("timeline");
        let mut store = DexStore::open(&path, test_key()).unwrap();

        // Day 1: 2026-05-01, Day 2: 2026-05-02
        let day1 = 1_777_593_600_000i64; // 2026-05-01T00:00:00Z
        let day2 = day1 + 86_400_000;

        store
            .upsert_timeline_entry(TimelineEntry {
                id: "t1".into(),
                kind: TimelineKind::File,
                title: "Quarterly_Report.pdf".into(),
                body: "4.2 MB sent to Pixel".into(),
                device_id: "pixel-9".into(),
                device_name: "Pixel 9".into(),
                timestamp_ms: day1 + 1000,
                metadata_json: None,
            })
            .unwrap();
        store
            .upsert_timeline_entry(TimelineEntry {
                id: "t2".into(),
                kind: TimelineKind::Handoff,
                title: "Rust Async Video".into(),
                body: "https://youtube.com/watch?v=xyz&t=120".into(),
                device_id: "mac-pro".into(),
                device_name: "MacBook Pro".into(),
                timestamp_ms: day2 + 5000,
                metadata_json: None,
            })
            .unwrap();

        let grouped = store.query_timeline_grouped(&TimelineQuery::default());
        assert_eq!(grouped.len(), 2);
        assert_eq!(grouped[0].entries[0].id, "t2");
        assert_eq!(grouped[1].entries[0].id, "t1");

        let filtered = store.query_timeline_grouped(&TimelineQuery {
            kind: Some(TimelineKind::Handoff),
            device_id: Some("mac-pro".into()),
            search: Some("youtube".into()),
            ..TimelineQuery::default()
        });
        assert_eq!(filtered.len(), 1);
        assert_eq!(filtered[0].entries[0].id, "t2");

        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn offline_queue_dual_lanes_expiry_cancel_and_file_integrity() {
        let path = temp_store_path("queue");
        let payload_file = path.with_extension("payload.bin");
        std::fs::write(&payload_file, b"original-video-bytes").unwrap();
        let meta = std::fs::metadata(&payload_file).unwrap();
        let mtime_ms = meta
            .modified()
            .unwrap()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_millis() as i64;

        let mut store = DexStore::open(&path, test_key()).unwrap();
        let t0 = 1_700_000_000_000i64;

        // Data lane item (file) + Control lane item (Handoff link)
        store
            .enqueue_offline(QueueItem {
                queue_id: "q-file-1".into(),
                lane: QueueLane::Data,
                target_fingerprint: "dev-a".into(),
                kind: "file".into(),
                payload_ref: "video.mp4".into(),
                file_path: Some(payload_file.to_string_lossy().to_string()),
                mtime_ms: Some(mtime_ms),
                byte_size: Some(meta.len()),
                created_at_ms: t0,
                expires_at_ms: 0, // auto 7d
                state: QueueItemState::Pending,
            })
            .unwrap();
        store
            .enqueue_offline(QueueItem {
                queue_id: "q-link-1".into(),
                lane: QueueLane::Control,
                target_fingerprint: "dev-a".into(),
                kind: "handoff".into(),
                payload_ref: "https://example.com".into(),
                file_path: None,
                mtime_ms: None,
                byte_size: None,
                created_at_ms: t0 + 100,
                expires_at_ms: 0, // auto 24h
                state: QueueItemState::Pending,
            })
            .unwrap();

        // Control lane drains completely independently of large files in Data lane.
        let ctrl = store
            .next_drain_batch("dev-a", QueueLane::Control, t0 + 500, 10)
            .unwrap();
        assert_eq!(ctrl.len(), 1);
        assert_eq!(ctrl[0].queue_id, "q-link-1");
        assert_eq!(ctrl[0].expires_at_ms, t0 + 100 + CONTROL_QUEUE_TTL_MS);

        // Integrity verification passes while file is untouched.
        assert_eq!(
            store.verify_queue_item_integrity("q-file-1").unwrap(),
            FileIntegrityResult::Valid
        );

        // Mutating file size on disk MUST fail integrity and transition state to FailedIntegrity!
        std::fs::write(&payload_file, b"modified-longer-video-bytes!!").unwrap();
        let integrity = store.verify_queue_item_integrity("q-file-1").unwrap();
        assert!(matches!(integrity, FileIntegrityResult::Modified { .. }));
        assert!(
            store
                .list_offline_queue(Some("dev-a"), Some(QueueLane::Data), t0 + 1000)
                .is_empty()
        );

        // Cancel all remaining items for dev-a.
        assert_eq!(store.cancel_all_queue(Some("dev-a")).unwrap(), 1);
        assert!(
            store
                .list_offline_queue(Some("dev-a"), None, t0 + 1000)
                .is_empty()
        );

        let _ = std::fs::remove_file(&payload_file);
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn photo_backup_dedup_and_notification_retention() {
        let path = temp_store_path("photos_notif");
        let mut store = DexStore::open(&path, test_key()).unwrap();

        store
            .record_photo_backup(PhotoBackupRecord {
                media_id: "media-9001".into(),
                byte_size: 4_500_000,
                mtime_ms: 1_770_000_000_000,
                blake3_hex: "ABCDEF".repeat(10) + "1234",
                backed_up_path: "/Backups/2026/05/IMG_9001.jpg".into(),
                backed_up_at_ms: 1_770_000_010_000,
            })
            .unwrap();

        // Fast-path dedup by (media_id, size, mtime) without hashing.
        assert_eq!(
            store
                .find_existing_photo_backup("media-9001", 4_500_000, 1_770_000_000_000, None)
                .as_deref(),
            Some("/Backups/2026/05/IMG_9001.jpg")
        );
        // Content-hash dedup when MediaStore ID changed.
        assert_eq!(
            store
                .find_existing_photo_backup(
                    "media-new-id",
                    4_500_000,
                    1_770_000_999_000,
                    Some(&("abcdef".repeat(10) + "1234"))
                )
                .as_deref(),
            Some("/Backups/2026/05/IMG_9001.jpg")
        );

        // Notification search & retention pruning.
        let now = 1_775_000_000_000i64;
        store
            .record_dismissed_notification(NotificationRecord {
                id: "n-old".into(),
                package_name: "com.whatsapp".into(),
                app_name: "WhatsApp".into(),
                title: "Alex".into(),
                body: "See you at dinner".into(),
                device_id: "pixel-9".into(),
                posted_at_ms: now - 10 * 86_400_000,
                dismissed_at_ms: now - 10 * 86_400_000,
            })
            .unwrap();
        store
            .record_dismissed_notification(NotificationRecord {
                id: "n-new".into(),
                package_name: "org.telegram.messenger".into(),
                app_name: "Telegram".into(),
                title: "Design Team".into(),
                body: "Updated mockups ready".into(),
                device_id: "pixel-9".into(),
                posted_at_ms: now - 1000,
                dismissed_at_ms: now - 500,
            })
            .unwrap();

        assert_eq!(store.search_notifications(Some("mockups"), 10).len(), 1);
        assert_eq!(store.prune_notifications(now, 7).unwrap(), 1);
        assert_eq!(store.search_notifications(None, 10).len(), 1);

        // Compact + tamper test end-to-end.
        store.compact().unwrap();
        drop(store);

        let mut raw = std::fs::read(&path).unwrap();
        raw[40] ^= 0xFF;
        std::fs::write(&path, &raw).unwrap();
        assert!(matches!(
            DexStore::open(&path, test_key()),
            Err(StoreError::Tampered(_))
        ));

        let _ = std::fs::remove_file(&path);
    }
}
