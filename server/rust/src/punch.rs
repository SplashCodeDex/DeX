//! NAT-punch rendezvous table for WAN peers (plan 032).
//!
//! Mirrors `server/src/main/kotlin/com/dexstudios/dex/server/routes/PunchRoutes.kt`:
//! account-isolated endpoints, 5-minute TTL, per-tenant cap (64), global cap
//! (10,000), throttled 1s sweeps, read-time TTL eviction, and forced reclaim
//! before returning 429.

use std::collections::HashMap;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};

pub const PUNCH_TTL_MS: i64 = 5 * 60 * 1_000;
pub const MAX_PUNCH_ENTRIES: usize = 64;
pub const MAX_PUNCH_TABLE_TOTAL: usize = 10_000;
pub const DEFAULT_SWEEP_INTERVAL_MS: i64 = 1_000;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PunchEntry {
    pub tenant: String,
    pub ip: String,
    pub port: u16,
    pub registered_at: i64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PunchRegisterOutcome {
    Ok,
    TenantCapReached,
    TableFull,
}

#[derive(Default)]
struct PunchState {
    entries: HashMap<String, PunchEntry>,
    tenant_counts: HashMap<String, usize>,
}

pub type ClockFn = Arc<dyn Fn() -> i64 + Send + Sync>;

pub fn system_clock_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

pub struct PunchTable {
    max_entries_per_tenant: usize,
    max_table_total: usize,
    ttl_ms: i64,
    sweep_interval_ms: i64,
    clock: ClockFn,
    last_sweep_ms: AtomicI64,
    state: Mutex<PunchState>,
}

impl Default for PunchTable {
    fn default() -> Self {
        Self::new()
    }
}

impl PunchTable {
    pub fn new() -> Self {
        Self::with_config(
            MAX_PUNCH_ENTRIES,
            MAX_PUNCH_TABLE_TOTAL,
            PUNCH_TTL_MS,
            DEFAULT_SWEEP_INTERVAL_MS,
            Arc::new(system_clock_ms),
        )
    }

    pub fn with_config(
        max_entries_per_tenant: usize,
        max_table_total: usize,
        ttl_ms: i64,
        sweep_interval_ms: i64,
        clock: ClockFn,
    ) -> Self {
        Self {
            max_entries_per_tenant,
            max_table_total,
            ttl_ms,
            sweep_interval_ms,
            clock,
            last_sweep_ms: AtomicI64::new(0),
            state: Mutex::new(PunchState::default()),
        }
    }

    fn is_stale(&self, entry: &PunchEntry, now: i64) -> bool {
        now - entry.registered_at > self.ttl_ms
    }

    fn maybe_sweep(&self, now: i64) {
        let prev = self.last_sweep_ms.load(Ordering::Relaxed);
        if now - prev >= self.sweep_interval_ms
            && self
                .last_sweep_ms
                .compare_exchange(prev, now, Ordering::AcqRel, Ordering::Relaxed)
                .is_ok()
        {
            let mut guard = self.state.lock().expect("punch mutex poisoned");
            self.sweep_locked(&mut guard, now);
        }
    }

    fn sweep_locked(&self, state: &mut PunchState, now: i64) {
        self.last_sweep_ms.store(now, Ordering::Release);
        let ttl_ms = self.ttl_ms;
        let mut stale_tenants = Vec::new();
        state.entries.retain(|_, entry| {
            let stale = now - entry.registered_at > ttl_ms;
            if stale {
                stale_tenants.push(entry.tenant.clone());
            }
            !stale
        });
        for tenant in stale_tenants {
            Self::decrement_tenant_locked(&mut state.tenant_counts, &tenant);
        }
    }

    fn increment_tenant_locked(counts: &mut HashMap<String, usize>, tenant: &str) {
        *counts.entry(tenant.to_string()).or_insert(0) += 1;
    }

    fn decrement_tenant_locked(counts: &mut HashMap<String, usize>, tenant: &str) {
        if let Some(count) = counts.get_mut(tenant) {
            if *count <= 1 {
                counts.remove(tenant);
            } else {
                *count -= 1;
            }
        }
    }

    pub fn register(
        &self,
        tenant: &str,
        fingerprint: &str,
        ip: &str,
        port: u16,
    ) -> PunchRegisterOutcome {
        let now = (self.clock)();
        self.maybe_sweep(now);
        let mut guard = self.state.lock().expect("punch mutex poisoned");

        let mut existing = guard.entries.get(fingerprint).cloned();
        if let Some(ref e) = existing
            && self.is_stale(e, now)
        {
            guard.entries.remove(fingerprint);
            Self::decrement_tenant_locked(&mut guard.tenant_counts, &e.tenant);
            existing = None;
        }

        let is_refresh = existing.as_ref().is_some_and(|e| e.tenant == tenant);
        let tenant_count = guard.tenant_counts.get(tenant).copied().unwrap_or(0);
        if !is_refresh
            && (tenant_count >= self.max_entries_per_tenant
                || guard.entries.len() >= self.max_table_total)
        {
            self.sweep_locked(&mut guard, now);
            existing = guard.entries.get(fingerprint).cloned();
            let refresh_after_sweep = existing.as_ref().is_some_and(|e| e.tenant == tenant);
            let tenant_count = guard.tenant_counts.get(tenant).copied().unwrap_or(0);
            if !refresh_after_sweep && tenant_count >= self.max_entries_per_tenant {
                return PunchRegisterOutcome::TenantCapReached;
            }
            if !refresh_after_sweep && guard.entries.len() >= self.max_table_total {
                return PunchRegisterOutcome::TableFull;
            }
        }

        match existing {
            None => Self::increment_tenant_locked(&mut guard.tenant_counts, tenant),
            Some(ref e) if e.tenant != tenant => {
                Self::decrement_tenant_locked(&mut guard.tenant_counts, &e.tenant);
                Self::increment_tenant_locked(&mut guard.tenant_counts, tenant);
            }
            Some(_) => {}
        }

        guard.entries.insert(
            fingerprint.to_string(),
            PunchEntry {
                tenant: tenant.to_string(),
                ip: ip.to_string(),
                port,
                registered_at: now,
            },
        );
        PunchRegisterOutcome::Ok
    }

    pub fn resolve(&self, tenant: &str, fingerprint: &str) -> Option<PunchEntry> {
        let now = (self.clock)();
        self.maybe_sweep(now);
        let mut guard = self.state.lock().expect("punch mutex poisoned");
        let entry = guard.entries.get(fingerprint)?.clone();
        if self.is_stale(&entry, now) {
            guard.entries.remove(fingerprint);
            Self::decrement_tenant_locked(&mut guard.tenant_counts, &entry.tenant);
            return None;
        }
        if entry.tenant != tenant {
            return None;
        }
        Some(entry)
    }

    pub fn size(&self) -> usize {
        self.state
            .lock()
            .expect("punch mutex poisoned")
            .entries
            .len()
    }

    pub fn tenant_count(&self, tenant: &str) -> usize {
        self.state
            .lock()
            .expect("punch mutex poisoned")
            .tenant_counts
            .get(tenant)
            .copied()
            .unwrap_or(0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn enforces_read_time_ttl_expiration_between_sweeps() {
        let now = Arc::new(AtomicI64::new(1_000));
        let clk = Arc::clone(&now);
        let table = PunchTable::with_config(
            3,
            10,
            5_000,
            60_000,
            Arc::new(move || clk.load(Ordering::Relaxed)),
        );

        assert_eq!(
            table.register("sub-a", "fp-1", "10.0.0.1", 1001),
            PunchRegisterOutcome::Ok
        );
        assert_eq!(table.size(), 1);
        assert_eq!(table.tenant_count("sub-a"), 1);
        assert!(table.resolve("sub-a", "fp-1").is_some());

        now.fetch_add(5_001, Ordering::Relaxed);
        assert!(table.resolve("sub-a", "fp-1").is_none());
        assert_eq!(table.size(), 0);
        assert_eq!(table.tenant_count("sub-a"), 0);
    }

    #[test]
    fn per_tenant_cap_rejects_fourth_allows_refresh_and_reclaims_expired() {
        let now = Arc::new(AtomicI64::new(1_000));
        let clk = Arc::clone(&now);
        let table = PunchTable::with_config(
            3,
            10,
            5_000,
            60_000,
            Arc::new(move || clk.load(Ordering::Relaxed)),
        );

        for i in 0..3u16 {
            assert_eq!(
                table.register(
                    "sub-a",
                    &format!("fp-{i}"),
                    &format!("10.0.0.{i}"),
                    2000 + i
                ),
                PunchRegisterOutcome::Ok
            );
        }
        assert_eq!(
            table.register("sub-a", "fp-3", "10.0.0.3", 2003),
            PunchRegisterOutcome::TenantCapReached
        );
        assert_eq!(
            table.register("sub-a", "fp-1", "10.0.0.99", 2999),
            PunchRegisterOutcome::Ok
        );
        assert_eq!(
            table.resolve("sub-a", "fp-1").map(|e| e.ip),
            Some("10.0.0.99".to_string())
        );

        now.fetch_add(5_001, Ordering::Relaxed);
        assert_eq!(
            table.register("sub-a", "fp-3", "10.0.0.3", 2003),
            PunchRegisterOutcome::Ok
        );
        assert_eq!(table.tenant_count("sub-a"), 1);
    }

    #[test]
    fn global_cap_rejects_new_tenants_allows_existing_refresh_and_frees_after_ttl() {
        let now = Arc::new(AtomicI64::new(1_000));
        let clk = Arc::clone(&now);
        let table = PunchTable::with_config(
            3,
            4,
            5_000,
            60_000,
            Arc::new(move || clk.load(Ordering::Relaxed)),
        );

        assert_eq!(
            table.register("sub-a", "fp-a1", "1.1.1.1", 1),
            PunchRegisterOutcome::Ok
        );
        assert_eq!(
            table.register("sub-a", "fp-a2", "1.1.1.2", 2),
            PunchRegisterOutcome::Ok
        );
        assert_eq!(
            table.register("sub-b", "fp-b1", "2.2.2.1", 3),
            PunchRegisterOutcome::Ok
        );
        assert_eq!(
            table.register("sub-b", "fp-b2", "2.2.2.2", 4),
            PunchRegisterOutcome::Ok
        );

        assert_eq!(
            table.register("sub-c", "fp-c1", "3.3.3.1", 5),
            PunchRegisterOutcome::TableFull
        );
        assert_eq!(
            table.register("sub-a", "fp-a1", "1.1.1.9", 9),
            PunchRegisterOutcome::Ok
        );

        now.fetch_add(5_001, Ordering::Relaxed);
        assert_eq!(
            table.register("sub-c", "fp-c1", "3.3.3.1", 5),
            PunchRegisterOutcome::Ok
        );
        assert_eq!(table.size(), 1);
    }
}
