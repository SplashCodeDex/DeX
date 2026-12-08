//! Streaming E2EE relay session registry (plan 032).
//!
//! Enforces the bounded-memory law: bytes flow sender -> bounded mpsc channel
//! (64 frames, ~16 MiB at 256 KiB chunks) -> receiver, NEVER staged to disk.
//! Quotas are checked BEFORE the first byte; hard teardown immediately closes
//! both ends and unblocks any suspended sender via a level-triggered watch channel
//! (zero lost-wakeup race).

use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, AtomicI64, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};

use bytes::Bytes;
use tokio::sync::{mpsc, watch};
use uuid::Uuid;

use crate::punch::system_clock_ms;

pub const MAX_CONCURRENT_SESSIONS_PER_TENANT: usize = 2;
pub const MAX_SESSION_BYTES: u64 = 2 * 1024 * 1024 * 1024; // 2 GiB
pub const IDLE_TIMEOUT_MS: i64 = 10 * 60 * 1_000;
pub const SESSION_TTL_MS: i64 = 60 * 60 * 1_000;
pub const FRAME_BUFFER: usize = 64;
/// Matches `RelayRoutes.kt` `256 KiB + 1 KiB` so a single framed E2EE chunk passes intact.
pub const RELAY_CHUNK_SIZE: usize = 256 * 1024 + 1024;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct QuotaExceeded(pub String);

impl std::fmt::Display for QuotaExceeded {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.0)
    }
}

impl std::error::Error for QuotaExceeded {}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SessionLookupError {
    NotFound,
    BadToken,
    Expired,
}

impl SessionLookupError {
    pub fn message(&self) -> &'static str {
        match self {
            Self::NotFound => "unknown relay session",
            Self::BadToken => "bad relay stream token",
            Self::Expired => "relay session expired",
        }
    }
}

pub struct RelaySession {
    pub session_id: String,
    pub tenant: String,
    pub stream_token: String,
    pub created_at: i64,
    bytes_relayed: AtomicU64,
    last_activity_at: AtomicI64,
    closed: AtomicBool,
    close_tx: watch::Sender<bool>,
    tx: Mutex<Option<mpsc::Sender<Bytes>>>,
    rx: Mutex<Option<mpsc::Receiver<Bytes>>>,
}

impl RelaySession {
    pub fn bytes_relayed(&self) -> u64 {
        self.bytes_relayed.load(Ordering::Acquire)
    }

    pub fn is_closed(&self) -> bool {
        self.closed.load(Ordering::Acquire)
    }

    /// Returns a level-triggered shutdown receiver that resolves immediately if the
    /// session is already closed or the moment `hard_close()` runs (no lost wakeups).
    pub fn close_signal(&self) -> watch::Receiver<bool> {
        self.close_tx.subscribe()
    }

    pub fn sender(&self) -> Option<mpsc::Sender<Bytes>> {
        self.tx.lock().expect("tx mutex poisoned").clone()
    }

    pub fn take_receiver(&self) -> Option<mpsc::Receiver<Bytes>> {
        self.rx.lock().expect("rx mutex poisoned").take()
    }

    pub fn complete(&self) {
        // Dropping the registry-held Sender lets the Receiver drain remaining buffered
        // frames and terminate cleanly once active upload pumps finish.
        let _ = self.tx.lock().expect("tx mutex poisoned").take();
    }

    fn hard_close(&self) {
        self.closed.store(true, Ordering::Release);
        let _ = self.tx.lock().expect("tx mutex poisoned").take();
        let _ = self.rx.lock().expect("rx mutex poisoned").take();
        let _ = self.close_tx.send(true);
    }
}

#[derive(Default)]
pub struct RelaySessionRegistry {
    sessions: Mutex<HashMap<String, Arc<RelaySession>>>,
}

