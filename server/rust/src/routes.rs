//! HTTP route handlers for `/healthz`, `/sync/v1/*`, `/punch/*`, and `/relay/v1/*`.

use std::collections::HashMap;
use std::sync::Arc;

use axum::Router;
use axum::body::{Body, Bytes};
use axum::extract::{DefaultBodyLimit, Path, Query, State};
use axum::http::{HeaderMap, HeaderValue, StatusCode, header};
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, post};
use futures_util::StreamExt;
use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::auth::{EntitlementResolver, EntitlementTier, IdTokenVerifier, VerifiedIdentity};
use crate::mailbox::{
    MAX_FINGERPRINT_LENGTH as MAILBOX_MAX_FP_LEN, MailboxDeleteError, MailboxEnqueueError,
    MailboxEnqueueInput, MailboxItemWire, MailboxStore, base64_decode,
};
use crate::protocol::{
    capabilities, field_names, mailbox_limits, relay_endpoints, sync_endpoints, sync_limits,
    sync_privacy,
};
use crate::punch::{PunchRegisterOutcome, PunchTable};
use crate::relay::{RELAY_CHUNK_SIZE, RelaySessionRegistry, SessionLookupError};
use crate::sync_store::{
    DeviceRosterEntry, RosterPresenceAnnouncement, RosterPresenceTable, RosterQuery,
    RosterRegisterError, SyncExchangeRequest, SyncExchangeResponse, SyncHostStore,
};

const MAX_EXCHANGE_BODY_BYTES: usize = 8 * 1024 * 1024;
const MAX_DEVICE_ID_LENGTH: usize = 256;
const MAX_ROSTER_BODY_BYTES: usize = 16 * 1024;
/// Sized to hold a max 256 KiB base64-encoded ciphertext (~349.5 KiB) plus JSON metadata.
const MAX_MAILBOX_BODY_BYTES: usize = 384 * 1024;

#[derive(Clone)]
pub struct AppState {
    pub verifier: Arc<dyn IdTokenVerifier>,
    pub sync_store: Arc<SyncHostStore>,
    pub roster_table: Arc<RosterPresenceTable>,
    pub punch_table: Arc<PunchTable>,
    pub relay_registry: Arc<RelaySessionRegistry>,
    pub mailbox_store: Arc<MailboxStore>,
    pub entitlement: Arc<dyn EntitlementResolver>,
}

pub fn build_router(state: AppState) -> Router {
    let relay_data_routes = Router::new()
        .route(
            relay_endpoints::SESSION_DATA,
            post(relay_upload_data).get(relay_download_data),
        )
        .layer(DefaultBodyLimit::disable());

    Router::new()
        .route("/healthz", get(healthz))
        .route(
            sync_endpoints::EXCHANGE,
            post(sync_exchange).layer(DefaultBodyLimit::disable()),
        )
        .route(sync_endpoints::ROSTER, get(roster_list))
        .route(
            sync_endpoints::ROSTER_PRESENCE,
            post(roster_announce_presence).layer(DefaultBodyLimit::disable()),
        )
        .route(
            sync_endpoints::ROSTER_PRESENCE_ITEM,
            delete(roster_remove_presence),
        )
        .route("/punch/register", get(punch_register))
        .route("/punch/resolve", get(punch_resolve))
        .route(relay_endpoints::SESSION, post(relay_open_session))
        .route(
            relay_endpoints::SESSION_COMPLETE,
            post(relay_complete_session),
        )
        .route(relay_endpoints::SESSION_CLOSE, post(relay_close_session))
        .route(
            relay_endpoints::MAILBOX_ENQUEUE,
            post(mailbox_enqueue).layer(DefaultBodyLimit::disable()),
        )
        .route(relay_endpoints::MAILBOX_DRAIN, get(mailbox_drain))
        .route(relay_endpoints::MAILBOX_DELETE, delete(mailbox_delete))
        .merge(relay_data_routes)
        .with_state(state)
}

fn text_response(status: StatusCode, body: impl Into<String>) -> Response {
    (
        status,
        [(
            header::CONTENT_TYPE,
            HeaderValue::from_static("text/plain; charset=utf-8"),
        )],
        body.into(),
    )
        .into_response()
}

