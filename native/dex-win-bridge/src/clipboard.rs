//! Windows clipboard bridge supporting UTF-8 text, PNG/DIB images, password-manager privacy
//! flags (`ExcludeClipboardContentFromMonitorProcessing` / `CanIncludeInClipboardHistory`),
//! foreground window process name lookup, and pure-Rust DIB -> PNG conversion.

use serde::{Deserialize, Serialize};

/// Sanity cap for synced clipboard images (15 MiB per `docs/IMPLEMENTATION_PLAN.md`).
pub const MAX_CLIPBOARD_IMAGE_BYTES: usize = 15 * 1024 * 1024;

pub const FORMAT_EXCLUDE_MONITOR: &str = "ExcludeClipboardContentFromMonitorProcessing";
pub const FORMAT_CAN_INCLUDE_HISTORY: &str = "CanIncludeInClipboardHistory";
pub const FORMAT_CAN_UPLOAD_CLOUD: &str = "CanUploadClipboardContentToCloudHistory";

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ClipboardContentKind {
    Empty,
    Text,
    ImagePng,
}

/// Windows clipboard privacy markers set by password managers (1Password, Bitwarden, KeePassXC, etc.).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct ClipboardPrivacyFlags {
    pub exclude_from_monitor: bool,
    pub can_include_in_history: bool,
    pub can_upload_to_cloud: bool,
}

impl Default for ClipboardPrivacyFlags {
    fn default() -> Self {
        Self {
            exclude_from_monitor: false,
            can_include_in_history: true,
            can_upload_to_cloud: true,
        }
    }
}

impl ClipboardPrivacyFlags {
    /// Returns true if the source app marked the clipboard payload as sensitive/concealed.
    pub fn is_sensitive(&self) -> bool {
        self.exclude_from_monitor || !self.can_include_in_history
    }
}

/// Point-in-time snapshot of the desktop clipboard.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ClipboardSnapshot {
    pub sequence_number: u32,
    pub kind: ClipboardContentKind,
    #[serde(default)]
    pub text: Option<String>,
    #[serde(default)]
    pub png_bytes: Option<Vec<u8>>,
    #[serde(default)]
    pub source_process: Option<String>,
    pub privacy: ClipboardPrivacyFlags,
}

/// Normalizes a Windows process path (`C:\...\App.exe` -> `app`) for app-exclusion matching.
pub fn normalize_process_name(raw: &str) -> String {
    let lower = raw.trim().to_ascii_lowercase();
    let file = lower.rsplit(['\\', '/']).next().unwrap_or(&lower);
    file.strip_suffix(".exe").unwrap_or(file).to_string()
}

/// Evaluates whether a clipboard snapshot may be synced to paired devices.
pub fn should_sync_snapshot(snapshot: &ClipboardSnapshot, excluded_apps: &[String]) -> bool {
    if snapshot.kind == ClipboardContentKind::Empty {
        return false;
    }
    if snapshot.privacy.is_sensitive() {
        return false;
    }
    if let Some(proc_name) = snapshot.source_process.as_deref() {
        let norm = normalize_process_name(proc_name);
        if excluded_apps
            .iter()
            .any(|ex| normalize_process_name(ex) == norm)
        {
            return false;
        }
    }
    if let Some(png) = snapshot.png_bytes.as_ref()
        && png.len() > MAX_CLIPBOARD_IMAGE_BYTES
    {
        return false;
    }
    true
}

