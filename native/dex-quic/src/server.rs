//! Embedded HTTP/3 (QUIC) data-plane listener for DeX Desktop (`DeXPorts.QUIC = 48423`).
//!
//! Accepts HTTP/3 connections using DeX's TLS certificate and streams allowed
//! LAN transfer routes directly to the desktop's loopback Ktor listener
//! (`http://127.0.0.1:28425`).
//!
//! SECURITY INVARIANT (Plan 021): Loopback-only routes (`/local/*`, `/api/dex/settings*`)
//! MUST NEVER be reachable from the LAN QUIC port. Only the LAN transfer/discovery
//! allowlist is proxied; everything else returns `403 Forbidden`.

use std::collections::HashMap;
use std::io::{Read, Seek, SeekFrom};
use std::net::SocketAddr;
use std::path::PathBuf;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock, Weak};

use bytes::{Buf, Bytes};
use http::{Method, Response, StatusCode};
use tokio::sync::mpsc;
use tokio_stream::wrappers::ReceiverStream;

use crate::client::shared_runtime;
use crate::stream_codec::{PHOTO_THUMBS_CONTENT_TYPE, RangeParseResult, parse_http_range_header};
use crate::tls::make_server_config;

const PROXY_CHANNEL_CAPACITY: usize = 16;
const FILE_STREAM_CHUNK_BYTES: usize = 64 * 1024;

#[derive(Clone)]
struct RegisteredMediaFile {
    path: PathBuf,
    content_type: String,
    bearer_token: String,
}

#[derive(Clone)]
struct RegisteredPhotoThumbBatch {
    payload: Bytes,
    bearer_token: String,
}

struct ServerInstance {
    endpoint: quinn::Endpoint,
    accept_task: tokio::task::JoinHandle<()>,
    socket_weak: Weak<dyn quinn::AsyncUdpSocket>,
    local_port: u16,
}

static NEXT_SERVER_ID: AtomicU64 = AtomicU64::new(1);

fn server_registry() -> &'static Mutex<HashMap<u64, ServerInstance>> {
    static MAP: OnceLock<Mutex<HashMap<u64, ServerInstance>>> = OnceLock::new();
    MAP.get_or_init(|| Mutex::new(HashMap::new()))
}

fn media_file_registry() -> &'static Mutex<HashMap<String, RegisteredMediaFile>> {
    static MAP: OnceLock<Mutex<HashMap<String, RegisteredMediaFile>>> = OnceLock::new();
    MAP.get_or_init(|| Mutex::new(HashMap::new()))
}

fn photo_thumb_registry() -> &'static Mutex<HashMap<String, RegisteredPhotoThumbBatch>> {
    static MAP: OnceLock<Mutex<HashMap<String, RegisteredPhotoThumbBatch>>> = OnceLock::new();
    MAP.get_or_init(|| Mutex::new(HashMap::new()))
}

fn is_valid_token(token: &str) -> bool {
    !token.is_empty() && !token.contains('/') && !token.contains('\\') && !token.contains("..")
}

fn is_valid_bearer_secret(bearer: &str) -> bool {
    let trimmed = bearer.trim();
    trimmed.len() >= 16 && trimmed.bytes().all(|b| b.is_ascii_graphic())
}

fn ct_eq_bytes(a: &[u8], b: &[u8]) -> bool {
    let mut diff = a.len() ^ b.len();
    for (&x, &y) in a.iter().zip(b.iter()) {
        diff |= usize::from(x ^ y);
    }
    diff == 0
}

fn verify_bearer_header(req: &http::Request<()>, expected_token: &str) -> bool {
    let Some(raw) = req
        .headers()
        .get("authorization")
        .and_then(|v| v.to_str().ok())
    else {
        return false;
    };
    let trimmed = raw.trim();
    if trimmed.len() <= 7 || !trimmed[..7].eq_ignore_ascii_case("bearer ") {
        return false;
    }
    let provided = trimmed[7..].trim();
    ct_eq_bytes(provided.as_bytes(), expected_token.as_bytes())
}

