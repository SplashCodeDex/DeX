pub mod auth;
pub mod protocol;
pub mod punch;
pub mod relay;
pub mod routes;
pub mod sync_store;

use std::sync::Arc;

use axum::Router;

use crate::auth::IdTokenVerifier;
use crate::punch::PunchTable;
use crate::relay::RelaySessionRegistry;
use crate::routes::{AppState, build_router};
use crate::sync_store::SyncHostStore;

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
    build_router(AppState {
        verifier,
        sync_store,
        punch_table,
        relay_registry,
    })
}