/// Converts a Windows `CF_DIB` (`BITMAPINFOHEADER` 24-bit BGR or 32-bit BGRA, BI_RGB) buffer
/// into a valid RGBA PNG byte stream with zero external image crate dependencies.
pub fn dib_to_png(dib: &[u8]) -> Result<Vec<u8>, String> {
    if dib.len() < 40 {
        return Err("DIB buffer smaller than 40-byte BITMAPINFOHEADER".to_string());
    }
    let header_size = u32::from_le_bytes([dib[0], dib[1], dib[2], dib[3]]) as usize;
    if header_size < 40 || header_size > dib.len() {
        return Err(format!("invalid DIB header size {header_size}"));
    }
    let width_i = i32::from_le_bytes([dib[4], dib[5], dib[6], dib[7]]);
    let height_i = i32::from_le_bytes([dib[8], dib[9], dib[10], dib[11]]);
    let bit_count = u16::from_le_bytes([dib[14], dib[15]]);
    let compression = u32::from_le_bytes([dib[16], dib[17], dib[18], dib[19]]);

    if width_i <= 0 || height_i == 0 {
        return Err("DIB dimensions must be non-zero".to_string());
    }
    if compression != 0 && compression != 3 {
        return Err(format!("unsupported DIB compression {compression}"));
    }
    if bit_count != 24 && bit_count != 32 {
        return Err(format!("unsupported DIB bit depth {bit_count}"));
    }

    let width = width_i as usize;
    let height = height_i.unsigned_abs() as usize;
    let top_down = height_i < 0;

    // BI_BITFIELDS (3) with 40-byte header places 12-byte color masks immediately after header.
    let mask_extra = if compression == 3 && header_size == 40 {
        12
    } else {
        0
    };
    let pixel_offset = header_size + mask_extra;
    let bytes_per_pixel = (bit_count / 8) as usize;
    let row_stride = (width * bytes_per_pixel).div_ceil(4) * 4;
    let needed = pixel_offset
        .checked_add(row_stride.checked_mul(height).ok_or("DIB size overflow")?)
        .ok_or("DIB offset overflow")?;
    if dib.len() < needed {
        return Err(format!(
            "truncated DIB pixel buffer: need {needed} bytes, got {}",
            dib.len()
        ));
    }

    let has_explicit_alpha = if bytes_per_pixel == 4 {
        (0..height).any(|y| {
            let row_start = pixel_offset + y * row_stride;
            (0..width).any(|x| dib[row_start + x * 4 + 3] != 0)
        })
    } else {
        false
    };

    let mut rgba = Vec::with_capacity(width * height * 4);
    for y in 0..height {
        let src_y = if top_down { y } else { height - 1 - y };
        let row_start = pixel_offset + src_y * row_stride;
        for x in 0..width {
            let px = row_start + x * bytes_per_pixel;
            let b = dib[px];
            let g = dib[px + 1];
            let r = dib[px + 2];
            let a = if bytes_per_pixel == 4 {
                if has_explicit_alpha { dib[px + 3] } else { 255 }
            } else {
                255
            };
            rgba.extend_from_slice(&[r, g, b, a]);
        }
    }

    encode_rgba_png(width as u32, height as u32, &rgba)
}

/// Minimal standard-compliant RGBA PNG encoder using uncompressed zlib stored blocks.
pub fn encode_rgba_png(width: u32, height: u32, rgba: &[u8]) -> Result<Vec<u8>, String> {
    let expected = (width as usize)
        .checked_mul(height as usize)
        .and_then(|p| p.checked_mul(4))
        .ok_or("PNG dimension overflow")?;
    if rgba.len() != expected {
        return Err(format!(
            "RGBA buffer mismatch: expected {expected} bytes, got {}",
            rgba.len()
        ));
    }

    let row_bytes = width as usize * 4;
    let mut scanlines = Vec::with_capacity((row_bytes + 1) * height as usize);
    for y in 0..height as usize {
        scanlines.push(0u8); // PNG filter type 0 (None)
        scanlines.extend_from_slice(&rgba[y * row_bytes..(y + 1) * row_bytes]);
    }

    // Zlib stream: CMF=0x78 (deflate, 32K window), FLG=0x01 (no dict, FCHECK valid: 0x7801 % 31 == 0)
    let mut zlib = Vec::with_capacity(scanlines.len() + 32);
    zlib.push(0x78);
    zlib.push(0x01);

    let mut pos = 0usize;
    let total = scanlines.len();
    loop {
        let remaining = total - pos;
        let chunk_len = remaining.min(65_535);
        let is_final = pos + chunk_len >= total;
        zlib.push(u8::from(is_final)); // BFINAL + BTYPE=00 (stored)
        let len16 = chunk_len as u16;
        zlib.extend_from_slice(&len16.to_le_bytes());
        zlib.extend_from_slice(&(!len16).to_le_bytes());
        zlib.extend_from_slice(&scanlines[pos..pos + chunk_len]);
        pos += chunk_len;
        if is_final {
            break;
        }
    }
    zlib.extend_from_slice(&adler32(&scanlines).to_be_bytes());

    let mut out = Vec::with_capacity(64 + zlib.len());
    out.extend_from_slice(&[0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A]);

    let mut ihdr = Vec::with_capacity(13);
    ihdr.extend_from_slice(&width.to_be_bytes());
    ihdr.extend_from_slice(&height.to_be_bytes());
    ihdr.push(8); // bit depth
    ihdr.push(6); // color type RGBA
    ihdr.push(0); // compression
    ihdr.push(0); // filter
    ihdr.push(0); // interlace
    write_png_chunk(&mut out, b"IHDR", &ihdr);
    write_png_chunk(&mut out, b"IDAT", &zlib);
    write_png_chunk(&mut out, b"IEND", &[]);
    Ok(out)
}

