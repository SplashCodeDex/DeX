//! C-ABI (`extern "C"`) exports for `dex-media` so Swift/macOS, C/C++, and JNA callers
//! can share the exact same Rust hashing, NAL framing, pacing, and MP4 muxing engine.

use std::collections::HashMap;
use std::ffi::{CStr, CString, c_char};
use std::fs::File;
use std::io::BufWriter;
use std::path::Path;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Mutex, OnceLock};

use crate::hash::{Blake3Hasher, hash_bytes_hex, hash_file};
use crate::mp4::{AudioTrackConfig, Mp4Muxer, VideoTrackConfig};
use crate::nal::{VideoCodec, summarize_annex_b};
use crate::pacer::{JitterPacer, PacedFrame, PacerConfig, PushOutcome};

static NEXT_HANDLE: AtomicU64 = AtomicU64::new(1);

fn alloc_handle() -> u64 {
    NEXT_HANDLE.fetch_add(1, Ordering::Relaxed)
}

fn hasher_registry() -> &'static Mutex<HashMap<u64, Blake3Hasher>> {
    static MAP: OnceLock<Mutex<HashMap<u64, Blake3Hasher>>> = OnceLock::new();
    MAP.get_or_init(|| Mutex::new(HashMap::new()))
}

fn pacer_registry() -> &'static Mutex<HashMap<u64, JitterPacer>> {
    static MAP: OnceLock<Mutex<HashMap<u64, JitterPacer>>> = OnceLock::new();
    MAP.get_or_init(|| Mutex::new(HashMap::new()))
}

fn mp4_registry() -> &'static Mutex<HashMap<u64, Mp4Muxer<BufWriter<File>>>> {
    static MAP: OnceLock<Mutex<HashMap<u64, Mp4Muxer<BufWriter<File>>>>> = OnceLock::new();
    MAP.get_or_init(|| Mutex::new(HashMap::new()))
}

fn to_c_string(s: String) -> *mut c_char {
    CString::new(s)
        .map(CString::into_raw)
        .unwrap_or(std::ptr::null_mut())
}

/// Releases a NUL-terminated UTF-8 string returned by any `dex_media_*` function.
///
/// # Safety
/// `ptr` must be null or a pointer previously returned by `dex_media_*`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_media_free_string(ptr: *mut c_char) {
    if !ptr.is_null() {
        // SAFETY: Caller guarantees pointer came from `CString::into_raw`.
        unsafe { drop(CString::from_raw(ptr)) };
    }
}

/// Liveness check returning `1`.
#[unsafe(no_mangle)]
pub extern "C" fn dex_media_ping() -> i32 {
    1
}

/// Computes lowercase 64-char hex BLAKE3 digest for a raw byte slice.
///
/// # Safety
/// `data` must point to `len` readable bytes (or be null when `len == 0`).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_media_hash_bytes_hex(data: *const u8, len: usize) -> *mut c_char {
    let slice = if len == 0 {
        &[]
    } else if data.is_null() {
        return std::ptr::null_mut();
    } else {
        // SAFETY: Caller guarantees `data` is valid for `len` bytes.
        unsafe { std::slice::from_raw_parts(data, len) }
    };
    to_c_string(hash_bytes_hex(slice))
}

/// Streams a file from disk and returns its 64-char hex BLAKE3 digest (or null on I/O error).
///
/// # Safety
/// `path_utf8` must be a valid NUL-terminated UTF-8 C string.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_media_hash_file_hex(path_utf8: *const c_char) -> *mut c_char {
    if path_utf8.is_null() {
        return std::ptr::null_mut();
    }
    // SAFETY: Caller guarantees valid NUL-terminated string.
    let Ok(path_str) = unsafe { CStr::from_ptr(path_utf8) }.to_str() else {
        return std::ptr::null_mut();
    };
    match hash_file(Path::new(path_str)) {
        Ok(res) => to_c_string(res.blake3_hex),
        Err(_) => std::ptr::null_mut(),
    }
}

