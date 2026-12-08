//! Streaming HTTP/3 (QUIC) client engine for DeX Desktop.
//!
//! Exposes a pull/push handle API that JNI callers drive from Kotlin I/O threads
//! with zero Tokio-to-JVM upcalls, bounded memory (~4 MiB in flight), and instant
//! cancellation.

use std::collections::HashMap;
use std::net::{IpAddr, SocketAddr};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::Duration;

use bytes::{Buf, Bytes};
use http::{Method, Request, Uri};
use tokio::runtime::Runtime;
use tokio::sync::{mpsc, oneshot};

use crate::tls::make_client_config;

const STREAM_CHANNEL_CAPACITY: usize = 16;
const CONNECT_TIMEOUT: Duration = Duration::from_secs(10);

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
    if ip.contains(':') && !ip.starts_with('[') {
        format!("[{ip}]:{port}")
    } else {
        format!("{ip}:{port}")
    }
}

struct PooledH3 {
    conn: quinn::Connection,
    send_req: h3::client::SendRequest<h3_quinn::OpenStreams, Bytes>,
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
    let client_cfg = make_client_config()?;
    let mut endpoint = quinn::Endpoint::client(bind_addr)
        .map_err(|e| format!("QUIC client socket bind failed: {e}"))?;
    endpoint.set_default_client_config(client_cfg);
    *guard = Some(endpoint.clone());
    Ok(endpoint)
}

type PeerKey = (String, u16);
type DialLock = Arc<tokio::sync::Mutex<()>>;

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

/// Returns the number of live (non-closed) pooled HTTP/3 connections.
pub fn pooled_connection_count() -> usize {
    let mut guard = h3_pool().lock().expect("h3 pool poisoned");
    guard.retain(|_, entry| entry.conn.close_reason().is_none());
    guard.len()
}

fn evict_pooled(key: &(String, u16), failed_conn: &quinn::Connection) {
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
) -> Result<
    (
        quinn::Connection,
        h3::client::SendRequest<h3_quinn::OpenStreams, Bytes>,
    ),
    String,
