//! Bearer ID-token verification (plan 032).
//!
//! Production verifies Google RS256 ID tokens against Google's cached JWKS
//! (`https://www.googleapis.com/oauth2/v3/certs`), checking signature, issuer
//! (`accounts.google.com` or `https://accounts.google.com`), audience
//! (`DEX_GOOGLE_CLIENT_ID`), and expiry with clock-skew leeway.
//!
//! Development/test runs can inject `FixtureIdTokenVerifier`, which is gated
//! behind `DEX_FIXTURE_AUTH=1` + `DEX_DEV=1` in `main.rs` so the server never
//! silently boots as an open relay.

use std::collections::{HashMap, HashSet};
use std::future::Future;
use std::pin::Pin;
use std::sync::Arc;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use axum::http::HeaderMap;
use jsonwebtoken::{Algorithm, DecodingKey, Validation, decode, decode_header};
use serde::{Deserialize, Serialize};
use tokio::sync::RwLock;

use crate::sync_store::sha256_bytes;

pub const DEFAULT_GOOGLE_JWKS_URL: &str = "https://www.googleapis.com/oauth2/v3/certs";
/// Optional signed entitlement header (`<tier>.<expires_unix_secs>.<hmac_sha256_hex>`).
pub const ENTITLEMENT_HEADER: &str = "X-DeX-Entitlement";
const GOOGLE_ISSUERS: [&str; 2] = ["accounts.google.com", "https://accounts.google.com"];
const DEFAULT_JWKS_TTL_SECS: u64 = 3_600;
const MIN_JWKS_TTL_SECS: u64 = 60;
const MAX_JWKS_TTL_SECS: u64 = 86_400;
const MIN_REFRESH_COOLDOWN_SECS: u64 = 5;
const CLOCK_SKEW_LEEWAY_SECS: u64 = 300;

/// Commercial entitlement tier aligned with `core/domain/.../FeatureGate.kt`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum EntitlementTier {
    Free,
    Pro,
}

impl EntitlementTier {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Free => "free",
            Self::Pro => "pro",
        }
    }

    pub fn parse_str(raw: &str) -> Option<Self> {
        match raw.trim().to_ascii_lowercase().as_str() {
            "free" => Some(Self::Free),
            "pro" => Some(Self::Pro),
            _ => None,
        }
    }
}

/// Verified caller identity derived from the Bearer ID token.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct VerifiedIdentity {
    pub tenant: String,
    pub claimed_tier: Option<EntitlementTier>,
}

pub type VerifyFuture<'a> = Pin<Box<dyn Future<Output = Option<String>> + Send + 'a>>;
pub type VerifyIdentityFuture<'a> =
    Pin<Box<dyn Future<Output = Option<VerifiedIdentity>> + Send + 'a>>;

pub trait IdTokenVerifier: Send + Sync {
    /// Returns the verified Google `sub` claim (tenant ID), or `None` on any failure.
    fn verify_token<'a>(&'a self, id_token: &'a str) -> VerifyFuture<'a>;

    /// Returns the verified tenant ID plus any signed entitlement claim carried in the token.
    fn verify_identity<'a>(&'a self, id_token: &'a str) -> VerifyIdentityFuture<'a> {
        Box::pin(async move {
            self.verify_token(id_token)
                .await
                .map(|tenant| VerifiedIdentity {
                    tenant,
                    claimed_tier: None,
                })
        })
    }
}

/// Dev/test in-memory `token -> sub` table. Never enabled in production.
pub struct FixtureIdTokenVerifier {
    tokens: HashMap<String, String>,
    claimed_tiers: HashMap<String, EntitlementTier>,
}

impl FixtureIdTokenVerifier {
    pub fn new(tokens: HashMap<String, String>) -> Self {
        Self {
            tokens,
            claimed_tiers: HashMap::new(),
        }
    }

    pub fn with_tiers(
        tokens: HashMap<String, String>,
        claimed_tiers: HashMap<String, EntitlementTier>,
    ) -> Self {
        Self {
            tokens,
            claimed_tiers,
        }
    }
}

