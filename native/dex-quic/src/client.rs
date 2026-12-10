//! Streaming HTTP/3 (QUIC) client engine for DeX Desktop and Android.
//!
//! Features:
//! - Pull/push handle API driven from Kotlin I/O threads (zero Tokio-to-JVM upcalls)
//! - Bounded memory (~4 MiB in flight per stream) and stream-scoped cancellation
//! - Shared IPv4/IPv6 UDP endpoints + single-flight `(ip, port)` HTTP/3 connection pool
//! - Real TLS 1.3 handshake signature verification + constant-time SHA-256 leaf-cert
//!   pinning (with Trust-On-First-Use recording and distinct `ERR_CERT_PIN_MISMATCH`)

use std::collections::HashMap;
use std::net::{IpAddr, SocketAddr};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::Duration;

use bytes::{Buf, Bytes};
use http::{Method, Request, Uri};
use tokio::runtime::Runtime;
use tokio::sync::{mpsc, oneshot};

use crate::tls::{hex_encode_32, make_client_config, parse_sha256_hex};

/// General transport failure (UDP blocked, unreachable, timeout) — safe to fall back to HTTPS.
pub const ERR_TRANSPORT: i32 = -1;
/// Cryptographic TLS leaf-certificate pin mismatch — MUST NOT downgrade to plaintext HTTP.
pub const ERR_CERT_PIN_MISMATCH: i32 = -2;

const STREAM_CHANNEL_CAPACITY: usize = 16;
const CONNECT_TIMEOUT: Duration = Duration::from_secs(4);
const STREAM_OPEN_TIMEOUT: Duration = Duration::from_secs(10);

pub fn shared_runtime() -> &'static Runtime {
    static RT: OnceLock<Runtime> = OnceLock::new();
    RT.get_or_init(|| {
        tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .thread_name("dex-quic-rt")
            .enable_all()
            .build()
            .expect("dex-quic Tokio runtime builds")
    })
}

pub struct UploadHandle {
    tx: Mutex<Option<mpsc::Sender<Bytes>>>,
    result_rx: Mutex<Option<oneshot::Receiver<i32>>>,
    cancelled: Arc<AtomicBool>,
    task: Mutex<Option<tokio::task::JoinHandle<()>>>,
}

pub struct DownloadHandle {
    pub status: i32,
    pub protocol: String,
    rx: Mutex<mpsc::Receiver<Result<Bytes, String>>>,
    pending: Mutex<Bytes>,
    cancelled: Arc<AtomicBool>,
    task: Mutex<Option<tokio::task::JoinHandle<()>>>,
}

enum TransferHandle {
    Upload(Arc<UploadHandle>),
    Download(Arc<DownloadHandle>),
}

static NEXT_ID: AtomicU64 = AtomicU64::new(1);

fn registry() -> &'static Mutex<HashMap<u64, TransferHandle>> {
    static MAP: OnceLock<Mutex<HashMap<u64, TransferHandle>>> = OnceLock::new();
    MAP.get_or_init(|| Mutex::new(HashMap::new()))
}

fn format_authority(ip: &str, port: u16) -> String {
    let bare = ip.trim().trim_start_matches('[').trim_end_matches(']');
    if bare.contains(':') {
        format!("[{bare}]:{port}")
    } else {
        format!("{bare}:{port}")
    }
}

fn normalize_host(host: &str) -> String {
    host.trim()
        .trim_start_matches('[')
        .trim_end_matches(']')
        .to_ascii_lowercase()
}

struct PooledH3 {
    conn: quinn::Connection,
    send_req: h3::client::SendRequest<h3_quinn::OpenStreams, Bytes>,
    peer_pin: [u8; 32],
}

#[derive(Debug)]
enum ConnectError {
    CertPinMismatch,
    Transport(String),
}

fn last_error_slot() -> &'static Mutex<Option<String>> {
    static ERR: OnceLock<Mutex<Option<String>>> = OnceLock::new();
    ERR.get_or_init(|| Mutex::new(None))
}

fn record_error(msg: impl Into<String>) {
    *last_error_slot().lock().expect("last_error poisoned") = Some(msg.into());
}

/// Returns the most recent QUIC transport/TLS diagnostic message, if any.
pub fn last_error() -> Option<String> {
    last_error_slot()
        .lock()
        .expect("last_error poisoned")
        .clone()
}

type PeerKey = (String, u16);
type DialLock = Arc<tokio::sync::Mutex<()>>;

fn host_pins() -> &'static Mutex<HashMap<String, [u8; 32]>> {
    static PINS: OnceLock<Mutex<HashMap<String, [u8; 32]>>> = OnceLock::new();
    PINS.get_or_init(|| Mutex::new(HashMap::new()))
}