/// Registers a local video/audio file under `/api/dex/media/stream/<token>` for direct
/// HTTP/3 byte-range (`206 Partial Content`) streaming (*Play on Phone*).
///
/// Requires a high-entropy `bearer_token` (>= 16 printable ASCII chars) enforced via
/// constant-time `Authorization: Bearer <token>` validation on every request.
pub fn register_media_file(
    token: &str,
    file_path: impl Into<PathBuf>,
    content_type: &str,
    bearer_token: &str,
) -> Result<(), String> {
    if !is_valid_token(token) {
        return Err("invalid media stream token".to_string());
    }
    if !is_valid_bearer_secret(bearer_token) {
        return Err("bearer_token must be >= 16 printable ASCII characters".to_string());
    }
    let path = file_path.into();
    if !path.is_file() {
        return Err(format!("media file does not exist: {}", path.display()));
    }
    let mime = if content_type.trim().is_empty() {
        "application/octet-stream".to_string()
    } else {
        content_type.trim().to_string()
    };
    media_file_registry()
        .lock()
        .expect("media file registry poisoned")
        .insert(
            token.to_string(),
            RegisteredMediaFile {
                path,
                content_type: mime,
                bearer_token: bearer_token.trim().to_string(),
            },
        );
    Ok(())
}

/// Removes a registered local media file token.
pub fn unregister_media_file(token: &str) {
    media_file_registry()
        .lock()
        .expect("media file registry poisoned")
        .remove(token);
}

/// Clears all registered local media files.
pub fn clear_media_files() {
    media_file_registry()
        .lock()
        .expect("media file registry poisoned")
        .clear();
}

/// Registers an encoded batch of photo thumbnails under `/api/dex/photos/thumbs/<batch_id>`
/// for direct HTTP/3 streaming (PC Camera Roll), gated by constant-time `Authorization: Bearer`.
pub fn register_photo_thumb_batch(
    batch_id: &str,
    encoded_batch: Bytes,
    bearer_token: &str,
) -> Result<(), String> {
    if !is_valid_token(batch_id) {
        return Err("invalid photo thumb batch_id".to_string());
    }
    if !is_valid_bearer_secret(bearer_token) {
        return Err("bearer_token must be >= 16 printable ASCII characters".to_string());
    }
    photo_thumb_registry()
        .lock()
        .expect("photo thumb registry poisoned")
        .insert(
            batch_id.to_string(),
            RegisteredPhotoThumbBatch {
                payload: encoded_batch,
                bearer_token: bearer_token.trim().to_string(),
            },
        );
    Ok(())
}

/// Removes a registered photo thumbnail batch.
pub fn unregister_photo_thumb_batch(batch_id: &str) {
    photo_thumb_registry()
        .lock()
        .expect("photo thumb registry poisoned")
        .remove(batch_id);
}

/// Strict LAN data-plane route allowlist so loopback-only `/local/*` and settings
/// routes on `127.0.0.1:28425` can never be exposed over UDP QUIC.
pub fn is_allowed_quic_path(path: &str) -> bool {
    let lower = path.to_ascii_lowercase();
    if path.contains("..")
        || path.contains('\\')
        || lower.contains("%2e")
        || lower.contains("%2f")
        || lower.contains("%5c")
    {
        return false;
    }
    matches!(
        path,
        "/api/localsend/v2/upload"
            | "/api/localsend/v2/prepare-upload"
            | "/api/localsend/v2/cancel"
            | "/api/localsend/v2/download"
            | "/api/localsend/v2/info"
            | "/api/dex/photos/thumbs"
    ) || path.starts_with("/download/")
        || path.starts_with("/api/dex/media/stream/")
        || path.starts_with("/api/dex/photos/thumbs/")
}