fn json_response(status: StatusCode, body: String) -> Response {
    (
        status,
        [(
            header::CONTENT_TYPE,
            HeaderValue::from_static("application/json"),
        )],
        body,
    )
        .into_response()
}

async fn require_identity(
    headers: &HeaderMap,
    verifier: &dyn IdTokenVerifier,
) -> Result<VerifiedIdentity, Response> {
    let bearer = headers
        .get(header::AUTHORIZATION)
        .and_then(|v| v.to_str().ok())
        .and_then(|raw| raw.strip_prefix("Bearer "))
        .map(str::trim)
        .unwrap_or("");
    if bearer.is_empty() {
        return Err(text_response(
            StatusCode::UNAUTHORIZED,
            "missing bearer token",
        ));
    }
    match verifier.verify_identity(bearer).await {
        Some(identity) => Ok(identity),
        None => Err(text_response(
            StatusCode::UNAUTHORIZED,
            "invalid or expired ID token",
        )),
    }
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ProRequiredBody<'a> {
    error: &'a str,
    feature: &'a str,
    required_tier: &'a str,
    current_tier: &'a str,
}

fn require_pro(
    state: &AppState,
    identity: &VerifiedIdentity,
    headers: &HeaderMap,
    feature: &'static str,
) -> Result<(), Response> {
    match state.entitlement.resolve(identity, headers) {
        EntitlementTier::Pro => Ok(()),
        EntitlementTier::Free => {
            let body = serde_json::to_string(&ProRequiredBody {
                error: "pro_required",
                feature,
                required_tier: EntitlementTier::Pro.as_str(),
                current_tier: EntitlementTier::Free.as_str(),
            })
            .expect("ProRequiredBody always serializes");
            Err(json_response(StatusCode::FORBIDDEN, body))
        }
    }
}

async fn read_bounded_utf8_body(
    headers: &HeaderMap,
    body: Body,
    max_bytes: usize,
    too_large_msg: &'static str,
    malformed_msg: &'static str,
) -> Result<String, Response> {
    if let Some(cl) = headers
        .get(header::CONTENT_LENGTH)
        .and_then(|v| v.to_str().ok())
        .and_then(|v| v.parse::<usize>().ok())
        && cl > max_bytes
    {
        return Err(text_response(StatusCode::PAYLOAD_TOO_LARGE, too_large_msg));
    }

    // Stream into bounded buffer so a hostile chunked request cannot OOM the host.
    let mut raw_bytes = Vec::new();
    let mut stream = body.into_data_stream();
    while let Some(chunk) = stream.next().await {
        let Ok(chunk) = chunk else {
            return Err(text_response(StatusCode::BAD_REQUEST, malformed_msg));
        };
        if raw_bytes.len().saturating_add(chunk.len()) > max_bytes {
            return Err(text_response(StatusCode::PAYLOAD_TOO_LARGE, too_large_msg));
        }
        raw_bytes.extend_from_slice(&chunk);
    }

    let Ok(raw_body) = String::from_utf8(raw_bytes) else {
        return Err(text_response(StatusCode::BAD_REQUEST, malformed_msg));
    };
    if raw_body.encode_utf16().count() > max_bytes {
        return Err(text_response(StatusCode::PAYLOAD_TOO_LARGE, too_large_msg));
    }
    Ok(raw_body)
}

async fn healthz() -> Response {
    text_response(StatusCode::OK, "ok")
}

// -----------------------------------------------------------------------------
// Sync host: POST /sync/v1/exchange
// -----------------------------------------------------------------------------

