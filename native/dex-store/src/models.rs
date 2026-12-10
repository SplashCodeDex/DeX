//! Domain data models, privacy guards, OTP detection, and file-integrity helpers for `dex-store`.

use std::path::Path;
use std::time::UNIX_EPOCH;

use serde::{Deserialize, Serialize};

/// Default offline queue TTL for control items (clipboard clips & Handoff links): 24 hours.
pub const CONTROL_QUEUE_TTL_MS: i64 = 24 * 60 * 60 * 1000;

/// Default offline queue TTL for data items (files & images): 7 days.
pub const DATA_QUEUE_TTL_MS: i64 = 7 * 24 * 60 * 60 * 1000;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ClipboardKind {
    Text,
    Image,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ClipboardItem {
    pub id: String,
    pub kind: ClipboardKind,
    #[serde(default)]
    pub text: Option<String>,
    #[serde(default)]
    pub mime: Option<String>,
    #[serde(default)]
    pub blob_path: Option<String>,
    #[serde(default)]
    pub source_device: Option<String>,
    #[serde(default)]
    pub source_app: Option<String>,
    pub created_at_ms: i64,
    #[serde(default)]
    pub expires_at_ms: Option<i64>,
    #[serde(default)]
    pub pinned: bool,
    #[serde(default)]
    pub pin_order: i64,
    #[serde(default)]
    pub sensitive: bool,
    #[serde(default)]
    pub incognito: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ClipboardPolicy {
    /// Maximum unpinned items retained (e.g., 10 for Free, 5000 for Pro).
    pub max_items: usize,
    /// Optional default TTL in ms for newly inserted items without an explicit expiry.
    pub default_ttl_ms: Option<i64>,
    /// Case-insensitive process names / macOS bundle IDs excluded from history.
    pub excluded_apps: Vec<String>,
    /// When true, clips still sync live over `/ws` but are NEVER persisted to history/timeline.
    pub incognito_enabled: bool,
}

impl Default for ClipboardPolicy {
    fn default() -> Self {
        Self {
            max_items: 500,
            default_ttl_ms: Some(30 * 24 * 60 * 60 * 1000),
            excluded_apps: Vec::new(),
            incognito_enabled: false,
        }
    }
}

/// Outcome of attempting to store a clipboard clip after applying DeX privacy rules.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ClipboardInsertOutcome {
    Stored,
    SkippedIncognito,
    SkippedSensitive,
    SkippedOtp,
    SkippedExcludedApp,
}

/// Heuristic privacy guard keeping 6–8 digit 2FA / OTP verification codes out of saved history.
pub fn is_likely_otp(text: &str) -> bool {
    let trimmed = text.trim();
    if trimmed.is_empty() || trimmed.len() > 160 {
        return false;
    }

    // 1. Bare 6–8 digit code or formatted with a single space/hyphen (e.g., "482 910", "482-910").
    let compact: String = trimmed
        .chars()
        .filter(|c| !matches!(c, ' ' | '-' | '\u{00A0}'))
        .collect();
    if (6..=8).contains(&compact.len())
        && compact.chars().all(|c| c.is_ascii_digit())
        && trimmed
            .chars()
            .all(|c| c.is_ascii_digit() || matches!(c, ' ' | '-' | '\u{00A0}'))
    {
        return true;
    }

    // 2. Short SMS/app verification message containing an OTP keyword and a 6–8 digit token.
    let lower = trimmed.to_lowercase();
    let has_keyword = [
        "otp",
        "2fa",
        "verification code",
        "security code",
        "one-time",
        "one time",
        "passcode",
        "login code",
        "auth code",
        "confirm code",
        "g-",
    ]
    .iter()
    .any(|kw| lower.contains(kw));
    if has_keyword {
        let has_digit_token = trimmed
            .split(|c: char| !c.is_ascii_alphanumeric())
            .any(|tok| {
                let digits = tok
                    .strip_prefix('G')
                    .or_else(|| tok.strip_prefix('g'))
                    .unwrap_or(tok);
                (6..=8).contains(&digits.len()) && digits.chars().all(|c| c.is_ascii_digit())
            });
        if has_digit_token {
            return true;
        }
    }

    false
}

/// Normalizes process names (stripping paths / `.exe`) or bundle IDs for case-insensitive matching.
pub fn normalize_app_id(raw: &str) -> String {
    let trimmed = raw.trim().to_ascii_lowercase();
    let base = trimmed.rsplit(['\\', '/']).next().unwrap_or(&trimmed);
    base.strip_suffix(".exe").unwrap_or(base).to_string()
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TimelineKind {
    File,
    Clip,
    Handoff,
    Notification,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct TimelineEntry {
    pub id: String,
    pub kind: TimelineKind,
    pub title: String,
    #[serde(default)]
    pub body: String,
    pub device_id: String,
    #[serde(default)]
    pub device_name: String,
    pub timestamp_ms: i64,
    #[serde(default)]
    pub metadata_json: Option<String>,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct TimelineQuery {
    #[serde(default)]
    pub kind: Option<TimelineKind>,
    #[serde(default)]
    pub device_id: Option<String>,
    #[serde(default)]
    pub search: Option<String>,
    #[serde(default)]
    pub limit: Option<usize>,
    #[serde(default)]
    pub offset: Option<usize>,
    /// Local timezone offset in seconds east of UTC for day grouping (`YYYY-MM-DD`).
    #[serde(default)]
    pub tz_offset_secs: i32,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct TimelineDayGroup {
    pub day_key: String,
    pub entries: Vec<TimelineEntry>,
}

/// Converts a Unix timestamp in milliseconds plus timezone offset into `"YYYY-MM-DD"`.
pub fn format_day_key(timestamp_ms: i64, tz_offset_secs: i32) -> String {
    let secs = timestamp_ms.div_euclid(1000) + i64::from(tz_offset_secs);
    let days = secs.div_euclid(86_400);
    // Howard Hinnant's civil_from_days algorithm (proleptic Gregorian calendar).
    let z = days + 719_468;
    let era = z.div_euclid(146_097);
    let doe = (z - era * 146_097) as u64;
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146_096) / 365;
    let y = yoe as i64 + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let year = y + i64::from(m <= 2);
    format!("{year:04}-{m:02}-{d:02}")
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum QueueLane {
    /// Clipboard pushes and Handoff links (never blocked behind multi-GB files).
    Control,
    /// Files, photos, and media transfers.
    Data,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum QueueItemState {
    Pending,
    InFlight,
    FailedIntegrity,
    Cancelled,
    Delivered,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct QueueItem {
    pub queue_id: String,
    pub lane: QueueLane,
    pub target_fingerprint: String,
    pub kind: String,
    pub payload_ref: String,
    #[serde(default)]
    pub file_path: Option<String>,
    #[serde(default)]
    pub mtime_ms: Option<i64>,
    #[serde(default)]
    pub byte_size: Option<u64>,
    pub created_at_ms: i64,
    pub expires_at_ms: i64,
    pub state: QueueItemState,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "status", rename_all = "snake_case")]
pub enum FileIntegrityResult {
    NotAFile,
    Valid,
    Missing,
    Modified {
        expected_size: u64,
        actual_size: u64,
        expected_mtime_ms: i64,
        actual_mtime_ms: i64,
    },
}

/// Verifies a queued file's size and modification timestamp on disk before draining.
pub fn verify_queue_file_integrity(item: &QueueItem) -> FileIntegrityResult {
    let Some(path_str) = item.file_path.as_deref() else {
        return FileIntegrityResult::NotAFile;
    };
    let path = Path::new(path_str);
    let Ok(meta) = std::fs::metadata(path) else {
        return FileIntegrityResult::Missing;
    };
    let actual_size = meta.len();
    let actual_mtime_ms = meta
        .modified()
        .ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_millis().min(i64::MAX as u128) as i64)
        .unwrap_or(0);

    let expected_size = item.byte_size.unwrap_or(actual_size);
    let expected_mtime_ms = item.mtime_ms.unwrap_or(actual_mtime_ms);

    if actual_size != expected_size || actual_mtime_ms != expected_mtime_ms {
        FileIntegrityResult::Modified {
            expected_size,
            actual_size,
            expected_mtime_ms,
            actual_mtime_ms,
        }
    } else {
        FileIntegrityResult::Valid
    }
}

/// Deduplication record tracking an already-backed-up photo/video on PC.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PhotoBackupRecord {
    pub media_id: String,
    pub byte_size: u64,
    pub mtime_ms: i64,
    pub blake3_hex: String,
    pub backed_up_path: String,
    pub backed_up_at_ms: i64,
}

/// Dismissed phone notification stored locally with configurable 1–30 day retention.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct NotificationRecord {
    pub id: String,
    pub package_name: String,
    pub app_name: String,
    pub title: String,
    pub body: String,
    pub device_id: String,
    pub posted_at_ms: i64,
    pub dismissed_at_ms: i64,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn otp_detection_catches_common_2fa_patterns_without_false_positives() {
        assert!(is_likely_otp("482910"));
        assert!(is_likely_otp("482 910"));
        assert!(is_likely_otp("482-910"));
        assert!(is_likely_otp("12345678"));
        assert!(is_likely_otp(
            "Your verification code is 904812. Do not share."
        ));
        assert!(is_likely_otp("G-551209 is your Google verification code."));
        assert!(!is_likely_otp("12345")); // 5 digits (ZIP code)
        assert!(!is_likely_otp("1234567890")); // 10-digit phone number
        assert!(!is_likely_otp("https://example.com/order/123456"));
        assert!(!is_likely_otp("Meeting at 3pm tomorrow"));
    }

    #[test]
    fn day_key_formatting_handles_epochs_and_timezones() {
        // 2026-01-01T00:00:00Z = 1767225600000 ms
        assert_eq!(format_day_key(1_767_225_600_000, 0), "2026-01-01");
        // UTC-8 shifts midnight back to 2025-12-31
        assert_eq!(format_day_key(1_767_225_600_000, -8 * 3600), "2025-12-31");
        // Leap day 2024-02-29T12:00:00Z = 1709208000000 ms
        assert_eq!(format_day_key(1_709_208_000_000, 0), "2024-02-29");
    }

    #[test]
    fn app_id_normalization() {
        assert_eq!(
            normalize_app_id(r"C:\Program Files\1Password\1Password.exe"),
            "1password"
        );
        assert_eq!(
            normalize_app_id("com.agilebits.onepassword7"),
            "com.agilebits.onepassword7"
        );
        assert_eq!(normalize_app_id("KeePassXC.EXE"), "keepassxc");
    }
}
