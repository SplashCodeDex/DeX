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
use std::net::SocketAddr;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock, Weak};

use bytes::{Buf, Bytes};
use http::{Response, StatusCode};
use tokio::sync::mpsc;
use tokio_stream::wrappers::ReceiverStream;

use crate::client::shared_runtime;
use crate::tls::make_server_config;

const PROXY_CHANNEL_CAPACITY: usize = 16;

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

/// Strict LAN data-plane route allowlist so loopback-only `/local/*` and settings
/// routes on `127.0.0.1:28425` can never be exposed over UDP QUIC.
pub fn is_allowed_quic_path(path: &str) -> bool {
    if path.contains("..") {
        return false;
    }
    matches!(
        path,
        "/api/localsend/v2/upload"
            | "/api/localsend/v2/prepare-upload"
            | "/api/localsend/v2/cancel"
            | "/api/localsend/v2/download"
            | "/api/localsend/v2/info"
    ) || path.starts_with("/download/")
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
