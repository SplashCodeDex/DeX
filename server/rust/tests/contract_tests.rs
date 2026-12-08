//! End-to-end HTTP contract tests mirroring `SyncHostRoutesTest.kt` and
//! `RelayAndPunchRoutesTest.kt` against a real TCP-bound `dex-server`.

use std::collections::HashMap;
use std::sync::Arc;

use axum::http::StatusCode;
use dex_server::auth::FixtureIdTokenVerifier;
use dex_server::build_app_with_stores;
use dex_server::punch::PunchTable;
use dex_server::relay::RelaySessionRegistry;
use dex_server::sync_store::{HlcTimestamp, SyncExchangeResponse, SyncHostStore, SyncRecord};
use serde_json::json;
use tokio::net::TcpListener;

struct TestServer {
    base_url: String,
    sync_store: Arc<SyncHostStore>,
    relay_registry: Arc<RelaySessionRegistry>,
    handle: tokio::task::JoinHandle<()>,
}

impl Drop for TestServer {
    fn drop(&mut self) {
        self.handle.abort();
    }
}

async fn spawn_server() -> TestServer {
    let mut tokens = HashMap::new();
    tokens.insert("token-alice".to_string(), "sub-alice".to_string());
    tokens.insert("token-bob".to_string(), "sub-bob".to_string());
    tokens.insert("token-quota".to_string(), "sub-quota".to_string());

    let verifier = Arc::new(FixtureIdTokenVerifier::new(tokens));
    let sync_store = Arc::new(SyncHostStore::new());
    let punch_table = Arc::new(PunchTable::new());
    let relay_registry = Arc::new(RelaySessionRegistry::new());

    let app = build_app_with_stores(
        verifier,
        Arc::clone(&sync_store),
        punch_table,
        Arc::clone(&relay_registry),
    );

    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let handle = tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });

    TestServer {
        base_url: format!("http://{addr}"),
        sync_store,
        relay_registry,
        handle,
    }
}

fn sample_record(
    collection: &str,
    key: &str,
    physical: i64,
    device_id: &str,
    alias: &str,
) -> SyncRecord {
    SyncRecord {
        collection: collection.to_string(),
        key: key.to_string(),
        hlc: HlcTimestamp {
            physical,
            counter: 0,
        },
        device_id: device_id.to_string(),
        payload: Some(json!({ "alias": alias })),
    }
}

