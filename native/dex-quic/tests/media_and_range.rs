//! End-to-end HTTP/3 QUIC tests for DeX roadmap extensions:
//! - Bearer authentication gate (`401 Unauthorized` on missing/wrong token) on direct
//!   local media and photo thumbnail endpoints
//! - Play on Phone local video HTTP/3 byte-range streaming (`206 Partial Content`,
//!   `Content-Range`, `Accept-Ranges: bytes`, open-ended range, suffix range, `416`)
//! - PC Camera Roll batch photo thumbnail streaming over HTTP/3 + method enforcement
//! - Binary media frame stream codec round-trip

#![cfg(feature = "server")]

use axum::Router;
use axum::http::StatusCode;
use axum::routing::get;
use bytes::Bytes;
use dex_quic::stream_codec::{
    FRAME_FLAG_CONFIG, FRAME_FLAG_KEYFRAME, MediaFrame, MediaFrameStreamDecoder, MediaTrackKind,
    PhotoThumbRecord, PhotoThumbStreamDecoder, ThumbMime, encode_photo_thumb_batch,
};
use dex_quic::{client, server};

const TEST_BEARER: &str = "dex-test-bearer-secret-9f8e7d6c5b4a";

fn generate_self_signed() -> (Vec<Vec<u8>>, Vec<u8>) {
    let cert =
        rcgen::generate_simple_self_signed(vec!["localhost".to_string(), "127.0.0.1".to_string()])
            .expect("self-signed cert builds");
    (
        vec![cert.cert.der().to_vec()],
        cert.key_pair.serialize_der(),
    )
}

fn drain_download(handle: u64) -> Vec<u8> {
    let mut out = Vec::new();
    let mut buf = vec![0u8; 32 * 1024];
    loop {
        let n = client::read_download_chunk(handle, &mut buf);
        assert!(n >= 0, "download read failed with {n}");
        if n == 0 {
            break;
        }
        out.extend_from_slice(&buf[..n as usize]);
    }
    client::close_download(handle);
    out
}

