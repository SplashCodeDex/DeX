//! Privacy-preserving rotating Bluetooth LE proximity beacon for DeX "Walk-Away" notification
//! holding.
//!
//! Both `dex-win-bridge` (Windows) and `dex-mac-bridge` (macOS) derive the exact same
//! time-bucketed 128-bit service UUID via `HMAC-SHA256(shared_secret, "dex-ble-beacon-v1" || bucket_be)`
//! so Android can verify proximity without ever broadcasting a static trackable identifier.

use ring::hmac;
use serde::{Deserialize, Serialize};

/// Domain separation label shared identically across Windows, macOS, and Android.
pub const BEACON_DOMAIN: &[u8] = b"dex-ble-beacon-v1";
/// Default rotation interval: 15 minutes (900 seconds).
pub const DEFAULT_ROTATION_WINDOW_SECS: u64 = 900;
/// Protocol version byte embedded in manufacturer payload.
pub const BEACON_PAYLOAD_VERSION: u8 = 1;

/// Ready-to-advertise BLE beacon payload for a single time bucket.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct BleBeaconPayload {
    pub service_uuid_bytes: [u8; 16],
    pub service_uuid: String,
    pub bucket: u64,
    pub expires_at_secs: u64,
    /// Compact 10-byte payload: `[version: 1B, flags: 1B, truncated_hmac: 8B]`.
    pub manufacturer_data: Vec<u8>,
}

/// Derives a rotating RFC 4122 128-bit UUID from `shared_secret` and time bucket `epoch_secs / window_secs`.
pub fn derive_rotating_uuid(shared_secret: &[u8], epoch_secs: u64, window_secs: u64) -> [u8; 16] {
    let window = window_secs.max(1);
    let bucket = epoch_secs / window;
    derive_uuid_for_bucket(shared_secret, bucket)
}

fn derive_uuid_for_bucket(shared_secret: &[u8], bucket: u64) -> [u8; 16] {
    let key = hmac::Key::new(hmac::HMAC_SHA256, shared_secret);
    let mut ctx = hmac::Context::with_key(&key);
    ctx.update(BEACON_DOMAIN);
    ctx.update(&bucket.to_be_bytes());
    let tag = ctx.sign();

    let mut uuid = [0u8; 16];
    uuid.copy_from_slice(&tag.as_ref()[..16]);
    // Set RFC 4122 version 4 and variant 1 bits so OS BLE stacks accept it as a valid UUID.
    uuid[6] = (uuid[6] & 0x0F) | 0x40;
    uuid[8] = (uuid[8] & 0x3F) | 0x80;
    uuid
}

/// Builds a complete [`BleBeaconPayload`] for the given secret and Unix epoch timestamp.
pub fn build_beacon_payload(
    shared_secret: &[u8],
    epoch_secs: u64,
    window_secs: u64,
) -> BleBeaconPayload {
    let window = window_secs.max(1);
    let bucket = epoch_secs / window;
    let uuid_bytes = derive_uuid_for_bucket(shared_secret, bucket);

    let key = hmac::Key::new(hmac::HMAC_SHA256, shared_secret);
    let mut ctx = hmac::Context::with_key(&key);
    ctx.update(BEACON_DOMAIN);
    ctx.update(b":mfg:");
    ctx.update(&bucket.to_be_bytes());
    let mfg_tag = ctx.sign();

    let mut manufacturer_data = Vec::with_capacity(10);
    manufacturer_data.push(BEACON_PAYLOAD_VERSION);
    manufacturer_data.push(0x00); // flags reserved
    manufacturer_data.extend_from_slice(&mfg_tag.as_ref()[..8]);

    BleBeaconPayload {
        service_uuid_bytes: uuid_bytes,
        service_uuid: format_uuid(&uuid_bytes),
        bucket,
        expires_at_secs: bucket.saturating_add(1).saturating_mul(window),
        manufacturer_data,
    }
}

