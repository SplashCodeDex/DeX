//! C-ABI (`extern "C"`) exports for `dex-store`.
//!
//! Structured inputs and outputs cross the FFI boundary as UTF-8 JSON strings so desktop
//! Swift/C/JNA and Kotlin JNI callers share one zero-ambiguity schema.

use std::collections::HashMap;
use std::ffi::{CStr, CString, c_char};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Mutex, OnceLock};

use crate::crypto::{KEY_LEN, StoreKey};
use crate::models::{
    ClipboardItem, ClipboardPolicy, NotificationRecord, PhotoBackupRecord, QueueItem,
    QueueItemState, QueueLane, TimelineEntry, TimelineQuery,
};
use crate::store::DexStore;

static NEXT_STORE_HANDLE: AtomicU64 = AtomicU64::new(1);

fn registry() -> &'static Mutex<HashMap<u64, DexStore>> {
    static MAP: OnceLock<Mutex<HashMap<u64, DexStore>>> = OnceLock::new();
    MAP.get_or_init(|| Mutex::new(HashMap::new()))
}

fn last_error_slot() -> &'static Mutex<Option<String>> {
    static ERR: OnceLock<Mutex<Option<String>>> = OnceLock::new();
    ERR.get_or_init(|| Mutex::new(None))
}

pub(crate) fn set_last_error(msg: impl Into<String>) {
    *last_error_slot().lock().expect("last_error poisoned") = Some(msg.into());
}

pub(crate) fn get_last_error() -> Option<String> {
    last_error_slot()
        .lock()
        .expect("last_error poisoned")
        .clone()
}

fn to_c_string(s: String) -> *mut c_char {
    CString::new(s)
        .map(CString::into_raw)
        .unwrap_or(std::ptr::null_mut())
}

unsafe fn from_c_str(ptr: *const c_char) -> Option<String> {
    if ptr.is_null() {
        return None;
    }
    // SAFETY: Caller guarantees valid NUL-terminated UTF-8 string.
    unsafe { CStr::from_ptr(ptr) }
        .to_str()
        .ok()
        .map(ToOwned::to_owned)
}

/// Frees a UTF-8 string returned by any `dex_store_*` function.
///
/// # Safety
/// `ptr` must be null or previously allocated by `dex_store_*`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_store_free_string(ptr: *mut c_char) {
    if !ptr.is_null() {
        // SAFETY: Pointer originated from `CString::into_raw`.
        unsafe { drop(CString::from_raw(ptr)) };
    }
}

/// Liveness check returning `1`.
#[unsafe(no_mangle)]
pub extern "C" fn dex_store_ping() -> i32 {
    1
}

/// Returns the most recent store diagnostic error string, or null.
#[unsafe(no_mangle)]
pub extern "C" fn dex_store_last_error() -> *mut c_char {
    get_last_error()
        .map(to_c_string)
        .unwrap_or(std::ptr::null_mut())
}

pub(crate) fn open_store_internal(path: &str, key_bytes: &[u8]) -> u64 {
    let key = match StoreKey::try_from_slice(key_bytes) {
        Ok(k) => k,
        Err(e) => {
            set_last_error(e.to_string());
            return 0;
        }
    };
    match DexStore::open(path, key) {
        Ok(store) => {
            let id = NEXT_STORE_HANDLE.fetch_add(1, Ordering::Relaxed);
            registry()
                .lock()
                .expect("store registry poisoned")
                .insert(id, store);
            id
        }
        Err(e) => {
            set_last_error(e.to_string());
            0
        }
    }
}

pub(crate) fn close_store_internal(handle: u64) {
    registry()
        .lock()
        .expect("store registry poisoned")
        .remove(&handle);
}

pub(crate) fn compact_store_internal(handle: u64) -> bool {
    let mut map = registry().lock().expect("store registry poisoned");
    let Some(store) = map.get_mut(&handle) else {
        set_last_error("invalid store handle");
        return false;
    };
    match store.compact() {
        Ok(()) => true,
        Err(e) => {
            set_last_error(e.to_string());
            false
        }
    }
}