impl IdTokenVerifier for FixtureIdTokenVerifier {
    fn verify_token<'a>(&'a self, id_token: &'a str) -> VerifyFuture<'a> {
        let result = self.tokens.get(id_token).cloned();
        Box::pin(async move { result })
    }

    fn verify_identity<'a>(&'a self, id_token: &'a str) -> VerifyIdentityFuture<'a> {
        let result = self.tokens.get(id_token).map(|tenant| VerifiedIdentity {
            tenant: tenant.clone(),
            claimed_tier: self.claimed_tiers.get(id_token).copied(),
        });
        Box::pin(async move { result })
    }
}

/// Parses `DEX_FIXTURE_TOKENS` (`tok-a=sub-a, tok-b=sub-b`).
pub fn parse_fixture_tokens(raw: Option<&str>) -> HashMap<String, String> {
    let mut tokens = HashMap::new();
    let Some(raw) = raw else {
        return tokens;
    };
    if raw.trim().is_empty() {
        return tokens;
    }
    for entry in raw.split(',') {
        let trimmed = entry.trim();
        if trimmed.is_empty() {
            continue;
        }
        let Some(eq) = trimmed.find('=') else {
            continue;
        };
        if eq == 0 || eq >= trimmed.len() - 1 {
            continue;
        }
        let token = trimmed[..eq].trim();
        let sub = trimmed[eq + 1..].trim();
        if !token.is_empty() && !sub.is_empty() {
            tokens.insert(token.to_string(), sub.to_string());
        }
    }
    tokens
}

/// Parses a comma-separated list of non-empty trimmed identifiers (e.g. `DEX_PRO_TENANTS`).
pub fn parse_csv_set(raw: Option<&str>) -> HashSet<String> {
    raw.unwrap_or("")
        .split(',')
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .collect()
}

#[derive(Debug, Deserialize)]
struct JwksDocument {
    keys: Vec<JwkEntry>,
}

#[derive(Debug, Deserialize)]
struct JwkEntry {
    kid: Option<String>,
    kty: String,
    n: Option<String>,
    e: Option<String>,
}

#[derive(Debug, Deserialize)]
struct GoogleClaims {
    sub: String,
    #[serde(default)]
    dex_tier: Option<String>,
    #[serde(default)]
    dex_pro: Option<bool>,
}

impl GoogleClaims {
    fn extracted_tier(&self) -> Option<EntitlementTier> {
        if let Some(ref raw) = self.dex_tier
            && let Some(parsed) = EntitlementTier::parse_str(raw)
        {
            return Some(parsed);
        }
        self.dex_pro.map(|is_pro| {
            if is_pro {
                EntitlementTier::Pro
            } else {
                EntitlementTier::Free
            }
        })
    }
}

struct JwksCache {
    keys: HashMap<String, DecodingKey>,
    expires_at: Instant,
    last_fetch: Option<Instant>,
}

/// Production verifier backed by Google's RS256 JWKS endpoint with caching.
pub struct GoogleIdTokenVerifier {
    audience_client_id: String,
    jwks_url: String,
    http: reqwest::Client,
    cache: RwLock<JwksCache>,
}

impl GoogleIdTokenVerifier {
    pub fn new(audience_client_id: String) -> Self {
        Self::with_jwks_url(audience_client_id, DEFAULT_GOOGLE_JWKS_URL.to_string())
    }

    pub fn with_jwks_url(audience_client_id: String, jwks_url: String) -> Self {
        let http = reqwest::Client::builder()
            .connect_timeout(Duration::from_secs(5))
            .timeout(Duration::from_secs(10))
            .build()
            .expect("reqwest HTTP client builds with rustls");
        Self {
            audience_client_id,
            jwks_url,
            http,
            cache: RwLock::new(JwksCache {
                keys: HashMap::new(),
                expires_at: Instant::now(),
                last_fetch: None,
            }),
        }
    }