fn write_png_chunk(out: &mut Vec<u8>, tag: &[u8; 4], data: &[u8]) {
    out.extend_from_slice(&(data.len() as u32).to_be_bytes());
    out.extend_from_slice(tag);
    out.extend_from_slice(data);
    let mut crc = crc32_update(0xFFFF_FFFF, tag);
    crc = crc32_update(crc, data) ^ 0xFFFF_FFFF;
    out.extend_from_slice(&crc.to_be_bytes());
}

fn crc32_update(mut crc: u32, bytes: &[u8]) -> u32 {
    for &b in bytes {
        crc ^= u32::from(b);
        for _ in 0..8 {
            if (crc & 1) != 0 {
                crc = (crc >> 1) ^ 0xEDB8_8320;
            } else {
                crc >>= 1;
            }
        }
    }
    crc
}

fn adler32(bytes: &[u8]) -> u32 {
    const MOD: u32 = 65_521;
    let mut s1 = 1u32;
    let mut s2 = 0u32;
    for &b in bytes {
        s1 = (s1 + u32::from(b)) % MOD;
        s2 = (s2 + s1) % MOD;
    }
    (s2 << 16) | s1
}

/// Platform clipboard interface (implemented by Win32 backend on Windows and mock in tests).
pub trait ClipboardBackend: Send {
    fn read_snapshot(&self) -> Result<ClipboardSnapshot, String>;
    fn write_text(&mut self, text: &str) -> Result<(), String>;
    fn write_png(&mut self, png_bytes: &[u8]) -> Result<(), String>;
    fn foreground_process_name(&self) -> Option<String>;
}

/// Deterministic in-memory mock clipboard backend for cross-platform tests.
#[derive(Default)]
pub struct MockClipboardBackend {
    pub snapshot: Option<ClipboardSnapshot>,
    pub foreground_app: Option<String>,
    pub seq: u32,
}

impl ClipboardBackend for MockClipboardBackend {
    fn read_snapshot(&self) -> Result<ClipboardSnapshot, String> {
        Ok(self.snapshot.clone().unwrap_or(ClipboardSnapshot {
            sequence_number: self.seq,
            kind: ClipboardContentKind::Empty,
            text: None,
            png_bytes: None,
            source_process: self.foreground_app.clone(),
            privacy: ClipboardPrivacyFlags::default(),
        }))
    }

    fn write_text(&mut self, text: &str) -> Result<(), String> {
        self.seq = self.seq.wrapping_add(1);
        self.snapshot = Some(ClipboardSnapshot {
            sequence_number: self.seq,
            kind: ClipboardContentKind::Text,
            text: Some(text.to_string()),
            png_bytes: None,
            source_process: Some("DeX.exe".to_string()),
            privacy: ClipboardPrivacyFlags::default(),
        });
        Ok(())
    }

    fn write_png(&mut self, png_bytes: &[u8]) -> Result<(), String> {
        if png_bytes.len() > MAX_CLIPBOARD_IMAGE_BYTES {
            return Err("clipboard image exceeds 15 MiB limit".to_string());
        }
        self.seq = self.seq.wrapping_add(1);
        self.snapshot = Some(ClipboardSnapshot {
            sequence_number: self.seq,
            kind: ClipboardContentKind::ImagePng,
            text: None,
            png_bytes: Some(png_bytes.to_vec()),
            source_process: Some("DeX.exe".to_string()),
            privacy: ClipboardPrivacyFlags::default(),
        });
        Ok(())
    }

    fn foreground_process_name(&self) -> Option<String> {
        self.foreground_app.clone()
    }
}

/// Native Win32 clipboard reader/writer with password-manager exclusion flag detection.
#[cfg(target_os = "windows")]
pub struct WindowsClipboardBackend;

