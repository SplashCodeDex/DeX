package com.dexstudios.dex.server.sync

import com.dexstudios.dex.core.sync.SyncCollections
import com.dexstudios.dex.core.sync.SyncLimits
import com.dexstudios.dex.core.sync.SyncRecord
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentSkipListMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * In-memory tenant store for the sync host surface (plan 032).
 *
 * Tenancy: every record lives under the verified googleSub subtree — `sub -> (collection
 * -> key -> record)`. Cross-tenant access is structurally impossible: the tenant id comes
 * ONLY from the verified ID token, never from request data.
 *
 * Merge rule: [SyncRecord.supersedes] — the SAME deterministic HLC-LWW law every peer
 * applies — so the host converges with clients regardless of arrival order.
 *
 * DELTA SYNC: every accepted record is stamped with the tenant's monotonic [Sequenced.seq];
 * clients keep the returned hostSeq as their cursor and receive only newer records
 * ([snapshotSince]) — an up-to-date client gets an empty list instead of the full subtree.
 *
 * Persistence: memory-only by design for the CX22 first cut (a restart costs a delta
 * re-push from clients — the exchange protocol is idempotent). Durable storage is a
 * later plan decision if/when sync data outgrows the process lifetime.
 */
class SyncHostStore {

    /** Host-stamped record: the original plus the tenant's monotonic sequence. */
    internal data class Sequenced(val record: SyncRecord, val seq: Long)

    private class TenantState {
        val writeLock = Any()
        val collections = ConcurrentHashMap<String, ConcurrentHashMap<String, Sequenced>>()
        val bySeq = ConcurrentSkipListMap<Long, SyncRecord>()
        val seq = AtomicLong(0L)
        val recordCount = AtomicInteger(0)
    }

    private val tenants = ConcurrentHashMap<String, TenantState>()

    /** Legal collections enforced at the door — mirrors the client's SyncCollections law. */
    private val legalCollections = setOf(SyncCollections.DEVICES, SyncCollections.HISTORY, SyncCollections.SETTINGS)

    companion object {
        /**
         * Per-tenant record bound (all collections combined): a runaway or hostile client
         * in one account must never be able to OOM the host process. The client's history
         * cap (MAX_ENTRIES) and roster size are far below this; the bound only ever
         * triggers on abuse.
         */
        const val MAX_RECORDS_PER_TENANT = 20_000
    }

    /** Merges an incoming delta; returns true when the host state changed. */
    fun merge(tenant: String, incoming: SyncRecord): Boolean {
        if (incoming.collection !in legalCollections) return false
        val state = tenants.computeIfAbsent(tenant) { TenantState() }
        return synchronized(state.writeLock) {
            mergeLocked(state, incoming)
        }
    }

    /** Merges a batch of incoming deltas under a single tenant write lock; returns accepted count. */
    fun mergeAll(tenant: String, deltas: List<SyncRecord>): Int {
        if (deltas.isEmpty() || deltas.none { it.collection in legalCollections }) return 0
        val state = tenants.computeIfAbsent(tenant) { TenantState() }
        var accepted = 0
        synchronized(state.writeLock) {
            for (incoming in deltas) {
                if (mergeLocked(state, incoming)) {
                    accepted++
                }
            }
        }
        return accepted
    }

    private fun mergeLocked(state: TenantState, incoming: SyncRecord): Boolean {
        if (incoming.collection !in legalCollections) return false
        val collection = state.collections.computeIfAbsent(incoming.collection) { ConcurrentHashMap() }
        val existing = collection[incoming.key]
        return when {
            existing == null -> {
                // New-key write at the tenant cap is rejected (existing keys still
                // update — a cap must never wedge an account's ability to sync).
                if (state.recordCount.get() >= MAX_RECORDS_PER_TENANT) {
                    return false
                }
                val newSeq = state.seq.get() + 1L
                collection[incoming.key] = Sequenced(incoming, newSeq)
                state.bySeq[newSeq] = incoming
                state.recordCount.incrementAndGet()
                state.seq.set(newSeq)
                true
            }

            incoming.supersedes(existing.record) -> {
                val newSeq = state.seq.get() + 1L
                collection[incoming.key] = Sequenced(incoming, newSeq)
                // Insert newSeq before removing existing.seq so concurrent lock-free
                // snapshotSince iterators never miss a superseded key.
                state.bySeq[newSeq] = incoming
                state.bySeq.remove(existing.seq)
                state.seq.set(newSeq)
                true
            }

            else -> false
        }
    }

    /** The tenant's current sequence — the cursor clients persist for delta windows. */
    fun currentSeq(tenant: String): Long = tenants[tenant]?.seq?.get() ?: 0L

    /**
     * Delta snapshot: every record with seq > [since], ordered by seq (the cursor
     * contract), batched to [limit] with the hasMore flag. `since = 0` yields the
     * full snapshot (bootstrap / cursor loss).
     */
    fun snapshotSince(tenant: String, since: Long, limit: Int = SyncLimits.MAX_RECORDS_PER_RESPONSE): Pair<List<SyncRecord>, Boolean> {
        val state = tenants[tenant] ?: return emptyList<SyncRecord>() to false
        val current = state.seq.get()
        if (since >= current) return emptyList<SyncRecord>() to false
        if (limit <= 0) {
            return emptyList<SyncRecord>() to !state.bySeq.tailMap(since, false).isEmpty()
        }
        val est = minOf((current - since).coerceIn(0L, limit.toLong()).toInt(), state.recordCount.get().coerceAtLeast(0))
        val result = ArrayList<SyncRecord>(est)
        var hasMore = false
        for (rec in state.bySeq.tailMap(since, false).values) {
            if (result.size >= limit) {
                hasMore = true
                break
            }
            result.add(rec)
        }
        return result to hasMore
    }

    /**
     * FULL snapshot (legacy path): everything in the tenant's subtree. Retained for
     * first contacts without a cursor and diagnostics.
     */
    fun snapshot(tenant: String): List<SyncRecord> = tenants[tenant]?.bySeq?.values?.toList() ?: emptyList()

    /** Direct read for tests/diagnostics. */
    fun record(tenant: String, collection: String, key: String): SyncRecord? = tenants[tenant]?.collections?.get(collection)?.get(key)?.record

    /** Test seam: clears a tenant subtree. */
    fun clearTenant(tenant: String) {
        tenants.remove(tenant)
    }
}