async fn sync_exchange(State(state): State<AppState>, headers: HeaderMap, body: Body) -> Response {
    let identity = match require_identity(&headers, state.verifier.as_ref()).await {
        Ok(id) => id,
        Err(resp) => return resp,
    };
    let tenant = identity.tenant;

    let raw_body = match read_bounded_utf8_body(
        &headers,
        body,
        MAX_EXCHANGE_BODY_BYTES,
        "exchange body too large",
        "malformed exchange body",
    )
    .await
    {
        Ok(b) => b,
        Err(resp) => return resp,
    };

    let request: SyncExchangeRequest = match serde_json::from_str(&raw_body) {
        Ok(req) => req,
        Err(_) => return text_response(StatusCode::BAD_REQUEST, "malformed exchange body"),
    };

    for record in &request.deltas {
        if record.validate().is_err() {
            return text_response(StatusCode::BAD_REQUEST, "malformed exchange body");
        }
    }

    if request.deltas.len() > sync_limits::MAX_DELTAS_PER_EXCHANGE {
        return text_response(
            StatusCode::PAYLOAD_TOO_LARGE,
            "too many deltas in one exchange",
        );
    }
    if request.device_id.len() > MAX_DEVICE_ID_LENGTH {
        return text_response(StatusCode::PAYLOAD_TOO_LARGE, "deviceId too long");
    }

    let page = match state.sync_store.exchange_deltas_default(
        &tenant,
        request.deltas,
        request.since_host_seq,
        request.host_epoch.as_deref(),
    ) {
        Ok(p) => p,
        Err(e) => {
            eprintln!("ERROR: failed to persist sync state: {e}");
            return text_response(StatusCode::INTERNAL_SERVER_ERROR, "sync persistence failed");
        }
    };
    let response = SyncExchangeResponse {
        records: page.records,
        host_seq: page.host_seq,
        has_more: page.has_more,
        host_epoch: Some(state.sync_store.epoch().to_string()),
    };

    match serde_json::to_string(&response) {
        Ok(payload) => json_response(StatusCode::OK, payload),
        Err(_) => text_response(StatusCode::INTERNAL_SERVER_ERROR, "serialization failed"),
    }
}

// -----------------------------------------------------------------------------
// Multi-device roster & capability metadata: /sync/v1/roster*
// -----------------------------------------------------------------------------

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct RosterListResponse {
    entitlement_tier: EntitlementTier,
    devices: Vec<DeviceRosterEntry>,
}

async fn roster_announce_presence(
    State(state): State<AppState>,
    headers: HeaderMap,
    body: Body,
) -> Response {
    let identity = match require_identity(&headers, state.verifier.as_ref()).await {
        Ok(id) => id,
        Err(resp) => return resp,
    };

    let raw_body = match read_bounded_utf8_body(
        &headers,
        body,
        MAX_ROSTER_BODY_BYTES,
        "roster presence body too large",
        "malformed roster presence body",
    )
    .await
    {
        Ok(b) => b,
        Err(resp) => return resp,
    };

    let raw_json: Value = match serde_json::from_str(&raw_body) {
        Ok(v) => v,
        Err(_) => {
            return text_response(StatusCode::BAD_REQUEST, "malformed roster presence body");
        }
    };

    match sync_privacy::find_forbidden_field(&raw_json, sync_privacy::is_forbidden_metadata_field) {
        Ok(None) => {}
        Ok(Some(_)) => {
            return text_response(
                StatusCode::BAD_REQUEST,
                "privacy law: forbidden content or identity secret field in roster metadata",
            );
        }
        Err(e) => return text_response(StatusCode::BAD_REQUEST, e),
    }

    let announcement: RosterPresenceAnnouncement = match serde_json::from_value(raw_json) {
        Ok(a) => a,
        Err(_) => {
            return text_response(StatusCode::BAD_REQUEST, "malformed roster presence body");
        }
    };

    let normalized = match announcement.validate_and_normalize() {
        Ok(n) => n,
        Err(msg) => return text_response(StatusCode::BAD_REQUEST, msg),
    };

    match state.roster_table.announce(&identity.tenant, normalized) {
        Ok(entry) => match serde_json::to_string(&entry) {
            Ok(payload) => json_response(StatusCode::OK, payload),
            Err(_) => text_response(StatusCode::INTERNAL_SERVER_ERROR, "serialization failed"),
        },
        Err(RosterRegisterError::TenantCapReached) => {
            text_response(StatusCode::TOO_MANY_REQUESTS, "roster tenant cap reached")
        }
        Err(RosterRegisterError::TableFull) => {
            text_response(StatusCode::TOO_MANY_REQUESTS, "roster table full")
        }
    }
}