/// Formats 16 UUID bytes as standard lowercase hyphenated RFC 4122 string.
pub fn format_uuid(b: &[u8; 16]) -> String {
    format!(
        "{:02x}{:02x}{:02x}{:02x}-{:02x}{:02x}-{:02x}{:02x}-{:02x}{:02x}-{:02x}{:02x}{:02x}{:02x}{:02x}{:02x}",
        b[0],
        b[1],
        b[2],
        b[3],
        b[4],
        b[5],
        b[6],
        b[7],
        b[8],
        b[9],
        b[10],
        b[11],
        b[12],
        b[13],
        b[14],
        b[15]
    )
}

/// Constant-time check verifying whether `candidate_uuid` matches any time bucket within
/// `±skew_buckets` of `now_secs`.
pub fn verify_rotating_uuid(
    shared_secret: &[u8],
    candidate_uuid: &[u8; 16],
    now_secs: u64,
    window_secs: u64,
    skew_buckets: u64,
) -> bool {
    let window = window_secs.max(1);
    let center = now_secs / window;
    let start = center.saturating_sub(skew_buckets);
    let end = center.saturating_add(skew_buckets);

    let mut matched = false;
    for bucket in start..=end {
        let expected = derive_uuid_for_bucket(shared_secret, bucket);
        if ct_eq_16(&expected, candidate_uuid) {
            matched = true;
        }
    }
    matched
}

fn ct_eq_16(a: &[u8; 16], b: &[u8; 16]) -> bool {
    let mut diff = 0u8;
    for (&x, &y) in a.iter().zip(b.iter()) {
        diff |= x ^ y;
    }
    diff == 0
}

/// Cross-platform BLE beacon advertiser abstraction.
pub trait BleAdvertiser: Send {
    fn start(&mut self, payload: &BleBeaconPayload) -> Result<(), String>;
    fn stop(&mut self) -> Result<(), String>;
    fn is_advertising(&self) -> bool;
    fn current_uuid(&self) -> Option<String>;
}

/// Deterministic mock BLE advertiser for Linux/CI unit tests.
#[derive(Default)]
pub struct MockBleAdvertiser {
    active_payload: Option<BleBeaconPayload>,
    pub start_count: usize,
    pub stop_count: usize,
}

impl BleAdvertiser for MockBleAdvertiser {
    fn start(&mut self, payload: &BleBeaconPayload) -> Result<(), String> {
        self.active_payload = Some(payload.clone());
        self.start_count += 1;
        Ok(())
    }

    fn stop(&mut self) -> Result<(), String> {
        self.active_payload = None;
        self.stop_count += 1;
        Ok(())
    }

    fn is_advertising(&self) -> bool {
        self.active_payload.is_some()
    }

    fn current_uuid(&self) -> Option<String> {
        self.active_payload.as_ref().map(|p| p.service_uuid.clone())
    }
}

/// Native Windows WinRT `BluetoothLEAdvertisementPublisher` wrapper.
#[cfg(target_os = "windows")]
pub struct WindowsBleAdvertiser {
    publisher:
        Option<windows::Devices::Bluetooth::Advertisement::BluetoothLEAdvertisementPublisher>,
    current: Option<String>,
}

#[cfg(target_os = "windows")]
impl Default for WindowsBleAdvertiser {
    fn default() -> Self {
        Self::new()
    }
}

#[cfg(target_os = "windows")]
impl WindowsBleAdvertiser {
    pub fn new() -> Self {
        Self {
            publisher: None,
            current: None,
        }
    }
}