fn shared_endpoint(is_ipv6: bool) -> Result<quinn::Endpoint, String> {
    static V4: OnceLock<Mutex<Option<quinn::Endpoint>>> = OnceLock::new();
    static V6: OnceLock<Mutex<Option<quinn::Endpoint>>> = OnceLock::new();
    let slot = if is_ipv6 {
        V6.get_or_init(|| Mutex::new(None))
    } else {
        V4.get_or_init(|| Mutex::new(None))
    };

    let mut guard = slot.lock().expect("endpoint slot poisoned");
    if let Some(ep) = guard.as_ref() {
        return Ok(ep.clone());
    }

    let bind_addr: SocketAddr = if is_ipv6 {
        "[::]:0".parse().expect("valid IPv6 bind")
    } else {
        "0.0.0.0:0".parse().expect("valid IPv4 bind")
    };
    let endpoint = quinn::Endpoint::client(bind_addr)
        .map_err(|e| format!("QUIC client socket bind failed: {e}"))?;
    *guard = Some(endpoint.clone());
    Ok(endpoint)
}

fn h3_pool() -> &'static Mutex<HashMap<PeerKey, PooledH3>> {
    static POOL: OnceLock<Mutex<HashMap<PeerKey, PooledH3>>> = OnceLock::new();
    POOL.get_or_init(|| Mutex::new(HashMap::new()))
}

fn dial_lock_for(key: &PeerKey) -> DialLock {
    static LOCKS: OnceLock<Mutex<HashMap<PeerKey, DialLock>>> = OnceLock::new();
    let mut guard = LOCKS
        .get_or_init(|| Mutex::new(HashMap::new()))
        .lock()
        .expect("dial locks poisoned");
    Arc::clone(
        guard
            .entry(key.clone())
            .or_insert_with(|| Arc::new(tokio::sync::Mutex::new(()))),
    )
}

/// Pins a host to the exact 64-char hex SHA-256 of its DER leaf certificate.
/// Evicts any existing pooled connection whose peer cert does not match the new pin.
pub fn set_host_pin(host: &str, sha256_hex: &str) -> bool {
    let norm = normalize_host(host);
    if norm.is_empty() {
        return false;
    }
    let Some(pin_bytes) = parse_sha256_hex(sha256_hex) else {
        return false;
    };
    host_pins()
        .lock()
        .expect("host_pins poisoned")
        .insert(norm.clone(), pin_bytes);

    let mut pool = h3_pool().lock().expect("h3 pool poisoned");
    pool.retain(|(h, _), entry| {
        if *h == norm && entry.peer_pin != pin_bytes {
            entry.conn.close(0u32.into(), b"pin-updated");
            false
        } else {
            true
        }
    });
    true
}

/// Returns the lowercase 64-char hex SHA-256 pin recorded for `host` (explicit or TOFU).
pub fn get_host_pin(host: &str) -> Option<String> {
    let norm = normalize_host(host);
    host_pins()
        .lock()
        .expect("host_pins poisoned")
        .get(&norm)
        .map(hex_encode_32)
}

/// Clears the pinned certificate for `host` and closes its pooled connections.
pub fn clear_host_pin(host: &str) {
    let norm = normalize_host(host);
    host_pins()
        .lock()
        .expect("host_pins poisoned")
        .remove(&norm);
    let mut pool = h3_pool().lock().expect("h3 pool poisoned");
    pool.retain(|(h, _), entry| {
        if *h == norm {
            entry.conn.close(0u32.into(), b"pin-cleared");
            false
        } else {
            true
        }
    });
}

/// Clears all pinned certificates and closes every pooled QUIC connection.
pub fn clear_all_pins() {
    host_pins().lock().expect("host_pins poisoned").clear();
    let mut pool = h3_pool().lock().expect("h3 pool poisoned");
    for (_, entry) in pool.drain() {
        entry.conn.close(0u32.into(), b"pins-cleared");
    }
}

/// Returns the number of live (non-closed) pooled HTTP/3 connections.
pub fn pooled_connection_count() -> usize {
    let mut guard = h3_pool().lock().expect("h3 pool poisoned");
    guard.retain(|_, entry| entry.conn.close_reason().is_none());
    guard.len()
}

fn evict_pooled(key: &PeerKey, failed_conn: &quinn::Connection) {
    let mut guard = h3_pool().lock().expect("h3 pool poisoned");
    if let Some(entry) = guard.get(key)
        && entry.conn.stable_id() == failed_conn.stable_id()
    {
        guard.remove(key);
    }
}

async fn dial_h3_fresh(
    ip: &str,
    port: u16,
    expected_pin: Option<[u8; 32]>,
) -> Result<
    (
        quinn::Connection,
        h3::client::SendRequest<h3_quinn::OpenStreams, Bytes>,
        [u8; 32],
    ),
    ConnectError,