#[cfg(target_os = "windows")]
impl WindowsClipboardBackend {
    fn read_dword_format(fmt: u32) -> Option<u32> {
        use windows::Win32::Foundation::HGLOBAL;
        use windows::Win32::System::DataExchange::GetClipboardData;
        use windows::Win32::System::Memory::{GlobalLock, GlobalSize, GlobalUnlock};

        // SAFETY: Caller holds open Win32 clipboard handle via `OpenClipboard`.
        unsafe {
            let h = GetClipboardData(fmt).ok()?;
            let hglobal = HGLOBAL(h.0);
            if GlobalSize(hglobal) < 4 {
                return None;
            }
            let ptr = GlobalLock(hglobal) as *const u32;
            if ptr.is_null() {
                return None;
            }
            let val = *ptr;
            let _ = GlobalUnlock(hglobal);
            Some(val)
        }
    }

    fn read_raw_format(fmt: u32) -> Option<Vec<u8>> {
        use windows::Win32::Foundation::HGLOBAL;
        use windows::Win32::System::DataExchange::GetClipboardData;
        use windows::Win32::System::Memory::{GlobalLock, GlobalSize, GlobalUnlock};

        // SAFETY: Caller holds open Win32 clipboard handle via `OpenClipboard`.
        unsafe {
            let h = GetClipboardData(fmt).ok()?;
            let hglobal = HGLOBAL(h.0);
            let sz = GlobalSize(hglobal);
            if sz == 0 || sz > MAX_CLIPBOARD_IMAGE_BYTES {
                return None;
            }
            let ptr = GlobalLock(hglobal) as *const u8;
            if ptr.is_null() {
                return None;
            }
            let bytes = std::slice::from_raw_parts(ptr, sz).to_vec();
            let _ = GlobalUnlock(hglobal);
            Some(bytes)
        }
    }
}

#[cfg(target_os = "windows")]
struct ClipboardGuard;

#[cfg(target_os = "windows")]
impl Drop for ClipboardGuard {
    fn drop(&mut self) {
        use windows::Win32::System::DataExchange::CloseClipboard;
        // SAFETY: Guard is constructed strictly after a successful `OpenClipboard`.
        unsafe {
            let _ = CloseClipboard();
        }
    }
}

#[cfg(target_os = "windows")]
impl ClipboardBackend for WindowsClipboardBackend {
    fn read_snapshot(&self) -> Result<ClipboardSnapshot, String> {
        use windows::Win32::System::DataExchange::{
            GetClipboardSequenceNumber, IsClipboardFormatAvailable, OpenClipboard,
            RegisterClipboardFormatW,
        };
        use windows::core::HSTRING;

        const CF_UNICODETEXT: u32 = 13;
        const CF_DIB: u32 = 8;

        // SAFETY: Standard Win32 clipboard open/read/close sequence guarded by RAII `ClipboardGuard`.
        unsafe {
            let seq = GetClipboardSequenceNumber();
            let source_process = self.foreground_process_name();
            OpenClipboard(None).map_err(|e| format!("OpenClipboard failed: {e}"))?;
            let _guard = ClipboardGuard;

            let fmt_exclude = RegisterClipboardFormatW(&HSTRING::from(FORMAT_EXCLUDE_MONITOR));
            let fmt_history = RegisterClipboardFormatW(&HSTRING::from(FORMAT_CAN_INCLUDE_HISTORY));
            let fmt_cloud = RegisterClipboardFormatW(&HSTRING::from(FORMAT_CAN_UPLOAD_CLOUD));
            let fmt_png = RegisterClipboardFormatW(&HSTRING::from("PNG"));

            let exclude_from_monitor =
                fmt_exclude != 0 && IsClipboardFormatAvailable(fmt_exclude).is_ok();
            let can_include_in_history =
                if fmt_history != 0 && IsClipboardFormatAvailable(fmt_history).is_ok() {
                    Self::read_dword_format(fmt_history).unwrap_or(1) != 0
                } else {
                    true
                };
            let can_upload_to_cloud =
                if fmt_cloud != 0 && IsClipboardFormatAvailable(fmt_cloud).is_ok() {
                    Self::read_dword_format(fmt_cloud).unwrap_or(1) != 0
                } else {
                    true
                };

            let privacy = ClipboardPrivacyFlags {
                exclude_from_monitor,
                can_include_in_history,
                can_upload_to_cloud,
            };

            let mut kind = ClipboardContentKind::Empty;
            let mut text = None;
            let mut png_bytes = None;

            if !privacy.is_sensitive() {
                if fmt_png != 0 && IsClipboardFormatAvailable(fmt_png).is_ok() {
                    if let Some(raw_png) = Self::read_raw_format(fmt_png) {
                        kind = ClipboardContentKind::ImagePng;
                        png_bytes = Some(raw_png);
                    }
                } else if IsClipboardFormatAvailable(CF_DIB).is_ok() {
                    if let Some(dib) = Self::read_raw_format(CF_DIB)
                        && let Ok(encoded) = dib_to_png(&dib)
                    {
                        kind = ClipboardContentKind::ImagePng;
                        png_bytes = Some(encoded);
                    }
                } else if IsClipboardFormatAvailable(CF_UNICODETEXT).is_ok()
                    && let Some(raw_utf16) = Self::read_raw_format(CF_UNICODETEXT)
                {
                    let units: Vec<u16> = raw_utf16
                        .chunks_exact(2)
                        .map(|c| u16::from_le_bytes([c[0], c[1]]))
                        .take_while(|&u| u != 0)
                        .collect();
                    kind = ClipboardContentKind::Text;
                    text = Some(String::from_utf16_lossy(&units));
                }
            }

            Ok(ClipboardSnapshot {
                sequence_number: seq,
                kind,
                text,
                png_bytes,
                source_process,
                privacy,
            })
        }
    }