/// Allocates a streaming BLAKE3 hasher handle (`> 0`).
#[unsafe(no_mangle)]
pub extern "C" fn dex_media_hasher_new() -> u64 {
    let id = alloc_handle();
    hasher_registry()
        .lock()
        .expect("hasher registry poisoned")
        .insert(id, Blake3Hasher::new());
    id
}

/// Updates a streaming BLAKE3 hasher with `len` bytes. Returns `1` on success, `0` otherwise.
///
/// # Safety
/// `data` must be valid for `len` readable bytes (or null when `len == 0`).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_media_hasher_update(handle: u64, data: *const u8, len: usize) -> i32 {
    if len > 0 && data.is_null() {
        return 0;
    }
    let slice = if len == 0 {
        &[]
    } else {
        // SAFETY: Caller guarantees valid slice for `len` bytes.
        unsafe { std::slice::from_raw_parts(data, len) }
    };
    let mut map = hasher_registry().lock().expect("hasher registry poisoned");
    let Some(h) = map.get_mut(&handle) else {
        return 0;
    };
    h.update(slice);
    1
}

/// Finalizes and frees a streaming BLAKE3 hasher handle, returning its 64-char hex string.
#[unsafe(no_mangle)]
pub extern "C" fn dex_media_hasher_finalize_hex(handle: u64) -> *mut c_char {
    let removed = hasher_registry()
        .lock()
        .expect("hasher registry poisoned")
        .remove(&handle);
    match removed {
        Some(h) => to_c_string(h.finalize_hex()),
        None => std::ptr::null_mut(),
    }
}

/// Inspects an Annex-B buffer and returns a bitmask:
/// `bit 0 = is_keyframe`, `bit 1 = has_sps`, `bit 2 = has_pps`, `bit 3 = has_vps`,
/// upper bits (`>> 8`) = `nal_count`. Returns `-1` on invalid input.
///
/// # Safety
/// `data` must be valid for `len` readable bytes.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_media_inspect_annex_b(codec: u8, data: *const u8, len: usize) -> i64 {
    let Some(codec) = VideoCodec::from_u8(codec) else {
        return -1;
    };
    if len == 0 || data.is_null() {
        return 0;
    }
    // SAFETY: Caller guarantees `data` is readable for `len` bytes.
    let slice = unsafe { std::slice::from_raw_parts(data, len) };
    let s = summarize_annex_b(codec, slice);
    let mut flags: i64 = 0;
    if s.is_keyframe {
        flags |= 1 << 0;
    }
    if s.has_sps {
        flags |= 1 << 1;
    }
    if s.has_pps {
        flags |= 1 << 2;
    }
    if s.has_vps {
        flags |= 1 << 3;
    }
    flags | ((s.nal_count as i64) << 8)
}

/// Creates a native jitter buffer / frame pacer handle (`> 0`).
#[unsafe(no_mangle)]
pub extern "C" fn dex_media_pacer_create(
    min_delay_us: u64,
    max_delay_us: u64,
    target_fps: u32,
    max_buffered_frames: u32,
) -> u64 {
    let id = alloc_handle();
    let pacer = JitterPacer::new(PacerConfig {
        min_delay_us,
        max_delay_us,
        target_fps,
        max_buffered_frames: max_buffered_frames as usize,
    });
    pacer_registry()
        .lock()
        .expect("pacer registry poisoned")
        .insert(id, pacer);
    id
}