> {
    let norm_host = normalize_host(ip);
    let addr: SocketAddr = match norm_host.parse::<IpAddr>() {
        Ok(parsed_ip) => SocketAddr::new(parsed_ip, port),
        Err(_) => {
            let mut addrs = tokio::net::lookup_host((norm_host.as_str(), port))
                .await
                .map_err(|e| ConnectError::Transport(format!("DNS resolve failed: {e}")))?;
            addrs
                .next()
                .ok_or_else(|| ConnectError::Transport(format!("no address for {ip}:{port}")))?
        }
    };

    let endpoint = shared_endpoint(addr.is_ipv6()).map_err(ConnectError::Transport)?;
    let (client_cfg, tls_state) =
        make_client_config(expected_pin).map_err(ConnectError::Transport)?;

    let server_name = if norm_host.parse::<IpAddr>().is_ok() {
        "localhost"
    } else {
        norm_host.as_str()
    };

    let connecting = endpoint
        .connect_with(client_cfg, addr, server_name)
        .map_err(|e| ConnectError::Transport(format!("QUIC connect error: {e}")))?;

    let conn = match tokio::time::timeout(CONNECT_TIMEOUT, connecting).await {
        Ok(Ok(c)) => c,
        Ok(Err(e)) => {
            if tls_state.pin_mismatch.load(Ordering::Acquire) {
                return Err(ConnectError::CertPinMismatch);
            }
            return Err(ConnectError::Transport(format!(
                "QUIC handshake failed: {e}"
            )));
        }
        Err(_) => {
            return Err(ConnectError::Transport(
                "QUIC connect timed out".to_string(),
            ));
        }
    };

    let observed_pin = *tls_state
        .observed_pin
        .lock()
        .expect("observed_pin poisoned");
    let Some(actual_pin) = observed_pin else {
        conn.close(0u32.into(), b"no-peer-cert");
        return Err(ConnectError::Transport(
            "peer presented no TLS certificate".to_string(),
        ));
    };

    // Record TOFU pin atomically (or reject if a concurrent pin differs).
    {
        let mut pins = host_pins().lock().expect("host_pins poisoned");
        match pins.get(&norm_host) {
            Some(stored) if *stored != actual_pin => {
                conn.close(0u32.into(), b"pin-mismatch");
                return Err(ConnectError::CertPinMismatch);
            }
            Some(_) => {}
            None => {
                pins.insert(norm_host.clone(), actual_pin);
            }
        }
    }

    let h3_conn = h3_quinn::Connection::new(conn.clone());
    let (mut driver, send_request) =
        tokio::time::timeout(CONNECT_TIMEOUT, h3::client::new(h3_conn))
            .await
            .map_err(|_| ConnectError::Transport("H3 client handshake timed out".to_string()))?
            .map_err(|e| ConnectError::Transport(format!("H3 client handshake failed: {e}")))?;

    let key = (norm_host, port);
    let conn_for_driver = conn.clone();
    tokio::spawn(async move {
        let _ = std::future::poll_fn(|cx| driver.poll_close(cx)).await;
        evict_pooled(&key, &conn_for_driver);
    });

    Ok((conn, send_request, actual_pin))
}

async fn acquire_h3(
    ip: &str,
    port: u16,
) -> Result<
    (
        quinn::Connection,
        h3::client::SendRequest<h3_quinn::OpenStreams, Bytes>,
        bool,
    ),
    ConnectError,
> {
    let norm_host = normalize_host(ip);
    let key = (norm_host.clone(), port);

    let lookup_pool = |key: &PeerKey, expected: Option<[u8; 32]>| {
        let mut guard = h3_pool().lock().expect("h3 pool poisoned");
        if let Some(entry) = guard.get(key) {
            let pin_ok = expected.is_none_or(|exp| entry.peer_pin == exp);
            if entry.conn.close_reason().is_none() && pin_ok {
                return Some((entry.conn.clone(), entry.send_req.clone()));
            }
            if !pin_ok {
                entry.conn.close(0u32.into(), b"pin-changed");
            }
            guard.remove(key);
        }
        None
    };

    let expected_pin = host_pins()
        .lock()
        .expect("host_pins poisoned")
        .get(&norm_host)
        .copied();
    if let Some((conn, send_req)) = lookup_pool(&key, expected_pin) {
        return Ok((conn, send_req, true));
    }

    // Single-flight dial per (host, port) so parallel file batches share one QUIC handshake.
    let lock = dial_lock_for(&key);
    let _dial_guard = lock.lock().await;

    let expected_pin = host_pins()
        .lock()
        .expect("host_pins poisoned")
        .get(&norm_host)
        .copied();
    if let Some((conn, send_req)) = lookup_pool(&key, expected_pin) {
        return Ok((conn, send_req, true));
    }

    let (conn, send_req, peer_pin) = dial_h3_fresh(ip, port, expected_pin).await?;
    {
        let mut guard = h3_pool().lock().expect("h3 pool poisoned");
        guard.retain(|_, entry| entry.conn.close_reason().is_none());
        guard.insert(
            key,
            PooledH3 {
                conn: conn.clone(),
                send_req: send_req.clone(),
                peer_pin,
            },
        );
    }
    Ok((conn, send_req, false))
}

