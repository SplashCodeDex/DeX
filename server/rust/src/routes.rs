//! HTTP route handlers for `/healthz`, `/sync/v1/exchange`, `/punch/*`, and `/relay/v1/*`.

use std::collections::HashMap;
use std::sync::Arc;

use axum::Router;
use axum::body::{Body, Bytes};
use axum::extract::{DefaultBodyLimit, Path, Query, State};
use axum::http::{HeaderMap, HeaderValue, StatusCode, header};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use futures_util::StreamExt;
use serde::Serialize;

use crate::auth::IdTokenVerifier;
use crate::protocol::sync_endpoints;
use crate::punch::{PunchRegisterOutcome, PunchTable};
use crate::relay::{RELAY_CHUNK_SIZE, RelaySessionRegistry, SessionLookupError};
use crate::sync_store::{SyncExchangeRequest, SyncExchangeResponse, SyncHostStore};

const MAX_EXCHANGE_BODY_BYTES: usize = 8 * 1024 * 1024;
const MAX_DELTAS_PER_EXCHANGE: usize = 1_000;
const MAX_DEVICE_ID_LENGTH: usize = 256;

#[derive(Clone)]
pub struct AppState {
    pub verifier: Arc<dyn IdTokenVerifier>,
    pub sync_store: Arc<SyncHostStore>,
    pub punch_table: Arc<PunchTable>,
    pub relay_registry: Arc<RelaySessionRegistry>,
}

pub fn build_router(state: AppState) -> Router {
    let relay_data_routes = Router::new()
        .route(
            "/relay/v1/session/{session_id}/data",
            post(relay_upload_data).get(relay_download_data),
        )
        .layer(DefaultBodyLimit::disable());

    Router::new()
        .route("/healthz", get(healthz))
        .route(
            sync_endpoints::EXCHANGE,
            post(sync_exchange).layer(DefaultBodyLimit::disable()),
        )
        .route("/punch/register", get(punch_register))
        .route("/punch/resolve", get(punch_resolve))
        .route("/relay/v1/session", post(relay_open_session))
        .route(
            "/relay/v1/session/{session_id}/complete",
            post(relay_complete_session),
        )
        .route(
            "/relay/v1/session/{session_id}/close",
            post(relay_close_session),
        )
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

async fn require_tenant(
    headers: &HeaderMap,
    verifier: &dyn IdTokenVerifier,
) -> Result<String, Response> {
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
    match verifier.verify_token(bearer).await {
        Some(tenant) => Ok(tenant),
        None => Err(text_response(
            StatusCode::UNAUTHORIZED,
            "invalid or expired ID token",
        )),
    }
}

async fn healthz() -> Response {
    text_response(StatusCode::OK, "ok")
}

// -----------------------------------------------------------------------------
// Sync host: POST /sync/v1/exchange
// -----------------------------------------------------------------------------

async fn sync_exchange(State(state): State<AppState>, headers: HeaderMap, body: Body) -> Response {
    let tenant = match require_tenant(&headers, state.verifier.as_ref()).await {
        Ok(t) => t,
        Err(resp) => return resp,
    };

    if let Some(cl) = headers
        .get(header::CONTENT_LENGTH)
        .and_then(|v| v.to_str().ok())
        .and_then(|v| v.parse::<usize>().ok())
        && cl > MAX_EXCHANGE_BODY_BYTES
    {
        return text_response(StatusCode::PAYLOAD_TOO_LARGE, "exchange body too large");
    }

    // Stream into bounded buffer so a hostile chunked request cannot OOM the host.
    let mut raw_bytes = Vec::new();
    let mut stream = body.into_data_stream();
    while let Some(chunk) = stream.next().await {
        let Ok(chunk) = chunk else {
            return text_response(StatusCode::BAD_REQUEST, "malformed exchange body");
        };
        if raw_bytes.len().saturating_add(chunk.len()) > MAX_EXCHANGE_BODY_BYTES {
            return text_response(StatusCode::PAYLOAD_TOO_LARGE, "exchange body too large");
        }
        raw_bytes.extend_from_slice(&chunk);
    }

    let Ok(raw_body) = String::from_utf8(raw_bytes) else {
        return text_response(StatusCode::BAD_REQUEST, "malformed exchange body");
    };
    if raw_body.encode_utf16().count() > MAX_EXCHANGE_BODY_BYTES {
        return text_response(StatusCode::PAYLOAD_TOO_LARGE, "exchange body too large");
    }

    let request: SyncExchangeRequest = match serde_json::from_str(&raw_body) {
        Ok(req) => req,
        Err(_) => return text_response(StatusCode::BAD_REQUEST, "malformed exchange body"),
    };

    for record in &request.deltas {
        if record.validate().is_err() {
            return text_response(StatusCode::BAD_REQUEST, "malformed exchange body");
        }
    }

    if request.deltas.len() > MAX_DELTAS_PER_EXCHANGE {
        return text_response(
            StatusCode::PAYLOAD_TOO_LARGE,
            "too many deltas in one exchange",
        );
    }
    if request.device_id.len() > MAX_DEVICE_ID_LENGTH {
        return text_response(StatusCode::PAYLOAD_TOO_LARGE, "deviceId too long");
    }

    state.sync_store.merge_all(&tenant, request.deltas);
    let (records, has_more) = state
        .sync_store
        .snapshot_since_default(&tenant, request.since_host_seq);
    let response = SyncExchangeResponse {
        records,
        host_seq: state.sync_store.current_seq(&tenant),
        has_more,
    };

    match serde_json::to_string(&response) {
        Ok(payload) => json_response(StatusCode::OK, payload),
        Err(_) => text_response(StatusCode::INTERNAL_SERVER_ERROR, "serialization failed"),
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
    let tenant = match require_tenant(&headers, state.verifier.as_ref()).await {
        Ok(t) => t,
        Err(resp) => return resp,
    };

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
    let tenant = match require_tenant(&headers, state.verifier.as_ref()).await {
        Ok(t) => t,
        Err(resp) => return resp,
    };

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
    let tenant = match require_tenant(&headers, state.verifier.as_ref()).await {
        Ok(t) => t,
        Err(resp) => return resp,
    };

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

fn extract_stream_token(headers: &HeaderMap, params: &HashMap<String, String>) -> Option<String> {
    if let Some(val) = headers
        .get("X-DeX-Stream-Token")
        .and_then(|v| v.to_str().ok())
    {
        return Some(val.to_string());
    }
    params.get("streamToken").cloned()
}

async fn relay_upload_data(
    State(state): State<AppState>,
    Path(session_id): Path<String>,
    headers: HeaderMap,
    Query(params): Query<HashMap<String, String>>,
    body: Body,
) -> Response {
    let Some(stream_token) = extract_stream_token(&headers, &params) else {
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
    Query(params): Query<HashMap<String, String>>,
) -> Response {
    let Some(stream_token) = extract_stream_token(&headers, &params) else {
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
    Query(params): Query<HashMap<String, String>>,
) -> Response {
    let Some(stream_token) = extract_stream_token(&headers, &params) else {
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
    Query(params): Query<HashMap<String, String>>,
) -> Response {
    let Some(stream_token) = extract_stream_token(&headers, &params) else {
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