/// Pushes a frame into a [`JitterPacer`]. Returns `1` queued, `2` queued+evicted, `0` dropped late, `-1` invalid handle.
///
/// # Safety
/// `data` must point to `len` readable bytes (or be null when `len == 0`).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_media_pacer_push(
    handle: u64,
    seq: u32,
    pts_us: u64,
    arrival_us: u64,
    is_keyframe: u8,
    data: *const u8,
    len: usize,
) -> i32 {
    if len > 0 && data.is_null() {
        return -1;
    }
    let bytes = if len == 0 {
        Vec::new()
    } else {
        // SAFETY: Caller guarantees `data` is readable for `len` bytes.
        unsafe { std::slice::from_raw_parts(data, len) }.to_vec()
    };
    let mut map = pacer_registry().lock().expect("pacer registry poisoned");
    let Some(pacer) = map.get_mut(&handle) else {
        return -1;
    };
    match pacer.push(PacedFrame {
        seq,
        pts_us,
        arrival_us,
        is_keyframe: is_keyframe != 0,
        data: bytes,
    }) {
        PushOutcome::Queued => 1,
        PushOutcome::QueuedWithOverflowEviction { .. } => 2,
        PushOutcome::DroppedLate => 0,
    }
}

/// Pops the next ready frame at `now_us` into `out_buf` (up to `out_cap`).
/// Returns bytes written (`>= 0`), `-1` if no frame is ready, `-2` if buffer too small or invalid handle.
///
/// # Safety
/// `out_buf` must be writable for `out_cap` bytes; `out_pts_us` may be null.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_media_pacer_pop_ready(
    handle: u64,
    now_us: u64,
    out_buf: *mut u8,
    out_cap: usize,
    out_pts_us: *mut u64,
) -> i32 {
    let mut map = pacer_registry().lock().expect("pacer registry poisoned");
    let Some(pacer) = map.get_mut(&handle) else {
        return -2;
    };
    let Some(needed_len) = pacer.peek_ready_len(now_us) else {
        return -1;
    };
    if needed_len > out_cap || (out_buf.is_null() && needed_len > 0) {
        return -2;
    }
    let Some(frame) = pacer.pop_ready(now_us) else {
        return -1;
    };
    if !frame.data.is_empty() {
        // SAFETY: Caller guarantees `out_buf` is writable for `out_cap >= frame.data.len()`.
        unsafe {
            std::ptr::copy_nonoverlapping(frame.data.as_ptr(), out_buf, frame.data.len());
        }
    }
    if !out_pts_us.is_null() {
        // SAFETY: Caller guarantees `out_pts_us` is valid when non-null.
        unsafe { *out_pts_us = frame.pts_us };
    }
    frame.data.len() as i32
}

/// Destroys a [`JitterPacer`] handle.
#[unsafe(no_mangle)]
pub extern "C" fn dex_media_pacer_destroy(handle: u64) {
    pacer_registry()
        .lock()
        .expect("pacer registry poisoned")
        .remove(&handle);
}

/// Opens a streaming MP4 recording file on disk.
/// `audio_codec`: `0 = none`, `1 = Opus (48kHz)`, `2 = AAC-LC (48kHz stereo)`.
/// Returns handle `> 0` on success, `0` on failure.
///
/// # Safety
/// `path_utf8` must be a valid NUL-terminated UTF-8 string.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_media_mp4_create(
    path_utf8: *const c_char,
    width: u16,
    height: u16,
    fps: u32,
    audio_codec: u8,
    audio_sample_rate: u32,
    audio_channels: u16,
) -> u64 {
    if path_utf8.is_null() {
        return 0;
    }
    // SAFETY: Caller guarantees valid NUL-terminated C string.
    let Ok(path_str) = unsafe { CStr::from_ptr(path_utf8) }.to_str() else {
        return 0;
    };
    let Ok(file) = File::create(path_str) else {
        return 0;
    };
    let audio_cfg = match audio_codec {
        1 => Some(AudioTrackConfig::Opus {
            sample_rate: audio_sample_rate.max(8_000),
            channels: audio_channels.max(1),
            pre_skip: 312,
        }),
        2 => Some(AudioTrackConfig::AacLc {
            sample_rate: audio_sample_rate.max(8_000),
            channels: audio_channels.max(1),
            audio_specific_config: vec![0x11, 0x90],
        }),
        _ => None,
    };
    let Ok(muxer) = Mp4Muxer::new(
        BufWriter::new(file),
        VideoTrackConfig { width, height, fps },
        audio_cfg,
    ) else {
        return 0;
    };
    let id = alloc_handle();
    mp4_registry()
        .lock()
        .expect("mp4 registry poisoned")
        .insert(id, muxer);
    id
}

