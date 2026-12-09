package com.dexstudios.dex.server.sync

import co.touchlab.kermit.Logger
import com.dexstudios.dex.core.sync.SyncCollections
import com.dexstudios.dex.core.sync.SyncLimits
import com.dexstudios.dex.core.sync.SyncRecord
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentSkipListMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Durable or in-memory tenant store for the sync host surface (plan 032).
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
 * ([snapshotSince] / [exchangeDeltas]) — an up-to-date client gets an empty list instead of
 * the full subtree.
 *
 * Persistence: when [dataDir] is provided, ONLY metadata-only sync collections are persisted
 * atomically to disk under `<dataDir>/sync/` (relay file bytes remain strictly memory-only).
 */
class SyncHostStore(dataDir: Path? = null) {

    data class SnapshotPage(val records: List<SyncRecord>, val hostSeq: Long, val hasMore: Boolean)

    /** Host-stamped record: the original plus the tenant's monotonic sequence. */
    internal data class Sequenced(val record: SyncRecord, val seq: Long)

    @Serializable
    private data class PersistedEntry(val seq: Long, val record: SyncRecord)

    @Serializable
    private data class PersistedTenant(val version: Int, val tenant: String, val seq: Long, val entries: List<PersistedEntry>)

    private class TenantState {
        val writeLock = Any()
        val collections = ConcurrentHashMap<String, ConcurrentHashMap<String, Sequenced>>()
        val bySeq = ConcurrentSkipListMap<Long, SyncRecord>()
        val seq = AtomicLong(0L)
        val recordCount = AtomicInteger(0)
    }

    private val tenants = ConcurrentHashMap<String, TenantState>()
    private val json = Json { ignoreUnknownKeys = true }
    private val tenantsDir: Path?
    val epoch: String

    init {
        if (dataDir != null) {
            val syncDir = dataDir.resolve("sync")
            val tDir = syncDir.resolve("tenants")
            Files.createDirectories(tDir)
            // Writability probe: fail fast at startup if volume is read-only.
            val probe = Files.createTempFile(syncDir, ".write_probe.", ".tmp")
            Files.writeString(probe, "ok", Charsets.UTF_8)
            Files.deleteIfExists(probe)

            val epochFile = syncDir.resolve("epoch")
            val existingEpoch = if (Files.isRegularFile(epochFile)) {
                runCatching { Files.readString(epochFile, Charsets.UTF_8).trim() }.getOrNull()
            } else {
                null
            }
            epoch = if (!existingEpoch.isNullOrEmpty()) {
                existingEpoch
            } else {
                UUID.randomUUID().toString().also { fresh ->
                    atomicWriteString(epochFile, fresh)
                }
            }
            tenantsDir = tDir
            loadPersistedTenants(tDir)
        } else {
            tenantsDir = null
            epoch = UUID.randomUUID().toString()
        }
    }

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

    private fun loadPersistedTenants(dir: Path) {
        Files.list(dir).use { stream ->
            for (path in stream) {
                if (!Files.isRegularFile(path)) continue
                val name = path.fileName.toString()
                if (!name.endsWith(".json") || name.contains(".tmp.")) continue
                runCatching {
                    val persisted = json.decodeFromString(PersistedTenant.serializer(), Files.readString(path, Charsets.UTF_8))
                    if (persisted.version != 1 || persisted.tenant.isBlank()) {
                        error("unsupported version=${persisted.version}")
                    }
                    val state = TenantState()
                    var maxEntrySeq = 0L
                    for (item in persisted.entries) {
                        if (item.seq <= 0L || item.record.collection !in legalCollections) continue
                        maxEntrySeq = maxOf(maxEntrySeq, item.seq)
                        val col = state.collections.computeIfAbsent(item.record.collection) { ConcurrentHashMap() }
                        val prev = col[item.record.key]
                        if (prev == null) {
                            col[item.record.key] = Sequenced(item.record, item.seq)
                            state.bySeq[item.seq] = item.record
                            state.recordCount.incrementAndGet()
                        } else if (item.record.supersedes(prev.record) || (!prev.record.supersedes(item.record) && item.seq > prev.seq)) {
                            state.bySeq[item.seq] = item.record
                            state.bySeq.remove(prev.seq)
                            col[item.record.key] = Sequenced(item.record, item.seq)
                        }
                    }
                    state.seq.set(maxOf(persisted.seq, maxEntrySeq))
                    tenants[persisted.tenant] = state
                }.onFailure { e ->
                    Logger.w("[SyncHostStore] Ignoring corrupt tenant file $path: ${e.message}")
                }
            }
        }
    }

