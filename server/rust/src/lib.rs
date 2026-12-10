pub mod auth;
pub mod mailbox;
pub mod protocol;
pub mod punch;
pub mod relay;
pub mod routes;
pub mod sync_store;

use std::sync::Arc;

use axum::Router;

use crate::auth::{EntitlementResolver, IdTokenVerifier, ServerEntitlementPolicy};
use crate::mailbox::MailboxStore;
use crate::punch::PunchTable;
use crate::relay::RelaySessionRegistry;
use crate::routes::{AppState, build_router};
use crate::sync_store::{RosterPresenceTable, SyncHostStore};

pub fn build_app(verifier: Arc<dyn IdTokenVerifier>) -> Router {
    build_app_with_stores(
        verifier,
        Arc::new(SyncHostStore::new()),
        Arc::new(PunchTable::new()),
        Arc::new(RelaySessionRegistry::new()),
    )
}

pub fn build_app_with_stores(
    verifier: Arc<dyn IdTokenVerifier>,
    sync_store: Arc<SyncHostStore>,
    punch_table: Arc<PunchTable>,
    relay_registry: Arc<RelaySessionRegistry>,
) -> Router {
    build_app_full(
        verifier,
        sync_store,
        Arc::new(RosterPresenceTable::new()),
        punch_table,
        relay_registry,
        Arc::new(MailboxStore::new()),
        Arc::new(ServerEntitlementPolicy::self_hosted_default()),
    )
}

pub fn build_app_full(
    verifier: Arc<dyn IdTokenVerifier>,
    sync_store: Arc<SyncHostStore>,
    roster_table: Arc<RosterPresenceTable>,
    punch_table: Arc<PunchTable>,
    relay_registry: Arc<RelaySessionRegistry>,
    mailbox_store: Arc<MailboxStore>,
    entitlement: Arc<dyn EntitlementResolver>,
) -> Router {
    build_router(AppState {
        verifier,
        sync_store,
        roster_table,
        punch_table,
        relay_registry,
        mailbox_store,
        entitlement,
    })
}