#[cfg(target_os = "windows")]
impl BleAdvertiser for WindowsBleAdvertiser {
    fn start(&mut self, payload: &BleBeaconPayload) -> Result<(), String> {
        use windows::Devices::Bluetooth::Advertisement::{
            BluetoothLEAdvertisement, BluetoothLEAdvertisementPublisher,
        };
        use windows::core::GUID;

        let _ = self.stop();
        let adv = BluetoothLEAdvertisement::new().map_err(|e| format!("BLE adv init: {e}"))?;
        let b = &payload.service_uuid_bytes;
        let guid = GUID::from_values(
            u32::from_be_bytes([b[0], b[1], b[2], b[3]]),
            u16::from_be_bytes([b[4], b[5]]),
            u16::from_be_bytes([b[6], b[7]]),
            [b[8], b[9], b[10], b[11], b[12], b[13], b[14], b[15]],
        );
        adv.ServiceUuids()
            .map_err(|e| format!("BLE ServiceUuids: {e}"))?
            .Append(guid)
            .map_err(|e| format!("BLE Append UUID: {e}"))?;

        let publisher = BluetoothLEAdvertisementPublisher::Create(&adv)
            .map_err(|e| format!("BLE Publisher::Create: {e}"))?;
        publisher
            .Start()
            .map_err(|e| format!("BLE Publisher::Start: {e}"))?;
        self.publisher = Some(publisher);
        self.current = Some(payload.service_uuid.clone());
        Ok(())
    }

    fn stop(&mut self) -> Result<(), String> {
        if let Some(pub_inst) = self.publisher.take() {
            pub_inst
                .Stop()
                .map_err(|e| format!("BLE Publisher::Stop: {e}"))?;
        }
        self.current = None;
        Ok(())
    }

    fn is_advertising(&self) -> bool {
        self.publisher.is_some()
    }

    fn current_uuid(&self) -> Option<String> {
        self.current.clone()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rotating_uuid_rotates_per_bucket_and_tolerates_clock_skew() {
        let secret = b"dex-paired-session-shared-secret-32b!";
        let t0 = 1_770_000_000u64;
        let p0 = build_beacon_payload(secret, t0, DEFAULT_ROTATION_WINDOW_SECS);
        let p0_same = build_beacon_payload(secret, t0 + 10, DEFAULT_ROTATION_WINDOW_SECS);
        let p1_next = build_beacon_payload(
            secret,
            t0 + DEFAULT_ROTATION_WINDOW_SECS,
            DEFAULT_ROTATION_WINDOW_SECS,
        );

        assert_eq!(p0.service_uuid, "5fff015e-d9b8-46fd-a060-f6a012459b5c");
        assert_eq!(p0.service_uuid, p0_same.service_uuid);
        assert_ne!(p0.service_uuid, p1_next.service_uuid);
        assert_eq!(p0.service_uuid.len(), 36);
        assert_eq!(p0.manufacturer_data.len(), 10);
        // RFC 4122 version 4 and variant 1 nibble assertions.
        assert_eq!(p0.service_uuid_bytes[6] >> 4, 4);
        assert_eq!(p0.service_uuid_bytes[8] >> 6, 2);

        // Adjacent bucket verifies with skew=1, fails with skew=0 or wrong secret.
        assert!(verify_rotating_uuid(
            secret,
            &p0.service_uuid_bytes,
            t0 + DEFAULT_ROTATION_WINDOW_SECS,
            DEFAULT_ROTATION_WINDOW_SECS,
            1
        ));
        assert!(!verify_rotating_uuid(
            secret,
            &p0.service_uuid_bytes,
            t0 + 2 * DEFAULT_ROTATION_WINDOW_SECS,
            DEFAULT_ROTATION_WINDOW_SECS,
            1
        ));
        assert!(!verify_rotating_uuid(
            b"wrong-secret",
            &p0.service_uuid_bytes,
            t0,
            DEFAULT_ROTATION_WINDOW_SECS,
            1
        ));

        let mut mock = MockBleAdvertiser::default();
        mock.start(&p0).unwrap();
        assert!(mock.is_advertising());
        assert_eq!(
            mock.current_uuid().as_deref(),
            Some(p0.service_uuid.as_str())
        );
        mock.stop().unwrap();
        assert!(!mock.is_advertising());
    }
}