    private fun tenantPath(tenant: String): Path? {
        val dir = tenantsDir ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest(tenant.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return dir.resolve("$hex.json")
    }

    private fun saveTenantLocked(tenant: String, state: TenantState) {
        val path = tenantPath(tenant) ?: return
        val entries = state.bySeq.entries.map { (seq, rec) -> PersistedEntry(seq, rec) }
        val payload = PersistedTenant(version = 1, tenant = tenant, seq = state.seq.get(), entries = entries)
        atomicWriteString(path, json.encodeToString(PersistedTenant.serializer(), payload))
    }

    private fun atomicWriteString(target: Path, content: String) {
        val parent = target.toAbsolutePath().parent
        if (parent != null) Files.createDirectories(parent)
        val tmp = Files.createTempFile(parent, "${target.fileName}.", ".tmp")
        try {
            Files.writeString(tmp, content, Charsets.UTF_8)
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            runCatching { Files.deleteIfExists(tmp) }
            throw e
        }
    }

    /** Merges an incoming delta; returns true when the host state changed. */
    fun merge(tenant: String, incoming: SyncRecord): Boolean {
        if (incoming.collection !in legalCollections) return false
        val state = tenants.computeIfAbsent(tenant) { TenantState() }
        return synchronized(state.writeLock) {
            val changed = mergeLocked(state, incoming)
            if (changed) saveTenantLocked(tenant, state)
            changed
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
            if (accepted > 0) saveTenantLocked(tenant, state)
        }
        return accepted
    }

    /**
     * Atomically merges [deltas], detects host reset / cursor desync against `preMergeSeq`
     * and [clientEpoch], persists durable updates when configured, and returns one bounded page.
     */
    fun exchangeDeltas(
        tenant: String,
        deltas: List<SyncRecord>,
        since: Long,
        clientEpoch: String? = null,
        limit: Int = SyncLimits.MAX_RECORDS_PER_RESPONSE,
    ): SnapshotPage {
        val epochMismatch = !clientEpoch.isNullOrBlank() && clientEpoch != epoch
        val hasLegal = deltas.any { it.collection in legalCollections }
        if (!hasLegal) {
            val state = tenants[tenant] ?: return SnapshotPage(emptyList(), 0L, false)
            val current = state.seq.get()
            val effectiveSince = if (epochMismatch || since < 0L || since > current) 0L else since
            return snapshotFromState(state, effectiveSince, limit)
        }

        val state = tenants.computeIfAbsent(tenant) { TenantState() }
        synchronized(state.writeLock) {
            val preMergeSeq = state.seq.get()
            var accepted = 0
            for (incoming in deltas) {
                if (mergeLocked(state, incoming)) {
                    accepted++
                }
            }
            if (accepted > 0) saveTenantLocked(tenant, state)
            val effectiveSince = if (epochMismatch || since < 0L || since > preMergeSeq) 0L else since
            return snapshotFromState(state, effectiveSince, limit)
        }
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

    private fun snapshotFromState(state: TenantState, effectiveSince: Long, limit: Int): SnapshotPage {
        val current = state.seq.get()
        if (effectiveSince >= current) return SnapshotPage(emptyList(), current, false)
        if (limit <= 0) {
            return SnapshotPage(
                records = emptyList(),
                hostSeq = minOf(effectiveSince, current),
                hasMore = !state.bySeq.tailMap(effectiveSince, false).isEmpty(),
            )
        }
        val est = minOf((current - effectiveSince).coerceIn(0L, limit.toLong()).toInt(), state.recordCount.get().coerceAtLeast(0))
        val result = ArrayList<SyncRecord>(est)
        var lastSeq = effectiveSince
        var hasMore = false
        for ((seq, rec) in state.bySeq.tailMap(effectiveSince, false)) {
            if (result.size >= limit) {
                hasMore = true
                break
            }
            result.add(rec)
            lastSeq = seq
        }
        return SnapshotPage(
            records = result,
            hostSeq = if (hasMore) lastSeq else current.coerceAtLeast(lastSeq),
            hasMore = hasMore,
        )
    }

    /**
     * Delta snapshot: every record with seq > [since], ordered by seq (the cursor
     * contract), batched to [limit] with the exact page cursor and hasMore flag.
     * `since = 0` (or `since > currentSeq`) yields the full snapshot.
     */
    fun snapshotSince(tenant: String, since: Long, limit: Int = SyncLimits.MAX_RECORDS_PER_RESPONSE): SnapshotPage {
        val state = tenants[tenant] ?: return SnapshotPage(emptyList(), 0L, false)
        val current = state.seq.get()
        val effectiveSince = if (since < 0L || since > current) 0L else since
        return snapshotFromState(state, effectiveSince, limit)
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
        tenantPath(tenant)?.let { path ->
            runCatching { Files.deleteIfExists(path) }
        }
    }
}