pub(crate) fn with_store<R>(
    handle: u64,
    f: impl FnOnce(&mut DexStore) -> Result<R, String>,
) -> Option<R> {
    let mut map = registry().lock().expect("store registry poisoned");
    let Some(store) = map.get_mut(&handle) else {
        set_last_error("invalid store handle");
        return None;
    };
    match f(store) {
        Ok(v) => Some(v),
        Err(err) => {
            set_last_error(err);
            None
        }
    }
}

pub(crate) fn clipboard_set_policy_json(handle: u64, json: &str) -> bool {
    with_store(handle, |s| {
        let policy: ClipboardPolicy = serde_json::from_str(json).map_err(|e| e.to_string())?;
        s.set_clipboard_policy(policy).map_err(|e| e.to_string())
    })
    .is_some()
}

pub(crate) fn clipboard_insert_json(handle: u64, item_json: &str, now_ms: i64) -> Option<String> {
    with_store(handle, |s| {
        let item: ClipboardItem = serde_json::from_str(item_json).map_err(|e| e.to_string())?;
        let outcome = s
            .insert_clipboard_item(item, now_ms)
            .map_err(|e| e.to_string())?;
        serde_json::to_string(&outcome).map_err(|e| e.to_string())
    })
}

pub(crate) fn clipboard_list_json(
    handle: u64,
    query: Option<&str>,
    now_ms: i64,
    limit: usize,
) -> Option<String> {
    with_store(handle, |s| {
        let items = s.list_clipboard(query, now_ms, limit);
        serde_json::to_string(&items).map_err(|e| e.to_string())
    })
}

pub(crate) fn clipboard_set_pin_internal(handle: u64, id: &str, pinned: bool) -> bool {
    with_store(handle, |s| {
        s.set_clipboard_pin(id, pinned).map_err(|e| e.to_string())
    })
    .unwrap_or(false)
}

pub(crate) fn clipboard_reorder_pins_json(handle: u64, ids_json: &str) -> bool {
    with_store(handle, |s| {
        let ids: Vec<String> = serde_json::from_str(ids_json).map_err(|e| e.to_string())?;
        s.reorder_clipboard_pins(&ids).map_err(|e| e.to_string())
    })
    .is_some()
}

pub(crate) fn timeline_upsert_json(handle: u64, entry_json: &str) -> bool {
    with_store(handle, |s| {
        let entry: TimelineEntry = serde_json::from_str(entry_json).map_err(|e| e.to_string())?;
        s.upsert_timeline_entry(entry).map_err(|e| e.to_string())
    })
    .is_some()
}

pub(crate) fn timeline_query_json(handle: u64, query_json: &str) -> Option<String> {
    with_store(handle, |s| {
        let query: TimelineQuery = if query_json.trim().is_empty() {
            TimelineQuery::default()
        } else {
            serde_json::from_str(query_json).map_err(|e| e.to_string())?
        };
        let grouped = s.query_timeline_grouped(&query);
        serde_json::to_string(&grouped).map_err(|e| e.to_string())
    })
}

pub(crate) fn queue_enqueue_json(handle: u64, item_json: &str) -> bool {
    with_store(handle, |s| {
        let item: QueueItem = serde_json::from_str(item_json).map_err(|e| e.to_string())?;
        s.enqueue_offline(item).map_err(|e| e.to_string())
    })
    .is_some()
}

pub(crate) fn queue_next_drain_json(
    handle: u64,
    target_fp: &str,
    lane_code: i32,
    now_ms: i64,
    limit: usize,
) -> Option<String> {
    let lane = if lane_code == 0 {
        QueueLane::Control
    } else {
        QueueLane::Data
    };
    with_store(handle, |s| {
        let batch = s
            .next_drain_batch(target_fp, lane, now_ms, limit)
            .map_err(|e| e.to_string())?;
        serde_json::to_string(&batch).map_err(|e| e.to_string())
    })
}

