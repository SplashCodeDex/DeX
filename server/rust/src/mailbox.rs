//! Pro WAN Offline-Queue E2EE Control Mailbox (memory-only, never disk).
//!
//! Bridges brief WAN disconnects for small, latency-sensitive control items
//! (E2EE clipboard pushes, Handoff links, notification/wake hints) without ever
//! touching persistent storage or inspecting plaintext.
//!
//! Security & resource invariants:
//! - Opaque E2EE ciphertext bytes ONLY (hard cap: 256 KiB per item).
//! - Hard TTL <= 24 hours (`mailbox_limits::MAX_MAILBOX_TTL_MS`), enforced at
//!   read time (`drain`/`delete`), write time (`enqueue`), and periodic sweep.
//! - Strict tenant (`googleSub`) AND recipient fingerprint isolation.
//! - Strict FIFO ordering per `(tenant, recipientFingerprint)`.
//! - Hard per-recipient, per-tenant (items + bytes), and global (items + bytes)
//!   memory caps with forced expired-item reclamation before returning 429.

use std::collections::{HashMap, VecDeque};
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex};

use bytes::Bytes;
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::protocol::mailbox_limits;
use crate::punch::{ClockFn, DEFAULT_SWEEP_INTERVAL_MS, system_clock_ms};

pub const MAX_ITEM_ID_LENGTH: usize = 128;
pub const MAX_FINGERPRINT_LENGTH: usize = 256;
pub const MAX_NONCE_BYTES: usize = 64;

#[derive(Clone)]
pub struct MailboxConfig {
    pub max_ciphertext_bytes: usize,
    pub max_ttl_ms: i64,
    pub max_items_per_recipient: usize,
    pub max_items_per_tenant: usize,
    pub max_bytes_per_tenant: usize,
    pub max_items_global: usize,
    pub max_bytes_global: usize,
    pub sweep_interval_ms: i64,
    pub clock: ClockFn,
}

impl Default for MailboxConfig {
    fn default() -> Self {
        Self {
            max_ciphertext_bytes: mailbox_limits::MAX_MAILBOX_CIPHERTEXT_BYTES,
            max_ttl_ms: mailbox_limits::MAX_MAILBOX_TTL_MS,
            max_items_per_recipient: mailbox_limits::MAX_MAILBOX_ITEMS_PER_RECIPIENT,
            max_items_per_tenant: mailbox_limits::MAX_MAILBOX_ITEMS_PER_TENANT,
            max_bytes_per_tenant: mailbox_limits::MAX_MAILBOX_BYTES_PER_TENANT,
            max_items_global: mailbox_limits::MAX_MAILBOX_ITEMS_GLOBAL,
            max_bytes_global: mailbox_limits::MAX_MAILBOX_BYTES_GLOBAL,
            sweep_interval_ms: DEFAULT_SWEEP_INTERVAL_MS,
            clock: Arc::new(system_clock_ms),
        }
    }
}

#[derive(Debug, Clone)]
pub struct MailboxEnqueueInput {
    pub item_id: Option<String>,
    pub sender_fingerprint: String,
    pub recipient_fingerprint: String,
    pub kind: Option<String>,
    pub ciphertext: Bytes,
    pub nonce: Option<Bytes>,
    pub ttl_ms: Option<i64>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MailboxItem {
    pub id: String,
    pub sender_fingerprint: String,
    pub recipient_fingerprint: String,
    pub kind: String,
    pub ciphertext: Bytes,
    pub nonce: Option<Bytes>,
    pub created_at_ms: i64,
    pub expires_at_ms: i64,
}

impl MailboxItem {
    pub fn accounted_bytes(&self) -> usize {
        self.ciphertext
            .len()
            .saturating_add(self.nonce.as_ref().map_or(0, Bytes::len))
    }

    pub fn is_expired_at(&self, now_ms: i64) -> bool {
        now_ms >= self.expires_at_ms
    }

