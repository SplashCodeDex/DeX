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

use std::collections::HashMap;
use std::future::Future;
use std::pin::Pin;
use std::time::{Duration, Instant};

use jsonwebtoken::{Algorithm, DecodingKey, Validation, decode, decode_header};
use serde::Deserialize;
use tokio::sync::RwLock;

pub const DEFAULT_GOOGLE_JWKS_URL: &str = "https://www.googleapis.com/oauth2/v3/certs";
const GOOGLE_ISSUERS: [&str; 2] = ["accounts.google.com", "https://accounts.google.com"];
const DEFAULT_JWKS_TTL_SECS: u64 = 3_600;
const MIN_JWKS_TTL_SECS: u64 = 60;
const MAX_JWKS_TTL_SECS: u64 = 86_400;
const MIN_REFRESH_COOLDOWN_SECS: u64 = 5;
const CLOCK_SKEW_LEEWAY_SECS: u64 = 300;

pub type VerifyFuture<'a> = Pin<Box<dyn Future<Output = Option<String>> + Send + 'a>>;

pub trait IdTokenVerifier: Send + Sync {
    /// Returns the verified Google `sub` claim (tenant ID), or `None` on any failure.
    fn verify_token<'a>(&'a self, id_token: &'a str) -> VerifyFuture<'a>;
}

/// Dev/test in-memory `token -> sub` table. Never enabled in production.
pub struct FixtureIdTokenVerifier {
    tokens: HashMap<String, String>,
}

impl FixtureIdTokenVerifier {
    pub fn new(tokens: HashMap<String, String>) -> Self {
        Self { tokens }
    }
}

impl IdTokenVerifier for FixtureIdTokenVerifier {
    fn verify_token<'a>(&'a self, id_token: &'a str) -> VerifyFuture<'a> {
        let result = self.tokens.get(id_token).cloned();
        Box::pin(async move { result })
    }
}

/// Parses `DEX_FIXTURE_TOKENS` (`tok-a=sub-a, tok-b=sub=b`), matching `Main.kt` verbatim.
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

impl IdTokenVerifier for GoogleIdTokenVerifier {
    fn verify_token<'a>(&'a self, id_token: &'a str) -> VerifyFuture<'a> {
        Box::pin(async move {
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
                None
            } else {
                Some(data.claims.sub)
            }
        })
    }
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
            },
            &enc_key,
        )
        .unwrap();
        assert_eq!(
            verifier.verify_token(&good).await.as_deref(),
            Some("google-sub-42")
        );

        let wrong_aud = encode(
            &header,
            &TestClaims {
                sub: "google-sub-42",
                aud: "wrong-client",
                iss: "https://accounts.google.com",
                exp: now + 3600,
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
            },
            &enc_key,
        )
        .unwrap();
        assert_eq!(verifier.verify_token(&expired).await, None);

        server.abort();
    }
}