/// Starts an HTTP/3 QUIC listener. Returns `(server_handle_id, bound_port)` on success.
pub fn start_server(
    bind_host: &str,
    port: u16,
    cert_chain_der: Vec<Vec<u8>>,
    private_key_pkcs8_der: Vec<u8>,
    upstream_base_url: String,
) -> Result<(u64, u16), String> {
    let bind_addr: SocketAddr = format!("{bind_host}:{port}")
        .parse()
        .map_err(|e| format!("invalid QUIC bind address {bind_host}:{port}: {e}"))?;
    let server_cfg = make_server_config(cert_chain_der, private_key_pkcs8_der)?;
    let rt = shared_runtime();
    let _enter = rt.enter();

    let std_socket = std::net::UdpSocket::bind(bind_addr)
        .map_err(|e| format!("failed to bind QUIC UDP {bind_addr}: {e}"))?;
    let runtime = quinn::default_runtime().ok_or_else(|| "no async runtime found".to_string())?;
    let async_socket = runtime
        .wrap_udp_socket(std_socket)
        .map_err(|e| format!("failed to wrap QUIC UDP socket {bind_addr}: {e}"))?;
    let socket_weak = Arc::downgrade(&async_socket);
    let endpoint = quinn::Endpoint::new_with_abstract_socket(
        quinn::EndpointConfig::default(),
        Some(server_cfg),
        async_socket,
        runtime,
    )
    .map_err(|e| format!("failed to initialize QUIC endpoint {bind_addr}: {e}"))?;
    let local_port = endpoint
        .local_addr()
        .map_err(|e| format!("failed to read local QUIC addr: {e}"))?
        .port();

    let http_client = reqwest::Client::builder()
        .connect_timeout(std::time::Duration::from_secs(5))
        .build()
        .map_err(|e| format!("failed to build upstream HTTP client: {e}"))?;
    let upstream = Arc::new(upstream_base_url.trim_end_matches('/').to_string());

    let ep_clone = endpoint.clone();
    let accept_task = rt.spawn(async move {
        while let Some(incoming) = ep_clone.accept().await {
            let client = http_client.clone();
            let upstream = Arc::clone(&upstream);
            tokio::spawn(async move {
                let Ok(conn) = incoming.await else {
                    return;
                };
                let Ok(mut h3_conn) =
                    h3::server::Connection::new(h3_quinn::Connection::new(conn)).await
                else {
                    return;
                };
                while let Ok(Some(resolver)) = h3_conn.accept().await {
                    let client = client.clone();
                    let upstream = Arc::clone(&upstream);
                    tokio::spawn(async move {
                        let Ok((req, stream)) = resolver.resolve_request().await else {
                            return;
                        };
                        handle_h3_request(req, stream, client, upstream).await;
                    });
                }
            });
        }
    });

    let id = NEXT_SERVER_ID.fetch_add(1, Ordering::Relaxed);
    server_registry()
        .lock()
        .expect("server registry poisoned")
        .insert(
            id,
            ServerInstance {
                endpoint,
                accept_task,
                socket_weak,
                local_port,
            },
        );
    Ok((id, local_port))
}

pub fn server_local_port(id: u64) -> u16 {
    server_registry()
        .lock()
        .expect("server registry poisoned")
        .get(&id)
        .map(|s| s.local_port)
        .unwrap_or(0)
}

pub fn stop_server(id: u64) {
    let instance = {
        let mut guard = server_registry().lock().expect("server registry poisoned");
        guard.remove(&id)
    };
    if let Some(inst) = instance {
        let ServerInstance {
            endpoint,
            accept_task,
            socket_weak,
            ..
        } = inst;
        endpoint.close(0u32.into(), b"shutdown");
        accept_task.abort();
        shared_runtime().block_on(async move {
            let _ = accept_task.await;
            let _ =
                tokio::time::timeout(std::time::Duration::from_millis(1500), endpoint.wait_idle())
                    .await;
            drop(endpoint);
            // Wait deterministically until Quinn's EndpointDriver exits and drops the
            // underlying OS UDP socket so an immediate restart on the same port succeeds.
            let deadline = tokio::time::Instant::now() + std::time::Duration::from_millis(250);
            while socket_weak.strong_count() > 0 && tokio::time::Instant::now() < deadline {
                tokio::time::sleep(std::time::Duration::from_millis(2)).await;
            }
        });
    }
}

