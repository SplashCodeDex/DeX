//! End-to-end HTTP contract tests mirroring `SyncHostRoutesTest.kt` and
//! `RelayAndPunchRoutesTest.kt` against a real TCP-bound `dex-server`.

use std::collections::HashMap;
use std::sync::Arc;
use std::sync::atomic::{AtomicI64, AtomicU64, Ordering};

use axum::http::StatusCode;
use dex_server::auth::{
    ENTITLEMENT_HEADER, EntitlementTier, FixtureIdTokenVerifier, ServerEntitlementPolicy,
    parse_csv_set, sign_entitlement_token,
};
use dex_server::mailbox::{MailboxConfig, MailboxStore, base64_encode};
use dex_server::protocol::{capabilities, mailbox_limits};
use dex_server::punch::PunchTable;
use dex_server::relay::RelaySessionRegistry;
use dex_server::sync_store::{
    HlcTimestamp, RosterPresenceTable, SyncExchangeResponse, SyncHostStore, SyncRecord,
};
use dex_server::{build_app_full, build_app_with_stores};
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
    assert_eq!(
        client
            .get(format!("{}/sync/v1/roster", srv.base_url))
            .send()
            .await
            .unwrap()
            .status(),
        StatusCode::UNAUTHORIZED
    );
    assert_eq!(
        client
            .post(format!("{}/sync/v1/roster/presence", srv.base_url))
            .json(&json!({ "fingerprint": "fp-1", "alias": "PC", "deviceRole": "desktop" }))
            .send()
            .await
            .unwrap()
            .status(),
        StatusCode::UNAUTHORIZED
    );
    assert_eq!(
        client
            .delete(format!("{}/sync/v1/roster/presence/fp-1", srv.base_url))
            .send()
            .await
            .unwrap()
            .status(),
        StatusCode::UNAUTHORIZED
    );
    assert_eq!(
        client
            .post(format!("{}/relay/v1/mailbox/enqueue", srv.base_url))
            .json(&json!({
                "senderFingerprint": "fp-1",
                "recipientFingerprint": "fp-2",
                "ciphertextB64": "AQID"
            }))
            .send()
            .await
            .unwrap()
            .status(),
        StatusCode::UNAUTHORIZED
    );
    assert_eq!(
        client
            .get(format!(
                "{}/relay/v1/mailbox/drain?recipientFingerprint=fp-2",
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
            .delete(format!("{}/relay/v1/mailbox/item-1", srv.base_url))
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

    let dl_url = format!("{}/relay/v1/session/{sid1}/data", srv.base_url);
    let dl_client = client.clone();
    let dl_tok = tok1.clone();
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

    // Query-string ?streamToken= without X-DeX-Stream-Token header MUST be rejected (400).
    let query_only = client
        .get(format!(
            "{}/relay/v1/session/{sid2}/data?streamToken={tok2}",
            srv.base_url
        ))
        .send()
        .await
        .unwrap();
    assert_eq!(query_only.status(), StatusCode::BAD_REQUEST);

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

#[tokio::test]
async fn sync_pagination_over_5000_records_delivers_all_pages_without_drops() {
    let srv = spawn_server().await;
    let client = reqwest::Client::new();

    for batch_idx in 0..6 {
        let count = if batch_idx < 5 { 1_000 } else { 2 };
        let deltas: Vec<_> = (0..count)
            .map(|i| {
                sample_record(
                    "history",
                    &format!("k-{batch_idx}-{i}"),
                    1_000 + batch_idx as i64,
                    "dev-b",
                    &format!("v-{i}"),
                )
            })
            .collect();
        let resp = client
            .post(format!("{}/sync/v1/exchange", srv.base_url))
            .header("Authorization", "Bearer token-alice")
            .json(&json!({ "deviceId": "dev-b", "deltas": deltas, "sinceHostSeq": 0 }))
            .send()
            .await
            .unwrap();
        assert_eq!(resp.status(), StatusCode::OK);
    }

    let p1 = client
        .post(format!("{}/sync/v1/exchange", srv.base_url))
        .header("Authorization", "Bearer token-alice")
        .json(&json!({ "deviceId": "dev-a", "deltas": [], "sinceHostSeq": 0 }))
        .send()
        .await
        .unwrap()
        .json::<SyncExchangeResponse>()
        .await
        .unwrap();
    assert_eq!(p1.records.len(), 5_000);
    assert!(p1.has_more);
    assert_eq!(p1.host_seq, 5_000);

    let p2 = client
        .post(format!("{}/sync/v1/exchange", srv.base_url))
        .header("Authorization", "Bearer token-alice")
        .json(&json!({
            "deviceId": "dev-a",
            "deltas": [],
            "sinceHostSeq": p1.host_seq,
            "hostEpoch": p1.host_epoch,
        }))
        .send()
        .await
        .unwrap()
        .json::<SyncExchangeResponse>()
        .await
        .unwrap();
    assert_eq!(p2.records.len(), 2);
    assert!(!p2.has_more);
    assert_eq!(p2.host_seq, 5_002);

    let keys: std::collections::HashSet<_> = p1
        .records
        .iter()
        .chain(p2.records.iter())
        .map(|r| r.key.clone())
        .collect();
    assert_eq!(keys.len(), 5_002);
}

#[tokio::test]
async fn sync_restart_without_persistence_recovers_stale_client_cursor_and_epoch_mismatch() {
    let client = reqwest::Client::new();

    let (dev_a_cursor, old_epoch) = {
        let srv1 = spawn_server().await;
        let deltas5: Vec<_> = (0..5)
            .map(|i| sample_record("settings", &format!("s-{i}"), 1_000 + i, "dev-a", "v"))
            .collect();
        let r = client
            .post(format!("{}/sync/v1/exchange", srv1.base_url))
            .header("Authorization", "Bearer token-alice")
            .json(&json!({ "deviceId": "dev-a", "deltas": deltas5, "sinceHostSeq": 0 }))
            .send()
            .await
            .unwrap()
            .json::<SyncExchangeResponse>()
            .await
            .unwrap();
        assert_eq!(r.host_seq, 5);
        (r.host_seq, r.host_epoch.unwrap())
    };

    // New server without shared persistence: dev-b pushes 2 records (seq=2 < dev_a_cursor=5).
    let srv2 = spawn_server().await;
    let deltas2: Vec<_> = (0..2)
        .map(|i| sample_record("settings", &format!("new-{i}"), 2_000 + i, "dev-b", "v"))
        .collect();
    let rb = client
        .post(format!("{}/sync/v1/exchange", srv2.base_url))
        .header("Authorization", "Bearer token-alice")
        .json(&json!({ "deviceId": "dev-b", "deltas": deltas2, "sinceHostSeq": 0 }))
        .send()
        .await
        .unwrap()
        .json::<SyncExchangeResponse>()
        .await
        .unwrap();
    assert_eq!(rb.host_seq, 2);
    let new_epoch = rb.host_epoch.unwrap();
    assert_ne!(new_epoch, old_epoch);

    // Older client without hostEpoch: since=5 > seq=2 must still return all 2 records.
    let ra_legacy = client
        .post(format!("{}/sync/v1/exchange", srv2.base_url))
        .header("Authorization", "Bearer token-alice")
        .json(&json!({ "deviceId": "dev-a", "deltas": [], "sinceHostSeq": dev_a_cursor }))
        .send()
        .await
        .unwrap()
        .json::<SyncExchangeResponse>()
        .await
        .unwrap();
    assert_eq!(ra_legacy.records.len(), 2);
    assert_eq!(ra_legacy.host_seq, 2);

    // Even after dev-b pushes 10 more records (seq=12 > dev_a_cursor=5), stale hostEpoch triggers full catch-up!
    let deltas10: Vec<_> = (0..10)
        .map(|i| sample_record("settings", &format!("more-{i}"), 3_000 + i, "dev-b", "v"))
        .collect();
    let _ = client
        .post(format!("{}/sync/v1/exchange", srv2.base_url))
        .header("Authorization", "Bearer token-alice")
        .json(&json!({ "deviceId": "dev-b", "deltas": deltas10, "sinceHostSeq": 2 }))
        .send()
        .await
        .unwrap();

    let ra_epoch = client
        .post(format!("{}/sync/v1/exchange", srv2.base_url))
        .header("Authorization", "Bearer token-alice")
        .json(&json!({
            "deviceId": "dev-a",
            "deltas": [],
            "sinceHostSeq": dev_a_cursor,
            "hostEpoch": old_epoch,
        }))
        .send()
        .await
        .unwrap()
        .json::<SyncExchangeResponse>()
        .await
        .unwrap();
    assert_eq!(ra_epoch.records.len(), 12);
    assert_eq!(ra_epoch.host_seq, 12);
    assert_eq!(ra_epoch.host_epoch.as_deref(), Some(new_epoch.as_str()));
}

async fn spawn_persistent_server(data_dir: &std::path::Path) -> TestServer {
    let mut tokens = HashMap::new();
    tokens.insert("token-alice".to_string(), "sub-alice".to_string());
    let verifier = Arc::new(FixtureIdTokenVerifier::new(tokens));
    let sync_store = Arc::new(SyncHostStore::open(data_dir).unwrap());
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

#[tokio::test]
async fn sync_persistent_store_preserves_epoch_cursor_and_deltas_across_restarts() {
    let dir = std::env::temp_dir().join(format!("dex_contract_persist_{}", uuid::Uuid::new_v4()));
    let _ = std::fs::remove_dir_all(&dir);
    let client = reqwest::Client::new();

    let (cursor_before, epoch_before) = {
        let srv1 = spawn_persistent_server(&dir).await;
        let deltas5: Vec<_> = (0..5)
            .map(|i| sample_record("settings", &format!("p-{i}"), 1_000 + i, "dev-a", "v"))
            .collect();
        let r = client
            .post(format!("{}/sync/v1/exchange", srv1.base_url))
            .header("Authorization", "Bearer token-alice")
            .json(&json!({ "deviceId": "dev-a", "deltas": deltas5, "sinceHostSeq": 0 }))
            .send()
            .await
            .unwrap()
            .json::<SyncExchangeResponse>()
            .await
            .unwrap();
        assert_eq!(r.host_seq, 5);
        (r.host_seq, r.host_epoch.unwrap())
    };

    let srv2 = spawn_persistent_server(&dir).await;
    let deltas2: Vec<_> = (0..2)
        .map(|i| sample_record("settings", &format!("q-{i}"), 2_000 + i, "dev-b", "v"))
        .collect();
    let rb = client
        .post(format!("{}/sync/v1/exchange", srv2.base_url))
        .header("Authorization", "Bearer token-alice")
        .json(&json!({ "deviceId": "dev-b", "deltas": deltas2, "sinceHostSeq": 0 }))
        .send()
        .await
        .unwrap()
        .json::<SyncExchangeResponse>()
        .await
        .unwrap();
    assert_eq!(rb.host_seq, 7);
    assert_eq!(rb.host_epoch.as_deref(), Some(epoch_before.as_str()));

    let ra = client
        .post(format!("{}/sync/v1/exchange", srv2.base_url))
        .header("Authorization", "Bearer token-alice")
        .json(&json!({
            "deviceId": "dev-a",
            "deltas": [],
            "sinceHostSeq": cursor_before,
            "hostEpoch": epoch_before,
        }))
        .send()
        .await
        .unwrap()
        .json::<SyncExchangeResponse>()
        .await
        .unwrap();
    assert_eq!(ra.records.len(), 2);
    assert_eq!(ra.host_seq, 7);

    let full = client
        .post(format!("{}/sync/v1/exchange", srv2.base_url))
        .header("Authorization", "Bearer token-alice")
        .json(&json!({ "deviceId": "dev-fresh", "deltas": [], "sinceHostSeq": 0 }))
        .send()
        .await
        .unwrap()
        .json::<SyncExchangeResponse>()
        .await
        .unwrap();
    assert_eq!(full.records.len(), 7);

    drop(srv2);
    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn roster_multi_device_pc_to_pc_phone_to_phone_privacy_and_isolation() {
    let srv = spawn_server().await;
    let client = reqwest::Client::new();

    // Seed offline Windows desktop + tombstoned retired device into Alice's synced devices collection.
    let seed = client
        .post(format!("{}/sync/v1/exchange", srv.base_url))
        .header("Authorization", "Bearer token-alice")
        .json(&json!({
            "deviceId": "fp-win-pc",
            "deltas": [
                {
                    "collection": "devices",
                    "key": "fp-win-pc",
                    "hlc": { "physical": 5000, "counter": 0 },
                    "deviceId": "fp-win-pc",
                    "payload": {
                        "alias": "Windows Workstation",
                        "deviceType": "desktop",
                        "deviceRole": "desktop",
                        "platform": "windows",
                        "deviceModel": "Custom Tower",
                        "protocolVersion": 2,
                        "capabilities": [
                            capabilities::PEER_PC_TO_PC,
                            capabilities::QUEUE_OFFLINE,
                            capabilities::CLIPBOARD_IMAGE
                        ]
                    }
                },
                {
                    "collection": "devices",
                    "key": "fp-retired",
                    "hlc": { "physical": 6000, "counter": 0 },
                    "deviceId": "fp-retired",
                    "payload": null
                }
            ]
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(seed.status(), StatusCode::OK);

    // Privacy law: sync exchange and roster presence MUST reject forbidden content/identity fields.
    for forbidden in ["googleSub", "identityHash", "token", "text"] {
        let bad_sync = client
            .post(format!("{}/sync/v1/exchange", srv.base_url))
            .header("Authorization", "Bearer token-alice")
            .json(&json!({
                "deviceId": "fp-win-pc",
                "deltas": [{
                    "collection": "devices",
                    "key": "fp-bad",
                    "hlc": { "physical": 7000, "counter": 0 },
                    "deviceId": "fp-win-pc",
                    "payload": { "alias": "Bad", forbidden: "leak" }
                }]
            }))
            .send()
            .await
            .unwrap();
        assert_eq!(bad_sync.status(), StatusCode::BAD_REQUEST);

        let bad_presence = client
            .post(format!("{}/sync/v1/roster/presence", srv.base_url))
            .header("Authorization", "Bearer token-alice")
            .json(&json!({
                "fingerprint": "fp-bad",
                "alias": "Bad Device",
                "deviceRole": "desktop",
                forbidden: "leak"
            }))
            .send()
            .await
            .unwrap();
        assert_eq!(bad_presence.status(), StatusCode::BAD_REQUEST);
    }

    // Alice announces live macOS laptop (PC-to-PC), Android phone, and Android tablet.
    for payload in [
        json!({
            "fingerprint": "fp-mac-book",
            "alias": "MacBook Pro",
            "deviceRole": "laptop",
            "deviceType": "desktop",
            "platform": "macos",
            "deviceModel": "MacBookPro18,1",
            "protocolVersion": 2,
            "capabilities": [
                capabilities::PEER_PC_TO_PC,
                capabilities::QUEUE_OFFLINE,
                capabilities::BATTERY_ALERTS,
                capabilities::PEER_PC_TO_PC
            ]
        }),
        json!({
            "fingerprint": "fp-pixel",
            "alias": "Pixel 9",
            "deviceRole": "phone",
            "platform": "android",
            "capabilities": [
                capabilities::CLIPBOARD_IMAGE,
                capabilities::HANDOFF_OPEN,
                capabilities::QUEUE_OFFLINE
            ]
        }),
        json!({
            "fingerprint": "fp-tab",
            "alias": "Galaxy Tab",
            "deviceRole": "tablet",
            "platform": "android",
            "capabilities": [
                capabilities::CLIPBOARD_IMAGE,
                capabilities::HANDOFF_OPEN
            ]
        }),
    ] {
        let resp = client
            .post(format!("{}/sync/v1/roster/presence", srv.base_url))
            .header("Authorization", "Bearer token-alice")
            .json(&payload)
            .send()
            .await
            .unwrap();
        assert_eq!(resp.status(), StatusCode::OK);
    }

    // Bob announces a desktop with the SAME fingerprint as Alice's MacBook -> strictly isolated.
    let bob_ann = client
        .post(format!("{}/sync/v1/roster/presence", srv.base_url))
        .header("Authorization", "Bearer token-bob")
        .json(&json!({
            "fingerprint": "fp-mac-book",
            "alias": "Bob Desktop",
            "deviceRole": "desktop",
            "platform": "windows",
            "capabilities": [capabilities::PEER_PC_TO_PC]
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(bob_ann.status(), StatusCode::OK);

    // PC-to-PC roster query for Alice returns live MacBook + offline Windows PC, zero secrets, zero Bob/tombstone.
    let pc_resp = client
        .get(format!(
            "{}/sync/v1/roster?roles=desktop,laptop&capability={}",
            srv.base_url,
            capabilities::PEER_PC_TO_PC
        ))
        .header("Authorization", "Bearer token-alice")
        .send()
        .await
        .unwrap();
    assert_eq!(pc_resp.status(), StatusCode::OK);
    let pc_text = pc_resp.text().await.unwrap();
    assert!(!pc_text.contains("googleSub"));
    assert!(!pc_text.contains("identityHash"));
    assert!(!pc_text.contains("sub-alice"));
    let pc_json: serde_json::Value = serde_json::from_str(&pc_text).unwrap();
    assert_eq!(pc_json["entitlementTier"], "pro");
    let pc_devices = pc_json["devices"].as_array().unwrap();
    assert_eq!(pc_devices.len(), 2);
    assert_eq!(pc_devices[0]["fingerprint"], "fp-mac-book");
    assert_eq!(pc_devices[0]["online"], true);
    assert_eq!(pc_devices[0]["deviceRole"], "laptop");
    assert_eq!(pc_devices[0]["capabilities"].as_array().unwrap().len(), 3);
    assert_eq!(pc_devices[1]["fingerprint"], "fp-win-pc");
    assert_eq!(pc_devices[1]["online"], false);
    assert_eq!(pc_devices[1]["deviceRole"], "desktop");

    // Phone-to-Phone/Tablet query excluding self returns only Galaxy Tab.
    let mobile_resp = client
        .get(format!(
            "{}/sync/v1/roster?roles=phone,tablet&capability={}&onlineOnly=true&excludeFingerprint=fp-pixel",
            srv.base_url,
            capabilities::HANDOFF_OPEN
        ))
        .header("Authorization", "Bearer token-alice")
        .send()
        .await
        .unwrap();
    assert_eq!(mobile_resp.status(), StatusCode::OK);
    let mobile_json: serde_json::Value = mobile_resp.json().await.unwrap();
    let mobile_devices = mobile_json["devices"].as_array().unwrap();
    assert_eq!(mobile_devices.len(), 1);
    assert_eq!(mobile_devices[0]["fingerprint"], "fp-tab");
    assert_eq!(mobile_devices[0]["deviceRole"], "tablet");

    // Cross-tenant delete isolation: Bob cannot delete Alice's phone (404), and deleting his own fp-mac-book leaves Alice intact.
    let bob_del_alice = client
        .delete(format!("{}/sync/v1/roster/presence/fp-pixel", srv.base_url))
        .header("Authorization", "Bearer token-bob")
        .send()
        .await
        .unwrap();
    assert_eq!(bob_del_alice.status(), StatusCode::NOT_FOUND);

    let bob_del_self = client
        .delete(format!(
            "{}/sync/v1/roster/presence/fp-mac-book",
            srv.base_url
        ))
        .header("Authorization", "Bearer token-bob")
        .send()
        .await
        .unwrap();
    assert_eq!(bob_del_self.status(), StatusCode::OK);

    // Alice's MacBook is still online; Bob's roster is now empty.
    let bob_after: serde_json::Value = client
        .get(format!("{}/sync/v1/roster", srv.base_url))
        .header("Authorization", "Bearer token-bob")
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert!(bob_after["devices"].as_array().unwrap().is_empty());

    let alice_online: serde_json::Value = client
        .get(format!(
            "{}/sync/v1/roster?onlineOnly=true&role=laptop",
            srv.base_url
        ))
        .header("Authorization", "Bearer token-alice")
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert_eq!(alice_online["devices"].as_array().unwrap().len(), 1);
    assert_eq!(alice_online["devices"][0]["fingerprint"], "fp-mac-book");
}

#[tokio::test]
async fn mailbox_e2ee_fifo_drain_delete_privacy_and_cross_tenant_isolation() {
    let srv = spawn_server().await;
    let client = reqwest::Client::new();

    // Privacy law: plaintext / secret fields MUST be rejected at the door (400).
    for forbidden in [
        "text",
        "url",
        "body",
        "plaintext",
        "replyText",
        "googleSub",
        "identityHash",
    ] {
        let bad = client
            .post(format!("{}/relay/v1/mailbox/enqueue", srv.base_url))
            .header("Authorization", "Bearer token-alice")
            .json(&json!({
                "senderFingerprint": "fp-pc",
                "recipientFingerprint": "fp-phone",
                "kind": "clipboard",
                "ciphertextB64": base64_encode(b"opaque"),
                forbidden: "should-never-be-accepted"
            }))
            .send()
            .await
            .unwrap();
        assert_eq!(
            bad.status(),
            StatusCode::BAD_REQUEST,
            "expected 400 for forbidden field {forbidden}"
        );
    }

    // Invalid TTL (> 24h or 0), invalid kind, and malformed base64 MUST be rejected (400).
    for bad_body in [
        json!({
            "senderFingerprint": "fp-pc",
            "recipientFingerprint": "fp-phone",
            "ciphertextB64": base64_encode(b"ct"),
            "ttlMs": mailbox_limits::MAX_MAILBOX_TTL_MS + 1
        }),
        json!({
            "senderFingerprint": "fp-pc",
            "recipientFingerprint": "fp-phone",
            "ciphertextB64": base64_encode(b"ct"),
            "ttlMs": 0
        }),
        json!({
            "senderFingerprint": "fp-pc",
            "recipientFingerprint": "fp-phone",
            "kind": "arbitrary-plaintext-kind",
            "ciphertextB64": base64_encode(b"ct")
        }),
        json!({
            "senderFingerprint": "fp-pc",
            "recipientFingerprint": "fp-phone",
            "ciphertextB64": "@@@not-base64@@@"
        }),
    ] {
        let resp = client
            .post(format!("{}/relay/v1/mailbox/enqueue", srv.base_url))
            .header("Authorization", "Bearer token-alice")
            .json(&bad_body)
            .send()
            .await
            .unwrap();
        assert_eq!(resp.status(), StatusCode::BAD_REQUEST);
    }

    // Enqueue 3 opaque E2EE control items in FIFO order for Alice (fp-pc -> fp-phone).
    for (id, kind, ct, nonce) in [
        (
            "m1",
            "clipboard",
            b"opaque-e2ee-clip-1".as_slice(),
            b"nonce-111111".as_slice(),
        ),
        (
            "m2",
            "handoff",
            b"opaque-e2ee-link-2".as_slice(),
            b"nonce-222222".as_slice(),
        ),
        (
            "m3",
            "notification",
            b"opaque-e2ee-notf-3".as_slice(),
            b"nonce-333333".as_slice(),
        ),
    ] {
        let resp = client
            .post(format!("{}/relay/v1/mailbox/enqueue", srv.base_url))
            .header("Authorization", "Bearer token-alice")
            .json(&json!({
                "itemId": id,
                "senderFingerprint": "fp-pc",
                "recipientFingerprint": "fp-phone",
                "kind": kind,
                "ciphertextB64": base64_encode(ct),
                "nonceB64": base64_encode(nonce)
            }))
            .send()
            .await
            .unwrap();
        assert_eq!(resp.status(), StatusCode::CREATED);
        let body: serde_json::Value = resp.json().await.unwrap();
        assert_eq!(body["id"], id);
        assert_eq!(body["kind"], kind);
        assert_eq!(body["byteSize"], ct.len());
    }

    // Duplicate itemId -> 409 Conflict.
    let dup = client
        .post(format!("{}/relay/v1/mailbox/enqueue", srv.base_url))
        .header("Authorization", "Bearer token-alice")
        .json(&json!({
            "itemId": "m1",
            "senderFingerprint": "fp-pc",
            "recipientFingerprint": "fp-phone",
            "ciphertextB64": base64_encode(b"dup")
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(dup.status(), StatusCode::CONFLICT);

    // Cross-tenant isolation: Bob draining fp-phone sees empty queue and cannot delete Alice's m2 (404).
    let bob_drain: serde_json::Value = client
        .get(format!(
            "{}/relay/v1/mailbox/drain?recipientFingerprint=fp-phone",
            srv.base_url
        ))
        .header("Authorization", "Bearer token-bob")
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert!(bob_drain["items"].as_array().unwrap().is_empty());

    let bob_del = client
        .delete(format!(
            "{}/relay/v1/mailbox/m2?recipientFingerprint=fp-phone",
            srv.base_url
        ))
        .header("Authorization", "Bearer token-bob")
        .send()
        .await
        .unwrap();
    assert_eq!(bob_del.status(), StatusCode::NOT_FOUND);

    // Same-tenant fingerprint mismatch on delete -> 403 Forbidden (m2 stays intact).
    let wrong_fp_del = client
        .delete(format!(
            "{}/relay/v1/mailbox/m2?recipientFingerprint=fp-other",
            srv.base_url
        ))
        .header("Authorization", "Bearer token-alice")
        .send()
        .await
        .unwrap();
    assert_eq!(wrong_fp_del.status(), StatusCode::FORBIDDEN);

    // Alice cancels middle item m2 -> 200 OK; remaining order is strictly FIFO [m1, m3].
    let cancel_m2 = client
        .delete(format!(
            "{}/relay/v1/mailbox/m2?recipientFingerprint=fp-phone&senderFingerprint=fp-pc",
            srv.base_url
        ))
        .header("Authorization", "Bearer token-alice")
        .send()
        .await
        .unwrap();
    assert_eq!(cancel_m2.status(), StatusCode::OK);
    let cancel_json: serde_json::Value = cancel_m2.json().await.unwrap();
    assert_eq!(cancel_json["deleted"], true);
    assert_eq!(cancel_json["id"], "m2");

    // Peek returns m1 without popping it.
    let peek: serde_json::Value = client
        .get(format!(
            "{}/relay/v1/mailbox/drain?recipientFingerprint=fp-phone&limit=1&peek=true",
            srv.base_url
        ))
        .header("Authorization", "Bearer token-alice")
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert_eq!(peek["items"].as_array().unwrap().len(), 1);
    assert_eq!(peek["items"][0]["id"], "m1");
    assert_eq!(peek["remaining"], 2);
    assert_eq!(peek["hasMore"], true);

    // Destructive drain limit=1 pops m1, leaving m3.
    let d1: serde_json::Value = client
        .get(format!(
            "{}/relay/v1/mailbox/drain?recipientFingerprint=fp-phone&limit=1",
            srv.base_url
        ))
        .header("Authorization", "Bearer token-alice")
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert_eq!(d1["items"].as_array().unwrap().len(), 1);
    assert_eq!(d1["items"][0]["id"], "m1");
    assert_eq!(
        d1["items"][0]["ciphertextB64"],
        base64_encode(b"opaque-e2ee-clip-1")
    );
    assert_eq!(d1["items"][0]["nonceB64"], base64_encode(b"nonce-111111"));
    assert_eq!(d1["remaining"], 1);
    assert_eq!(d1["hasMore"], true);

    // Drain remaining pops m3.
    let d2: serde_json::Value = client
        .get(format!(
            "{}/relay/v1/mailbox/drain?recipientFingerprint=fp-phone",
            srv.base_url
        ))
        .header("Authorization", "Bearer token-alice")
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert_eq!(d2["items"].as_array().unwrap().len(), 1);
    assert_eq!(d2["items"][0]["id"], "m3");
    assert_eq!(d2["remaining"], 0);
    assert_eq!(d2["hasMore"], false);

    // Subsequent drain is empty.
    let d3: serde_json::Value = client
        .get(format!(
            "{}/relay/v1/mailbox/drain?recipientFingerprint=fp-phone",
            srv.base_url
        ))
        .header("Authorization", "Bearer token-alice")
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert!(d3["items"].as_array().unwrap().is_empty());
}

#[tokio::test]
async fn mailbox_enforces_256kib_cap_per_recipient_cap_and_ttl_expiry() {
    let mut tokens = HashMap::new();
    tokens.insert("token-alice".to_string(), "sub-alice".to_string());
    let verifier = Arc::new(FixtureIdTokenVerifier::new(tokens));

    let now_ms = Arc::new(AtomicI64::new(10_000));
    let clk = Arc::clone(&now_ms);
    let mailbox_store = Arc::new(MailboxStore::with_config(MailboxConfig {
        max_ciphertext_bytes: mailbox_limits::MAX_MAILBOX_CIPHERTEXT_BYTES,
        max_ttl_ms: mailbox_limits::MAX_MAILBOX_TTL_MS,
        max_items_per_recipient: 2,
        max_items_per_tenant: 3,
        max_bytes_per_tenant: 4 * 1024 * 1024,
        max_items_global: 10,
        max_bytes_global: 8 * 1024 * 1024,
        sweep_interval_ms: 60_000,
        clock: Arc::new(move || clk.load(Ordering::Relaxed)),
    }));

    let app = build_app_full(
        verifier,
        Arc::new(SyncHostStore::new()),
        Arc::new(RosterPresenceTable::new()),
        Arc::new(PunchTable::new()),
        Arc::new(RelaySessionRegistry::new()),
        Arc::clone(&mailbox_store),
        Arc::new(ServerEntitlementPolicy::self_hosted_default()),
    );
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let handle = tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    let base_url = format!("http://{addr}");
    let client = reqwest::Client::new();

    // Exact 256 KiB ciphertext succeeds (201 Created), then drain to free slot.
    let exact_max = vec![0x5au8; mailbox_limits::MAX_MAILBOX_CIPHERTEXT_BYTES];
    let ok_max = client
        .post(format!("{base_url}/relay/v1/mailbox/enqueue"))
        .header("Authorization", "Bearer token-alice")
        .json(&json!({
            "itemId": "max-ok",
            "senderFingerprint": "fp-pc",
            "recipientFingerprint": "fp-r1",
            "ciphertextB64": base64_encode(&exact_max)
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(ok_max.status(), StatusCode::CREATED);
    let drained_max = client
        .get(format!(
            "{base_url}/relay/v1/mailbox/drain?recipientFingerprint=fp-r1"
        ))
        .header("Authorization", "Bearer token-alice")
        .send()
        .await
        .unwrap();
    assert_eq!(drained_max.status(), StatusCode::OK);

    // 256 KiB + 1 byte ciphertext MUST be rejected with 413 Payload Too Large.
    let over_max = vec![0x5au8; mailbox_limits::MAX_MAILBOX_CIPHERTEXT_BYTES + 1];
    let too_big = client
        .post(format!("{base_url}/relay/v1/mailbox/enqueue"))
        .header("Authorization", "Bearer token-alice")
        .json(&json!({
            "itemId": "too-big",
            "senderFingerprint": "fp-pc",
            "recipientFingerprint": "fp-r1",
            "ciphertextB64": base64_encode(&over_max)
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(too_big.status(), StatusCode::PAYLOAD_TOO_LARGE);

    // Per-recipient cap (2) and per-tenant cap (3) return 429 Too Many Requests.
    for (id, recip) in [("q1", "fp-r1"), ("q2", "fp-r1")] {
        let r = client
            .post(format!("{base_url}/relay/v1/mailbox/enqueue"))
            .header("Authorization", "Bearer token-alice")
            .json(&json!({
                "itemId": id,
                "senderFingerprint": "fp-pc",
                "recipientFingerprint": recip,
                "ciphertextB64": base64_encode(b"ct"),
                "ttlMs": 5_000
            }))
            .send()
            .await
            .unwrap();
        assert_eq!(r.status(), StatusCode::CREATED);
    }
    let recip_cap = client
        .post(format!("{base_url}/relay/v1/mailbox/enqueue"))
        .header("Authorization", "Bearer token-alice")
        .json(&json!({
            "itemId": "q3-over-recip",
            "senderFingerprint": "fp-pc",
            "recipientFingerprint": "fp-r1",
            "ciphertextB64": base64_encode(b"ct"),
            "ttlMs": 5_000
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(recip_cap.status(), StatusCode::TOO_MANY_REQUESTS);

    // Second recipient fills tenant cap (3); next hits tenant cap (429).
    let r2_ok = client
        .post(format!("{base_url}/relay/v1/mailbox/enqueue"))
        .header("Authorization", "Bearer token-alice")
        .json(&json!({
            "itemId": "q4",
            "senderFingerprint": "fp-pc",
            "recipientFingerprint": "fp-r2",
            "ciphertextB64": base64_encode(b"ct"),
            "ttlMs": 5_000
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(r2_ok.status(), StatusCode::CREATED);

    let tenant_cap = client
        .post(format!("{base_url}/relay/v1/mailbox/enqueue"))
        .header("Authorization", "Bearer token-alice")
        .json(&json!({
            "itemId": "q5-over-tenant",
            "senderFingerprint": "fp-pc",
            "recipientFingerprint": "fp-r2",
            "ciphertextB64": base64_encode(b"ct"),
            "ttlMs": 5_000
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(tenant_cap.status(), StatusCode::TOO_MANY_REQUESTS);

    // Advance fake clock past 5_000ms TTL while at tenant cap (3/3):
    // enqueuing for a fresh recipient fp-r3 hits the tenant cap and triggers forced sweep
    // reclaiming all 3 expired items across fp-r1 and fp-r2.
    now_ms.fetch_add(5_000, Ordering::Relaxed);
    let after_expiry = client
        .post(format!("{base_url}/relay/v1/mailbox/enqueue"))
        .header("Authorization", "Bearer token-alice")
        .json(&json!({
            "itemId": "q-fresh",
            "senderFingerprint": "fp-pc",
            "recipientFingerprint": "fp-r3",
            "ciphertextB64": base64_encode(b"fresh-ct"),
            "ttlMs": 5_000
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(after_expiry.status(), StatusCode::CREATED);
    assert_eq!(mailbox_store.total_items(), 1);

    let r1_after: serde_json::Value = client
        .get(format!(
            "{base_url}/relay/v1/mailbox/drain?recipientFingerprint=fp-r1"
        ))
        .header("Authorization", "Bearer token-alice")
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert!(r1_after["items"].as_array().unwrap().is_empty());

    // Advance fake clock past q-fresh's TTL -> DELETE performs read-time eviction and returns 404.
    now_ms.fetch_add(5_000, Ordering::Relaxed);
    let del_expired = client
        .delete(format!("{base_url}/relay/v1/mailbox/q-fresh"))
        .header("Authorization", "Bearer token-alice")
        .send()
        .await
        .unwrap();
    assert_eq!(del_expired.status(), StatusCode::NOT_FOUND);
    assert_eq!(mailbox_store.total_items(), 0);
    assert_eq!(mailbox_store.total_bytes(), 0);

    handle.abort();
}

#[tokio::test]
async fn entitlement_pro_enforcement_gates_wan_relay_punch_and_mailbox() {
    let mut tokens = HashMap::new();
    tokens.insert("token-free".to_string(), "sub-free".to_string());
    tokens.insert("token-pro-allow".to_string(), "sub-pro".to_string());
    tokens.insert("token-pro-jwt".to_string(), "sub-jwt".to_string());
    tokens.insert("token-header".to_string(), "sub-header".to_string());

    let mut claimed_tiers = HashMap::new();
    claimed_tiers.insert("token-pro-jwt".to_string(), EntitlementTier::Pro);

    let verifier = Arc::new(FixtureIdTokenVerifier::with_tiers(tokens, claimed_tiers));

    let secret = b"managed-cloud-entitlement-secret";
    let now_secs = Arc::new(AtomicU64::new(1_700_000_000));
    let clk = Arc::clone(&now_secs);
    let policy = Arc::new(ServerEntitlementPolicy::with_config(
        true,
        parse_csv_set(Some("sub-pro")),
        Some(secret.to_vec()),
        Arc::new(move || clk.load(Ordering::Relaxed)),
    ));

    let app = build_app_full(
        verifier,
        Arc::new(SyncHostStore::new()),
        Arc::new(RosterPresenceTable::new()),
        Arc::new(PunchTable::new()),
        Arc::new(RelaySessionRegistry::new()),
        Arc::new(MailboxStore::new()),
        policy,
    );
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let handle = tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    let base_url = format!("http://{addr}");
    let client = reqwest::Client::new();

    // Free tenant can still use sync & roster and receives entitlementTier="free".
    let free_roster: serde_json::Value = client
        .get(format!("{base_url}/sync/v1/roster"))
        .header("Authorization", "Bearer token-free")
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert_eq!(free_roster["entitlementTier"], "free");

    // Free tenant is rejected with 403 pro_required on mailbox, relay session, and NAT punch.
    let free_mailbox = client
        .post(format!("{base_url}/relay/v1/mailbox/enqueue"))
        .header("Authorization", "Bearer token-free")
        .json(&json!({
            "senderFingerprint": "fp-1",
            "recipientFingerprint": "fp-2",
            "ciphertextB64": base64_encode(b"ct")
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(free_mailbox.status(), StatusCode::FORBIDDEN);
    let free_mb_json: serde_json::Value = free_mailbox.json().await.unwrap();
    assert_eq!(free_mb_json["error"], "pro_required");
    assert_eq!(free_mb_json["feature"], "offline_queue_wan");

    assert_eq!(
        client
            .get(format!(
                "{base_url}/relay/v1/mailbox/drain?recipientFingerprint=fp-2"
            ))
            .header("Authorization", "Bearer token-free")
            .send()
            .await
            .unwrap()
            .status(),
        StatusCode::FORBIDDEN
    );
    assert_eq!(
        client
            .delete(format!("{base_url}/relay/v1/mailbox/m1"))
            .header("Authorization", "Bearer token-free")
            .send()
            .await
            .unwrap()
            .status(),
        StatusCode::FORBIDDEN
    );
    assert_eq!(
        client
            .post(format!("{base_url}/relay/v1/session?targetDeviceId=fp-2"))
            .header("Authorization", "Bearer token-free")
            .send()
            .await
            .unwrap()
            .status(),
        StatusCode::FORBIDDEN
    );
    assert_eq!(
        client
            .get(format!(
                "{base_url}/punch/register?fingerprint=fp-1&ip=1.2.3.4&port=48424"
            ))
            .header("Authorization", "Bearer token-free")
            .send()
            .await
            .unwrap()
            .status(),
        StatusCode::FORBIDDEN
    );
    assert_eq!(
        client
            .get(format!("{base_url}/punch/resolve?fingerprint=fp-1"))
            .header("Authorization", "Bearer token-free")
            .send()
            .await
            .unwrap()
            .status(),
        StatusCode::FORBIDDEN
    );

    // Allowlisted Pro tenant and JWT-claimed Pro tenant succeed across all Pro WAN surfaces.
    for pro_token in ["token-pro-allow", "token-pro-jwt"] {
        let roster: serde_json::Value = client
            .get(format!("{base_url}/sync/v1/roster"))
            .header("Authorization", format!("Bearer {pro_token}"))
            .send()
            .await
            .unwrap()
            .json()
            .await
            .unwrap();
        assert_eq!(roster["entitlementTier"], "pro");

        let enq = client
            .post(format!("{base_url}/relay/v1/mailbox/enqueue"))
            .header("Authorization", format!("Bearer {pro_token}"))
            .json(&json!({
                "senderFingerprint": "fp-pc",
                "recipientFingerprint": "fp-phone",
                "ciphertextB64": base64_encode(b"pro-ct")
            }))
            .send()
            .await
            .unwrap();
        assert_eq!(enq.status(), StatusCode::CREATED);

        let punch = client
            .get(format!(
                "{base_url}/punch/register?fingerprint=fp-pc&ip=203.0.113.10&port=48424"
            ))
            .header("Authorization", format!("Bearer {pro_token}"))
            .send()
            .await
            .unwrap();
        assert_eq!(punch.status(), StatusCode::OK);
    }

    // Signed X-DeX-Entitlement header unlocks Pro strictly for its bound tenant until expiry.
    let signed_hdr =
        sign_entitlement_token(secret, "sub-header", EntitlementTier::Pro, 1_700_003_600);
    let hdr_ok = client
        .post(format!("{base_url}/relay/v1/mailbox/enqueue"))
        .header("Authorization", "Bearer token-header")
        .header(ENTITLEMENT_HEADER, &signed_hdr)
        .json(&json!({
            "senderFingerprint": "fp-pc",
            "recipientFingerprint": "fp-phone",
            "ciphertextB64": base64_encode(b"hdr-ct")
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(hdr_ok.status(), StatusCode::CREATED);

    // Replaying sub-header's signed entitlement header as sub-free MUST fail with 403!
    let replay_fail = client
        .post(format!("{base_url}/relay/v1/mailbox/enqueue"))
        .header("Authorization", "Bearer token-free")
        .header(ENTITLEMENT_HEADER, &signed_hdr)
        .json(&json!({
            "senderFingerprint": "fp-pc",
            "recipientFingerprint": "fp-phone",
            "ciphertextB64": base64_encode(b"stolen")
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(replay_fail.status(), StatusCode::FORBIDDEN);

    // Once expired, sub-header's signed token is rejected with 403.
    now_secs.store(1_700_003_600, Ordering::Relaxed);
    let expired_fail = client
        .post(format!("{base_url}/relay/v1/mailbox/enqueue"))
        .header("Authorization", "Bearer token-header")
        .header(ENTITLEMENT_HEADER, &signed_hdr)
        .json(&json!({
            "senderFingerprint": "fp-pc",
            "recipientFingerprint": "fp-phone",
            "ciphertextB64": base64_encode(b"late")
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(expired_fail.status(), StatusCode::FORBIDDEN);

    handle.abort();
}