    async fn decoding_key(&self, kid: &str) -> Option<DecodingKey> {
        let now = Instant::now();
        {
            let guard = self.cache.read().await;
            if now < guard.expires_at
                && let Some(key) = guard.keys.get(kid)
            {
                return Some(key.clone());
            }
        }
        self.refresh_jwks().await;
        let guard = self.cache.read().await;
        guard.keys.get(kid).cloned()
    }

    async fn refresh_jwks(&self) {
        let now = Instant::now();
        {
            let guard = self.cache.read().await;
            if let Some(last) = guard.last_fetch
                && now.duration_since(last) < Duration::from_secs(MIN_REFRESH_COOLDOWN_SECS)
            {
                return;
            }
        }

        let mut guard = self.cache.write().await;
        let now = Instant::now();
        if let Some(last) = guard.last_fetch
            && now.duration_since(last) < Duration::from_secs(MIN_REFRESH_COOLDOWN_SECS)
        {
            return;
        }
        guard.last_fetch = Some(now);

        let Ok(resp) = self.http.get(&self.jwks_url).send().await else {
            return;
        };
        if !resp.status().is_success() {
            return;
        }
        let ttl = parse_cache_max_age(
            resp.headers()
                .get(reqwest::header::CACHE_CONTROL)
                .and_then(|v| v.to_str().ok()),
        )
        .unwrap_or(DEFAULT_JWKS_TTL_SECS)
        .clamp(MIN_JWKS_TTL_SECS, MAX_JWKS_TTL_SECS);

        let Ok(doc) = resp.json::<JwksDocument>().await else {
            return;
        };

        let mut fresh = HashMap::new();
        for key in doc.keys {
            if key.kty != "RSA" {
                continue;
            }
            if let (Some(kid), Some(n), Some(e)) = (key.kid, key.n, key.e)
                && let Ok(decoding) = DecodingKey::from_rsa_components(&n, &e)
            {
                fresh.insert(kid, decoding);
            }
        }
        if !fresh.is_empty() {
            guard.keys = fresh;
            guard.expires_at = Instant::now() + Duration::from_secs(ttl);
        }
    }
}

fn parse_cache_max_age(header: Option<&str>) -> Option<u64> {
    let header = header?;
    for part in header.split(',') {
        let trimmed = part.trim();
        if let Some(val) = trimmed
            .strip_prefix("max-age=")
            .or_else(|| trimmed.strip_prefix("MAX-AGE="))
            && let Ok(secs) = val.trim().parse::<u64>()
        {
            return Some(secs);
        }
    }
    None
}

impl GoogleIdTokenVerifier {
    async fn verify_claims(&self, id_token: &str) -> Option<VerifiedIdentity> {
        let header = decode_header(id_token).ok()?;
        if header.alg != Algorithm::RS256 {
            return None;
        }
        let kid = header.kid.as_deref()?;
        let key = self.decoding_key(kid).await?;

        let mut validation = Validation::new(Algorithm::RS256);
        validation.set_audience(&[self.audience_client_id.as_str()]);
        validation.set_issuer(&GOOGLE_ISSUERS);
        validation.leeway = CLOCK_SKEW_LEEWAY_SECS;

        let data = decode::<GoogleClaims>(id_token, &key, &validation).ok()?;
        if data.claims.sub.trim().is_empty() {
            return None;
        }
        let claimed_tier = data.claims.extracted_tier();
        Some(VerifiedIdentity {
            tenant: data.claims.sub,
            claimed_tier,
        })
    }
}

impl IdTokenVerifier for GoogleIdTokenVerifier {
    fn verify_token<'a>(&'a self, id_token: &'a str) -> VerifyFuture<'a> {
        Box::pin(async move { self.verify_claims(id_token).await.map(|id| id.tenant) })
    }

    fn verify_identity<'a>(&'a self, id_token: &'a str) -> VerifyIdentityFuture<'a> {
        Box::pin(async move { self.verify_claims(id_token).await })
    }
}

// -----------------------------------------------------------------------------
// Entitlement / Pro tier resolution hook (clean self-hosted default)
// -----------------------------------------------------------------------------

pub type UnixSecsClockFn = Arc<dyn Fn() -> u64 + Send + Sync>;