async fn handle_h3_request<T>(
    req: http::Request<()>,
    mut stream: h3::server::RequestStream<T, Bytes>,
    http_client: reqwest::Client,
    upstream_base: Arc<String>,
) where
    T: h3::quic::BidiStream<Bytes> + Send + 'static,
    <T as h3::quic::BidiStream<Bytes>>::RecvStream: Send,
    <T as h3::quic::BidiStream<Bytes>>::SendStream: Send,
{
    let path = req.uri().path();
    if !is_allowed_quic_path(path) {
        let resp = Response::builder()
            .status(StatusCode::FORBIDDEN)
            .body(())
            .expect("403 response builds");
        if stream.send_response(resp).await.is_ok() {
            let _ = stream.send_data(Bytes::from_static(b"forbidden")).await;
            let _ = stream.finish().await;
        }
        return;
    }

    // Direct zero-double-copy HTTP/3 byte-range file serving for *Play on Phone* local playback.
    if let Some(token) = path.strip_prefix("/api/dex/media/stream/") {
        let registered = media_file_registry()
            .lock()
            .expect("media file registry poisoned")
            .get(token)
            .cloned();
        if let Some(media) = registered {
            serve_registered_media_file(&req, stream, media).await;
            return;
        }
    }

    // Direct HTTP/3 batch photo thumbnail streaming for PC Camera Roll.
    if let Some(batch_id) = path.strip_prefix("/api/dex/photos/thumbs/") {
        let batch = photo_thumb_registry()
            .lock()
            .expect("photo thumb registry poisoned")
            .get(batch_id)
            .cloned();
        if let Some(entry) = batch {
            serve_photo_thumb_batch(&req, stream, entry).await;
            return;
        }
    }

    let path_and_query = req
        .uri()
        .path_and_query()
        .map(|pq| pq.as_str())
        .unwrap_or(path);
    let target_url = format!("{upstream_base}{path_and_query}");

    let method = match reqwest::Method::from_bytes(req.method().as_str().as_bytes()) {
        Ok(m) => m,
        Err(_) => return,
    };

    let mut builder = http_client.request(method.clone(), &target_url);
    for (name, value) in req.headers() {
        let n = name.as_str();
        // Forward safe application headers; skip HTTP/3 pseudo/hop-by-hop headers.
        if matches!(
            n,
            "authorization" | "content-type" | "content-length" | "accept" | "range"
        ) {
            builder = builder.header(name.as_str(), value.as_bytes());
        }
    }

    let (mut send_stream, mut recv_stream) = stream.split();

    let has_body = matches!(
        method,
        reqwest::Method::POST | reqwest::Method::PUT | reqwest::Method::PATCH
    );
    if has_body {
        let (body_tx, body_rx) =
            mpsc::channel::<Result<Bytes, std::io::Error>>(PROXY_CHANNEL_CAPACITY);
        tokio::spawn(async move {
            loop {
                match recv_stream.recv_data().await {
                    Ok(Some(mut chunk)) => {
                        let bytes = chunk.copy_to_bytes(chunk.remaining());
                        if !bytes.is_empty() && body_tx.send(Ok(bytes)).await.is_err() {
                            break;
                        }
                    }
                    Ok(None) => break,
                    Err(e) => {
                        let _ = body_tx
                            .send(Err(std::io::Error::other(format!("h3 recv: {e}"))))
                            .await;
                        break;
                    }
                }
            }
        });
        builder = builder.body(reqwest::Body::wrap_stream(ReceiverStream::new(body_rx)));
    }

    let mut upstream_resp = match builder.send().await {
        Ok(r) => r,
        Err(_) => {
            let resp = Response::builder()
                .status(StatusCode::BAD_GATEWAY)
                .body(())
                .expect("502 response builds");
            if send_stream.send_response(resp).await.is_ok() {
                let _ = send_stream.finish().await;
            }
            return;
        }
    };

    let status = StatusCode::from_u16(upstream_resp.status().as_u16())
        .unwrap_or(StatusCode::INTERNAL_SERVER_ERROR);
    let mut h3_resp = Response::builder().status(status);
    for (name, value) in upstream_resp.headers() {
        let n = name.as_str();
        if matches!(
            n,
            "content-type"
                | "content-length"
                | "content-disposition"
                | "accept-ranges"
                | "content-range"
        ) {
            h3_resp = h3_resp.header(n, value.as_bytes());
        }
    }
    let Ok(resp_head) = h3_resp.body(()) else {
        return;
    };
    if send_stream.send_response(resp_head).await.is_err() {
        return;
    }

    while let Ok(Some(chunk)) = upstream_resp.chunk().await {
        if !chunk.is_empty() && send_stream.send_data(chunk).await.is_err() {
            return;
        }
    }
    let _ = send_stream.finish().await;
}