pub(crate) fn queue_verify_integrity_json(handle: u64, queue_id: &str) -> Option<String> {
    with_store(handle, |s| {
        let res = s
            .verify_queue_item_integrity(queue_id)
            .map_err(|e| e.to_string())?;
        serde_json::to_string(&res).map_err(|e| e.to_string())
    })
}

pub(crate) fn queue_cancel_internal(handle: u64, queue_id: &str) -> bool {
    with_store(handle, |s| {
        s.cancel_queue_item(queue_id).map_err(|e| e.to_string())
    })
    .unwrap_or(false)
}

pub(crate) fn queue_cancel_all_internal(handle: u64, target_fp: Option<&str>) -> i32 {
    with_store(handle, |s| {
        s.cancel_all_queue(target_fp).map_err(|e| e.to_string())
    })
    .map(|n| n as i32)
    .unwrap_or(-1)
}

pub(crate) fn queue_mark_delivered_internal(handle: u64, queue_id: &str) -> bool {
    with_store(handle, |s| {
        s.update_queue_state(queue_id, QueueItemState::Delivered)
            .map_err(|e| e.to_string())
    })
    .unwrap_or(false)
}

pub(crate) fn photo_record_backup_json(handle: u64, record_json: &str) -> bool {
    with_store(handle, |s| {
        let rec: PhotoBackupRecord =
            serde_json::from_str(record_json).map_err(|e| e.to_string())?;
        s.record_photo_backup(rec).map_err(|e| e.to_string())
    })
    .is_some()
}

pub(crate) fn photo_find_backup_internal(
    handle: u64,
    media_id: &str,
    byte_size: u64,
    mtime_ms: i64,
    blake3_hex: Option<&str>,
) -> Option<String> {
    with_store(handle, |s| {
        Ok(s.find_existing_photo_backup(media_id, byte_size, mtime_ms, blake3_hex))
    })
    .flatten()
}

pub(crate) fn notif_record_json(handle: u64, notif_json: &str) -> bool {
    with_store(handle, |s| {
        let rec: NotificationRecord =
            serde_json::from_str(notif_json).map_err(|e| e.to_string())?;
        s.record_dismissed_notification(rec)
            .map_err(|e| e.to_string())
    })
    .is_some()
}

pub(crate) fn notif_search_json(handle: u64, query: Option<&str>, limit: usize) -> Option<String> {
    with_store(handle, |s| {
        let items = s.search_notifications(query, limit);
        serde_json::to_string(&items).map_err(|e| e.to_string())
    })
}

/// Opens an encrypted store using a 32-byte symmetric key. Returns handle `> 0` or `0` on error.
///
/// # Safety
/// `path_utf8` must be valid NUL-terminated UTF-8 and `key32` must point to 32 readable bytes.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_store_open(path_utf8: *const c_char, key32: *const u8) -> u64 {
    if key32.is_null() {
        set_last_error("null key pointer");
        return 0;
    }
    // SAFETY: Caller guarantees valid NUL-terminated path and 32-byte key.
    let Some(path) = (unsafe { from_c_str(path_utf8) }) else {
        set_last_error("invalid UTF-8 store path");
        return 0;
    };
    let key_slice = unsafe { std::slice::from_raw_parts(key32, KEY_LEN) };
    open_store_internal(&path, key_slice)
}

/// Closes and releases a store handle.
#[unsafe(no_mangle)]
pub extern "C" fn dex_store_close(handle: u64) {
    close_store_internal(handle);
}

/// Compacts the encrypted WAL into a fresh atomic snapshot. Returns `1` on success, `0` on failure.
#[unsafe(no_mangle)]
pub extern "C" fn dex_store_compact(handle: u64) -> i32 {
    i32::from(compact_store_internal(handle))
}

