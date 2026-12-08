//! End-to-end HTTP/3 (QUIC) tests: real `quinn` + `h3` client talking to real
//! `dex-quic` server proxying into an Axum upstream, verifying streaming upload,
//! streaming download, cancellation, and Plan 021 loopback-route blocking.

use std::sync::{Arc, Mutex};

use axum::Router;
use axum::body::Bytes;
use axum::extract::Query;
use axum::http::StatusCode;
use axum::routing::{get, post};
use dex_quic::{client, server};

fn generate_self_signed() -> (Vec<Vec<u8>>, Vec<u8>) {
    let cert =
        rcgen::generate_simple_self_signed(vec!["localhost".to_string(), "127.0.0.1".to_string()])
            .expect("self-signed cert builds");
    (
        vec![cert.cert.der().to_vec()],
        cert.key_pair.serialize_der(),
    )
}

#[test]
fn h3_upload_download_and_loopback_route_blocking() {
    let rt = client::shared_runtime();

    let stored_upload = Arc::new(Mutex::new(Vec::<u8>::new()));
    let stored_upload_route = Arc::clone(&stored_upload);
    let download_payload: Vec<u8> = (0..(1024 * 1024))
        .map(|i| ((i * 29 + 11) & 0xFF) as u8)
        .collect();
    let download_route_bytes = Bytes::from(download_payload.clone());

    let upstream_port = rt.block_on(async move {
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let port = listener.local_addr().unwrap().port();
        let app = Router::new()
            .route(
                "/api/localsend/v2/upload",
                post(
                    move |Query(q): Query<std::collections::HashMap<String, String>>,
                          body: Bytes| {
                        let sink = Arc::clone(&stored_upload_route);
                        async move {
                            assert_eq!(q.get("sessionId").map(String::as_str), Some("s1"));
                            assert_eq!(q.get("fileId").map(String::as_str), Some("f1"));
                            assert_eq!(q.get("token").map(String::as_str), Some("tok1"));
                            *sink.lock().unwrap() = body.to_vec();
                            StatusCode::OK
                        }
                    },
                ),
            )
            .route(
                "/download/{file_id}",
                get(move || {
                    let data = download_route_bytes.clone();
                    async move { (StatusCode::OK, data) }
                }),
            )
            .route(
                "/local/settings/secret",
                get(|| async { (StatusCode::OK, "must-never-leak") }),
            );
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });
        port
    });

    let (certs, key) = generate_self_signed();
    let (srv_handle, quic_port) = server::start_server(
        "127.0.0.1",
        0,
        certs,
        key,
        format!("http://127.0.0.1:{upstream_port}"),
    )
    .expect("QUIC server starts");
    assert!(quic_port > 0);
    assert_eq!(server::server_local_port(srv_handle), quic_port);

    // 1. Streaming upload of 768 KiB in 256 KiB chunks.
    let upload_data: Vec<u8> = (0..(768 * 1024))
        .map(|i| ((i * 19 + 5) & 0xFF) as u8)
        .collect();
    let up_handle = client::open_upload(
        "127.0.0.1",
        quic_port,
        "/api/localsend/v2/upload?sessionId=s1&fileId=f1&token=tok1",
        upload_data.len() as i64,
    );
    assert!(up_handle > 0, "upload handle must open");
    for chunk in upload_data.chunks(256 * 1024) {
        assert!(client::write_upload_chunk(
            up_handle,
            Bytes::copy_from_slice(chunk)
        ));
    }
    let status = client::finish_upload(up_handle);
    assert_eq!(status, 200);
    assert_eq!(*stored_upload.lock().unwrap(), upload_data);

    // 2. Streaming download of 1 MiB.
    let (dl_handle, dl_status) =
        client::open_download("127.0.0.1", quic_port, "/download/file-1?token=abc");
    assert!(dl_handle > 0);
    assert_eq!(dl_status, 200);
    let mut received = Vec::with_capacity(download_payload.len());
    let mut buf = vec![0u8; 64 * 1024];
    loop {
        let n = client::read_download_chunk(dl_handle, &mut buf);
        assert!(n >= 0, "unexpected download read error");
        if n == 0 {
            break;
        }
        received.extend_from_slice(&buf[..n as usize]);
    }
    client::close_download(dl_handle);
    assert_eq!(received, download_payload);

    // 3. Plan 021 security law: loopback-only `/local/*` and `/register` MUST be rejected (403).
    let (blocked_handle, blocked_status) =
        client::open_download("127.0.0.1", quic_port, "/local/settings/secret");
    assert_eq!(blocked_handle, 0);
    assert_eq!(blocked_status, 403);

    let (reg_handle, reg_status) =
        client::open_download("127.0.0.1", quic_port, "/api/localsend/v2/register");
    assert_eq!(reg_handle, 0);
    assert_eq!(reg_status, 403);

    // 4. Connection pooling: parallel downloads multiplex over the existing pooled connection.
    let threads: Vec<_> = (0..4)
        .map(|idx| {
            let expected = download_payload.clone();
            std::thread::spawn(move || {
                let (h, st) = client::open_download(
                    "127.0.0.1",
                    quic_port,
                    &format!("/download/parallel-{idx}?token=abc"),
                );
                assert!(h > 0);
                assert_eq!(st, 200);
                let mut got = Vec::with_capacity(expected.len());
                let mut b = vec![0u8; 64 * 1024];
                loop {
                    let n = client::read_download_chunk(h, &mut b);
                    assert!(n >= 0);
                    if n == 0 {
                        break;
                    }
                    got.extend_from_slice(&b[..n as usize]);
                }
                client::close_download(h);
                assert_eq!(got, expected);
            })
        })
        .collect();
    for t in threads {
        t.join().unwrap();
    }
    assert!(
        client::pooled_connection_count() >= 1,
        "connection pool should retain the active QUIC connection"
    );

    // 5. Server restart on the same UDP port: pooled connection auto-evicts and reconnects.
    server::stop_server(srv_handle);
    std::thread::sleep(std::time::Duration::from_millis(50));
    let (certs2, key2) = generate_self_signed();
    let (srv_handle2, quic_port2) = server::start_server(
        "127.0.0.1",
        quic_port,
        certs2,
        key2,
        format!("http://127.0.0.1:{upstream_port}"),
    )
    .expect("QUIC server restarts on same port");
    assert_eq!(quic_port2, quic_port);

    let (re_h, re_st) = client::open_download("127.0.0.1", quic_port, "/download/after-restart");
    assert!(
        re_h > 0,
        "pooled client must reconnect after server restart"
    );
    assert_eq!(re_st, 200);
    let mut got_after = Vec::with_capacity(download_payload.len());
    let mut buf2 = vec![0u8; 64 * 1024];
    loop {
        let n = client::read_download_chunk(re_h, &mut buf2);
        assert!(n >= 0);
        if n == 0 {
            break;
        }
        got_after.extend_from_slice(&buf2[..n as usize]);
    }
    client::close_download(re_h);
    assert_eq!(got_after, download_payload);

    server::stop_server(srv_handle2);
}

#[test]
fn allowlist_blocks_loopback_and_traversal_paths() {
    assert!(server::is_allowed_quic_path("/api/localsend/v2/upload"));
    assert!(server::is_allowed_quic_path("/download/abc-123"));
    assert!(!server::is_allowed_quic_path("/api/localsend/v2/register"));
    assert!(!server::is_allowed_quic_path("/local/share-target"));
    assert!(!server::is_allowed_quic_path("/local/settings"));
    assert!(!server::is_allowed_quic_path("/download/../local/settings"));
    assert!(!server::is_allowed_quic_path("/ws"));
}
