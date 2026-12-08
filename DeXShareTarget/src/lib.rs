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
}