    pub fn to_wire(&self) -> MailboxItemWire {
        MailboxItemWire {
            id: self.id.clone(),
            sender_fingerprint: self.sender_fingerprint.clone(),
            recipient_fingerprint: self.recipient_fingerprint.clone(),
            kind: self.kind.clone(),
            ciphertext_b64: base64_encode(&self.ciphertext),
            nonce_b64: self.nonce.as_ref().map(|n| base64_encode(n)),
            byte_size: self.ciphertext.len(),
            created_at_ms: self.created_at_ms,
            expires_at_ms: self.expires_at_ms,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MailboxItemWire {
    pub id: String,
    pub sender_fingerprint: String,
    pub recipient_fingerprint: String,
    pub kind: String,
    pub ciphertext_b64: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub nonce_b64: Option<String>,
    pub byte_size: usize,
    pub created_at_ms: i64,
    pub expires_at_ms: i64,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MailboxDrainResult {
    pub items: Vec<MailboxItem>,
    pub remaining: usize,
    pub has_more: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum MailboxEnqueueError {
    InvalidInput(&'static str),
    PayloadTooLarge,
    DuplicateId,
    RecipientCapReached,
    TenantCapReached,
    GlobalCapReached,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MailboxDeleteError {
    NotFound,
    FingerprintMismatch,
}

#[derive(Default)]
struct TenantMailbox {
    queues: HashMap<String, VecDeque<MailboxItem>>,
    id_index: HashMap<String, String>,
    total_items: usize,
    total_bytes: usize,
}

impl TenantMailbox {
    fn is_empty(&self) -> bool {
        self.total_items == 0 && self.queues.is_empty() && self.id_index.is_empty()
    }
}

#[derive(Default)]
struct MailboxState {
    tenants: HashMap<String, TenantMailbox>,
    global_items: usize,
    global_bytes: usize,
}

pub struct MailboxStore {
    config: MailboxConfig,
    last_sweep_ms: AtomicI64,
    state: Mutex<MailboxState>,
}

impl Default for MailboxStore {
    fn default() -> Self {
        Self::new()
    }
}

impl MailboxStore {
    pub fn new() -> Self {
        Self::with_config(MailboxConfig::default())
    }

    pub fn with_config(config: MailboxConfig) -> Self {
        Self {
            config,
            last_sweep_ms: AtomicI64::new(0),
            state: Mutex::new(MailboxState::default()),
        }
    }

    pub fn config(&self) -> &MailboxConfig {
        &self.config
    }

    fn maybe_sweep(&self, now: i64) {
        let prev = self.last_sweep_ms.load(Ordering::Relaxed);
        if now.saturating_sub(prev) >= self.config.sweep_interval_ms
            && self
                .last_sweep_ms
                .compare_exchange(prev, now, Ordering::AcqRel, Ordering::Relaxed)
                .is_ok()
        {
            let mut guard = self.state.lock().expect("mailbox mutex poisoned");
            self.sweep_locked(&mut guard, now);
        }
    }

    pub fn sweep_expired(&self) {
        let now = (self.config.clock)();
        let mut guard = self.state.lock().expect("mailbox mutex poisoned");
        self.sweep_locked(&mut guard, now);
    }

    fn sweep_locked(&self, state: &mut MailboxState, now: i64) {
        self.last_sweep_ms.store(now, Ordering::Release);
        let mut removed_items_global = 0usize;
        let mut removed_bytes_global = 0usize;

        state.tenants.retain(|_, tmb| {
            let mut removed_items_tenant = 0usize;
            let mut removed_bytes_tenant = 0usize;
            let mut expired_ids = Vec::new();

            tmb.queues.retain(|_, queue| {
                queue.retain(|item| {
                    if item.is_expired_at(now) {
                        removed_items_tenant += 1;
                        removed_bytes_tenant =
                            removed_bytes_tenant.saturating_add(item.accounted_bytes());
                        expired_ids.push(item.id.clone());
                        false
                    } else {
                        true
                    }
                });
                !queue.is_empty()
            });

            for id in expired_ids {
                tmb.id_index.remove(&id);
            }
            tmb.total_items = tmb.total_items.saturating_sub(removed_items_tenant);
            tmb.total_bytes = tmb.total_bytes.saturating_sub(removed_bytes_tenant);
            removed_items_global += removed_items_tenant;
            removed_bytes_global = removed_bytes_global.saturating_add(removed_bytes_tenant);

            !tmb.is_empty()
        });

        state.global_items = state.global_items.saturating_sub(removed_items_global);
        state.global_bytes = state.global_bytes.saturating_sub(removed_bytes_global);
    }

    fn evict_recipient_expired_locked(
        state: &mut MailboxState,
        tenant: &str,
        recipient: &str,
        now: i64,
    ) {
        let mut removed_items = 0usize;
        let mut removed_bytes = 0usize;
        let mut tenant_became_empty = false;

        if let Some(tmb) = state.tenants.get_mut(tenant) {
            let mut expired_ids = Vec::new();
            let mut queue_became_empty = false;
            if let Some(queue) = tmb.queues.get_mut(recipient) {
                queue.retain(|item| {
                    if item.is_expired_at(now) {
                        removed_items += 1;
                        removed_bytes = removed_bytes.saturating_add(item.accounted_bytes());
                        expired_ids.push(item.id.clone());
                        false
                    } else {
                        true
                    }
                });
                queue_became_empty = queue.is_empty();
            }
            if queue_became_empty {
                tmb.queues.remove(recipient);
            }
            for id in expired_ids {
                tmb.id_index.remove(&id);
            }
            tmb.total_items = tmb.total_items.saturating_sub(removed_items);
            tmb.total_bytes = tmb.total_bytes.saturating_sub(removed_bytes);
            tenant_became_empty = tmb.is_empty();
        }

        if tenant_became_empty {
            state.tenants.remove(tenant);
        }
        state.global_items = state.global_items.saturating_sub(removed_items);
        state.global_bytes = state.global_bytes.saturating_sub(removed_bytes);
    }

    pub fn enqueue(
        &self,
        tenant: &str,
        input: MailboxEnqueueInput,
    ) -> Result<MailboxItem, MailboxEnqueueError> {
        let sender = input.sender_fingerprint.trim().to_string();
        if sender.is_empty() || sender.len() > MAX_FINGERPRINT_LENGTH || has_ascii_control(&sender)
        {
            return Err(MailboxEnqueueError::InvalidInput(
                "invalid senderFingerprint",
            ));
        }

        let recipient = input.recipient_fingerprint.trim().to_string();
        if recipient.is_empty()
            || recipient.len() > MAX_FINGERPRINT_LENGTH
            || has_ascii_control(&recipient)
        {
            return Err(MailboxEnqueueError::InvalidInput(
                "invalid recipientFingerprint",
            ));
        }

        let kind = match input.kind.as_deref().map(str::trim) {
            Some(k) if !k.is_empty() => {
                let lower = k.to_ascii_lowercase();
                if !mailbox_limits::is_legal_envelope_kind(&lower) {
                    return Err(MailboxEnqueueError::InvalidInput(
                        "unsupported mailbox kind",
                    ));
                }
                lower
            }
            _ => "control".to_string(),
        };

        let id = match input.item_id.as_deref().map(str::trim) {
            Some(raw) if !raw.is_empty() => {
                if raw.len() > MAX_ITEM_ID_LENGTH || !is_safe_item_id(raw) {
                    return Err(MailboxEnqueueError::InvalidInput("invalid itemId"));
                }
                raw.to_string()
            }
            _ => Uuid::new_v4().to_string(),
        };

        if input.ciphertext.is_empty() {
            return Err(MailboxEnqueueError::InvalidInput(
                "ciphertext must not be empty",
            ));
        }
        if input.ciphertext.len() > self.config.max_ciphertext_bytes {
            return Err(MailboxEnqueueError::PayloadTooLarge);
        }

        if let Some(ref nonce) = input.nonce
            && (nonce.is_empty() || nonce.len() > MAX_NONCE_BYTES)
        {
            return Err(MailboxEnqueueError::InvalidInput("invalid nonce length"));
        }

        let ttl_ms = match input.ttl_ms {
            Some(v) if v <= 0 || v > self.config.max_ttl_ms => {
                return Err(MailboxEnqueueError::InvalidInput(
                    "ttlMs must be between 1ms and 24h",
                ));
            }
            Some(v) => v,
            None => self.config.max_ttl_ms,
        };

        let now = (self.config.clock)();
        self.maybe_sweep(now);

        let item = MailboxItem {
            id: id.clone(),
            sender_fingerprint: sender,
            recipient_fingerprint: recipient.clone(),
            kind,
            ciphertext: input.ciphertext,
            nonce: input.nonce,
            created_at_ms: now,
            expires_at_ms: now.saturating_add(ttl_ms),
        };
        let item_bytes = item.accounted_bytes();

        let mut guard = self.state.lock().expect("mailbox mutex poisoned");
        Self::evict_recipient_expired_locked(&mut guard, tenant, &recipient, now);

        // If the requested itemId already exists under this tenant, evict its recipient queue
        // first so an expired item never blocks reuse of the ID.
        if let Some(existing_recipient) = guard
            .tenants
            .get(tenant)
            .and_then(|t| t.id_index.get(&id))
            .cloned()
        {
            Self::evict_recipient_expired_locked(&mut guard, tenant, &existing_recipient, now);
            if guard
                .tenants
                .get(tenant)
                .is_some_and(|t| t.id_index.contains_key(&id))
            {
                return Err(MailboxEnqueueError::DuplicateId);
            }
        }

        let check_caps = |state: &MailboxState| -> Result<(), MailboxEnqueueError> {
            let (recip_items, tenant_items, tenant_bytes) = state
                .tenants
                .get(tenant)
                .map(|t| {
                    (
                        t.queues.get(&recipient).map_or(0, VecDeque::len),
                        t.total_items,
                        t.total_bytes,
                    )
                })
                .unwrap_or((0, 0, 0));

            if recip_items >= self.config.max_items_per_recipient {
                return Err(MailboxEnqueueError::RecipientCapReached);
            }
            if tenant_items >= self.config.max_items_per_tenant
                || tenant_bytes.saturating_add(item_bytes) > self.config.max_bytes_per_tenant
            {
                return Err(MailboxEnqueueError::TenantCapReached);
            }
            if state.global_items >= self.config.max_items_global
                || state.global_bytes.saturating_add(item_bytes) > self.config.max_bytes_global
            {
                return Err(MailboxEnqueueError::GlobalCapReached);
            }
            Ok(())
        };

        if check_caps(&guard).is_err() {
            // Forced full expired-item reclaim before rejecting with 429.
            self.sweep_locked(&mut guard, now);
            check_caps(&guard)?;
        }

        let tmb = guard.tenants.entry(tenant.to_string()).or_default();
        tmb.queues
            .entry(recipient.clone())
            .or_default()
            .push_back(item.clone());
        tmb.id_index.insert(id, recipient);
        tmb.total_items += 1;
        tmb.total_bytes = tmb.total_bytes.saturating_add(item_bytes);
        guard.global_items += 1;
        guard.global_bytes = guard.global_bytes.saturating_add(item_bytes);

        Ok(item)
    }

    pub fn drain(
        &self,
        tenant: &str,
        recipient_fingerprint: &str,
        limit: usize,
        peek: bool,
    ) -> MailboxDrainResult {
        let clamped_limit = limit.clamp(1, mailbox_limits::MAX_MAILBOX_DRAIN_LIMIT);
        let now = (self.config.clock)();
        self.maybe_sweep(now);

        let mut guard = self.state.lock().expect("mailbox mutex poisoned");
        Self::evict_recipient_expired_locked(&mut guard, tenant, recipient_fingerprint, now);

        let Some(tmb) = guard.tenants.get_mut(tenant) else {
            return MailboxDrainResult {
                items: Vec::new(),
                remaining: 0,
                has_more: false,
            };
        };

        let Some(queue) = tmb.queues.get_mut(recipient_fingerprint) else {
            return MailboxDrainResult {
                items: Vec::new(),
                remaining: 0,
                has_more: false,
            };
        };

        if peek {
            let items: Vec<MailboxItem> = queue.iter().take(clamped_limit).cloned().collect();
            let remaining = queue.len();
            let has_more = remaining > items.len();
            return MailboxDrainResult {
                items,
                remaining,
                has_more,
            };
        }

        let count = queue.len().min(clamped_limit);
        let mut items = Vec::with_capacity(count);
        let mut popped_bytes = 0usize;
        for _ in 0..count {
            if let Some(item) = queue.pop_front() {
                popped_bytes = popped_bytes.saturating_add(item.accounted_bytes());
                tmb.id_index.remove(&item.id);
                items.push(item);
            }
        }
        let remaining = queue.len();
        if queue.is_empty() {
            tmb.queues.remove(recipient_fingerprint);
        }
        tmb.total_items = tmb.total_items.saturating_sub(items.len());
        tmb.total_bytes = tmb.total_bytes.saturating_sub(popped_bytes);
        let tenant_empty = tmb.is_empty();
        if tenant_empty {
            guard.tenants.remove(tenant);
        }
        guard.global_items = guard.global_items.saturating_sub(items.len());
        guard.global_bytes = guard.global_bytes.saturating_sub(popped_bytes);

        MailboxDrainResult {
            items,
            remaining,
            has_more: remaining > 0,
        }
    }

    pub fn delete(
        &self,
        tenant: &str,
        id: &str,
        expected_recipient: Option<&str>,
        expected_sender: Option<&str>,
    ) -> Result<MailboxItem, MailboxDeleteError> {
        let now = (self.config.clock)();
        self.maybe_sweep(now);

        let mut guard = self.state.lock().expect("mailbox mutex poisoned");
        let Some(recipient) = guard
            .tenants
            .get(tenant)
            .and_then(|t| t.id_index.get(id))
            .cloned()
        else {
            return Err(MailboxDeleteError::NotFound);
        };

        Self::evict_recipient_expired_locked(&mut guard, tenant, &recipient, now);

        let Some(tmb) = guard.tenants.get_mut(tenant) else {
            return Err(MailboxDeleteError::NotFound);
        };
        let Some(queue) = tmb.queues.get_mut(&recipient) else {
            tmb.id_index.remove(id);
            return Err(MailboxDeleteError::NotFound);
        };
        let Some(pos) = queue.iter().position(|it| it.id == id) else {
            tmb.id_index.remove(id);
            return Err(MailboxDeleteError::NotFound);
        };

        if let Some(exp_recip) = expected_recipient
            && queue[pos].recipient_fingerprint != exp_recip
        {
            return Err(MailboxDeleteError::FingerprintMismatch);
        }
        if let Some(exp_sender) = expected_sender
            && queue[pos].sender_fingerprint != exp_sender
        {
            return Err(MailboxDeleteError::FingerprintMismatch);
        }

        let removed = queue.remove(pos).expect("position validated above");
        let removed_bytes = removed.accounted_bytes();
        tmb.id_index.remove(id);
        if queue.is_empty() {
            tmb.queues.remove(&recipient);
        }
        tmb.total_items = tmb.total_items.saturating_sub(1);
        tmb.total_bytes = tmb.total_bytes.saturating_sub(removed_bytes);
        let tenant_empty = tmb.is_empty();
        if tenant_empty {
            guard.tenants.remove(tenant);
        }
        guard.global_items = guard.global_items.saturating_sub(1);
        guard.global_bytes = guard.global_bytes.saturating_sub(removed_bytes);

        Ok(removed)
    }

    pub fn total_items(&self) -> usize {
        self.state
            .lock()
            .expect("mailbox mutex poisoned")
            .global_items
    }

    pub fn total_bytes(&self) -> usize {
        self.state
            .lock()
            .expect("mailbox mutex poisoned")
            .global_bytes
    }

    pub fn tenant_item_count(&self, tenant: &str) -> usize {
        self.state
            .lock()
            .expect("mailbox mutex poisoned")
            .tenants
            .get(tenant)
            .map_or(0, |t| t.total_items)
    }

    pub fn recipient_item_count(&self, tenant: &str, recipient: &str) -> usize {
        self.state
            .lock()
            .expect("mailbox mutex poisoned")
            .tenants
            .get(tenant)
            .and_then(|t| t.queues.get(recipient))
            .map_or(0, VecDeque::len)
    }
}

fn has_ascii_control(s: &str) -> bool {
    s.bytes().any(|b| b < 0x20 || b == 0x7f)
}

fn is_safe_item_id(id: &str) -> bool {
    id.bytes()
        .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b':'))
}

// -----------------------------------------------------------------------------
// Zero-dependency RFC 4648 standard Base64 codec (keeps Cargo.lock untouched)
// -----------------------------------------------------------------------------

const B64_ALPHABET: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

pub fn base64_encode(input: &[u8]) -> String {
    if input.is_empty() {
        return String::new();
    }
    let mut out = String::with_capacity(input.len().div_ceil(3) * 4);
    let mut i = 0;
    while i + 3 <= input.len() {
        let n = ((input[i] as u32) << 16) | ((input[i + 1] as u32) << 8) | (input[i + 2] as u32);
        out.push(B64_ALPHABET[((n >> 18) & 0x3f) as usize] as char);
        out.push(B64_ALPHABET[((n >> 12) & 0x3f) as usize] as char);
        out.push(B64_ALPHABET[((n >> 6) & 0x3f) as usize] as char);
        out.push(B64_ALPHABET[(n & 0x3f) as usize] as char);
        i += 3;
    }
    let rem = input.len() - i;
    if rem == 1 {
        let n = (input[i] as u32) << 16;
        out.push(B64_ALPHABET[((n >> 18) & 0x3f) as usize] as char);
        out.push(B64_ALPHABET[((n >> 12) & 0x3f) as usize] as char);
        out.push('=');
        out.push('=');
    } else if rem == 2 {
        let n = ((input[i] as u32) << 16) | ((input[i + 1] as u32) << 8);
        out.push(B64_ALPHABET[((n >> 18) & 0x3f) as usize] as char);
        out.push(B64_ALPHABET[((n >> 12) & 0x3f) as usize] as char);
        out.push(B64_ALPHABET[((n >> 6) & 0x3f) as usize] as char);
        out.push('=');
    }
    out
}

fn b64_val(b: u8) -> Option<u8> {
    match b {
        b'A'..=b'Z' => Some(b - b'A'),
        b'a'..=b'z' => Some(b - b'a' + 26),
        b'0'..=b'9' => Some(b - b'0' + 52),
        b'+' => Some(62),
        b'/' => Some(63),
        _ => None,
    }
}

/// Strict RFC 4648 standard Base64 decoder (accepts canonical padded or unpadded input;
/// rejects whitespace, invalid characters, misplaced padding, and non-zero trailing bits).
pub fn base64_decode(input: &str) -> Result<Vec<u8>, &'static str> {
    let bytes = input.as_bytes();
    if bytes.is_empty() {
        return Ok(Vec::new());
    }

    let (body, pad_len) = if let Some(stripped) = bytes.strip_suffix(b"==") {
        if !bytes.len().is_multiple_of(4) {
            return Err("invalid base64 length");
        }
        (stripped, 2usize)
    } else if let Some(stripped) = bytes.strip_suffix(b"=") {
        if !bytes.len().is_multiple_of(4) {
            return Err("invalid base64 length");
        }
        (stripped, 1usize)
    } else {
        if bytes.len() % 4 == 1 {
            return Err("invalid base64 length");
        }
        (bytes, 0usize)
    };

    let expected_pad = match body.len() % 4 {
        0 => 0,
        2 => 2,
        3 => 1,
        _ => return Err("invalid base64 length"),
    };
    if pad_len != 0 && pad_len != expected_pad {
        return Err("invalid base64 padding");
    }

    let mut out = Vec::with_capacity((body.len() / 4) * 3 + 2);
    let full_quads = body.len() / 4;
    for q in 0..full_quads {
        let base = q * 4;
        let a = b64_val(body[base]).ok_or("invalid base64 character")? as u32;
        let b = b64_val(body[base + 1]).ok_or("invalid base64 character")? as u32;
        let c = b64_val(body[base + 2]).ok_or("invalid base64 character")? as u32;
        let d = b64_val(body[base + 3]).ok_or("invalid base64 character")? as u32;
        let n = (a << 18) | (b << 12) | (c << 6) | d;
        out.push(((n >> 16) & 0xff) as u8);
        out.push(((n >> 8) & 0xff) as u8);
        out.push((n & 0xff) as u8);
    }

    let rem_start = full_quads * 4;
    match body.len() - rem_start {
        0 => {}
        2 => {
            let a = b64_val(body[rem_start]).ok_or("invalid base64 character")? as u32;
            let b = b64_val(body[rem_start + 1]).ok_or("invalid base64 character")? as u32;
            if (b & 0x0f) != 0 {
                return Err("non-canonical base64 trailing bits");
            }
            out.push(((a << 2) | (b >> 4)) as u8);
        }
        3 => {
            let a = b64_val(body[rem_start]).ok_or("invalid base64 character")? as u32;
            let b = b64_val(body[rem_start + 1]).ok_or("invalid base64 character")? as u32;
            let c = b64_val(body[rem_start + 2]).ok_or("invalid base64 character")? as u32;
            if (c & 0x03) != 0 {
                return Err("non-canonical base64 trailing bits");
            }
            out.push(((a << 2) | (b >> 4)) as u8);
            out.push((((b & 0x0f) << 4) | (c >> 2)) as u8);
        }
        _ => unreachable!(),
    }

    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use base64::{Engine as _, engine::general_purpose::STANDARD};

    fn test_clock(start_ms: i64) -> (Arc<AtomicI64>, ClockFn) {
        let now = Arc::new(AtomicI64::new(start_ms));
        let clk = Arc::clone(&now);
        (now, Arc::new(move || clk.load(Ordering::Relaxed)))
    }

    fn mk_input(
        id: Option<&str>,
        sender: &str,
        recipient: &str,
        bytes: &[u8],
        ttl_ms: Option<i64>,
    ) -> MailboxEnqueueInput {
        MailboxEnqueueInput {
            item_id: id.map(str::to_string),
            sender_fingerprint: sender.to_string(),
            recipient_fingerprint: recipient.to_string(),
            kind: Some("clipboard".to_string()),
            ciphertext: Bytes::copy_from_slice(bytes),
            nonce: None,
            ttl_ms,
        }
    }

    #[test]
    fn pure_rust_base64_matches_reference_crate_across_all_lengths() {
        for len in 0..=260 {
            let data: Vec<u8> = (0..len).map(|i| ((i * 73 + 19) & 0xff) as u8).collect();
            let expected = STANDARD.encode(&data);
            assert_eq!(
                base64_encode(&data),
                expected,
                "encode mismatch at len={len}"
            );
            assert_eq!(
                base64_decode(&expected).unwrap(),
                data,
                "decode mismatch at len={len}"
            );
            // Unpadded decode also works
            let unpadded = expected.trim_end_matches('=');
            assert_eq!(base64_decode(unpadded).unwrap(), data);
        }
        assert!(base64_decode("A").is_err());
        assert!(base64_decode("AB=C").is_err());
        assert!(base64_decode("@@@@").is_err());
        assert!(base64_decode("AB==").is_err()); // non-zero trailing bits
    }

    #[test]
    fn fifo_enqueue_peek_drain_and_delete_preserve_order() {
        let (_now, clk) = test_clock(10_000);
        let store = MailboxStore::with_config(MailboxConfig {
            clock: clk,
            ..MailboxConfig::default()
        });

        store
            .enqueue(
                "sub-a",
                mk_input(Some("m1"), "fp-pc", "fp-phone", b"ct-1", None),
            )
            .unwrap();
        store
            .enqueue(
                "sub-a",
                mk_input(Some("m2"), "fp-pc", "fp-phone", b"ct-2", None),
            )
            .unwrap();
        store
            .enqueue(
                "sub-a",
                mk_input(Some("m3"), "fp-pc", "fp-phone", b"ct-3", None),
            )
            .unwrap();

        // Cancel middle item -> FIFO order m1, m3 preserved.
        let deleted = store
            .delete("sub-a", "m2", Some("fp-phone"), Some("fp-pc"))
            .unwrap();
        assert_eq!(deleted.id, "m2");
        assert_eq!(store.recipient_item_count("sub-a", "fp-phone"), 2);

        // Peek leaves items intact.
        let peeked = store.drain("sub-a", "fp-phone", 1, true);
        assert_eq!(peeked.items.len(), 1);
        assert_eq!(peeked.items[0].id, "m1");
        assert_eq!(peeked.remaining, 2);
        assert!(peeked.has_more);

        // Drain 1 pops m1, leaving m3.
        let d1 = store.drain("sub-a", "fp-phone", 1, false);
        assert_eq!(d1.items.len(), 1);
        assert_eq!(d1.items[0].id, "m1");
        assert_eq!(d1.items[0].ciphertext.as_ref(), b"ct-1");
        assert_eq!(d1.remaining, 1);
        assert!(d1.has_more);

        // Drain remaining pops m3 and frees all memory counters.
        let d2 = store.drain("sub-a", "fp-phone", 10, false);
        assert_eq!(d2.items.len(), 1);
        assert_eq!(d2.items[0].id, "m3");
        assert_eq!(d2.remaining, 0);
        assert!(!d2.has_more);
        assert_eq!(store.total_items(), 0);
        assert_eq!(store.total_bytes(), 0);
    }

    #[test]
    fn enforces_256kib_ciphertext_cap_and_24h_ttl_bounds() {
        let (_now, clk) = test_clock(1_000);
        let store = MailboxStore::with_config(MailboxConfig {
            clock: clk,
            ..MailboxConfig::default()
        });

        let exact_max = vec![0xabu8; mailbox_limits::MAX_MAILBOX_CIPHERTEXT_BYTES];
        assert!(
            store
                .enqueue(
                    "sub-a",
                    mk_input(Some("max-ok"), "fp-1", "fp-2", &exact_max, None)
                )
                .is_ok()
        );

        let too_big = vec![0xabu8; mailbox_limits::MAX_MAILBOX_CIPHERTEXT_BYTES + 1];
        assert_eq!(
            store
                .enqueue(
                    "sub-a",
                    mk_input(Some("too-big"), "fp-1", "fp-2", &too_big, None)
                )
                .err(),
            Some(MailboxEnqueueError::PayloadTooLarge)
        );

        assert!(matches!(
            store.enqueue(
                "sub-a",
                mk_input(
                    Some("bad-ttl-hi"),
                    "fp-1",
                    "fp-2",
                    b"x",
                    Some(mailbox_limits::MAX_MAILBOX_TTL_MS + 1)
                )
            ),
            Err(MailboxEnqueueError::InvalidInput(_))
        ));
        assert!(matches!(
            store.enqueue(
                "sub-a",
                mk_input(Some("bad-ttl-0"), "fp-1", "fp-2", b"x", Some(0))
            ),
            Err(MailboxEnqueueError::InvalidInput(_))
        ));
    }

    #[test]
    fn enforces_recipient_tenant_global_caps_and_reclaims_on_ttl_expiry() {
        let (now, clk) = test_clock(1_000);
        let store = MailboxStore::with_config(MailboxConfig {
            max_items_per_recipient: 2,
            max_items_per_tenant: 3,
            max_bytes_per_tenant: 1_024,
            max_items_global: 4,
            max_bytes_global: 2_048,
            sweep_interval_ms: 60_000,
            clock: clk,
            ..MailboxConfig::default()
        });

        store
            .enqueue(
                "sub-a",
                mk_input(Some("a1"), "fp-pc", "fp-r1", b"1111", Some(5_000)),
            )
            .unwrap();
        store
            .enqueue(
                "sub-a",
                mk_input(Some("a2"), "fp-pc", "fp-r1", b"2222", Some(5_000)),
            )
            .unwrap();
        // Per-recipient cap reached (2)
        assert_eq!(
            store
                .enqueue(
                    "sub-a",
                    mk_input(Some("a3"), "fp-pc", "fp-r1", b"3333", Some(5_000))
                )
                .err(),
            Some(MailboxEnqueueError::RecipientCapReached)
        );
        // Different recipient in same tenant allowed up to tenant cap (3)
        store
            .enqueue(
                "sub-a",
                mk_input(Some("a4"), "fp-pc", "fp-r2", b"4444", Some(5_000)),
            )
            .unwrap();
        assert_eq!(
            store
                .enqueue(
                    "sub-a",
                    mk_input(Some("a5"), "fp-pc", "fp-r2", b"5555", Some(5_000))
                )
                .err(),
            Some(MailboxEnqueueError::TenantCapReached)
        );
        // Second tenant takes 4th global slot; 5th hits global cap
        store
            .enqueue(
                "sub-b",
                mk_input(Some("b1"), "fp-pc", "fp-r1", b"bbbb", Some(5_000)),
            )
            .unwrap();
        assert_eq!(
            store
                .enqueue(
                    "sub-c",
                    mk_input(Some("c1"), "fp-pc", "fp-r1", b"cccc", Some(5_000))
                )
                .err(),
            Some(MailboxEnqueueError::GlobalCapReached)
        );

        // Advance clock past TTL while still at global cap (4/4):
        // enqueue for sub-c triggers forced global sweep and reclaims all 4 expired items!
        now.fetch_add(5_000, Ordering::Relaxed);
        assert!(
            store
                .enqueue(
                    "sub-c",
                    mk_input(Some("c1"), "fp-pc", "fp-r1", b"cccc", Some(5_000))
                )
                .is_ok()
        );
        assert_eq!(store.total_items(), 1);
        assert!(store.drain("sub-a", "fp-r1", 10, false).items.is_empty());

        // Advance clock again -> read-time eviction in drain removes c1 between sweeps.
        now.fetch_add(5_000, Ordering::Relaxed);
        assert!(store.drain("sub-c", "fp-r1", 10, false).items.is_empty());
        assert_eq!(store.total_items(), 0);
        assert_eq!(store.total_bytes(), 0);
    }

    #[test]
    fn strict_cross_tenant_and_recipient_isolation() {
        let (_now, clk) = test_clock(1_000);
        let store = MailboxStore::with_config(MailboxConfig {
            clock: clk,
            ..MailboxConfig::default()
        });

        store
            .enqueue(
                "sub-alice",
                mk_input(Some("secret-1"), "fp-pc", "fp-phone", b"alice-ct", None),
            )
            .unwrap();

        // Bob draining same recipientFingerprint sees nothing.
        assert!(
            store
                .drain("sub-bob", "fp-phone", 10, false)
                .items
                .is_empty()
        );
        // Bob attempting to delete Alice's item gets NotFound and Alice's item remains intact.
        assert_eq!(
            store.delete("sub-bob", "secret-1", None, None).err(),
            Some(MailboxDeleteError::NotFound)
        );
        // Same-tenant wrong recipient filter gets FingerprintMismatch.
        assert_eq!(
            store
                .delete("sub-alice", "secret-1", Some("fp-other"), None)
                .err(),
            Some(MailboxDeleteError::FingerprintMismatch)
        );
        // Alice's item is still safely present for Alice's phone.
        let drained = store.drain("sub-alice", "fp-phone", 10, false);
        assert_eq!(drained.items.len(), 1);
        assert_eq!(drained.items[0].ciphertext.as_ref(), b"alice-ct");
    }
}