async fn open_stream_with_retry(
    ip: &str,
    port: u16,
    build_req: impl Fn() -> Result<Request<()>, String>,
) -> Result<h3::client::RequestStream<h3_quinn::BidiStream<Bytes>, Bytes>, ConnectError> {
    let key = (normalize_host(ip), port);
    let (conn, mut send_req, from_pool) = acquire_h3(ip, port).await?;
    let req = build_req().map_err(ConnectError::Transport)?;
    let first = tokio::time::timeout(STREAM_OPEN_TIMEOUT, send_req.send_request(req)).await;
    match first {
        Ok(Ok(stream)) => Ok(stream),
        other if from_pool => {
            let first_reason = match other {
                Ok(Err(e)) => e.to_string(),
                Err(_) => "timed out".to_string(),
                Ok(Ok(_)) => unreachable!(),
            };
            evict_pooled(&key, &conn);
            let (_fresh_conn, mut fresh_send_req, _) = acquire_h3(ip, port).await?;
            let retry_req = build_req().map_err(ConnectError::Transport)?;
            tokio::time::timeout(STREAM_OPEN_TIMEOUT, fresh_send_req.send_request(retry_req))
                .await
                .map_err(|_| {
                    ConnectError::Transport("H3 send_request timed out after reconnect".to_string())
                })?
                .map_err(|e| {
                    ConnectError::Transport(format!(
                        "H3 send_request failed after reconnect ({first_reason}): {e}"
                    ))
                })
        }
        Ok(Err(e)) => {
            evict_pooled(&key, &conn);
            Err(ConnectError::Transport(format!(
                "H3 send_request failed: {e}"
            )))
        }
        Err(_) => {
            evict_pooled(&key, &conn);
            Err(ConnectError::Transport(
                "H3 send_request timed out".to_string(),
            ))
        }
    }
}

/// Opens a streaming HTTP/3 POST upload.
/// Returns `> 0` handle ID on success, `0` on transport failure, or `-2` (`ERR_CERT_PIN_MISMATCH`)
/// when the peer's TLS certificate did not match its pinned SHA-256 fingerprint.
pub fn open_upload(ip: &str, port: u16, path_and_query: &str, content_length: i64) -> i64 {
    let authority = format_authority(ip, port);
    let uri_str = format!("https://{authority}{path_and_query}");
    let Ok(uri) = uri_str.parse::<Uri>() else {
        return 0;
    };

    let rt = shared_runtime();
    let ip_owned = ip.to_string();
    let (tx, mut rx) = mpsc::channel::<Bytes>(STREAM_CHANNEL_CAPACITY);
    let (res_tx, res_rx) = oneshot::channel::<i32>();
    let (ready_tx, ready_rx) = oneshot::channel::<Result<(), ConnectError>>();
    let cancelled = Arc::new(AtomicBool::new(false));
    let cancelled_task = Arc::clone(&cancelled);

    let task = rt.spawn(async move {
        let mut stream = match open_stream_with_retry(&ip_owned, port, || {
            let mut builder = Request::builder()
                .method(Method::POST)
                .uri(uri.clone())
                .header("content-type", "application/octet-stream");
            if content_length >= 0 {
                builder = builder.header("content-length", content_length.to_string());
            }
            builder
                .body(())
                .map_err(|_| "invalid upload request".to_string())
        })
        .await
        {
            Ok(s) => s,
            Err(e) => {
                let code = match e {
                    ConnectError::CertPinMismatch => {
                        record_error("TLS certificate pin mismatch");
                        ERR_CERT_PIN_MISMATCH
                    }
                    ConnectError::Transport(ref msg) => {
                        record_error(msg.clone());
                        ERR_TRANSPORT
                    }
                };
                let _ = ready_tx.send(Err(e));
                let _ = res_tx.send(code);
                return;
            }
        };

        let _ = ready_tx.send(Ok(()));

        while let Some(chunk) = rx.recv().await {
            if cancelled_task.load(Ordering::Acquire) {
                stream.stop_sending(h3::error::Code::H3_REQUEST_CANCELLED);
                let _ = res_tx.send(ERR_TRANSPORT);
                return;
            }
            if let Err(e) = stream.send_data(chunk).await {
                record_error(format!("H3 upload send_data failed: {e}"));
                let _ = res_tx.send(ERR_TRANSPORT);
                return;
            }
        }

        if cancelled_task.load(Ordering::Acquire) {
            stream.stop_sending(h3::error::Code::H3_REQUEST_CANCELLED);
            let _ = res_tx.send(ERR_TRANSPORT);
            return;
        }

        if let Err(e) = stream.finish().await {
            record_error(format!("H3 upload finish failed: {e}"));
            let _ = res_tx.send(ERR_TRANSPORT);
            return;
        }

        let status = match tokio::time::timeout(STREAM_OPEN_TIMEOUT, stream.recv_response()).await {
            Ok(Ok(resp)) => {
                let code = i32::from(resp.status().as_u16());
                // Drain any small response body before completing cleanly.
                while let Ok(Some(_)) = stream.recv_data().await {}
                code
            }
            Ok(Err(e)) => {
                record_error(format!("H3 upload recv_response failed: {e}"));
                ERR_TRANSPORT
            }
            Err(_) => {
                record_error("H3 upload recv_response timed out");
                ERR_TRANSPORT
            }
        };
        let _ = res_tx.send(status);
    });

    match rt.block_on(ready_rx) {
        Ok(Ok(())) => {
            let id = NEXT_ID.fetch_add(1, Ordering::Relaxed);
            let handle = Arc::new(UploadHandle {
                tx: Mutex::new(Some(tx)),
                result_rx: Mutex::new(Some(res_rx)),
                cancelled,
                task: Mutex::new(Some(task)),
            });
            registry()
                .lock()
                .expect("registry poisoned")
                .insert(id, TransferHandle::Upload(handle));
            id as i64
        }
        Ok(Err(ConnectError::CertPinMismatch)) => {
            task.abort();
            i64::from(ERR_CERT_PIN_MISMATCH)
        }
        _ => {
            task.abort();
            0
        }
    }
}