async fn serve_registered_media_file<T>(
    req: &http::Request<()>,
    mut stream: h3::server::RequestStream<T, Bytes>,
    media: RegisteredMediaFile,
) where
    T: h3::quic::BidiStream<Bytes> + Send + 'static,
    <T as h3::quic::BidiStream<Bytes>>::RecvStream: Send,
    <T as h3::quic::BidiStream<Bytes>>::SendStream: Send,
{
    if !verify_bearer_header(req, &media.bearer_token) {
        let resp = Response::builder()
            .status(StatusCode::UNAUTHORIZED)
            .header("www-authenticate", "Bearer")
            .body(())
            .expect("401 response builds");
        if stream.send_response(resp).await.is_ok() {
            let _ = stream.finish().await;
        }
        return;
    }

    let is_head = *req.method() == Method::HEAD;
    if !is_head && *req.method() != Method::GET {
        let resp = Response::builder()
            .status(StatusCode::METHOD_NOT_ALLOWED)
            .header("allow", "GET, HEAD")
            .body(())
            .expect("405 response builds");
        if stream.send_response(resp).await.is_ok() {
            let _ = stream.finish().await;
        }
        return;
    }

    let Ok(meta) = std::fs::metadata(&media.path) else {
        let resp = Response::builder()
            .status(StatusCode::NOT_FOUND)
            .body(())
            .expect("404 response builds");
        if stream.send_response(resp).await.is_ok() {
            let _ = stream.finish().await;
        }
        return;
    };
    let total_len = meta.len();

    let (status, start, end, content_range_hdr) =
        if let Some(raw_range) = req.headers().get("range").and_then(|v| v.to_str().ok()) {
            match parse_http_range_header(raw_range, total_len) {
                RangeParseResult::Valid(r) => (
                    StatusCode::PARTIAL_CONTENT,
                    r.start,
                    r.end,
                    Some(r.content_range_header()),
                ),
                RangeParseResult::Unsatisfiable { total } => {
                    let resp = Response::builder()
                        .status(StatusCode::RANGE_NOT_SATISFIABLE)
                        .header("accept-ranges", "bytes")
                        .header("content-range", format!("bytes */{total}"))
                        .body(())
                        .expect("416 response builds");
                    if stream.send_response(resp).await.is_ok() {
                        let _ = stream.finish().await;
                    }
                    return;
                }
                RangeParseResult::InvalidSyntax => {
                    let resp = Response::builder()
                        .status(StatusCode::BAD_REQUEST)
                        .header("accept-ranges", "bytes")
                        .body(())
                        .expect("400 response builds");
                    if stream.send_response(resp).await.is_ok() {
                        let _ = stream.finish().await;
                    }
                    return;
                }
            }
        } else {
            let end = total_len.saturating_sub(1);
            (StatusCode::OK, 0, end, None)
        };

    let bytes_to_send = if total_len == 0 { 0 } else { end - start + 1 };

    let mut resp_builder = Response::builder()
        .status(status)
        .header("content-type", media.content_type.as_str())
        .header("accept-ranges", "bytes")
        .header("content-length", bytes_to_send.to_string());
    if let Some(cr) = content_range_hdr {
        resp_builder = resp_builder.header("content-range", cr);
    }
    let Ok(resp) = resp_builder.body(()) else {
        return;
    };
    if stream.send_response(resp).await.is_err() {
        return;
    }

    if is_head || bytes_to_send == 0 {
        let _ = stream.finish().await;
        return;
    }

    let (chunk_tx, mut chunk_rx) = mpsc::channel::<Result<Bytes, std::io::Error>>(8);
    let file_path = media.path;
    tokio::task::spawn_blocking(move || {
        let mut file = match std::fs::File::open(&file_path) {
            Ok(f) => f,
            Err(e) => {
                let _ = chunk_tx.blocking_send(Err(e));
                return;
            }
        };
        if let Err(e) = file.seek(SeekFrom::Start(start)) {
            let _ = chunk_tx.blocking_send(Err(e));
            return;
        }
        let mut remaining = bytes_to_send;
        let mut buf = vec![0u8; FILE_STREAM_CHUNK_BYTES];
        while remaining > 0 {
            let to_read = (remaining as usize).min(buf.len());
            match file.read(&mut buf[..to_read]) {
                Ok(0) => break,
                Ok(n) => {
                    remaining -= n as u64;
                    if chunk_tx
                        .blocking_send(Ok(Bytes::copy_from_slice(&buf[..n])))
                        .is_err()
                    {
                        break;
                    }
                }
                Err(e) => {
                    let _ = chunk_tx.blocking_send(Err(e));
                    break;
                }
            }
        }
    });

    while let Some(item) = chunk_rx.recv().await {
        match item {
            Ok(chunk) => {
                if stream.send_data(chunk).await.is_err() {
                    return;
                }
            }
            Err(_) => return,
        }
    }
    let _ = stream.finish().await;
}

