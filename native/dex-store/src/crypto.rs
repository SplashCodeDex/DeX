//! AEAD authenticated encryption at rest (`ChaCha20-Poly1305` via `ring`) and
//! HKDF-SHA256 key derivation for `dex-store`.

use ring::aead::{Aad, CHACHA20_POLY1305, LessSafeKey, NONCE_LEN, Nonce, UnboundKey};
use ring::hkdf::{HKDF_SHA256, KeyType, Salt};
use ring::rand::{SecureRandom, SystemRandom};

use crate::StoreError;

pub const KEY_LEN: usize = 32;
pub const TAG_LEN: usize = 16;

struct Key32Len;
impl KeyType for Key32Len {
    fn len(&self) -> usize {
        KEY_LEN
    }
}

/// 256-bit symmetric master key for ChaCha20-Poly1305 authenticated storage encryption.
#[derive(Clone)]
pub struct StoreKey {
    bytes: [u8; KEY_LEN],
}

impl StoreKey {
    pub fn from_bytes(bytes: [u8; KEY_LEN]) -> Self {
        Self { bytes }
    }

    pub fn try_from_slice(slice: &[u8]) -> Result<Self, StoreError> {
        let bytes: [u8; KEY_LEN] = slice.try_into().map_err(|_| {
            StoreError::InvalidKey(format!("expected {KEY_LEN}-byte key, got {}", slice.len()))
        })?;
        Ok(Self { bytes })
    }

    /// Derives a deterministic 256-bit storage key from input key material and salt via HKDF-SHA256.
    pub fn derive(ikm: &[u8], salt: &[u8], info: &[u8]) -> Result<Self, StoreError> {
        if ikm.is_empty() {
            return Err(StoreError::InvalidKey(
                "input key material cannot be empty".to_string(),
            ));
        }
        let prk = Salt::new(HKDF_SHA256, salt).extract(ikm);
        let info_slices = [info];
        let okm = prk
            .expand(&info_slices, Key32Len)
            .map_err(|_| StoreError::InvalidKey("HKDF expansion failed".to_string()))?;
        let mut out = [0u8; KEY_LEN];
        okm.fill(&mut out)
            .map_err(|_| StoreError::InvalidKey("HKDF fill failed".to_string()))?;
        Ok(Self { bytes: out })
    }

    fn aead_key(&self) -> Result<LessSafeKey, StoreError> {
        let unbound = UnboundKey::new(&CHACHA20_POLY1305, &self.bytes).map_err(|_| {
            StoreError::InvalidKey("failed to initialize ChaCha20-Poly1305".to_string())
        })?;
        Ok(LessSafeKey::new(unbound))
    }
}

impl std::fmt::Debug for StoreKey {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("StoreKey([REDACTED])")
    }
}

/// Generates `N` cryptographically secure random bytes.
pub fn random_bytes<const N: usize>() -> Result<[u8; N], StoreError> {
    let rng = SystemRandom::new();
    let mut out = [0u8; N];
    rng.fill(&mut out)
        .map_err(|_| StoreError::Crypto("OS CSPRNG failure".to_string()))?;
    Ok(out)
}

/// Encrypts `plaintext` with a fresh random 96-bit nonce and returns `(nonce, ciphertext_with_tag)`.
pub fn seal(
    key: &StoreKey,
    aad: &[u8],
    plaintext: &[u8],
) -> Result<([u8; NONCE_LEN], Vec<u8>), StoreError> {
    let nonce_bytes = random_bytes::<NONCE_LEN>()?;
    let nonce = Nonce::assume_unique_for_key(nonce_bytes);
    let aead = key.aead_key()?;
    let mut in_out = Vec::with_capacity(plaintext.len() + TAG_LEN);
    in_out.extend_from_slice(plaintext);
    aead.seal_in_place_append_tag(nonce, Aad::from(aad), &mut in_out)
        .map_err(|_| StoreError::Crypto("AEAD seal failed".to_string()))?;
    Ok((nonce_bytes, in_out))
}

/// Authenticates and decrypts `ciphertext_with_tag` under `key`, `nonce`, and `aad`.
/// Any single-bit alteration in `aad`, `nonce`, `ciphertext`, or `tag` yields [`StoreError::Tampered`].
pub fn open(
    key: &StoreKey,
    aad: &[u8],
    nonce_bytes: [u8; NONCE_LEN],
    ciphertext_with_tag: &[u8],
) -> Result<Vec<u8>, StoreError> {
    if ciphertext_with_tag.len() < TAG_LEN {
        return Err(StoreError::Tampered(
            "ciphertext shorter than Poly1305 authentication tag".to_string(),
        ));
    }
    let nonce = Nonce::assume_unique_for_key(nonce_bytes);
    let aead = key.aead_key()?;
    let mut buf = ciphertext_with_tag.to_vec();
    let plain_len = aead
        .open_in_place(nonce, Aad::from(aad), &mut buf)
        .map_err(|_| {
            StoreError::Tampered("AEAD authentication tag verification failed".to_string())
        })?
        .len();
    buf.truncate(plain_len);
    Ok(buf)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn seal_open_roundtrip_and_tamper_detection() {
        let key = StoreKey::derive(b"device-master-secret", b"dex-salt-v1", b"dex-store").unwrap();
        let aad = b"DEXST01|seq=1";
        let msg = b"sensitive clipboard & timeline state";

        let (nonce, mut ct) = seal(&key, aad, msg).unwrap();
        let pt = open(&key, aad, nonce, &ct).unwrap();
        assert_eq!(pt, msg);

        // Wrong AAD must fail authentication.
        assert!(matches!(
            open(&key, b"DEXST01|seq=2", nonce, &ct),
            Err(StoreError::Tampered(_))
        ));

        // Wrong key must fail authentication.
        let other = StoreKey::from_bytes([0x42; KEY_LEN]);
        assert!(matches!(
            open(&other, aad, nonce, &ct),
            Err(StoreError::Tampered(_))
        ));

        // Flipping a single bit in ciphertext/tag must fail authentication.
        ct[0] ^= 0x01;
        assert!(matches!(
            open(&key, aad, nonce, &ct),
            Err(StoreError::Tampered(_))
        ));
    }
}