async fn roster_list(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(params): Query<HashMap<String, String>>,
) -> Response {
    let identity = match require_identity(&headers, state.verifier.as_ref()).await {
        Ok(id) => id,
        Err(resp) => return resp,
    };

    let mut roles = Vec::new();
    if let Some(single_role) = params
        .get("role")
        .map(|s| s.trim())
        .filter(|s| !s.is_empty())
    {
        let lower = single_role.to_ascii_lowercase();
        if !field_names::is_known_device_role(&lower) {
            return text_response(StatusCode::BAD_REQUEST, "unknown device role filter");
        }
        roles.push(lower);
    }
    if let Some(multi_roles) = params.get("roles") {
        for part in multi_roles
            .split(',')
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            let lower = part.to_ascii_lowercase();
            if !field_names::is_known_device_role(&lower) {
                return text_response(StatusCode::BAD_REQUEST, "unknown device role filter");
            }
            if !roles.contains(&lower) {
                roles.push(lower);
            }
        }
    }

    let capability = match params
        .get("capability")
        .map(|s| s.trim())
        .filter(|s| !s.is_empty())
    {
        Some(cap) if capabilities::is_valid_capability_id(cap) => Some(cap.to_string()),
        Some(_) => return text_response(StatusCode::BAD_REQUEST, "invalid capability filter"),
        None => None,
    };

    let online_only = match params.get("onlineOnly").map(|s| s.trim()) {
        None | Some("") | Some("false") | Some("0") => false,
        Some("true") | Some("1") => true,
        Some(_) => return text_response(StatusCode::BAD_REQUEST, "invalid onlineOnly flag"),
    };

    let exclude_fingerprint = params
        .get("excludeFingerprint")
        .map(|s| s.trim())
        .filter(|s| !s.is_empty())
        .map(str::to_string);

    let query = RosterQuery {
        roles,
        capability,
        online_only,
        exclude_fingerprint,
    };

    let synced_cards = state.sync_store.synced_device_cards(&identity.tenant);
    let devices = state
        .roster_table
        .merged_roster(&identity.tenant, synced_cards, &query);
    let entitlement_tier = state.entitlement.resolve(&identity, &headers);

    let body = serde_json::to_string(&RosterListResponse {
        entitlement_tier,
        devices,
    })
    .expect("RosterListResponse always serializes");
    json_response(StatusCode::OK, body)
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct RosterRemovedResponse<'a> {
    removed: bool,
    fingerprint: &'a str,
}

async fn roster_remove_presence(
    State(state): State<AppState>,
    Path(fingerprint): Path<String>,
    headers: HeaderMap,
) -> Response {
    let identity = match require_identity(&headers, state.verifier.as_ref()).await {
        Ok(id) => id,
        Err(resp) => return resp,
    };

    let fp = fingerprint.trim();
    if fp.is_empty() || fp.len() > MAILBOX_MAX_FP_LEN || fp.bytes().any(|b| b < 0x20 || b == 0x7f) {
        return text_response(StatusCode::BAD_REQUEST, "fingerprint required");
    }

    if state.roster_table.remove(&identity.tenant, fp) {
        let body = serde_json::to_string(&RosterRemovedResponse {
            removed: true,
            fingerprint: fp,
        })
        .expect("RosterRemovedResponse always serializes");
        json_response(StatusCode::OK, body)
    } else {
        StatusCode::NOT_FOUND.into_response()
    }
}

// -----------------------------------------------------------------------------
// Punch rendezvous: GET /punch/register, GET /punch/resolve
// -----------------------------------------------------------------------------

#[derive(Serialize)]
struct PunchJson<'a> {
    fingerprint: &'a str,
    ip: &'a str,
    port: u16,
}

async fn punch_register(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(params): Query<HashMap<String, String>>,
) -> Response {
    let identity = match require_identity(&headers, state.verifier.as_ref()).await {
        Ok(id) => id,
        Err(resp) => return resp,
    };
    if let Err(resp) = require_pro(&state, &identity, &headers, "wan_cloud_relay") {
        return resp;
    }
    let tenant = identity.tenant;

    let fingerprint = params.get("fingerprint").map(String::as_str).unwrap_or("");
    let ip = params.get("ip").map(String::as_str).unwrap_or("");
    let port = params
        .get("port")
        .and_then(|p| p.parse::<i32>().ok())
        .filter(|&p| (1..=65535).contains(&p))
        .map(|p| p as u16);

    if fingerprint.trim().is_empty()
        || fingerprint.len() > 256
        || ip.trim().is_empty()
        || ip.len() > 64
        || port.is_none()
    {
        return StatusCode::BAD_REQUEST.into_response();
    }
    let port = port.unwrap();

    match state.punch_table.register(&tenant, fingerprint, ip, port) {
        PunchRegisterOutcome::TenantCapReached => {
            text_response(StatusCode::TOO_MANY_REQUESTS, "punch table cap reached")
        }
        PunchRegisterOutcome::TableFull => {
            text_response(StatusCode::TOO_MANY_REQUESTS, "punch table full")
        }
        PunchRegisterOutcome::Ok => {
            let body = serde_json::to_string(&PunchJson {
                fingerprint,
                ip,
                port,
            })
            .expect("PunchJson always serializes");
            json_response(StatusCode::OK, body)
        }
    }
}