/// Inserts a JSON-encoded [`ClipboardItem`] and returns a JSON-encoded [`ClipboardInsertOutcome`].
///
/// # Safety
/// `item_json` must be a valid NUL-terminated UTF-8 C string.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_store_clipboard_insert(
    handle: u64,
    item_json: *const c_char,
    now_ms: i64,
) -> *mut c_char {
    // SAFETY: Validated by caller.
    let Some(json) = (unsafe { from_c_str(item_json) }) else {
        return std::ptr::null_mut();
    };
    clipboard_insert_json(handle, &json, now_ms)
        .map(to_c_string)
        .unwrap_or(std::ptr::null_mut())
}

/// Lists clipboard items (pinned first, then newest) matching optional `query_utf8`, as JSON.
///
/// # Safety
/// `query_utf8` may be null or a valid NUL-terminated UTF-8 string.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_store_clipboard_list(
    handle: u64,
    query_utf8: *const c_char,
    now_ms: i64,
    limit: u32,
) -> *mut c_char {
    // SAFETY: Nullable checked inside `from_c_str`.
    let q = unsafe { from_c_str(query_utf8) };
    clipboard_list_json(handle, q.as_deref(), now_ms, limit as usize)
        .map(to_c_string)
        .unwrap_or(std::ptr::null_mut())
}

/// Queries day-grouped Unified Timeline entries using a JSON-encoded [`TimelineQuery`].
///
/// # Safety
/// `query_json` may be null or valid NUL-terminated UTF-8 JSON.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_store_timeline_query(
    handle: u64,
    query_json: *const c_char,
) -> *mut c_char {
    // SAFETY: Nullable checked inside `from_c_str`.
    let q = unsafe { from_c_str(query_json) }.unwrap_or_default();
    timeline_query_json(handle, &q)
        .map(to_c_string)
        .unwrap_or(std::ptr::null_mut())
}

/// Enqueues a JSON-encoded offline queue item. Returns `1` on success, `0` on failure.
///
/// # Safety
/// `item_json` must be valid NUL-terminated UTF-8 JSON.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_store_queue_enqueue(handle: u64, item_json: *const c_char) -> i32 {
    // SAFETY: Validated by caller.
    let Some(json) = (unsafe { from_c_str(item_json) }) else {
        return 0;
    };
    i32::from(queue_enqueue_json(handle, &json))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn c_abi_store_open_insert_list_compact_and_close() {
        assert_eq!(dex_store_ping(), 1);

        let path = std::env::temp_dir().join(format!("dex-store-ffi-{}.dexdb", std::process::id()));
        let _ = std::fs::remove_file(&path);
        let cpath = CString::new(path.to_str().unwrap()).unwrap();
        let key = [0x55u8; KEY_LEN];

        unsafe {
            let h = dex_store_open(cpath.as_ptr(), key.as_ptr());
            assert!(h > 0);

            let clip = CString::new(
                r#"{"id":"ffi-1","kind":"text","text":"hello ffi store","created_at_ms":1000}"#,
            )
            .unwrap();
            let outcome_ptr = dex_store_clipboard_insert(h, clip.as_ptr(), 1000);
            assert!(!outcome_ptr.is_null());
            let outcome = CStr::from_ptr(outcome_ptr).to_str().unwrap().to_string();
            dex_store_free_string(outcome_ptr);
            assert_eq!(outcome, "\"stored\"");

            let q = CString::new("ffi").unwrap();
            let list_ptr = dex_store_clipboard_list(h, q.as_ptr(), 1000, 10);
            assert!(!list_ptr.is_null());
            let list_json = CStr::from_ptr(list_ptr).to_str().unwrap().to_string();
            dex_store_free_string(list_ptr);
            assert!(list_json.contains("hello ffi store"));

            assert_eq!(dex_store_compact(h), 1);
            dex_store_close(h);
        }

        let _ = std::fs::remove_file(&path);
    }
}