/// Sends one chunk on an open upload handle. Returns true on success, false if aborted/closed.
pub fn write_upload_chunk(id: u64, data: Bytes) -> bool {
    let handle = {
        let guard = registry().lock().expect("registry poisoned");
        match guard.get(&id) {
            Some(TransferHandle::Upload(h)) => Arc::clone(h),
            _ => return false,
        }
    };
    if handle.cancelled.load(Ordering::Acquire) {
        return false;
    }
    let tx = { handle.tx.lock().expect("tx mutex poisoned").clone() };
    let Some(tx) = tx else {
        return false;
    };
    shared_runtime().block_on(tx.send(data)).is_ok()
}

/// Completes the upload stream and returns the HTTP status code (or -1 on failure/cancellation).
pub fn finish_upload(id: u64) -> i32 {
    let handle = {
        let mut guard = registry().lock().expect("registry poisoned");
        match guard.remove(&id) {
            Some(TransferHandle::Upload(h)) => h,
            _ => return ERR_TRANSPORT,
        }
    };
    // Close sender so the H3 task finishes the stream and reads the HTTP status.
    let _ = handle.tx.lock().expect("tx mutex poisoned").take();
    let res_rx = handle
        .result_rx
        .lock()
        .expect("res_rx mutex poisoned")
        .take();
    let Some(res_rx) = res_rx else {
        return ERR_TRANSPORT;
    };
    shared_runtime().block_on(res_rx).unwrap_or(ERR_TRANSPORT)
}