pub fn system_clock_secs() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

/// Evaluates the effective commercial tier for an already-authenticated tenant.
pub trait EntitlementResolver: Send + Sync {
    fn resolve(&self, identity: &VerifiedIdentity, headers: &HeaderMap) -> EntitlementTier;
}

/// Default server entitlement policy:
/// - Self-hosted default (`require_pro == false`): grants `EntitlementTier::Pro` to every
///   authenticated tenant so personal/self-hosted deployments work out of the box.
/// - Managed enforcement (`DEX_REQUIRE_PRO=1`): requires explicit Pro entitlement via
///   `DEX_PRO_TENANTS`, a cryptographically verified JWT tier claim (`dex_tier`/`dex_pro`),
///   or a valid, non-expired HMAC-SHA256 `X-DeX-Entitlement` header bound to `identity.tenant`.
pub struct ServerEntitlementPolicy {
    require_pro: bool,
    pro_tenants: HashSet<String>,
    hmac_secret: Option<Vec<u8>>,
    clock_secs: UnixSecsClockFn,
}

impl Default for ServerEntitlementPolicy {
    fn default() -> Self {
        Self::self_hosted_default()
    }
}

impl ServerEntitlementPolicy {
    /// Clean self-hosted default: all authenticated tenants enjoy full relay/mailbox access.
    pub fn self_hosted_default() -> Self {
        Self {
            require_pro: false,
            pro_tenants: HashSet::new(),
            hmac_secret: None,
            clock_secs: Arc::new(system_clock_secs),
        }
    }

    pub fn with_config(
        require_pro: bool,
        pro_tenants: HashSet<String>,
        hmac_secret: Option<Vec<u8>>,
        clock_secs: UnixSecsClockFn,
    ) -> Self {
        let hmac_secret = hmac_secret.filter(|s| !s.is_empty());
        Self {
            require_pro,
            pro_tenants,
            hmac_secret,
            clock_secs,
        }
    }

    /// Reads optional entitlement configuration from environment variables:
    /// - `DEX_REQUIRE_PRO`: `"1"` or `"true"` enables Pro enforcement (default off)
    /// - `DEX_PRO_TENANTS`: comma-separated list of Pro `googleSub` tenants
    /// - `DEX_ENTITLEMENT_SECRET`: optional HMAC-SHA256 key for `X-DeX-Entitlement`
    pub fn from_env() -> Self {
        let require_pro = std::env::var("DEX_REQUIRE_PRO")
            .map(|v| matches!(v.trim().to_ascii_lowercase().as_str(), "1" | "true" | "yes"))
            .unwrap_or(false);
        let pro_tenants = parse_csv_set(std::env::var("DEX_PRO_TENANTS").ok().as_deref());
        let hmac_secret = std::env::var("DEX_ENTITLEMENT_SECRET")
            .ok()
            .map(|s| s.trim().as_bytes().to_vec())
            .filter(|s| !s.is_empty());
        Self::with_config(
            require_pro,
            pro_tenants,
            hmac_secret,
            Arc::new(system_clock_secs),
        )
    }

    pub fn requires_pro(&self) -> bool {
        self.require_pro
    }

    fn verify_entitlement_header(
        &self,
        tenant: &str,
        headers: &HeaderMap,
    ) -> Option<EntitlementTier> {
        let secret = self.hmac_secret.as_deref()?;
        let raw = headers.get(ENTITLEMENT_HEADER)?.to_str().ok()?.trim();
        let mut parts = raw.split('.');
        let tier_str = parts.next()?;
        let expires_str = parts.next()?;
        let sig_hex = parts.next()?;
        if parts.next().is_some() {
            return None;
        }
        let tier = EntitlementTier::parse_str(tier_str)?;
        let expires_unix_secs: u64 = expires_str.parse().ok()?;
        let now = (self.clock_secs)();
        if now >= expires_unix_secs {
            return None;
        }
        let message = format!("{tenant}:{}:{expires_unix_secs}", tier.as_str());
        let expected_sig = hmac_sha256_hex(secret, message.as_bytes());
        if constant_time_eq(
            expected_sig.as_bytes(),
            sig_hex.to_ascii_lowercase().as_bytes(),
        ) {
            Some(tier)
        } else {
            None
        }
    }
}