impl RelaySessionRegistry {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn open_session(&self, tenant: &str) -> Result<(String, String), QuotaExceeded> {
        let mut guard = self.sessions.lock().expect("relay sessions mutex poisoned");
        Self::sweep_locked(&mut guard);

        let active = guard.values().filter(|s| s.tenant == tenant).count();
        if active >= MAX_CONCURRENT_SESSIONS_PER_TENANT {
            return Err(QuotaExceeded(format!(
                "concurrent relay session cap reached ({MAX_CONCURRENT_SESSIONS_PER_TENANT})"
            )));
        }

        let session_id = Uuid::new_v4().to_string();
        let stream_token = Uuid::new_v4().to_string();
        let now = system_clock_ms();
        let (tx, rx) = mpsc::channel(FRAME_BUFFER);
        let (close_tx, _close_rx) = watch::channel(false);

        let session = Arc::new(RelaySession {
            session_id: session_id.clone(),
            tenant: tenant.to_string(),
            stream_token: stream_token.clone(),
            created_at: now,
            bytes_relayed: AtomicU64::new(0),
            last_activity_at: AtomicI64::new(now),
            closed: AtomicBool::new(false),
            close_tx,
            tx: Mutex::new(Some(tx)),
            rx: Mutex::new(Some(rx)),
        });

        guard.insert(session_id.clone(), session);
        Ok((session_id, stream_token))
    }

    pub fn require_open_session(
        &self,
        session_id: &str,
        stream_token: &str,
    ) -> Result<Arc<RelaySession>, SessionLookupError> {
        let session = {
            let guard = self.sessions.lock().expect("relay sessions mutex poisoned");
            guard.get(session_id).cloned()
        }
        .ok_or(SessionLookupError::NotFound)?;

        if !constant_time_eq(session.stream_token.as_bytes(), stream_token.as_bytes()) {
            return Err(SessionLookupError::BadToken);
        }

        let now = system_clock_ms();
        let last = session.last_activity_at.load(Ordering::Acquire);
        if now - session.created_at > SESSION_TTL_MS || now - last > IDLE_TIMEOUT_MS {
            self.close(session_id);
            return Err(SessionLookupError::Expired);
        }
        Ok(session)
    }

    /// Reclaims idle/expired relay sessions so abandoned transfers cannot pin RAM indefinitely.
    pub fn sweep_expired(&self) {
        let mut guard = self.sessions.lock().expect("relay sessions mutex poisoned");
        Self::sweep_locked(&mut guard);
    }

    pub fn account_bytes(&self, session_id: &str, count: u64) -> bool {
        let session = {
            let guard = self.sessions.lock().expect("relay sessions mutex poisoned");
            guard.get(session_id).cloned()
        };
        let Some(session) = session else {
            return false;
        };
        session
            .last_activity_at
            .store(system_clock_ms(), Ordering::Release);
        let prev = session.bytes_relayed.fetch_add(count, Ordering::AcqRel);
        let total = prev.saturating_add(count);
        if total > MAX_SESSION_BYTES {
            self.close(session_id);
            return false;
        }
        true
    }

    pub fn complete_session(&self, session_id: &str) {
        let session = {
            let guard = self.sessions.lock().expect("relay sessions mutex poisoned");
            guard.get(session_id).cloned()
        };
        if let Some(session) = session {
            session.complete();
        }
    }

    pub fn close(&self, session_id: &str) {
        let removed = {
            let mut guard = self.sessions.lock().expect("relay sessions mutex poisoned");
            guard.remove(session_id)
        };
        if let Some(session) = removed {
            session.hard_close();
        }
    }

    pub fn active_sessions_for(&self, tenant: &str) -> usize {
        let guard = self.sessions.lock().expect("relay sessions mutex poisoned");
        guard.values().filter(|s| s.tenant == tenant).count()
    }