> {
    let addr: SocketAddr = match ip.parse::<IpAddr>() {
        Ok(parsed_ip) => SocketAddr::new(parsed_ip, port),
        Err(_) => {
            let mut addrs = tokio::net::lookup_host((ip, port))
                .await
                .map_err(|e| format!("DNS resolve failed for {ip}:{port}: {e}"))?;
            addrs
                .next()
                .ok_or_else(|| format!("no address resolved for {ip}:{port}"))?
        }
    };

    let endpoint = shared_endpoint(addr.is_ipv6())?;

    let server_name = if ip.parse::<IpAddr>().is_ok() {
        "localhost"
    } else {
        ip
    };

    let connecting = endpoint
        .connect(addr, server_name)
        .map_err(|e| format!("QUIC connect error: {e}"))?;
    let conn = tokio::time::timeout(CONNECT_TIMEOUT, connecting)
        .await
        .map_err(|_| "QUIC connect timed out".to_string())?
        .map_err(|e| format!("QUIC handshake failed: {e}"))?;

    let h3_conn = h3_quinn::Connection::new(conn.clone());
    let (mut driver, send_request) = h3::client::new(h3_conn)
        .await
        .map_err(|e| format!("H3 client handshake failed: {e}"))?;

    let key = (ip.to_string(), port);
    let conn_for_driver = conn.clone();
    tokio::spawn(async move {
        let _ = std::future::poll_fn(|cx| driver.poll_close(cx)).await;
        evict_pooled(&key, &conn_for_driver);
    });

    Ok((conn, send_request))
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
    String,
> {
    let key = (ip.to_string(), port);
    {
        let mut guard = h3_pool().lock().expect("h3 pool poisoned");
        if let Some(entry) = guard.get(&key) {
            if entry.conn.close_reason().is_none() {
                return Ok((entry.conn.clone(), entry.send_req.clone(), true));
            }
            guard.remove(&key);
        }
    }

    // Single-flight dial per (ip, port) so parallel file batches share one QUIC handshake.
    let lock = dial_lock_for(&key);
    let _dial_guard = lock.lock().await;

    {
        let mut guard = h3_pool().lock().expect("h3 pool poisoned");
        if let Some(entry) = guard.get(&key) {
            if entry.conn.close_reason().is_none() {
                return Ok((entry.conn.clone(), entry.send_req.clone(), true));
            }
            guard.remove(&key);
        }
    }

    let (conn, send_req) = dial_h3_fresh(ip, port).await?;
    {
        let mut guard = h3_pool().lock().expect("h3 pool poisoned");
        guard.retain(|_, entry| entry.conn.close_reason().is_none());
        guard.insert(
            key,
            PooledH3 {
                conn: conn.clone(),
                send_req: send_req.clone(),
            },
        );
    }
    Ok((conn, send_req, false))
}

async fn open_stream_with_retry(
    ip: &str,
    port: u16,
    build_req: impl Fn() -> Result<Request<()>, String>,
) -> Result<h3::client::RequestStream<h3_quinn::BidiStream<Bytes>, Bytes>, String> {
    let key = (ip.to_string(), port);
    let (conn, mut send_req, from_pool) = acquire_h3(ip, port).await?;
    let req = build_req()?;
    match send_req.send_request(req).await {
        Ok(stream) => Ok(stream),
        Err(first_err) if from_pool => {
            evict_pooled(&key, &conn);
            let (_fresh_conn, mut fresh_send_req, _) = acquire_h3(ip, port).await?;
            let retry_req = build_req()?;
            fresh_send_req
                .send_request(retry_req)
                .await
                .map_err(|e| format!("H3 send_request failed after reconnect ({first_err}): {e}"))
        }
        Err(e) => {
            evict_pooled(&key, &conn);
            Err(format!("H3 send_request failed: {e}"))
        }
    }
}

/// Opens a streaming HTTP/3 POST upload. Returns handle > 0 on success, 0 on failure.
pub fn open_upload(ip: &str, port: u16, path_and_query: &str, content_length: i64) -> u64 {
    let authority = format_authority(ip, port);
    let uri_str = format!("https://{authority}{path_and_query}");
    let Ok(uri) = uri_str.parse::<Uri>() else {
        return 0;
    };

    let rt = shared_runtime();
    let ip_owned = ip.to_string();
    let (tx, mut rx) = mpsc::channel::<Bytes>(STREAM_CHANNEL_CAPACITY);
    let (res_tx, res_rx) = oneshot::channel::<i32>();
    let (ready_tx, ready_rx) = oneshot::channel::<Result<(), String>>();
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
                let _ = ready_tx.send(Err(e));
                let _ = res_tx.send(-1);
                return;
            }
        };

        let _ = ready_tx.send(Ok(()));

        while let Some(chunk) = rx.recv().await {
            if cancelled_task.load(Ordering::Acquire) {
                stream.stop_sending(h3::error::Code::H3_REQUEST_CANCELLED);
                let _ = res_tx.send(-1);
                return;
            }
            if stream.send_data(chunk).await.is_err() {
                let _ = res_tx.send(-1);
                return;
            }
        }

        if cancelled_task.load(Ordering::Acquire) {
            stream.stop_sending(h3::error::Code::H3_REQUEST_CANCELLED);
            let _ = res_tx.send(-1);
            return;
        }

        if stream.finish().await.is_err() {
            let _ = res_tx.send(-1);
            return;
        }

        let status = match stream.recv_response().await {
            Ok(resp) => {
                let code = i32::from(resp.status().as_u16());
                // Drain any small response body before completing cleanly.
                while let Ok(Some(_)) = stream.recv_data().await {}
                code
            }
            Err(_) => -1,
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
            id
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
            _ => return -1,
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
        return -1;
    };
    shared_runtime().block_on(res_rx).unwrap_or(-1)
}

/// Opens a streaming HTTP/3 GET download. Returns `(handle_id, http_status)` (`(0, -1)` on transport failure).
pub fn open_download(ip: &str, port: u16, path_and_query: &str) -> (u64, i32) {
    let authority = format_authority(ip, port);
    let uri_str = format!("https://{authority}{path_and_query}");
    let Ok(uri) = uri_str.parse::<Uri>() else {
        return (0, -1);
    };

    let rt = shared_runtime();
    let ip_owned = ip.to_string();
    let (tx, rx) = mpsc::channel::<Result<Bytes, String>>(STREAM_CHANNEL_CAPACITY);
    let (header_tx, header_rx) = oneshot::channel::<Result<i32, String>>();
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
            let _ = header_tx.send(Err(format!("H3 GET finish failed: {e}")));
            return;
        }

        let resp = match stream.recv_response().await {
            Ok(r) => r,
            Err(e) => {
                let _ = header_tx.send(Err(format!("H3 GET recv_response failed: {e}")));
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
                    let _ = tx.send(Err(format!("H3 recv_data failed: {e}"))).await;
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
        _ => {
            task.abort();
            (0, -1)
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
            _ => return -1,
        }
    };
    if handle.cancelled.load(Ordering::Acquire) {
        return -1;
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
        Some(Err(_)) => -1,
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