#[tokio::test]
async fn healthz_and_auth_gates() {
    let srv = spawn_server().await;
    let client = reqwest::Client::new();

    let h = client
        .get(format!("{}/healthz", srv.base_url))
        .send()
        .await
        .unwrap();
    assert_eq!(h.status(), StatusCode::OK);
    assert_eq!(h.text().await.unwrap(), "ok");

    // All authenticated endpoints must return 401 without bearer or with forged bearer.
    assert_eq!(
        client
            .post(format!("{}/sync/v1/exchange", srv.base_url))
            .header("Content-Type", "application/json")
            .body(r#"{"deviceId":"d","deltas":[]}"#)
            .send()
            .await
            .unwrap()
            .status(),
        StatusCode::UNAUTHORIZED
    );
    assert_eq!(
        client
            .post(format!("{}/sync/v1/exchange", srv.base_url))
            .header("Authorization", "Bearer forged")
            .header("Content-Type", "application/json")
            .body(r#"{"deviceId":"d","deltas":[]}"#)
            .send()
            .await
            .unwrap()
            .status(),
        StatusCode::UNAUTHORIZED
    );
    assert_eq!(
        client
            .get(format!(
                "{}/punch/register?fingerprint=fp&ip=1.2.3.4&port=443",
                srv.base_url
            ))
            .send()
            .await
            .unwrap()
            .status(),
        StatusCode::UNAUTHORIZED
    );
    assert_eq!(
        client
            .get(format!("{}/punch/resolve?fingerprint=fp", srv.base_url))
            .send()
            .await
            .unwrap()
            .status(),
        StatusCode::UNAUTHORIZED
    );
    assert_eq!(
        client
            .post(format!(
                "{}/relay/v1/session?targetDeviceId=fp-phone",
                srv.base_url
            ))
            .send()
            .await
            .unwrap()
            .status(),
        StatusCode::UNAUTHORIZED
    );
}

#[tokio::test]
async fn sync_tenant_isolation_hlc_lww_illegal_collections_and_delta_cursor() {
    let srv = spawn_server().await;
    let client = reqwest::Client::new();

    let push = |token: &str, body: serde_json::Value| {
        let url = format!("{}/sync/v1/exchange", srv.base_url);
        let client = client.clone();
        let token = token.to_string();
        async move {
            let resp = client
                .post(url)
                .header("Authorization", format!("Bearer {token}"))
                .json(&body)
                .send()
                .await
                .unwrap();
            assert_eq!(resp.status(), StatusCode::OK);
            resp.json::<SyncExchangeResponse>().await.unwrap()
        }
    };

    let older = sample_record("settings", "theme", 1_000, "device-a", "old");
    let newer = sample_record("settings", "theme", 2_000, "device-a", "new");
    let stale_resend = SyncRecord {
        device_id: "device-b".to_string(),
        ..older.clone()
    };

    let r1 = push(
        "token-alice",
        json!({ "deviceId": "device-a", "deltas": [older] }),
    )
    .await;
    assert_eq!(r1.records.len(), 1);
    assert_eq!(r1.host_seq, 1);

    let r2 = push(
        "token-alice",
        json!({ "deviceId": "device-a", "deltas": [newer.clone()] }),
    )
    .await;
    assert_eq!(r2.host_seq, 2);

    let _ = push(
        "token-alice",
        json!({ "deviceId": "device-a", "deltas": [stale_resend] }),
    )
    .await;
    assert_eq!(
        srv.sync_store.record("sub-alice", "settings", "theme"),
        Some(newer)
    );

    // Illegal collection dropped at the door.
    let evil = sample_record("clipboard-content", "c1", 1_000, "device-a", "secret");
    let _ = push(
        "token-alice",
        json!({ "deviceId": "device-a", "deltas": [evil] }),
    )
    .await;
    assert!(
        srv.sync_store
            .record("sub-alice", "clipboard-content", "c1")
            .is_none()
    );

    // Tenant isolation: Bob never sees Alice's records.
    let bob = push("token-bob", json!({ "deviceId": "device-b", "deltas": [] })).await;
    assert!(bob.records.is_empty());

    // Up-to-date cursor returns empty delta window.
    let idle = push(
        "token-alice",
        json!({ "deviceId": "device-a", "deltas": [], "sinceHostSeq": r2.host_seq }),
    )
    .await;
    assert!(idle.records.is_empty());
    assert_eq!(idle.host_seq, r2.host_seq);

    // One new write returns only that record after the cursor.
    let locale = sample_record("settings", "locale", 3_000, "device-a", "en-US");
    let _ = push(
        "token-alice",
        json!({ "deviceId": "device-a", "deltas": [locale] }),
    )
    .await;
    let delta = push(
        "token-alice",
        json!({ "deviceId": "device-a", "deltas": [], "sinceHostSeq": r2.host_seq }),
    )
    .await;
    assert_eq!(delta.records.len(), 1);
    assert_eq!(delta.records[0].key, "locale");
}

#[tokio::test]
async fn sync_dos_bounds_and_malformed_body() {
    let srv = spawn_server().await;
    let client = reqwest::Client::new();

    // Malformed JSON -> 400
    let bad = client
        .post(format!("{}/sync/v1/exchange", srv.base_url))
        .header("Authorization", "Bearer token-alice")
        .body("not-json")
        .send()
        .await
        .unwrap();
    assert_eq!(bad.status(), StatusCode::BAD_REQUEST);

    // Blank record key -> 400
    let blank_key = client
        .post(format!("{}/sync/v1/exchange", srv.base_url))
        .header("Authorization", "Bearer token-alice")
        .json(&json!({
            "deviceId": "d",
            "deltas": [{
                "collection": "settings",
                "key": "   ",
                "hlc": { "physical": 1, "counter": 0 },
                "deviceId": "d"
            }]
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(blank_key.status(), StatusCode::BAD_REQUEST);

    // Too many deltas (> 1000) -> 413
    let too_many: Vec<_> = (0..1_001)
        .map(|i| sample_record("settings", &format!("k-{i}"), i as i64, "d", "v"))
        .collect();
    let resp = client
        .post(format!("{}/sync/v1/exchange", srv.base_url))
        .header("Authorization", "Bearer token-alice")
        .json(&json!({ "deviceId": "d", "deltas": too_many }))
        .send()
        .await
        .unwrap();
    assert_eq!(resp.status(), StatusCode::PAYLOAD_TOO_LARGE);

    // Overlong deviceId (> 256) -> 413
    let long_id = "x".repeat(257);
    let resp = client
        .post(format!("{}/sync/v1/exchange", srv.base_url))
        .header("Authorization", "Bearer token-alice")
        .json(&json!({ "deviceId": long_id, "deltas": [] }))
        .send()
        .await
        .unwrap();
    assert_eq!(resp.status(), StatusCode::PAYLOAD_TOO_LARGE);
}

#[tokio::test]
async fn punch_round_trip_isolation_refresh_and_validation() {
    let srv = spawn_server().await;
    let client = reqwest::Client::new();

    let reg = client
        .get(format!(
            "{}/punch/register?fingerprint=fp-phone&ip=203.0.113.7&port=48424",
            srv.base_url
        ))
        .header("Authorization", "Bearer token-alice")
        .send()
        .await
        .unwrap();
    assert_eq!(reg.status(), StatusCode::OK);

    let res = client
        .get(format!(
            "{}/punch/resolve?fingerprint=fp-phone",
            srv.base_url
        ))
        .header("Authorization", "Bearer token-alice")
        .send()
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::OK);
    let v: serde_json::Value = res.json().await.unwrap();
    assert_eq!(v["ip"], "203.0.113.7");
    assert_eq!(v["port"], 48424);

    // Cross-tenant resolve -> indistinguishable 404.
    let stranger = client
        .get(format!(
            "{}/punch/resolve?fingerprint=fp-phone",
            srv.base_url
        ))
        .header("Authorization", "Bearer token-bob")
        .send()
        .await
        .unwrap();
    assert_eq!(stranger.status(), StatusCode::NOT_FOUND);

    // Cross-tenant overwrite attempt: Bob registering Alice's fingerprint MUST NOT clobber Alice.
    let bob_reg = client
        .get(format!(
            "{}/punch/register?fingerprint=fp-phone&ip=198.51.100.99&port=11111",
            srv.base_url
        ))
        .header("Authorization", "Bearer token-bob")
        .send()
        .await
        .unwrap();
    assert_eq!(bob_reg.status(), StatusCode::OK);

    let alice_still_intact = client
        .get(format!(
            "{}/punch/resolve?fingerprint=fp-phone",
            srv.base_url
        ))
        .header("Authorization", "Bearer token-alice")
        .send()
        .await
        .unwrap();
    assert_eq!(alice_still_intact.status(), StatusCode::OK);
    let intact_json: serde_json::Value = alice_still_intact.json().await.unwrap();
    assert_eq!(intact_json["ip"], "203.0.113.7");
    assert_eq!(intact_json["port"], 48424);

    // Bad port -> 400.
    let bad_port = client
        .get(format!(
            "{}/punch/register?fingerprint=fp&ip=1.2.3.4&port=99999",
            srv.base_url
        ))
        .header("Authorization", "Bearer token-alice")
        .send()
        .await
        .unwrap();
    assert_eq!(bad_port.status(), StatusCode::BAD_REQUEST);
}

#[tokio::test]
async fn relay_close_rejects_wrong_token_without_killing_session_and_download_accepts_header_token()
{
    let srv = spawn_server().await;
    let client = reqwest::Client::new();

    let open = client
        .post(format!(
            "{}/relay/v1/session?targetDeviceId=fp-phone",
            srv.base_url
        ))
        .header("Authorization", "Bearer token-alice")
        .send()
        .await
        .unwrap();
    assert_eq!(open.status(), StatusCode::OK);
    let body: serde_json::Value = open.json().await.unwrap();
    let sid = body["sessionId"].as_str().unwrap().to_string();
    let tok = body["streamToken"].as_str().unwrap().to_string();

    // Attacker with wrong streamToken MUST be rejected and MUST NOT kill the active session.
    let evil_close = client
        .post(format!("{}/relay/v1/session/{sid}/close", srv.base_url))
        .header("X-DeX-Stream-Token", "wrong-token")
        .send()
        .await
        .unwrap();
    assert_eq!(evil_close.status(), StatusCode::GONE);
    assert_eq!(srv.relay_registry.active_sessions_for("sub-alice"), 1);

    // Legitimate receiver authenticates via X-DeX-Stream-Token header and drains intact bytes.
    let dl_client = client.clone();
    let dl_url = format!("{}/relay/v1/session/{sid}/data", srv.base_url);
    let dl_tok = tok.clone();
    let dl_task = tokio::spawn(async move {
        let resp = dl_client
            .get(dl_url)
            .header("X-DeX-Stream-Token", dl_tok)
            .send()
            .await
            .unwrap();
        assert_eq!(resp.status(), StatusCode::OK);
        resp.bytes().await.unwrap()
    });

    let up = client
        .post(format!("{}/relay/v1/session/{sid}/data", srv.base_url))
        .header("X-DeX-Stream-Token", &tok)
        .body(b"hello-secure-relay".to_vec())
        .send()
        .await
        .unwrap();
    assert_eq!(up.status(), StatusCode::OK);

    let done = client
        .post(format!("{}/relay/v1/session/{sid}/complete", srv.base_url))
        .header("X-DeX-Stream-Token", &tok)
        .send()
        .await
        .unwrap();
    assert_eq!(done.status(), StatusCode::OK);

    assert_eq!(dl_task.await.unwrap().as_ref(), b"hello-secure-relay");
    assert_eq!(srv.relay_registry.active_sessions_for("sub-alice"), 0);
}

#[tokio::test]
async fn relay_quota_gate_and_concurrent_streaming_integrity() {
    let srv = spawn_server().await;
    let client = reqwest::Client::new();

    let open = |token: &str| {
        let url = format!("{}/relay/v1/session?targetDeviceId=fp-phone", srv.base_url);
        let client = client.clone();
        let token = token.to_string();
        async move {
            let resp = client
                .post(url)
                .header("Authorization", format!("Bearer {token}"))
                .send()
                .await
                .unwrap();
            (resp.status(), resp.text().await.unwrap())
        }
    };

    let (st1, body1) = open("token-quota").await;
    assert_eq!(st1, StatusCode::OK);
    let j1: serde_json::Value = serde_json::from_str(&body1).unwrap();
    let sid1 = j1["sessionId"].as_str().unwrap().to_string();
    let tok1 = j1["streamToken"].as_str().unwrap().to_string();

    let (st2, body2) = open("token-quota").await;
    assert_eq!(st2, StatusCode::OK);
    let j2: serde_json::Value = serde_json::from_str(&body2).unwrap();
    let sid2 = j2["sessionId"].as_str().unwrap().to_string();
    let tok2 = j2["streamToken"].as_str().unwrap().to_string();

    // Third concurrent session must be rejected with 429 BEFORE any byte moves.
    let (st3, _) = open("token-quota").await;
    assert_eq!(st3, StatusCode::TOO_MANY_REQUESTS);

    // Stream 4 MiB through session 1 while receiver drains concurrently.
    let payload: Vec<u8> = (0..(4 * 1024 * 1024))
        .map(|i| ((i * 31 + 13) & 0xFF) as u8)
        .collect();

    let dl_url = format!(
        "{}/relay/v1/session/{sid1}/data?streamToken={tok1}",
        srv.base_url
    );
    let dl_client = client.clone();
    let dl_task = tokio::spawn(async move {
        let resp = dl_client.get(dl_url).send().await.unwrap();
        assert_eq!(resp.status(), StatusCode::OK);
        resp.bytes().await.unwrap()
    });

    let up_resp = client
        .post(format!("{}/relay/v1/session/{sid1}/data", srv.base_url))
        .header("X-DeX-Stream-Token", &tok1)
        .header("Content-Type", "application/octet-stream")
        .body(payload.clone())
        .send()
        .await
        .unwrap();
    assert_eq!(up_resp.status(), StatusCode::OK);
    let up_json: serde_json::Value = up_resp.json().await.unwrap();
    assert_eq!(up_json["relayed"], true);
    assert_eq!(up_json["bytes"], payload.len() as u64);

    let comp = client
        .post(format!("{}/relay/v1/session/{sid1}/complete", srv.base_url))
        .header("X-DeX-Stream-Token", &tok1)
        .send()
        .await
        .unwrap();
    assert_eq!(comp.status(), StatusCode::OK);

    let received = dl_task.await.unwrap();
    assert_eq!(received.as_ref(), payload.as_slice());

    // Close session 2 and verify quota is completely freed.
    let close2 = client
        .post(format!("{}/relay/v1/session/{sid2}/close", srv.base_url))
        .header("X-DeX-Stream-Token", &tok2)
        .send()
        .await
        .unwrap();
    assert_eq!(close2.status(), StatusCode::OK);
    assert_eq!(srv.relay_registry.active_sessions_for("sub-quota"), 0);
}