    fn write_text(&mut self, text: &str) -> Result<(), String> {
        use windows::Win32::Foundation::{GlobalFree, HANDLE};
        use windows::Win32::System::DataExchange::{
            EmptyClipboard, OpenClipboard, SetClipboardData,
        };
        use windows::Win32::System::Memory::{
            GMEM_MOVEABLE, GlobalAlloc, GlobalLock, GlobalUnlock,
        };

        const CF_UNICODETEXT: u32 = 13;
        let utf16: Vec<u16> = text.encode_utf16().chain(std::iter::once(0)).collect();
        let byte_len = utf16.len() * 2;

        // SAFETY: `ClipboardGuard` guarantees `CloseClipboard()` on all paths; `hglobal` is freed
        // unless ownership transfers to the OS via a successful `SetClipboardData`.
        unsafe {
            OpenClipboard(None).map_err(|e| format!("OpenClipboard failed: {e}"))?;
            let _guard = ClipboardGuard;
            let _ = EmptyClipboard();
            let hglobal = GlobalAlloc(GMEM_MOVEABLE, byte_len)
                .map_err(|e| format!("GlobalAlloc failed: {e}"))?;
            let ptr = GlobalLock(hglobal) as *mut u16;
            if ptr.is_null() {
                let _ = GlobalFree(hglobal);
                return Err("GlobalLock returned null".to_string());
            }
            std::ptr::copy_nonoverlapping(utf16.as_ptr(), ptr, utf16.len());
            let _ = GlobalUnlock(hglobal);

            match SetClipboardData(CF_UNICODETEXT, HANDLE(hglobal.0)) {
                Ok(_) => Ok(()),
                Err(e) => {
                    let _ = GlobalFree(hglobal);
                    Err(format!("SetClipboardData failed: {e}"))
                }
            }
        }
    }

    fn write_png(&mut self, png_bytes: &[u8]) -> Result<(), String> {
        use windows::Win32::Foundation::{GlobalFree, HANDLE};
        use windows::Win32::System::DataExchange::{
            EmptyClipboard, OpenClipboard, RegisterClipboardFormatW, SetClipboardData,
        };
        use windows::Win32::System::Memory::{
            GMEM_MOVEABLE, GlobalAlloc, GlobalLock, GlobalUnlock,
        };
        use windows::core::HSTRING;

        if png_bytes.len() > MAX_CLIPBOARD_IMAGE_BYTES {
            return Err("clipboard PNG exceeds 15 MiB limit".to_string());
        }

        // SAFETY: `ClipboardGuard` guarantees `CloseClipboard()` on all paths; `hglobal` is freed
        // unless ownership transfers to the OS via a successful `SetClipboardData`.
        unsafe {
            let fmt_png = RegisterClipboardFormatW(&HSTRING::from("PNG"));
            if fmt_png == 0 {
                return Err("RegisterClipboardFormatW(PNG) failed".to_string());
            }
            OpenClipboard(None).map_err(|e| format!("OpenClipboard failed: {e}"))?;
            let _guard = ClipboardGuard;
            let _ = EmptyClipboard();
            let hglobal = GlobalAlloc(GMEM_MOVEABLE, png_bytes.len())
                .map_err(|e| format!("GlobalAlloc failed: {e}"))?;
            let ptr = GlobalLock(hglobal) as *mut u8;
            if ptr.is_null() {
                let _ = GlobalFree(hglobal);
                return Err("GlobalLock returned null".to_string());
            }
            std::ptr::copy_nonoverlapping(png_bytes.as_ptr(), ptr, png_bytes.len());
            let _ = GlobalUnlock(hglobal);

            match SetClipboardData(fmt_png, HANDLE(hglobal.0)) {
                Ok(_) => Ok(()),
                Err(e) => {
                    let _ = GlobalFree(hglobal);
                    Err(format!("SetClipboardData PNG failed: {e}"))
                }
            }
        }
    }