async fn serve_photo_thumb_batch<T>(
    req: &http::Request<()>,
    mut stream: h3::server::RequestStream<T, Bytes>,
    batch: RegisteredPhotoThumbBatch,
) where
    T: h3::quic::BidiStream<Bytes> + Send + 'static,
    <T as h3::quic::BidiStream<Bytes>>::RecvStream: Send,
    <T as h3::quic::BidiStream<Bytes>>::SendStream: Send,
{
    if !verify_bearer_header(req, &batch.bearer_token) {
        let resp = Response::builder()
            .status(StatusCode::UNAUTHORIZED)
            .header("www-authenticate", "Bearer")
            .body(())
            .expect("401 response builds");
        if stream.send_response(resp).await.is_ok() {
            let _ = stream.finish().await;
        }
        return;
    }

    let is_head = *req.method() == Method::HEAD;
    if !is_head && *req.method() != Method::GET {
        let resp = Response::builder()
            .status(StatusCode::METHOD_NOT_ALLOWED)
            .header("allow", "GET, HEAD")
            .body(())
            .expect("405 response builds");
        if stream.send_response(resp).await.is_ok() {
            let _ = stream.finish().await;
        }
        return;
    }

    let Ok(resp) = Response::builder()
        .status(StatusCode::OK)
        .header("content-type", PHOTO_THUMBS_CONTENT_TYPE)
        .header("content-length", batch.payload.len().to_string())
        .body(())
    else {
        return;
    };
    if stream.send_response(resp).await.is_err() {
        return;
    }
    if is_head {
        let _ = stream.finish().await;
        return;
    }
    for chunk in batch.payload.chunks(FILE_STREAM_CHUNK_BYTES) {
        if stream
            .send_data(Bytes::copy_from_slice(chunk))
            .await
            .is_err()
        {
            return;
        }
    }
    let _ = stream.finish().await;
}
