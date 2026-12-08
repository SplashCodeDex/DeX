//! Shared transport and launcher helpers for `DeXShareTarget`.
//!
//! Kept platform-independent so unit tests verify the HTTP loopback contract and
//! fallback launcher selection on Linux, macOS, and Windows alike.

use std::io::{self, Read, Write};
use std::net::{SocketAddr, TcpStream};
use std::path::{Path, PathBuf};
use std::time::Duration;

use serde::Serialize;

pub const LOOPBACK_HOST: &str = "127.0.0.1";
pub const LOOPBACK_PORT: u16 = 28425;
pub const SHARE_TARGET_PATH: &str = "/local/share-target";

#[derive(Debug, Serialize)]
pub struct ShareTargetPayload<'a> {
    pub files: &'a [String],
}

/// Serializes `{"files":[...]}` matching `ShareRoutes.kt`'s `ShareTargetPayload`.
pub fn encode_payload(files: &[String]) -> Result<String, serde_json::Error> {
    serde_json::to_string(&ShareTargetPayload { files })
}

/// Sends `POST /local/share-target` over HTTP/1.1 to `127.0.0.1:<port>` with zero
/// external HTTP/TLS dependencies so the MSIX shim stays sub-megabyte and instant.
pub fn post_share_target(addr: SocketAddr, files: &[String]) -> io::Result<u16> {
    let body = encode_payload(files)
        .map_err(|e| io::Error::new(io::ErrorKind::InvalidData, e.to_string()))?;

    let mut stream = TcpStream::connect_timeout(&addr, Duration::from_secs(5))?;
    stream.set_read_timeout(Some(Duration::from_secs(5)))?;
    stream.set_write_timeout(Some(Duration::from_secs(5)))?;

    let request = format!(
        "POST {SHARE_TARGET_PATH} HTTP/1.1\r\n\
         Host: {addr}\r\n\
         Content-Type: application/json; charset=utf-8\r\n\
         Content-Length: {}\r\n\
         Connection: close\r\n\
         \r\n\
         {body}",
        body.len()
    );
    stream.write_all(request.as_bytes())?;
    stream.flush()?;

    let mut response = Vec::with_capacity(256);
    let _ = stream.read_to_end(&mut response);
    parse_http_status(&response)
        .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidData, "invalid HTTP response"))
}

fn parse_http_status(raw: &[u8]) -> Option<u16> {
    let text = std::str::from_utf8(raw).ok()?;
    let status_line = text.lines().next()?;
    let code = status_line.split_whitespace().nth(1)?;
    code.parse::<u16>().ok()
}

/// Sends `POST /local/share-target` with cold-start retry support: if the first attempt fails
/// (for example DeX Desktop is not running yet), invokes `on_not_running` once and retries up
/// to `max_retries` times waiting `retry_delay` between attempts.
pub fn post_share_target_with_retry<F>(
    addr: SocketAddr,
    files: &[String],
    max_retries: usize,
    retry_delay: Duration,
    mut on_not_running: F,
) -> io::Result<u16>
where
    F: FnMut(),
{
    match post_share_target(addr, files) {
        Ok(status) => return Ok(status),
        Err(first_err) if max_retries == 0 => return Err(first_err),
        Err(_) => {}
    }

    on_not_running();

    let mut last_err = io::Error::new(io::ErrorKind::ConnectionRefused, "desktop not ready");
    for _ in 0..max_retries {
        std::thread::sleep(retry_delay);
        match post_share_target(addr, files) {
            Ok(status) => return Ok(status),
            Err(e) => last_err = e,
        }
    }
    Err(last_err)
}

/// Returns a writable log file path outside read-only MSIX package install directories.
pub fn writable_log_path() -> PathBuf {
    if let Ok(local_app_data) = std::env::var("LOCALAPPDATA")
        && !local_app_data.trim().is_empty()
    {
        return PathBuf::from(local_app_data)
            .join("DeX")
            .join("share-target.log");
    }
    std::env::temp_dir().join("dex-share-target.log")
}

