//! TLS configuration and cryptographic certificate pinning for DeX HTTP/3 (QUIC) peers.
//!
//! DeX LAN peers generate per-device self-signed certificates (`CertificateGenerator`),
//! so CA chains do not apply. Instead, every QUIC handshake enforces:
//!   1. **Real TLS 1.2 / TLS 1.3 handshake signature verification** via `rustls`'s `ring`
//!      cryptographic provider (proving the peer actually holds the leaf private key).
//!   2. **Constant-time SHA-256 leaf-certificate DER pinning** (matching Android
//!      `PinnedTrustManager.sha256Hex(leaf.encoded)` byte-for-byte). When an expected pin
//!      is supplied, any mismatch immediately aborts the handshake with `BadSignature`
//!      before any HTTP headers, bearer tokens, or file bytes are transmitted.

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};

use rustls::client::danger::{HandshakeSignatureValid, ServerCertVerified, ServerCertVerifier};
use rustls::crypto::{WebPkiSupportedAlgorithms, verify_tls12_signature, verify_tls13_signature};
#[cfg(feature = "server")]
use rustls::pki_types::PrivateKeyDer;
use rustls::pki_types::{CertificateDer, ServerName, UnixTime};
use rustls::{CertificateError, DigitallySignedStruct, Error, SignatureScheme};
use sha2::{Digest, Sha256};

pub const H3_ALPN: &[u8] = b"h3";

/// Computes the 32-byte SHA-256 digest of a DER-encoded X.509 certificate.
pub fn cert_sha256_bytes(cert_der: &[u8]) -> [u8; 32] {
    Sha256::digest(cert_der).into()
}

/// Encodes a 32-byte SHA-256 digest as lowercase 64-character hex.
pub fn hex_encode_32(bytes: &[u8; 32]) -> String {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(64);
    for &b in bytes {
        out.push(HEX[(b >> 4) as usize] as char);
        out.push(HEX[(b & 0x0f) as usize] as char);
    }
    out
}

/// Computes lowercase 64-character SHA-256 hex matching `PinnedTrustManager.sha256Hex`.
pub fn cert_sha256_hex(cert_der: &[u8]) -> String {
    hex_encode_32(&cert_sha256_bytes(cert_der))
}

/// Parses a 64-character hex SHA-256 pin (case-insensitive) into 32 raw bytes.
pub fn parse_sha256_hex(hex: &str) -> Option<[u8; 32]> {
    let trimmed = hex.trim();
    if trimmed.len() != 64 || !trimmed.is_ascii() {
        return None;
    }
    let raw = trimmed.as_bytes();
    let mut out = [0u8; 32];
    for i in 0..32 {
        let hi = from_hex_nibble(raw[i * 2])?;
        let lo = from_hex_nibble(raw[i * 2 + 1])?;
        out[i] = (hi << 4) | lo;
    }
    Some(out)
}

fn from_hex_nibble(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

fn ct_eq_32(a: &[u8; 32], b: &[u8; 32]) -> bool {
    let mut diff = 0u8;
    for (x, y) in a.iter().zip(b.iter()) {
        diff |= x ^ y;
    }
    diff == 0
}

#[expect(
    deprecated,
    reason = "ring avoids cmake/nasm toolchains on Windows/macOS/Android CI runners"
)]
fn ring_provider() -> rustls::crypto::CryptoProvider {
    rustls::crypto::ring::default_provider()
}

pub fn ensure_crypto_provider() {
    let _ = ring_provider().install_default();
}

#[derive(Debug)]
struct PinnedCertVerifier {
    expected_pin: Option<[u8; 32]>,
    observed_pin: Arc<Mutex<Option<[u8; 32]>>>,
    pin_mismatch: Arc<AtomicBool>,
    algorithms: WebPkiSupportedAlgorithms,
}