/// Writes one H.264 Annex-B video frame into an open MP4 recording handle. Returns `>= 0` bytes written, or `-1` on error.
///
/// # Safety
/// `data` must point to `len` readable bytes.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_media_mp4_write_video_annex_b(
    handle: u64,
    pts_us: u64,
    data: *const u8,
    len: usize,
) -> i32 {
    if data.is_null() || len == 0 {
        return -1;
    }
    // SAFETY: Caller guarantees readable buffer of `len` bytes.
    let slice = unsafe { std::slice::from_raw_parts(data, len) };
    let mut map = mp4_registry().lock().expect("mp4 registry poisoned");
    let Some(muxer) = map.get_mut(&handle) else {
        return -1;
    };
    muxer
        .write_video_annex_b(pts_us, slice)
        .map(|n| n as i32)
        .unwrap_or(-1)
}

/// Writes one raw audio frame into an open MP4 recording handle. Returns `>= 0` bytes written, or `-1` on error.
///
/// # Safety
/// `data` must point to `len` readable bytes.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_media_mp4_write_audio(
    handle: u64,
    pts_us: u64,
    data: *const u8,
    len: usize,
) -> i32 {
    if data.is_null() || len == 0 {
        return -1;
    }
    // SAFETY: Caller guarantees readable buffer of `len` bytes.
    let slice = unsafe { std::slice::from_raw_parts(data, len) };
    let mut map = mp4_registry().lock().expect("mp4 registry poisoned");
    let Some(muxer) = map.get_mut(&handle) else {
        return -1;
    };
    muxer
        .write_audio_frame(pts_us, slice)
        .map(|n| n as i32)
        .unwrap_or(-1)
}

/// Finalizes and closes an open MP4 recording handle. Returns `1` on success, `0` on failure.
#[unsafe(no_mangle)]
pub extern "C" fn dex_media_mp4_finish(handle: u64) -> i32 {
    let removed = mp4_registry()
        .lock()
        .expect("mp4 registry poisoned")
        .remove(&handle);
    match removed {
        Some(muxer) => i32::from(muxer.finish().is_ok()),
        None => 0,
    }
}

/// Aborts and drops an open MP4 recording handle without writing `moov`.
#[unsafe(no_mangle)]
pub extern "C" fn dex_media_mp4_abort(handle: u64) {
    mp4_registry()
        .lock()
        .expect("mp4 registry poisoned")
        .remove(&handle);
}

pub(crate) fn internal_hasher_new() -> u64 {
    dex_media_hasher_new()
}

pub(crate) fn internal_hasher_update(handle: u64, data: &[u8]) -> bool {
    let mut map = hasher_registry().lock().expect("hasher registry poisoned");
    let Some(h) = map.get_mut(&handle) else {
        return false;
    };
    h.update(data);
    true
}

pub(crate) fn internal_hasher_finalize(handle: u64) -> Option<String> {
    hasher_registry()
        .lock()
        .expect("hasher registry poisoned")
        .remove(&handle)
        .map(|h| h.finalize_hex())
}

pub(crate) fn internal_pacer_create(
    min_delay_us: u64,
    max_delay_us: u64,
    target_fps: u32,
    max_buffered_frames: usize,
) -> u64 {
    dex_media_pacer_create(
        min_delay_us,
        max_delay_us,
        target_fps,
        max_buffered_frames as u32,
    )
}

