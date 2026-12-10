//! DeX cloud peer binary (plan 032 + roadmap Wave 2):
//! streaming E2EE relay + NAT-punch rendezvous + HLC sync host + multi-device
//! roster presence + Pro WAN Offline-Queue E2EE Control Mailbox.
//!
//! Environment contract:
//!   DEX_PORT               — listen port (default 8443; falls back to PORT if set; 0 picks ephemeral port)
//!   DEX_HOST               — bind host (default 0.0.0.0)
//!   DEX_DATA_DIR           — persistent directory for metadata-only sync state (optional; memory-only when unset)
//!   DEX_GOOGLE_CLIENT_ID   — OAuth audience for Google ID-token verification (REQUIRED in prod)
//!   DEX_FIXTURE_AUTH       — "1" enables the fixture verifier when DEX_DEV="1" is also set
//!   DEX_DEV                — "1" required alongside DEX_FIXTURE_AUTH="1"
//!   DEX_FIXTURE_TOKENS     — dev-only comma-separated `token=sub` pairs
//!   DEX_REQUIRE_PRO        — "1"/"true" enables Pro tier enforcement on WAN relay/punch/mailbox (default off for self-hosted)
//!   DEX_PRO_TENANTS        — optional comma-separated Pro tenant `googleSub` allowlist
//!   DEX_ENTITLEMENT_SECRET — optional HMAC-SHA256 secret verifying `X-DeX-Entitlement` headers

use std::net::SocketAddr;
use std::process::ExitCode;
use std::sync::Arc;

use dex_server::auth::{
    FixtureIdTokenVerifier, GoogleIdTokenVerifier, IdTokenVerifier, ServerEntitlementPolicy,
    parse_fixture_tokens,
};
use dex_server::build_app_full;
use dex_server::mailbox::MailboxStore;
use dex_server::punch::PunchTable;
use dex_server::relay::RelaySessionRegistry;
use dex_server::sync_store::{RosterPresenceTable, SyncHostStore};

#[tokio::main]
async fn main() -> ExitCode {
    let port: u16 = std::env::var("DEX_PORT")
        .ok()
        .and_then(|v| v.parse().ok())
        .or_else(|| std::env::var("PORT").ok().and_then(|v| v.parse().ok()))
        .unwrap_or(8443);

    let host = std::env::var("DEX_HOST")
        .ok()
        .filter(|h| !h.trim().is_empty())
        .unwrap_or_else(|| "0.0.0.0".to_string());

    let client_id = std::env::var("DEX_GOOGLE_CLIENT_ID").unwrap_or_default();
    let fixture_auth = std::env::var("DEX_FIXTURE_AUTH").unwrap_or_default();
    let dev_flag = std::env::var("DEX_DEV").unwrap_or_default();

    let verifier: Arc<dyn IdTokenVerifier> = if !client_id.trim().is_empty() {
        Arc::new(GoogleIdTokenVerifier::new(client_id.trim().to_string()))
    } else if fixture_auth == "1" && dev_flag == "1" {
        let raw = std::env::var("DEX_FIXTURE_TOKENS").ok();
        Arc::new(FixtureIdTokenVerifier::new(parse_fixture_tokens(
            raw.as_deref(),
        )))
    } else {
        eprintln!(
            "FATAL: DEX_GOOGLE_CLIENT_ID is required (or DEX_FIXTURE_AUTH=1 + DEX_DEV=1 for local runs)"
        );
        return ExitCode::from(2);
    };

    let sync_store = match std::env::var("DEX_DATA_DIR") {
        Ok(dir) if !dir.trim().is_empty() => match SyncHostStore::open(dir.trim()) {
            Ok(store) => {
                eprintln!("INFO: sync store persistence enabled at {}", dir.trim());
                Arc::new(store)
            }
            Err(e) => {
                eprintln!(
                    "FATAL: failed to initialize sync store at '{}': {e}",
                    dir.trim()
                );
                return ExitCode::from(1);
            }
        },
        _ => {
            eprintln!("INFO: DEX_DATA_DIR not set; sync store running in memory-only mode");
            Arc::new(SyncHostStore::new())
        }
    };

    let entitlement = Arc::new(ServerEntitlementPolicy::from_env());
    if entitlement.requires_pro() {
        eprintln!("INFO: Pro entitlement enforcement enabled for WAN relay/punch/mailbox");
    } else {
        eprintln!(
            "INFO: self-hosted entitlement default active (all authenticated tenants allowed)"
        );
    }

    let addr: SocketAddr = match format!("{host}:{port}").parse() {
        Ok(a) => a,
        Err(e) => {
            eprintln!("FATAL: invalid bind address '{host}:{port}': {e}");
            return ExitCode::from(2);
        }
    };

    let listener = match tokio::net::TcpListener::bind(addr).await {
        Ok(l) => l,
        Err(e) => {
            eprintln!("FATAL: failed to bind {addr}: {e}");
            return ExitCode::from(1);
        }
    };
    if let Ok(local_addr) = listener.local_addr() {
        eprintln!("INFO: dex-server listening on {local_addr}");
    }

    let roster_table = Arc::new(RosterPresenceTable::new());
    let punch_table = Arc::new(PunchTable::new());
    let relay_registry = Arc::new(RelaySessionRegistry::new());
    let mailbox_store = Arc::new(MailboxStore::new());

    let reaper_registry = Arc::clone(&relay_registry);
    let reaper_punch = Arc::clone(&punch_table);
    let reaper_roster = Arc::clone(&roster_table);
    let reaper_mailbox = Arc::clone(&mailbox_store);
    let reaper = tokio::spawn(async move {
        let mut interval = tokio::time::interval(std::time::Duration::from_secs(60));
        interval.tick().await;
        loop {
            interval.tick().await;
            reaper_registry.sweep_expired();
            reaper_punch.sweep_expired();
            reaper_roster.sweep_expired();
            reaper_mailbox.sweep_expired();
        }
    });

    let app = build_app_full(
        verifier,
        sync_store,
        roster_table,
        punch_table,
        relay_registry,
        mailbox_store,
        entitlement,
    );
    let serve_result = axum::serve(listener, app)
        .with_graceful_shutdown(shutdown_signal())
        .await;
    reaper.abort();
    if let Err(e) = serve_result {
        eprintln!("FATAL: server error: {e}");
        return ExitCode::from(1);
    }

    ExitCode::SUCCESS
}

async fn shutdown_signal() {
    let ctrl_c = async {
        let _ = tokio::signal::ctrl_c().await;
    };

    #[cfg(unix)]
    let terminate = async {
        if let Ok(mut sig) =
            tokio::signal::unix::signal(tokio::signal::unix::SignalKind::terminate())
        {
            sig.recv().await;
        }
    };

    #[cfg(not(unix))]
    let terminate = std::future::pending::<()>();

    tokio::select! {
        _ = ctrl_c => {}
        _ = terminate => {}
    }
}