async fn punch_resolve(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(params): Query<HashMap<String, String>>,
) -> Response {
    let identity = match require_identity(&headers, state.verifier.as_ref()).await {
        Ok(id) => id,
        Err(resp) => return resp,
    };
    if let Err(resp) = require_pro(&state, &identity, &headers, "wan_cloud_relay") {
        return resp;
    }
    let tenant = identity.tenant;

    let fingerprint = params.get("fingerprint").map(String::as_str).unwrap_or("");
    if fingerprint.trim().is_empty() {
        return StatusCode::BAD_REQUEST.into_response();
    }

    match state.punch_table.resolve(&tenant, fingerprint) {
        None => StatusCode::NOT_FOUND.into_response(),
        Some(entry) => {
            let body = serde_json::to_string(&PunchJson {
                fingerprint,
                ip: &entry.ip,
                port: entry.port,
            })
            .expect("PunchJson always serializes");
            json_response(StatusCode::OK, body)
        }
    }
}

// -----------------------------------------------------------------------------
// Streaming E2EE relay: /relay/v1/session/...
// -----------------------------------------------------------------------------

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct RelaySessionOpened {
    session_id: String,
    stream_token: String,
    target_device_id: String,
}

async fn relay_open_session(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(params): Query<HashMap<String, String>>,
) -> Response {
    let identity = match require_identity(&headers, state.verifier.as_ref()).await {
        Ok(id) => id,
        Err(resp) => return resp,
    };
    if let Err(resp) = require_pro(&state, &identity, &headers, "wan_cloud_relay") {
        return resp;
    }
    let tenant = identity.tenant;

    let target = params
        .get("targetDeviceId")
        .map(String::as_str)
        .unwrap_or("");
    if target.trim().is_empty() {
        return text_response(StatusCode::BAD_REQUEST, "targetDeviceId required");
    }

    match state.relay_registry.open_session(&tenant) {
        Ok((session_id, stream_token)) => {
            let body = serde_json::to_string(&RelaySessionOpened {
                session_id,
                stream_token,
                target_device_id: target.to_string(),
            })
            .expect("RelaySessionOpened always serializes");
            json_response(StatusCode::OK, body)
        }
        Err(e) => text_response(StatusCode::TOO_MANY_REQUESTS, e.0),
    }
}

fn extract_stream_token(headers: &HeaderMap) -> Option<String> {
    headers
        .get("X-DeX-Stream-Token")
        .and_then(|v| v.to_str().ok())
        .map(str::trim)
        .filter(|v| !v.is_empty())
        .map(str::to_string)
}