impl EntitlementResolver for ServerEntitlementPolicy {
    fn resolve(&self, identity: &VerifiedIdentity, headers: &HeaderMap) -> EntitlementTier {
        if !self.require_pro {
            return EntitlementTier::Pro;
        }
        if self.pro_tenants.contains(&identity.tenant) {
            return EntitlementTier::Pro;
        }
        if identity.claimed_tier == Some(EntitlementTier::Pro) {
            return EntitlementTier::Pro;
        }
        if self.verify_entitlement_header(&identity.tenant, headers) == Some(EntitlementTier::Pro) {
            return EntitlementTier::Pro;
        }
        EntitlementTier::Free
    }
}

/// Generates a signed `X-DeX-Entitlement` header value bound to `(tenant, tier, expires_unix_secs)`.
pub fn sign_entitlement_token(
    secret: &[u8],
    tenant: &str,
    tier: EntitlementTier,
    expires_unix_secs: u64,
) -> String {
    let message = format!("{tenant}:{}:{expires_unix_secs}", tier.as_str());
    let sig = hmac_sha256_hex(secret, message.as_bytes());
    format!("{}.{expires_unix_secs}.{sig}", tier.as_str())
}

/// Pure-Rust RFC 2104 HMAC-SHA256 returning lowercase 64-char hex.
pub fn hmac_sha256_hex(key: &[u8], message: &[u8]) -> String {
    const BLOCK_SIZE: usize = 64;
    let mut key_block = [0u8; BLOCK_SIZE];
    if key.len() > BLOCK_SIZE {
        let hashed = sha256_bytes(key);
        key_block[..32].copy_from_slice(&hashed);
    } else {
        key_block[..key.len()].copy_from_slice(key);
    }

    let mut ipad = Vec::with_capacity(BLOCK_SIZE + message.len());
    let mut opad = [0x5cu8; BLOCK_SIZE];
    for i in 0..BLOCK_SIZE {
        ipad.push(key_block[i] ^ 0x36);
        opad[i] ^= key_block[i];
    }
    ipad.extend_from_slice(message);
    let inner = sha256_bytes(&ipad);

    let mut outer_input = [0u8; BLOCK_SIZE + 32];
    outer_input[..BLOCK_SIZE].copy_from_slice(&opad);
    outer_input[BLOCK_SIZE..].copy_from_slice(&inner);
    let digest = sha256_bytes(&outer_input);

    const HEX: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(64);
    for byte in digest {
        out.push(HEX[(byte >> 4) as usize] as char);
        out.push(HEX[(byte & 0x0f) as usize] as char);
    }
    out
}

fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let mut diff = 0u8;
    for (&x, &y) in a.iter().zip(b.iter()) {
        diff |= x ^ y;
    }
    diff == 0
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::{Router, routing::get};
    use base64::{Engine, engine::general_purpose::URL_SAFE_NO_PAD};
    use jsonwebtoken::{EncodingKey, Header, encode};
    use rsa::{RsaPrivateKey, pkcs8::EncodePrivateKey, traits::PublicKeyParts};
    use serde::Serialize;

    #[test]
    fn parse_fixture_tokens_matches_kotlin_semantics() {
        assert!(parse_fixture_tokens(None).is_empty());
        assert!(parse_fixture_tokens(Some("   ")).is_empty());
        let parsed = parse_fixture_tokens(Some(
            " tok-a = sub-a , , badentry , =missingKey , missingVal= , tok-b=sub=b ",
        ));
        assert_eq!(parsed.len(), 2);
        assert_eq!(parsed.get("tok-a").map(String::as_str), Some("sub-a"));
        assert_eq!(parsed.get("tok-b").map(String::as_str), Some("sub=b"));
    }

    #[derive(Serialize)]
    struct TestClaims<'a> {
        sub: &'a str,
        aud: &'a str,
        iss: &'a str,
        exp: usize,
        #[serde(skip_serializing_if = "Option::is_none")]
        dex_tier: Option<&'a str>,
        #[serde(skip_serializing_if = "Option::is_none")]
        dex_pro: Option<bool>,
    }

    #[tokio::test]
    async fn google_verifier_validates_rs256_signature_issuer_audience_and_expiry() {
        let mut rng = rand::thread_rng();
        let priv_key = RsaPrivateKey::new(&mut rng, 2048).expect("generate 2048-bit RSA key");
        let pub_key = priv_key.to_public_key();
        let n = URL_SAFE_NO_PAD.encode(pub_key.n().to_bytes_be());
        let e = URL_SAFE_NO_PAD.encode(pub_key.e().to_bytes_be());
        let pem = priv_key.to_pkcs8_pem(rsa::pkcs8::LineEnding::LF).unwrap();
        let enc_key = EncodingKey::from_rsa_pem(pem.as_bytes()).unwrap();

        let jwks_body = serde_json::json!({
            "keys": [{
                "kid": "test-kid-1",
                "kty": "RSA",
                "alg": "RS256",
                "use": "sig",
                "n": n,
                "e": e
            }]
        })
        .to_string();

        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let app = Router::new().route(
            "/certs",
            get(move || {
                let body = jwks_body.clone();
                async move {
                    (
                        [
                            ("content-type", "application/json"),
                            ("cache-control", "public, max-age=600"),
                        ],
                        body,
                    )
                }
            }),
        );
        let server = tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });

        let verifier = GoogleIdTokenVerifier::with_jwks_url(
            "dex-client-id.apps.googleusercontent.com".to_string(),
            format!("http://{addr}/certs"),
        );

        let now = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_secs() as usize;

        let mut header = Header::new(Algorithm::RS256);
        header.kid = Some("test-kid-1".to_string());

        let good = encode(
            &header,
            &TestClaims {
                sub: "google-sub-42",
                aud: "dex-client-id.apps.googleusercontent.com",
                iss: "https://accounts.google.com",
                exp: now + 3600,
                dex_tier: None,
                dex_pro: None,
            },
            &enc_key,
        )
        .unwrap();
        assert_eq!(
            verifier.verify_token(&good).await.as_deref(),
            Some("google-sub-42")
        );
        assert_eq!(
            verifier.verify_identity(&good).await,
            Some(VerifiedIdentity {
                tenant: "google-sub-42".to_string(),
                claimed_tier: None,
            })
        );

        let pro_claimed = encode(
            &header,
            &TestClaims {
                sub: "google-sub-pro",
                aud: "dex-client-id.apps.googleusercontent.com",
                iss: "https://accounts.google.com",
                exp: now + 3600,
                dex_tier: Some("pro"),
                dex_pro: None,
            },
            &enc_key,
        )
        .unwrap();
        assert_eq!(
            verifier.verify_identity(&pro_claimed).await,
            Some(VerifiedIdentity {
                tenant: "google-sub-pro".to_string(),
                claimed_tier: Some(EntitlementTier::Pro),
            })
        );

        let wrong_aud = encode(
            &header,
            &TestClaims {
                sub: "google-sub-42",
                aud: "wrong-client",
                iss: "https://accounts.google.com",
                exp: now + 3600,
                dex_tier: None,
                dex_pro: None,
            },
            &enc_key,
        )
        .unwrap();
        assert_eq!(verifier.verify_token(&wrong_aud).await, None);

        let wrong_iss = encode(
            &header,
            &TestClaims {
                sub: "google-sub-42",
                aud: "dex-client-id.apps.googleusercontent.com",
                iss: "https://evil.example.com",
                exp: now + 3600,
                dex_tier: None,
                dex_pro: None,
            },
            &enc_key,
        )
        .unwrap();
        assert_eq!(verifier.verify_token(&wrong_iss).await, None);

        let expired = encode(
            &header,
            &TestClaims {
                sub: "google-sub-42",
                aud: "dex-client-id.apps.googleusercontent.com",
                iss: "accounts.google.com",
                exp: now - 1000,
                dex_tier: None,
                dex_pro: None,
            },
            &enc_key,
        )
        .unwrap();
        assert_eq!(verifier.verify_token(&expired).await, None);

        server.abort();
    }

    #[test]
    fn hmac_sha256_matches_rfc4231_vectors() {
        // RFC 4231 Test Case 2 (short key)
        assert_eq!(
            hmac_sha256_hex(b"Jefe", b"what do ya want for nothing?"),
            "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843"
        );
        // RFC 4231 Test Case 6 (key > 64-byte block size)
        let long_key = [0xaau8; 131];
        assert_eq!(
            hmac_sha256_hex(
                &long_key,
                b"Test Using Larger Than Block-Size Key - Hash Key First"
            ),
            "60e431591ee0b67f0d8a26aacbf5b77f8e0bc6213728c5140546040f0ee37f54"
        );
    }

    #[test]
    fn entitlement_policy_supports_self_hosted_default_and_strict_pro_verification() {
        let empty_headers = HeaderMap::new();
        let alice = VerifiedIdentity {
            tenant: "sub-alice".to_string(),
            claimed_tier: None,
        };
        let bob = VerifiedIdentity {
            tenant: "sub-bob".to_string(),
            claimed_tier: None,
        };

        // Self-hosted default grants Pro to every authenticated tenant without extra headers.
        let self_hosted = ServerEntitlementPolicy::self_hosted_default();
        assert!(!self_hosted.requires_pro());
        assert_eq!(
            self_hosted.resolve(&alice, &empty_headers),
            EntitlementTier::Pro
        );

        // Enforced Pro policy with allowlist + HMAC secret
        let secret = b"test-entitlement-secret-key";
        let now_secs = Arc::new(std::sync::atomic::AtomicU64::new(1_700_000_000));
        let clk = Arc::clone(&now_secs);
        let policy = ServerEntitlementPolicy::with_config(
            true,
            parse_csv_set(Some("sub-allowlisted")),
            Some(secret.to_vec()),
            Arc::new(move || clk.load(std::sync::atomic::Ordering::Relaxed)),
        );
        assert!(policy.requires_pro());

        // Plain free user without allowlist/claim/header -> Free
        assert_eq!(
            policy.resolve(&alice, &empty_headers),
            EntitlementTier::Free
        );

        // Allowlisted tenant -> Pro
        let allowlisted = VerifiedIdentity {
            tenant: "sub-allowlisted".to_string(),
            claimed_tier: None,
        };
        assert_eq!(
            policy.resolve(&allowlisted, &empty_headers),
            EntitlementTier::Pro
        );

        // Verified JWT Pro claim -> Pro
        let claimed_pro = VerifiedIdentity {
            tenant: "sub-claimed".to_string(),
            claimed_tier: Some(EntitlementTier::Pro),
        };
        assert_eq!(
            policy.resolve(&claimed_pro, &empty_headers),
            EntitlementTier::Pro
        );

        // Valid signed HMAC header bound to sub-alice -> Pro for alice, rejected for bob!
        let valid_tok =
            sign_entitlement_token(secret, "sub-alice", EntitlementTier::Pro, 1_700_003_600);
        let mut alice_headers = HeaderMap::new();
        alice_headers.insert(ENTITLEMENT_HEADER, valid_tok.parse().unwrap());
        assert_eq!(policy.resolve(&alice, &alice_headers), EntitlementTier::Pro);
        assert_eq!(policy.resolve(&bob, &alice_headers), EntitlementTier::Free);

        // Tampered header -> Free
        let mut tampered = HeaderMap::new();
        tampered.insert(
            ENTITLEMENT_HEADER,
            "pro.1700003600.deadbeef".parse().unwrap(),
        );
        assert_eq!(policy.resolve(&alice, &tampered), EntitlementTier::Free);

        // Expired header -> Free
        now_secs.store(1_700_003_600, std::sync::atomic::Ordering::Relaxed);
        assert_eq!(
            policy.resolve(&alice, &alice_headers),
            EntitlementTier::Free
        );
    }
}