impl ServerCertVerifier for PinnedCertVerifier {
    fn verify_server_cert(
        &self,
        end_entity: &CertificateDer<'_>,
        _intermediates: &[CertificateDer<'_>],
        _server_name: &ServerName<'_>,
        _ocsp_response: &[u8],
        _now: UnixTime,
    ) -> Result<ServerCertVerified, Error> {
        let actual = cert_sha256_bytes(end_entity.as_ref());
        *self.observed_pin.lock().expect("observed_pin poisoned") = Some(actual);

        if let Some(expected) = &self.expected_pin
            && !ct_eq_32(&actual, expected)
        {
            self.pin_mismatch.store(true, Ordering::Release);
            return Err(Error::InvalidCertificate(CertificateError::BadSignature));
        }

        Ok(ServerCertVerified::assertion())
    }

    fn verify_tls12_signature(
        &self,
        message: &[u8],
        cert: &CertificateDer<'_>,
        dss: &DigitallySignedStruct,
    ) -> Result<HandshakeSignatureValid, Error> {
        verify_tls12_signature(message, cert, dss, &self.algorithms)
    }

    fn verify_tls13_signature(
        &self,
        message: &[u8],
        cert: &CertificateDer<'_>,
        dss: &DigitallySignedStruct,
    ) -> Result<HandshakeSignatureValid, Error> {
        verify_tls13_signature(message, cert, dss, &self.algorithms)
    }

    fn supported_verify_schemes(&self) -> Vec<SignatureScheme> {
        self.algorithms.supported_schemes()
    }
}

/// Captures TLS peer pin verification outcomes for a single QUIC handshake.
pub struct ClientTlsState {
    pub observed_pin: Arc<Mutex<Option<[u8; 32]>>>,
    pub pin_mismatch: Arc<AtomicBool>,
}

/// Builds a QUIC client config with real TLS 1.3 handshake signature verification
/// and optional strict SHA-256 leaf-certificate pinning (TOFU when `expected_pin` is `None`).
pub fn make_client_config(
    expected_pin: Option<[u8; 32]>,
) -> Result<(quinn::ClientConfig, ClientTlsState), String> {
    ensure_crypto_provider();
    let provider = ring_provider();
    let observed_pin = Arc::new(Mutex::new(None));
    let pin_mismatch = Arc::new(AtomicBool::new(false));
    let verifier = Arc::new(PinnedCertVerifier {
        expected_pin,
        observed_pin: Arc::clone(&observed_pin),
        pin_mismatch: Arc::clone(&pin_mismatch),
        algorithms: provider.signature_verification_algorithms,
    });

    let mut tls = rustls::ClientConfig::builder_with_provider(Arc::new(provider))
        .with_safe_default_protocol_versions()
        .map_err(|e| format!("QUIC TLS protocol version error: {e}"))?
        .dangerous()
        .with_custom_certificate_verifier(verifier)
        .with_no_client_auth();
    tls.alpn_protocols = vec![H3_ALPN.to_vec()];
    tls.enable_early_data = true;

    let quic_crypto = quinn::crypto::rustls::QuicClientConfig::try_from(tls)
        .map_err(|e| format!("QUIC client TLS config error: {e}"))?;
    let mut client_cfg = quinn::ClientConfig::new(Arc::new(quic_crypto));

    let mut transport = quinn::TransportConfig::default();
    transport.max_idle_timeout(Some(
        std::time::Duration::from_secs(30)
            .try_into()
            .expect("valid idle timeout"),
    ));
    // Keep NAT/firewall UDP mappings alive while pooled connections sit idle.
    transport.keep_alive_interval(Some(std::time::Duration::from_secs(10)));
    // Generous stream window for high-throughput LAN transfers (8 MiB per stream, 32 MiB conn).
    transport.stream_receive_window((8 * 1024 * 1024u32).into());
    transport.receive_window((32 * 1024 * 1024u32).into());
    transport.send_window(32 * 1024 * 1024);
    client_cfg.transport_config(Arc::new(transport));

    Ok((
        client_cfg,
        ClientTlsState {
            observed_pin,
            pin_mismatch,
        },
    ))
}

#[cfg(feature = "server")]
pub fn make_server_config(
    cert_chain_der: Vec<Vec<u8>>,
    private_key_pkcs8_der: Vec<u8>,
) -> Result<quinn::ServerConfig, String> {
    ensure_crypto_provider();
    if cert_chain_der.is_empty() {
        return Err("certificate chain cannot be empty".to_string());
    }
    let certs: Vec<CertificateDer<'static>> = cert_chain_der
        .into_iter()
        .map(CertificateDer::from)
        .collect();
    let key = PrivateKeyDer::try_from(private_key_pkcs8_der)
        .map_err(|e| format!("invalid PKCS#8 private key DER: {e}"))?;

    let mut tls = rustls::ServerConfig::builder_with_provider(Arc::new(ring_provider()))
        .with_safe_default_protocol_versions()
        .map_err(|e| format!("server TLS protocol version error: {e}"))?
        .with_no_client_auth()
        .with_single_cert(certs, key)
        .map_err(|e| format!("server TLS config error: {e}"))?;
    tls.alpn_protocols = vec![H3_ALPN.to_vec()];

    let quic_crypto = quinn::crypto::rustls::QuicServerConfig::try_from(tls)
        .map_err(|e| format!("QUIC server TLS config error: {e}"))?;
    let mut server_cfg = quinn::ServerConfig::with_crypto(Arc::new(quic_crypto));

    let mut transport = quinn::TransportConfig::default();
    transport.max_idle_timeout(Some(
        std::time::Duration::from_secs(60)
            .try_into()
            .expect("valid idle timeout"),
    ));
    transport.stream_receive_window((8 * 1024 * 1024u32).into());
    transport.receive_window((32 * 1024 * 1024u32).into());
    transport.send_window(32 * 1024 * 1024);
    server_cfg.transport_config(Arc::new(transport));

    Ok(server_cfg)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hex_roundtrip_and_validation() {
        let digest = cert_sha256_bytes(b"dex-test-certificate");
        let hex = hex_encode_32(&digest);
        assert_eq!(hex.len(), 64);
        assert_eq!(parse_sha256_hex(&hex), Some(digest));
        assert_eq!(parse_sha256_hex(&hex.to_uppercase()), Some(digest));
        assert_eq!(parse_sha256_hex("too-short"), None);
        assert_eq!(parse_sha256_hex(&"z".repeat(64)), None);
    }
}