/// Opens a streaming HTTP/3 GET download.
/// Returns `(handle_id, http_status)`:
/// - `(handle > 0, 200..=299)` on success
/// - `(0, -2)` (`ERR_CERT_PIN_MISMATCH`) on TLS certificate pin mismatch
/// - `(0, -1)` (`ERR_TRANSPORT`) on transport failure
/// - `(0, status)` on non-2xx HTTP responses
pub fn open_download(ip: &str, port: u16, path_and_query: &str) -> (u64, i32) {
    let authority = format_authority(ip, port);
    let uri_str = format!("https://{authority}{path_and_query}");
    let Ok(uri) = uri_str.parse::<Uri>() else {
        return (0, ERR_TRANSPORT);
    };

    let rt = shared_runtime();
    let ip_owned = ip.to_string();
    let (tx, rx) = mpsc::channel::<Result<Bytes, String>>(STREAM_CHANNEL_CAPACITY);
    let (header_tx, header_rx) = oneshot::channel::<Result<i32, ConnectError>>();
    let cancelled = Arc::new(AtomicBool::new(false));
    let cancelled_task = Arc::clone(&cancelled);

    let task = rt.spawn(async move {
        let mut stream = match open_stream_with_retry(&ip_owned, port, || {
            Request::builder()
                .method(Method::GET)
                .uri(uri.clone())
                .body(())
                .map_err(|_| "invalid download request".to_string())
        })
        .await
        {
            Ok(s) => s,
            Err(e) => {
                let _ = header_tx.send(Err(e));
                return;
            }
        };

        if let Err(e) = stream.finish().await {
            let _ = header_tx.send(Err(ConnectError::Transport(format!(
                "H3 GET finish failed: {e}"
            ))));
            return;
        }

        let resp = match tokio::time::timeout(STREAM_OPEN_TIMEOUT, stream.recv_response()).await {
            Ok(Ok(r)) => r,
            Ok(Err(e)) => {
                let _ = header_tx.send(Err(ConnectError::Transport(format!(
                    "H3 GET recv_response failed: {e}"
                ))));
                return;
            }
            Err(_) => {
                let _ = header_tx.send(Err(ConnectError::Transport(
                    "H3 GET recv_response timed out".to_string(),
                )));
                return;
            }
        };
        let status = i32::from(resp.status().as_u16());
        let _ = header_tx.send(Ok(status));

        if !(200..300).contains(&status) {
            stream.stop_sending(h3::error::Code::H3_REQUEST_CANCELLED);
            return;
        }

        loop {
            if cancelled_task.load(Ordering::Acquire) {
                stream.stop_sending(h3::error::Code::H3_REQUEST_CANCELLED);
                return;
            }
            match stream.recv_data().await {
                Ok(Some(mut chunk)) => {
                    let bytes = chunk.copy_to_bytes(chunk.remaining());
                    if bytes.is_empty() {
                        continue;
                    }
                    if tx.send(Ok(bytes)).await.is_err() {
                        stream.stop_sending(h3::error::Code::H3_REQUEST_CANCELLED);
                        return;
                    }
                }
                Ok(None) => return,
                Err(e) => {
                    let msg = format!("H3 recv_data failed: {e}");
                    record_error(msg.clone());
                    let _ = tx.send(Err(msg)).await;
                    return;
                }
            }
        }
    });

    match rt.block_on(header_rx) {
        Ok(Ok(status)) => {
            if !(200..300).contains(&status) {
                task.abort();
                return (0, status);
            }
            let id = NEXT_ID.fetch_add(1, Ordering::Relaxed);
            let handle = Arc::new(DownloadHandle {
                status,
                protocol: "h3".to_string(),
                rx: Mutex::new(rx),
                pending: Mutex::new(Bytes::new()),
                cancelled,
                task: Mutex::new(Some(task)),
            });
            registry()
                .lock()
                .expect("registry poisoned")
                .insert(id, TransferHandle::Download(handle));
            (id, status)
        }
        Ok(Err(ConnectError::CertPinMismatch)) => {
            record_error("TLS certificate pin mismatch");
            task.abort();
            (0, ERR_CERT_PIN_MISMATCH)
        }
        Ok(Err(ConnectError::Transport(msg))) => {
            record_error(msg);
            task.abort();
            (0, ERR_TRANSPORT)
        }
        Err(_) => {
            task.abort();
            (0, ERR_TRANSPORT)
        }
    }
}

/// Metadata returned when opening a streaming HTTP/3 download (including byte-range requests).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DownloadOpenMeta {
    pub handle: u64,
    pub status: i32,
    pub content_length: i64,
    pub content_range: Option<String>,
    pub accept_ranges: bool,
}

/// Opens a streaming HTTP/3 GET download with an RFC 9110 `Range: bytes=start-end` header
/// (used for *Play on Phone* seekable local video playback).
pub fn open_download_range(
    ip: &str,
    port: u16,
    path_and_query: &str,
    range_start: u64,
    range_end: Option<u64>,
) -> DownloadOpenMeta {
    let header = crate::stream_codec::format_range_request_header(range_start, range_end);
    open_download_with_options(ip, port, path_and_query, Some(&header), None)
}

/// Opens an authenticated (`Authorization: Bearer`) streaming HTTP/3 byte-range GET download.
pub fn open_download_range_authed(
    ip: &str,
    port: u16,
    path_and_query: &str,
    range_start: u64,
    range_end: Option<u64>,
    bearer_token: &str,
) -> DownloadOpenMeta {
    let header = crate::stream_codec::format_range_request_header(range_start, range_end);
    open_download_with_options(ip, port, path_and_query, Some(&header), Some(bearer_token))
}

/// Opens an authenticated (`Authorization: Bearer`) streaming HTTP/3 GET download.
pub fn open_download_authed(
    ip: &str,
    port: u16,
    path_and_query: &str,
    bearer_token: &str,
) -> DownloadOpenMeta {
    open_download_with_options(ip, port, path_and_query, None, Some(bearer_token))
}