#[test]
fn h3_byte_range_media_streaming_auth_gate_and_photo_thumb_batch_roundtrip() {
    client::clear_all_pins();
    server::clear_media_files();
    let rt = client::shared_runtime();

    let upstream_port = rt.block_on(async move {
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let port = listener.local_addr().unwrap().port();
        let app = Router::new().route("/api/localsend/v2/info", get(|| async { StatusCode::OK }));
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });
        port
    });

    // Create a 300 KiB deterministic local video file on disk.
    let dir = std::env::temp_dir().join(format!("dex-quic-range-test-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let video_path = dir.join("movie.mp4");
    let video_bytes: Vec<u8> = (0..(300 * 1024))
        .map(|i| ((i * 37 + 13) & 0xFF) as u8)
        .collect();
    std::fs::write(&video_path, &video_bytes).unwrap();

    // Weak/short bearer secrets MUST be rejected at registration time.
    assert!(server::register_media_file("tok-movie-1", &video_path, "video/mp4", "short").is_err());
    server::register_media_file("tok-movie-1", &video_path, "video/mp4", TEST_BEARER).unwrap();

    // Register a batch of photo thumbnails for PC Camera Roll streaming.
    let expected_thumbs = vec![
        PhotoThumbRecord {
            media_id: "photo-001".into(),
            width: 320,
            height: 240,
            mime: ThumbMime::Jpeg,
            data: Bytes::from(vec![0xFF, 0xD8, 0x11, 0x22, 0x33, 0xFF, 0xD9]),
        },
        PhotoThumbRecord {
            media_id: "photo-002".into(),
            width: 320,
            height: 240,
            mime: ThumbMime::Webp,
            data: Bytes::from(vec![0x52, 0x49, 0x46, 0x46, 0xAA, 0xBB, 0xCC]),
        },
    ];
    let encoded_batch = Bytes::from(encode_photo_thumb_batch(&expected_thumbs).unwrap());
    assert!(server::register_photo_thumb_batch("batch-1", encoded_batch.clone(), "weak").is_err());
    server::register_photo_thumb_batch("batch-1", encoded_batch, TEST_BEARER).unwrap();

    let (certs, key) = generate_self_signed();
    let (srv_handle, quic_port) = server::start_server(
        "127.0.0.1",
        0,
        certs,
        key,
        format!("http://127.0.0.1:{upstream_port}"),
    )
    .expect("QUIC server starts");

    // 0. Unauthenticated and wrong-bearer requests MUST be rejected with 401 Unauthorized.
    let unauth_media = client::open_download_range(
        "127.0.0.1",
        quic_port,
        "/api/dex/media/stream/tok-movie-1",
        0,
        Some(1023),
    );
    assert_eq!(unauth_media.handle, 0);
    assert_eq!(unauth_media.status, 401);

    let wrong_bearer_media = client::open_download_range_authed(
        "127.0.0.1",
        quic_port,
        "/api/dex/media/stream/tok-movie-1",
        0,
        Some(1023),
        "wrong-bearer-token-0000000000000000",
    );
    assert_eq!(wrong_bearer_media.handle, 0);
    assert_eq!(wrong_bearer_media.status, 401);

    let (unauth_thumb_h, unauth_thumb_st) =
        client::open_download("127.0.0.1", quic_port, "/api/dex/photos/thumbs/batch-1");
    assert_eq!(unauth_thumb_h, 0);
    assert_eq!(unauth_thumb_st, 401);

    // 1. Explicit middle byte-range request with valid Bearer -> 206 Partial Content
    let mid = client::open_download_range_authed(
        "127.0.0.1",
        quic_port,
        "/api/dex/media/stream/tok-movie-1",
        100_000,
        Some(199_999),
        TEST_BEARER,
    );
    assert!(mid.handle > 0);
    assert_eq!(mid.status, 206);
    assert!(mid.accept_ranges);
    assert_eq!(mid.content_length, 100_000);
    assert_eq!(
        mid.content_range.as_deref(),
        Some("bytes 100000-199999/307200")
    );
    let mid_bytes = drain_download(mid.handle);
    assert_eq!(mid_bytes, video_bytes[100_000..=199_999]);

    // 2. Open-ended range request (`bytes=250000-`) -> streams cleanly to EOF
    let tail = client::open_download_range_authed(
        "127.0.0.1",
        quic_port,
        "/api/dex/media/stream/tok-movie-1",
        250_000,
        None,
        TEST_BEARER,
    );
    assert!(tail.handle > 0);
    assert_eq!(tail.status, 206);
    assert_eq!(
        tail.content_range.as_deref(),
        Some("bytes 250000-307199/307200")
    );
    let tail_bytes = drain_download(tail.handle);
    assert_eq!(tail_bytes, video_bytes[250_000..]);

    // 3. Suffix range request (`bytes=-1024`) -> last 1024 bytes
    let suffix = client::open_download_with_options(
        "127.0.0.1",
        quic_port,
        "/api/dex/media/stream/tok-movie-1",
        Some("bytes=-1024"),
        Some(TEST_BEARER),
    );
    assert!(suffix.handle > 0);
    assert_eq!(suffix.status, 206);
    let suffix_bytes = drain_download(suffix.handle);
    assert_eq!(suffix_bytes, video_bytes[video_bytes.len() - 1024..]);

    // 4. Out-of-bounds range -> 416 Range Not Satisfiable
    let oob = client::open_download_range_authed(
        "127.0.0.1",
        quic_port,
        "/api/dex/media/stream/tok-movie-1",
        999_999,
        Some(1_000_500),
        TEST_BEARER,
    );
    assert_eq!(oob.handle, 0);
    assert_eq!(oob.status, 416);
    assert_eq!(oob.content_range.as_deref(), Some("bytes */307200"));

    // 5. Full download without Range header -> 200 OK + Accept-Ranges: bytes
    let full = client::open_download_authed(
        "127.0.0.1",
        quic_port,
        "/api/dex/media/stream/tok-movie-1",
        TEST_BEARER,
    );
    assert!(full.handle > 0);
    assert_eq!(full.status, 200);
    assert!(full.accept_ranges);
    assert_eq!(full.content_length, video_bytes.len() as i64);
    assert_eq!(drain_download(full.handle), video_bytes);

    // 6. Authenticated batch photo thumbnail HTTP/3 stream round-trip
    let thumb_meta = client::open_download_authed(
        "127.0.0.1",
        quic_port,
        "/api/dex/photos/thumbs/batch-1",
        TEST_BEARER,
    );
    assert!(thumb_meta.handle > 0);
    assert_eq!(thumb_meta.status, 200);
    let raw_thumbs = drain_download(thumb_meta.handle);
    let mut thumb_dec = PhotoThumbStreamDecoder::new();
    thumb_dec.push(&raw_thumbs);
    let mut decoded_thumbs = Vec::new();
    while let Some(rec) = thumb_dec.next_record().unwrap() {
        decoded_thumbs.push(rec);
    }
    assert!(thumb_dec.is_finished());
    assert_eq!(decoded_thumbs, expected_thumbs);

    // 7. Encoded and raw traversal paths stay strictly blocked (403)
    for bad_path in [
        "/api/dex/media/stream/../local/settings",
        "/api/dex/media/stream/%2e%2e/local/settings",
        "/api/dex/media/stream/tok%2fsub",
        "/api/dex/media/stream/tok%5csub",
        "/api/dex/photos/thumbs/batch\\evil",
    ] {
        assert!(
            !server::is_allowed_quic_path(bad_path),
            "path should be blocked: {bad_path}"
        );
    }

    server::unregister_media_file("tok-movie-1");
    server::unregister_photo_thumb_batch("batch-1");
    server::stop_server(srv_handle);
    client::clear_all_pins();
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn binary_media_frame_stream_roundtrips_video_and_audio() {
    let frames = vec![
        MediaFrame {
            track: MediaTrackKind::VideoH264,
            flags: FRAME_FLAG_KEYFRAME | FRAME_FLAG_CONFIG,
            seq: 0,
            pts_us: 0,
            payload: Bytes::from_static(&[0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0xE0, 0x1F]),
        },
        MediaFrame {
            track: MediaTrackKind::AudioOpus,
            flags: 0,
            seq: 1,
            pts_us: 20_000,
            payload: Bytes::from_static(&[0xFC, 0x01, 0x02, 0x03, 0x04]),
        },
    ];

    let mut wire = Vec::new();
    for f in &frames {
        wire.extend_from_slice(&f.encode().unwrap());
    }

    let mut dec = MediaFrameStreamDecoder::new();
    let mut parsed = Vec::new();
    for slice in wire.chunks(7) {
        dec.push(slice);
        while let Some(f) = dec.next_frame().unwrap() {
            parsed.push(f);
        }
    }
    assert_eq!(parsed, frames);
}