/// Resolves the desktop app entry point when `DeXShareTarget.exe` is invoked directly
/// outside a Windows Share Target activation: prefers packaged sibling `DeX.exe`,
/// falling back to `../../../../gradlew.bat` for local dev trees.
pub fn resolve_fallback_launch(exe_dir: &Path) -> Option<(PathBuf, Vec<&'static str>)> {
    let packaged = exe_dir.join("DeX.exe");
    if packaged.is_file() {
        return Some((packaged, Vec::new()));
    }
    let dev_gradle = exe_dir
        .join("..")
        .join("..")
        .join("..")
        .join("..")
        .join("gradlew.bat");
    if dev_gradle.is_file() {
        return Some((dev_gradle, vec!["run"]));
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::net::TcpListener;
    use std::sync::Arc;
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::thread;

    #[test]
    fn payload_matches_share_routes_contract() {
        let files = vec![
            r"C:\Users\Alice\Photo 1.png".to_string(),
            r"C:\Users\Alice\Report.pdf".to_string(),
        ];
        let encoded = encode_payload(&files).unwrap();
        let parsed: serde_json::Value = serde_json::from_str(&encoded).unwrap();
        assert_eq!(parsed["files"][0], r"C:\Users\Alice\Photo 1.png");
        assert_eq!(parsed["files"][1], r"C:\Users\Alice\Report.pdf");
    }

    #[test]
    fn post_share_target_delivers_valid_http_request() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = listener.local_addr().unwrap();

        let srv = thread::spawn(move || {
            let (mut conn, _) = listener.accept().unwrap();
            let mut buf = vec![0u8; 4096];
            let n = conn.read(&mut buf).unwrap();
            let req = String::from_utf8_lossy(&buf[..n]).to_string();
            conn.write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok")
                .unwrap();
            req
        });

        let files = vec!["/tmp/a.txt".to_string()];
        let status = post_share_target(addr, &files).unwrap();
        assert_eq!(status, 200);

        let raw_req = srv.join().unwrap();
        assert!(raw_req.starts_with("POST /local/share-target HTTP/1.1\r\n"));
        assert!(raw_req.contains(r#"{"files":["/tmp/a.txt"]}"#));
    }

    #[test]
    fn cold_start_retry_launches_desktop_and_delivers_once_ready() {
        // Reserve an ephemeral port, release it, then bind it inside on_not_running callback.
        let probe = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = probe.local_addr().unwrap();
        drop(probe);

        let launched = Arc::new(AtomicUsize::new(0));
        let launched_cb = Arc::clone(&launched);
        let server_slot: Arc<std::sync::Mutex<Option<thread::JoinHandle<()>>>> =
            Arc::new(std::sync::Mutex::new(None));
        let server_cb = Arc::clone(&server_slot);

        let files = vec!["/tmp/cold.txt".to_string()];
        let status =
            post_share_target_with_retry(addr, &files, 15, Duration::from_millis(20), move || {
                launched_cb.fetch_add(1, Ordering::SeqCst);
                let handle = thread::spawn(move || {
                    thread::sleep(Duration::from_millis(45));
                    if let Ok(listener) = TcpListener::bind(addr)
                        && let Ok((mut conn, _)) = listener.accept()
                    {
                        let mut buf = vec![0u8; 4096];
                        let _ = conn.read(&mut buf);
                        let _ = conn.write_all(
                            b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok",
                        );
                    }
                });
                *server_cb.lock().unwrap() = Some(handle);
            })
            .unwrap();

        assert_eq!(status, 200);
        assert_eq!(launched.load(Ordering::SeqCst), 1);
        if let Some(h) = server_slot.lock().unwrap().take() {
            h.join().unwrap();
        }
    }

    #[test]
    fn fallback_prefers_packaged_dex_exe() {
        let dir = std::env::temp_dir().join(format!("dex-share-test-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        std::fs::write(dir.join("DeX.exe"), b"").unwrap();

        let resolved = resolve_fallback_launch(&dir).unwrap();
        assert_eq!(resolved.0, dir.join("DeX.exe"));
        assert!(resolved.1.is_empty());

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn writable_log_path_has_filename() {
        let p = writable_log_path();
        assert_eq!(
            p.file_name().and_then(|n| n.to_str()),
            Some(
                if std::env::var("LOCALAPPDATA").is_ok_and(|v| !v.trim().is_empty()) {
                    "share-target.log"
                } else {
                    "dex-share-target.log"
                }
            )
        );
    }
}