/// Opens a streaming HTTP/3 GET download with an optional raw `Range` header string and
/// captures `Content-Length`, `Content-Range`, and `Accept-Ranges` response headers.
pub fn open_download_with_range_header(
    ip: &str,
    port: u16,
    path_and_query: &str,
    range_header: Option<&str>,
) -> DownloadOpenMeta {
    open_download_with_options(ip, port, path_and_query, range_header, None)
}

/// Opens a streaming HTTP/3 GET download with optional `Range` and `Authorization: Bearer` headers.
pub fn open_download_with_options(
    ip: &str,
    port: u16,
    path_and_query: &str,
    range_header: Option<&str>,
    bearer_token: Option<&str>,
) -> DownloadOpenMeta {
    let err_meta = |status: i32| DownloadOpenMeta {
        handle: 0,
        status,
        content_length: -1,
        content_range: None,
        accept_ranges: false,
    };

    let authority = format_authority(ip, port);
    let uri_str = format!("https://{authority}{path_and_query}");
    let Ok(uri) = uri_str.parse::<Uri>() else {
        return err_meta(ERR_TRANSPORT);
    };

    let rt = shared_runtime();
    let ip_owned = ip.to_string();
    let range_owned = range_header.map(ToOwned::to_owned);
    let auth_owned = bearer_token
        .map(str::trim)
        .filter(|t| !t.is_empty())
        .map(|t| format!("Bearer {t}"));
    let (tx, rx) = mpsc::channel::<Result<Bytes, String>>(STREAM_CHANNEL_CAPACITY);
    let (header_tx, header_rx) =
        oneshot::channel::<Result<(i32, i64, Option<String>, bool), ConnectError>>();
    let cancelled = Arc::new(AtomicBool::new(false));
    let cancelled_task = Arc::clone(&cancelled);

    let task = rt.spawn(async move {
        let mut stream = match open_stream_with_retry(&ip_owned, port, || {
            let mut builder = Request::builder().method(Method::GET).uri(uri.clone());
            if let Some(ref range_val) = range_owned {
                builder = builder.header("range", range_val.as_str());
            }
            if let Some(ref auth_val) = auth_owned {
                builder = builder.header("authorization", auth_val.as_str());
            }
            builder
                .body(())
                .map_err(|_| "invalid range download request".to_string())
        })
        .await
        {
            Ok(s) => s,
            Err(e) => {
                let _ = header_tx.send(Err(e));
                return;
            }
        };

        if let Err(e) = stream.finish().await {
            let _ = header_tx.send(Err(ConnectError::Transport(format!(
                "H3 range GET finish failed: {e}"
            ))));
            return;
        }

        let resp = match tokio::time::timeout(STREAM_OPEN_TIMEOUT, stream.recv_response()).await {
            Ok(Ok(r)) => r,
            Ok(Err(e)) => {
                let _ = header_tx.send(Err(ConnectError::Transport(format!(
                    "H3 range GET recv_response failed: {e}"
                ))));
                return;
            }
            Err(_) => {
                let _ = header_tx.send(Err(ConnectError::Transport(
                    "H3 range GET recv_response timed out".to_string(),
                )));
                return;
            }
        };

        let status = i32::from(resp.status().as_u16());
        let content_length = resp
            .headers()
            .get("content-length")
            .and_then(|v| v.to_str().ok())
            .and_then(|s| s.parse::<i64>().ok())
            .unwrap_or(-1);
        let content_range = resp
            .headers()
            .get("content-range")
            .and_then(|v| v.to_str().ok())
            .map(ToOwned::to_owned);
        let accept_ranges = resp
            .headers()
            .get("accept-ranges")
            .and_then(|v| v.to_str().ok())
            .is_some_and(|v| v.eq_ignore_ascii_case("bytes"));

        let _ = header_tx.send(Ok((status, content_length, content_range, accept_ranges)));

        if !(200..300).contains(&status) {
            stream.stop_sending(h3::error::Code::H3_REQUEST_CANCELLED);
            return;
        }

        loop {
            if cancelled_task.load(Ordering::Acquire) {
                stream.stop_sending(h3::error::Code::H3_REQUEST_CANCELLED);
                return;
            }
            match stream.recv_data().await {
                Ok(Some(mut chunk)) => {
                    let bytes = chunk.copy_to_bytes(chunk.remaining());
                    if bytes.is_empty() {
                        continue;
                    }
                    if tx.send(Ok(bytes)).await.is_err() {
                        stream.stop_sending(h3::error::Code::H3_REQUEST_CANCELLED);
                        return;
                    }
                }
                Ok(None) => return,
                Err(e) => {
                    let msg = format!("H3 range recv_data failed: {e}");
                    record_error(msg.clone());
                    let _ = tx.send(Err(msg)).await;
                    return;
                }
            }
        }
    });

    match rt.block_on(header_rx) {
        Ok(Ok((status, content_length, content_range, accept_ranges))) => {
            if !(200..300).contains(&status) {
                task.abort();
                return DownloadOpenMeta {
                    handle: 0,
                    status,
                    content_length,
                    content_range,
                    accept_ranges,
                };
            }
            let id = NEXT_ID.fetch_add(1, Ordering::Relaxed);
            let handle = Arc::new(DownloadHandle {
                status,
                protocol: "h3".to_string(),
                rx: Mutex::new(rx),
                pending: Mutex::new(Bytes::new()),
                cancelled,
                task: Mutex::new(Some(task)),
            });
            registry()
                .lock()
                .expect("registry poisoned")
                .insert(id, TransferHandle::Download(handle));
            DownloadOpenMeta {
                handle: id,
                status,
                content_length,
                content_range,
                accept_ranges,
            }
        }
        Ok(Err(ConnectError::CertPinMismatch)) => {
            record_error("TLS certificate pin mismatch");
            task.abort();
            err_meta(ERR_CERT_PIN_MISMATCH)
        }
        Ok(Err(ConnectError::Transport(msg))) => {
            record_error(msg);
            task.abort();
            err_meta(ERR_TRANSPORT)
        }
        Err(_) => {
            task.abort();
            err_meta(ERR_TRANSPORT)
        }
    }
}