    fn foreground_process_name(&self) -> Option<String> {
        use windows::Win32::Foundation::CloseHandle;
        use windows::Win32::System::Threading::{
            OpenProcess, PROCESS_NAME_FORMAT, PROCESS_QUERY_LIMITED_INFORMATION,
            QueryFullProcessImageNameW,
        };
        use windows::Win32::UI::WindowsAndMessaging::{
            GetForegroundWindow, GetWindowThreadProcessId,
        };
        use windows::core::PWSTR;

        // SAFETY: Queries full image path of foreground window's owning process and closes handle.
        unsafe {
            let hwnd = GetForegroundWindow();
            if hwnd.0.is_null() {
                return None;
            }
            let mut pid: u32 = 0;
            GetWindowThreadProcessId(hwnd, Some(&mut pid));
            if pid == 0 {
                return None;
            }
            let handle = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid).ok()?;
            let mut buf = vec![0u16; 512];
            let mut len = buf.len() as u32;
            let ok = QueryFullProcessImageNameW(
                handle,
                PROCESS_NAME_FORMAT(0),
                PWSTR(buf.as_mut_ptr()),
                &mut len,
            )
            .is_ok();
            let _ = CloseHandle(handle);
            if ok {
                Some(String::from_utf16_lossy(&buf[..len as usize]))
            } else {
                None
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn converts_windows_dib_to_valid_png_signature_and_chunks() {
        // 2x2 24-bit BGR bottom-up DIB (row stride = 8 bytes with 2-byte padding).
        let mut dib = vec![0u8; 40 + 16];
        dib[0..4].copy_from_slice(&40u32.to_le_bytes()); // biSize
        dib[4..8].copy_from_slice(&2i32.to_le_bytes()); // biWidth
        dib[8..12].copy_from_slice(&2i32.to_le_bytes()); // biHeight (bottom-up)
        dib[12..14].copy_from_slice(&1u16.to_le_bytes()); // biPlanes
        dib[14..16].copy_from_slice(&24u16.to_le_bytes()); // biBitCount
        // Bottom row: blue pixel, green pixel
        dib[40..46].copy_from_slice(&[255, 0, 0, 0, 255, 0]);
        // Top row: red pixel, white pixel
        dib[48..54].copy_from_slice(&[0, 0, 255, 255, 255, 255]);

        let png = dib_to_png(&dib).unwrap();
        assert_eq!(
            &png[0..8],
            &[0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A]
        );
        assert!(png.windows(4).any(|w| w == b"IHDR"));
        assert!(png.windows(4).any(|w| w == b"IDAT"));
        assert!(png.windows(4).any(|w| w == b"IEND"));
    }

    #[test]
    fn privacy_flags_and_excluded_apps_block_sensitive_sync() {
        let excluded = vec!["1Password.exe".to_string(), "keepassxc".to_string()];

        let sensitive = ClipboardSnapshot {
            sequence_number: 1,
            kind: ClipboardContentKind::Text,
            text: Some("secret-password".into()),
            png_bytes: None,
            source_process: Some("Chrome.exe".into()),
            privacy: ClipboardPrivacyFlags {
                exclude_from_monitor: true,
                ..ClipboardPrivacyFlags::default()
            },
        };
        assert!(!should_sync_snapshot(&sensitive, &excluded));

        let excluded_app = ClipboardSnapshot {
            sequence_number: 2,
            kind: ClipboardContentKind::Text,
            text: Some("vault".into()),
            png_bytes: None,
            source_process: Some(r"C:\Program Files\1Password\1Password.exe".into()),
            privacy: ClipboardPrivacyFlags::default(),
        };
        assert!(!should_sync_snapshot(&excluded_app, &excluded));

        let ok_clip = ClipboardSnapshot {
            sequence_number: 3,
            kind: ClipboardContentKind::Text,
            text: Some("https://dexstudios.app".into()),
            png_bytes: None,
            source_process: Some("msedge.exe".into()),
            privacy: ClipboardPrivacyFlags::default(),
        };
        assert!(should_sync_snapshot(&ok_clip, &excluded));
    }
}