    fn sweep_locked(sessions: &mut HashMap<String, Arc<RelaySession>>) {
        let now = system_clock_ms();
        let mut expired = Vec::new();
        sessions.retain(|_, s| {
            let last = s.last_activity_at.load(Ordering::Acquire);
            let is_expired = now - s.created_at > SESSION_TTL_MS || now - last > IDLE_TIMEOUT_MS;
            if is_expired {
                expired.push(Arc::clone(s));
            }
            !is_expired
        });
        for s in expired {
            s.hard_close();
        }
    }
}

fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let mut diff = 0u8;
    for (&x, &y) in a.iter().zip(b.iter()) {
        diff |= x ^ y;
    }
    diff == 0
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn streamed_chunks_pass_through_bounded_channel_intact() {
        let registry = Arc::new(RelaySessionRegistry::new());
        let (session_id, stream_token) = registry.open_session("tenant-a").unwrap();
        let session = registry
            .require_open_session(&session_id, &stream_token)
            .unwrap();
        let tx = session.sender().unwrap();
        let mut rx = session.take_receiver().unwrap();

        let chunks = vec![
            Bytes::from(
                (0..(256 * 1024))
                    .map(|i| ((i * 31 + 7) & 0xFF) as u8)
                    .collect::<Vec<_>>(),
            ),
            Bytes::from(
                (0..(256 * 1024))
                    .map(|i| ((i * 17 + 3) & 0xFF) as u8)
                    .collect::<Vec<_>>(),
            ),
        ];

        let recv_task = tokio::spawn(async move {
            let mut out = Vec::new();
            while let Some(c) = rx.recv().await {
                out.push(c);
            }
            out
        });

        for chunk in &chunks {
            assert!(registry.account_bytes(&session_id, chunk.len() as u64));
            tx.send(chunk.clone()).await.unwrap();
        }
        drop(tx);
        registry.complete_session(&session_id);

        let received = recv_task.await.unwrap();
        assert_eq!(received, chunks);
        registry.close(&session_id);
        assert_eq!(registry.active_sessions_for("tenant-a"), 0);
    }

    #[tokio::test]
    async fn session_close_immediately_unblocks_suspended_sender_even_without_prior_waiter() {
        let registry = Arc::new(RelaySessionRegistry::new());
        let (session_id, stream_token) = registry.open_session("tenant-unblock").unwrap();
        let session = registry
            .require_open_session(&session_id, &stream_token)
            .unwrap();
        let tx = session.sender().unwrap();
        let mut close_rx = session.close_signal();
        // Hold rx so channel doesn't close merely from rx drop — proves watch signal works alone.
        let _rx = session.take_receiver().unwrap();

        // Fill all 64 slots so the next send suspends.
        for _ in 0..FRAME_BUFFER {
            tx.send(Bytes::from_static(b"x")).await.unwrap();
        }

        // Close BEFORE awaiting close_rx — level-triggered watch MUST still fire immediately!
        registry.close(&session_id);

        let unblocked = tokio::select! {
            res = tx.send(Bytes::from_static(b"y")) => res.is_err(),
            _ = close_rx.wait_for(|&closed| closed) => true,
        };
        assert!(unblocked);
        assert_eq!(registry.active_sessions_for("tenant-unblock"), 0);
        assert!(session.is_closed());
    }

    #[test]
    fn quota_enforced_before_first_byte_and_released_on_close() {
        let registry = RelaySessionRegistry::new();
        let (s1, tok1) = registry.open_session("t1").unwrap();
        let (_s2, _) = registry.open_session("t1").unwrap();
        assert!(registry.open_session("t1").is_err());

        assert_eq!(
            registry.require_open_session(&s1, "wrong-token").err(),
            Some(SessionLookupError::BadToken)
        );
        registry.close(&s1);
        assert_eq!(registry.active_sessions_for("t1"), 1);
        assert_eq!(
            registry.require_open_session(&s1, &tok1).err(),
            Some(SessionLookupError::NotFound)
        );
        assert!(registry.open_session("t1").is_ok());
    }
}