/// Reads up to `out.len()` bytes from an open download handle.
/// Returns `> 0` bytes read, `0` on clean EOF, or `-1` on error/cancellation.
pub fn read_download_chunk(id: u64, out: &mut [u8]) -> i32 {
    let handle = {
        let guard = registry().lock().expect("registry poisoned");
        match guard.get(&id) {
            Some(TransferHandle::Download(h)) => Arc::clone(h),
            _ => return ERR_TRANSPORT,
        }
    };
    if handle.cancelled.load(Ordering::Acquire) {
        return ERR_TRANSPORT;
    }

    // Drain leftover bytes from a previous larger H3 frame first.
    {
        let mut pending = handle.pending.lock().expect("pending mutex poisoned");
        if !pending.is_empty() {
            let n = pending.len().min(out.len());
            out[..n].copy_from_slice(&pending.split_to(n));
            return n as i32;
        }
    }

    let next = {
        let mut rx = handle.rx.lock().expect("rx mutex poisoned");
        shared_runtime().block_on(rx.recv())
    };

    match next {
        Some(Ok(mut bytes)) => {
            let n = bytes.len().min(out.len());
            out[..n].copy_from_slice(&bytes.split_to(n));
            if !bytes.is_empty() {
                *handle.pending.lock().expect("pending mutex poisoned") = bytes;
            }
            n as i32
        }
        Some(Err(msg)) => {
            record_error(msg);
            ERR_TRANSPORT
        }
        None => 0,
    }
}

/// Closes a completed download handle cleanly.
pub fn close_download(id: u64) {
    let removed = {
        let mut guard = registry().lock().expect("registry poisoned");
        guard.remove(&id)
    };
    if let Some(TransferHandle::Download(h)) = removed {
        h.cancelled.store(true, Ordering::Release);
        if let Some(t) = h.task.lock().expect("task mutex poisoned").take() {
            t.abort();
        }
    }
}

/// Cancels an active upload or download handle immediately.
pub fn cancel_transfer(id: u64) {
    let removed = {
        let mut guard = registry().lock().expect("registry poisoned");
        guard.remove(&id)
    };
    match removed {
        Some(TransferHandle::Upload(h)) => {
            h.cancelled.store(true, Ordering::Release);
            let _ = h.tx.lock().expect("tx mutex poisoned").take();
            if let Some(t) = h.task.lock().expect("task mutex poisoned").take() {
                t.abort();
            }
        }
        Some(TransferHandle::Download(h)) => {
            h.cancelled.store(true, Ordering::Release);
            if let Some(t) = h.task.lock().expect("task mutex poisoned").take() {
                t.abort();
            }
        }
        None => {}
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn host_normalization_and_authority_handle_ipv6_brackets() {
        assert_eq!(normalize_host("  [FE80::1] "), "fe80::1");
        assert_eq!(normalize_host("fe80::1"), "fe80::1");
        assert_eq!(normalize_host("192.168.1.50"), "192.168.1.50");
        assert_eq!(format_authority("fe80::1", 48423), "[fe80::1]:48423");
        assert_eq!(format_authority("[fe80::1]", 48423), "[fe80::1]:48423");
        assert_eq!(
            format_authority("192.168.1.50", 48423),
            "192.168.1.50:48423"
        );

        let pin = "a".repeat(64);
        assert!(set_host_pin("[FE80::1]", &pin));
        assert_eq!(get_host_pin("fe80::1").as_deref(), Some(pin.as_str()));
        clear_host_pin("FE80::1");
        assert_eq!(get_host_pin("[fe80::1]"), None);
    }
}