async fn relay_upload_data(
    State(state): State<AppState>,
    Path(session_id): Path<String>,
    headers: HeaderMap,
    body: Body,
) -> Response {
    let Some(stream_token) = extract_stream_token(&headers) else {
        return text_response(StatusCode::BAD_REQUEST, "streamToken required");
    };

    let session = match state
        .relay_registry
        .require_open_session(&session_id, &stream_token)
    {
        Ok(s) => s,
        Err(e) => return text_response(StatusCode::GONE, e.message()),
    };

    let Some(tx) = session.sender() else {
        return text_response(StatusCode::GONE, "relay channel vanished");
    };
    let mut close_rx = session.close_signal();

    let mut stream = body.into_data_stream();
    while let Some(next_item) = stream.next().await {
        let Ok(mut chunk) = next_item else {
            state.relay_registry.close(&session_id);
            return text_response(StatusCode::GONE, "relay stream failed");
        };
        if chunk.is_empty() {
            continue;
        }
        while !chunk.is_empty() {
            let take = chunk.len().min(RELAY_CHUNK_SIZE);
            let piece = chunk.split_to(take);
            if !state
                .relay_registry
                .account_bytes(&session_id, piece.len() as u64)
            {
                state.relay_registry.close(&session_id);
                return text_response(StatusCode::GONE, "relay stream failed");
            }
            let send_ok = tokio::select! {
                biased;
                _ = close_rx.wait_for(|&closed| closed) => false,
                res = tx.send(piece) => res.is_ok(),
            };
            if !send_ok || session.is_closed() {
                state.relay_registry.close(&session_id);
                return text_response(StatusCode::GONE, "relay stream failed");
            }
        }
    }

    json_response(
        StatusCode::OK,
        format!(r#"{{"relayed":true,"bytes":{}}}"#, session.bytes_relayed()),
    )
}

async fn relay_complete_session(
    State(state): State<AppState>,
    Path(session_id): Path<String>,
    headers: HeaderMap,
) -> Response {
    let Some(stream_token) = extract_stream_token(&headers) else {
        return text_response(StatusCode::BAD_REQUEST, "streamToken required");
    };

    if let Err(e) = state
        .relay_registry
        .require_open_session(&session_id, &stream_token)
    {
        return text_response(StatusCode::GONE, e.message());
    }

    state.relay_registry.complete_session(&session_id);
    json_response(StatusCode::OK, r#"{"completed":true}"#.to_string())
}

async fn relay_close_session(
    State(state): State<AppState>,
    Path(session_id): Path<String>,
    headers: HeaderMap,
) -> Response {
    let Some(stream_token) = extract_stream_token(&headers) else {
        return text_response(StatusCode::BAD_REQUEST, "streamToken required");
    };

    match state
        .relay_registry
        .require_open_session(&session_id, &stream_token)
    {
        Ok(_) => {
            state.relay_registry.close(&session_id);
            json_response(StatusCode::OK, r#"{"closed":true}"#.to_string())
        }
        Err(SessionLookupError::BadToken) => {
            text_response(StatusCode::GONE, SessionLookupError::BadToken.message())
        }
        Err(SessionLookupError::NotFound | SessionLookupError::Expired) => {
            // Already gone/expired: close is idempotent.
            json_response(StatusCode::OK, r#"{"closed":true}"#.to_string())
        }
    }
}

struct RelayDrainGuard {
    session_id: String,
    registry: Arc<RelaySessionRegistry>,
}

impl Drop for RelayDrainGuard {
    fn drop(&mut self) {
        // Whether receiver completed or dropped mid-stream, immediately close the
        // session so any blocked sender unblocks and tenant quota is freed.
        self.registry.close(&self.session_id);
    }
}

async fn relay_download_data(
    State(state): State<AppState>,
    Path(session_id): Path<String>,
    headers: HeaderMap,
) -> Response {
    let Some(stream_token) = extract_stream_token(&headers) else {
        return text_response(StatusCode::BAD_REQUEST, "streamToken required");
    };

    let session = match state
        .relay_registry
        .require_open_session(&session_id, &stream_token)
    {
        Ok(s) => s,
        Err(e) => return text_response(StatusCode::GONE, e.message()),
    };

    let Some(rx) = session.take_receiver() else {
        return text_response(StatusCode::GONE, "relay channel vanished");
    };

    let guard = RelayDrainGuard {
        session_id,
        registry: Arc::clone(&state.relay_registry),
    };
    let close_rx = session.close_signal();

    let drain = futures_util::stream::unfold(
        (rx, close_rx, guard),
        |(mut rx, mut close_rx, guard)| async move {
            let next_chunk = tokio::select! {
                biased;
                _ = close_rx.wait_for(|&closed| closed) => None,
                maybe_chunk = rx.recv() => maybe_chunk,
            };
            next_chunk.map(|chunk| (Ok::<Bytes, std::io::Error>(chunk), (rx, close_rx, guard)))
        },
    );

    (
        StatusCode::OK,
        [(
            header::CONTENT_TYPE,
            HeaderValue::from_static("application/octet-stream"),
        )],
        Body::from_stream(drain),
    )
        .into_response()
}

// -----------------------------------------------------------------------------
// Pro WAN Offline-Queue E2EE Control Mailbox: /relay/v1/mailbox/*
// -----------------------------------------------------------------------------

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct MailboxEnqueueRequest {
    #[serde(default)]
    item_id: Option<String>,
    sender_fingerprint: String,
    recipient_fingerprint: String,
    #[serde(default)]
    kind: Option<String>,
    ciphertext_b64: String,
    #[serde(default)]
    nonce_b64: Option<String>,
    #[serde(default)]
    ttl_ms: Option<i64>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct MailboxEnqueueResponse {
    id: String,
    recipient_fingerprint: String,
    kind: String,
    byte_size: usize,
    created_at_ms: i64,
    expires_at_ms: i64,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct MailboxDrainResponse {
    recipient_fingerprint: String,
    items: Vec<MailboxItemWire>,
    remaining: usize,
    has_more: bool,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct MailboxDeleteResponse<'a> {
    deleted: bool,
    id: &'a str,
}

async fn mailbox_enqueue(
    State(state): State<AppState>,
    headers: HeaderMap,
    body: Body,
) -> Response {
    let identity = match require_identity(&headers, state.verifier.as_ref()).await {
        Ok(id) => id,
        Err(resp) => return resp,
    };
    if let Err(resp) = require_pro(&state, &identity, &headers, "offline_queue_wan") {
        return resp;
    }

    let raw_body = match read_bounded_utf8_body(
        &headers,
        body,
        MAX_MAILBOX_BODY_BYTES,
        "mailbox payload too large",
        "malformed mailbox body",
    )
    .await
    {
        Ok(b) => b,
        Err(resp) => return resp,
    };

    let raw_json: Value = match serde_json::from_str(&raw_body) {
        Ok(v) => v,
        Err(_) => return text_response(StatusCode::BAD_REQUEST, "malformed mailbox body"),
    };

    match sync_privacy::find_forbidden_field(&raw_json, |k| {
        sync_privacy::FORBIDDEN_MAILBOX_FIELDS.contains(&k)
    }) {
        Ok(None) => {}
        Ok(Some(_)) => {
            return text_response(
                StatusCode::BAD_REQUEST,
                "privacy law: mailbox accepts only opaque E2EE ciphertext",
            );
        }
        Err(e) => return text_response(StatusCode::BAD_REQUEST, e),
    }

    let req: MailboxEnqueueRequest = match serde_json::from_value(raw_json) {
        Ok(r) => r,
        Err(_) => return text_response(StatusCode::BAD_REQUEST, "malformed mailbox body"),
    };

    let ciphertext = match base64_decode(req.ciphertext_b64.trim()) {
        Ok(bytes) => Bytes::from(bytes),
        Err(e) => return text_response(StatusCode::BAD_REQUEST, e),
    };
    let nonce = match req.nonce_b64.as_deref().map(str::trim) {
        Some(raw) if !raw.is_empty() => {
            if raw.len() > 128 {
                return text_response(StatusCode::BAD_REQUEST, "invalid nonce length");
            }
            match base64_decode(raw) {
                Ok(bytes) => Some(Bytes::from(bytes)),
                Err(e) => return text_response(StatusCode::BAD_REQUEST, e),
            }
        }
        _ => None,
    };

    let input = MailboxEnqueueInput {
        item_id: req.item_id,
        sender_fingerprint: req.sender_fingerprint,
        recipient_fingerprint: req.recipient_fingerprint,
        kind: req.kind,
        ciphertext,
        nonce,
        ttl_ms: req.ttl_ms,
    };

    match state.mailbox_store.enqueue(&identity.tenant, input) {
        Ok(item) => {
            let resp = MailboxEnqueueResponse {
                id: item.id,
                recipient_fingerprint: item.recipient_fingerprint,
                kind: item.kind,
                byte_size: item.ciphertext.len(),
                created_at_ms: item.created_at_ms,
                expires_at_ms: item.expires_at_ms,
            };
            let payload =
                serde_json::to_string(&resp).expect("MailboxEnqueueResponse always serializes");
            json_response(StatusCode::CREATED, payload)
        }
        Err(MailboxEnqueueError::InvalidInput(msg)) => text_response(StatusCode::BAD_REQUEST, msg),
        Err(MailboxEnqueueError::PayloadTooLarge) => text_response(
            StatusCode::PAYLOAD_TOO_LARGE,
            "ciphertext exceeds 256 KiB limit",
        ),
        Err(MailboxEnqueueError::DuplicateId) => {
            text_response(StatusCode::CONFLICT, "duplicate mailbox item id")
        }
        Err(MailboxEnqueueError::RecipientCapReached) => text_response(
            StatusCode::TOO_MANY_REQUESTS,
            "mailbox per-recipient cap reached",
        ),
        Err(MailboxEnqueueError::TenantCapReached) => text_response(
            StatusCode::TOO_MANY_REQUESTS,
            "mailbox per-tenant quota reached",
        ),
        Err(MailboxEnqueueError::GlobalCapReached) => {
            text_response(StatusCode::TOO_MANY_REQUESTS, "mailbox global cap reached")
        }
    }
}

async fn mailbox_drain(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(params): Query<HashMap<String, String>>,
) -> Response {
    let identity = match require_identity(&headers, state.verifier.as_ref()).await {
        Ok(id) => id,
        Err(resp) => return resp,
    };
    if let Err(resp) = require_pro(&state, &identity, &headers, "offline_queue_wan") {
        return resp;
    }

    let recipient = params
        .get("recipientFingerprint")
        .map(|s| s.trim())
        .unwrap_or("");
    if recipient.is_empty()
        || recipient.len() > MAILBOX_MAX_FP_LEN
        || recipient.bytes().any(|b| b < 0x20 || b == 0x7f)
    {
        return text_response(StatusCode::BAD_REQUEST, "recipientFingerprint required");
    }

    let limit = match params
        .get("limit")
        .map(|s| s.trim())
        .filter(|s| !s.is_empty())
    {
        None => mailbox_limits::DEFAULT_MAILBOX_DRAIN_LIMIT,
        Some(raw) => match raw.parse::<usize>() {
            Ok(v) if (1..=mailbox_limits::MAX_MAILBOX_DRAIN_LIMIT).contains(&v) => v,
            _ => return text_response(StatusCode::BAD_REQUEST, "invalid drain limit"),
        },
    };

    let peek = match params.get("peek").map(|s| s.trim()) {
        None | Some("") | Some("false") | Some("0") => false,
        Some("true") | Some("1") => true,
        Some(_) => return text_response(StatusCode::BAD_REQUEST, "invalid peek flag"),
    };

    let drained = state
        .mailbox_store
        .drain(&identity.tenant, recipient, limit, peek);
    let resp = MailboxDrainResponse {
        recipient_fingerprint: recipient.to_string(),
        items: drained.items.iter().map(|it| it.to_wire()).collect(),
        remaining: drained.remaining,
        has_more: drained.has_more,
    };
    let payload = serde_json::to_string(&resp).expect("MailboxDrainResponse always serializes");
    json_response(StatusCode::OK, payload)
}

async fn mailbox_delete(
    State(state): State<AppState>,
    Path(id): Path<String>,
    headers: HeaderMap,
    Query(params): Query<HashMap<String, String>>,
) -> Response {
    let identity = match require_identity(&headers, state.verifier.as_ref()).await {
        Ok(id) => id,
        Err(resp) => return resp,
    };
    if let Err(resp) = require_pro(&state, &identity, &headers, "offline_queue_wan") {
        return resp;
    }

    let item_id = id.trim();
    if item_id.is_empty() || item_id.bytes().any(|b| b < 0x20 || b == 0x7f) {
        return text_response(StatusCode::BAD_REQUEST, "mailbox item id required");
    }

    let expected_recipient = params
        .get("recipientFingerprint")
        .map(|s| s.trim())
        .filter(|s| !s.is_empty());
    let expected_sender = params
        .get("senderFingerprint")
        .map(|s| s.trim())
        .filter(|s| !s.is_empty());

    match state.mailbox_store.delete(
        &identity.tenant,
        item_id,
        expected_recipient,
        expected_sender,
    ) {
        Ok(_) => {
            let body = serde_json::to_string(&MailboxDeleteResponse {
                deleted: true,
                id: item_id,
            })
            .expect("MailboxDeleteResponse always serializes");
            json_response(StatusCode::OK, body)
        }
        Err(MailboxDeleteError::NotFound) => StatusCode::NOT_FOUND.into_response(),
        Err(MailboxDeleteError::FingerprintMismatch) => {
            text_response(StatusCode::FORBIDDEN, "mailbox item fingerprint mismatch")
        }
    }
}