pub(crate) fn internal_pacer_push(
    handle: u64,
    seq: u32,
    pts_us: u64,
    arrival_us: u64,
    is_keyframe: bool,
    data: Vec<u8>,
) -> i32 {
    let mut map = pacer_registry().lock().expect("pacer registry poisoned");
    let Some(pacer) = map.get_mut(&handle) else {
        return -1;
    };
    match pacer.push(PacedFrame {
        seq,
        pts_us,
        arrival_us,
        is_keyframe,
        data,
    }) {
        PushOutcome::Queued => 1,
        PushOutcome::QueuedWithOverflowEviction { .. } => 2,
        PushOutcome::DroppedLate => 0,
    }
}

pub(crate) fn internal_pacer_pop_ready(handle: u64, now_us: u64) -> Option<PacedFrame> {
    pacer_registry()
        .lock()
        .expect("pacer registry poisoned")
        .get_mut(&handle)?
        .pop_ready(now_us)
}

pub(crate) fn internal_mp4_create(
    path: &str,
    width: u16,
    height: u16,
    fps: u32,
    audio_codec: u8,
    audio_sample_rate: u32,
    audio_channels: u16,
) -> u64 {
    let Ok(cpath) = CString::new(path) else {
        return 0;
    };
    // SAFETY: `cpath` is a valid NUL-terminated UTF-8 string.
    unsafe {
        dex_media_mp4_create(
            cpath.as_ptr(),
            width,
            height,
            fps,
            audio_codec,
            audio_sample_rate,
            audio_channels,
        )
    }
}

pub(crate) fn internal_mp4_write_video(handle: u64, pts_us: u64, data: &[u8]) -> i32 {
    let mut map = mp4_registry().lock().expect("mp4 registry poisoned");
    let Some(muxer) = map.get_mut(&handle) else {
        return -1;
    };
    muxer
        .write_video_annex_b(pts_us, data)
        .map(|n| n as i32)
        .unwrap_or(-1)
}

pub(crate) fn internal_mp4_write_audio(handle: u64, pts_us: u64, data: &[u8]) -> i32 {
    let mut map = mp4_registry().lock().expect("mp4 registry poisoned");
    let Some(muxer) = map.get_mut(&handle) else {
        return -1;
    };
    muxer
        .write_audio_frame(pts_us, data)
        .map(|n| n as i32)
        .unwrap_or(-1)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn c_abi_hasher_pacer_and_mp4_roundtrip() {
        assert_eq!(dex_media_ping(), 1);

        let h = dex_media_hasher_new();
        assert!(h > 0);
        unsafe {
            assert_eq!(dex_media_hasher_update(h, b"dex".as_ptr(), 3), 1);
            let hex_ptr = dex_media_hasher_finalize_hex(h);
            assert!(!hex_ptr.is_null());
            let hex = CStr::from_ptr(hex_ptr).to_str().unwrap().to_string();
            dex_media_free_string(hex_ptr);
            assert_eq!(hex, hash_bytes_hex(b"dex"));
        }

        let p = dex_media_pacer_create(5_000, 50_000, 60, 4);
        assert!(p > 0);
        let payload = [1u8, 2, 3, 4];
        unsafe {
            assert_eq!(
                dex_media_pacer_push(p, 1, 0, 100_000, 1, payload.as_ptr(), payload.len()),
                1
            );
            // Undersized buffer returns -2 WITHOUT dropping the ready frame.
            let mut tiny = [0u8; 2];
            assert_eq!(
                dex_media_pacer_pop_ready(
                    p,
                    110_000,
                    tiny.as_mut_ptr(),
                    tiny.len(),
                    std::ptr::null_mut()
                ),
                -2
            );
            // Subsequent call with sufficient buffer still receives the intact frame.
            let mut out = [0u8; 16];
            let mut pts = 99u64;
            let n = dex_media_pacer_pop_ready(p, 110_000, out.as_mut_ptr(), out.len(), &mut pts);
            assert_eq!(n, 4);
            assert_eq!(pts, 0);
            assert_eq!(&out[..4], &payload);
        }
        dex_media_pacer_destroy(p);
    }
}
