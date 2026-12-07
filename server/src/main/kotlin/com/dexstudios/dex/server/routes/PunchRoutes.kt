package com.dexstudios.dex.server.routes

import com.dexstudios.dex.server.auth.IdTokenVerifier
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * NAT-punch rendezvous for WAN peers (plan 032) — the server-side port of the desktop's
 * /punch/endpoint semantics (DeviceRoutes.kt), moved OFF the desktop so it stays a peer
 * and never a rendezvous bottleneck.
 *
 * LAW (plan 032): trusted-caller-only rules migrate verbatim. BOTH routes require the
 * verified bearer token; the caller's device fingerprint must ALSO match the verified
 * account's registered device set is a client-side concern — at the server we enforce
 * the account boundary (any registered device of the SAME account may resolve another
 * device of that account; a stranger from a different account must never poison the
 * table or learn endpoints).
 *
 * Entries expire 5 minutes after registration (desktop parity) via read-time TTL checks
 * plus throttled periodic sweeps.
 */
internal data class PunchEntry(val tenant: String, val ip: String, val port: Int, val registeredAt: Long)

internal enum class PunchRegisterOutcome { OK, TENANT_CAP_REACHED, TABLE_FULL }

internal const val PUNCH_TTL_MS = 5 * 60 * 1000L

/** Hard bound: one account may never register more than this many punch endpoints. */
internal const val MAX_PUNCH_ENTRIES = 64

/**
 * GLOBAL table bound (plan 032 hardening): the per-tenant cap alone does not bound
 * total memory — a botnet of throwaway accounts could each register their 64 entries
 * and OOM the host. The table itself is bounded; overflow rejects NEW tenants first
 * (existing tenants keep refreshing — an established account is never wedged by junk).
 */
internal const val MAX_PUNCH_TABLE_TOTAL = 10_000

internal class PunchTable(
    private val maxEntriesPerTenant: Int = MAX_PUNCH_ENTRIES,
    private val maxTableTotal: Int = MAX_PUNCH_TABLE_TOTAL,
    private val ttlMs: Long = PUNCH_TTL_MS,
    private val sweepIntervalMs: Long = 1_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val writeLock = Any()
    private val entries = ConcurrentHashMap<String, PunchEntry>()
    private val tenantCounts = ConcurrentHashMap<String, Int>()
    private val lastSweepMs = AtomicLong(0L)

    private fun isStale(entry: PunchEntry, now: Long): Boolean = now - entry.registeredAt > ttlMs

    private fun maybeSweep(now: Long) {
        val prev = lastSweepMs.get()
        if (now - prev >= sweepIntervalMs && lastSweepMs.compareAndSet(prev, now)) {
            synchronized(writeLock) {
                sweepLocked(now)
            }
        }
    }

    private fun sweepLocked(now: Long) {
        lastSweepMs.set(now)
        val iter = entries.entries.iterator()
        while (iter.hasNext()) {
            val (_, entry) = iter.next()
            if (isStale(entry, now)) {
                iter.remove()
                decrementTenantLocked(entry.tenant)
            }
        }
    }

    private fun incrementTenantLocked(tenant: String) {
        tenantCounts[tenant] = (tenantCounts[tenant] ?: 0) + 1
    }

    private fun decrementTenantLocked(tenant: String) {
        val next = (tenantCounts[tenant] ?: 0) - 1
        if (next <= 0) {
            tenantCounts.remove(tenant)
        } else {
            tenantCounts[tenant] = next
        }
    }

    fun register(tenant: String, fingerprint: String, ip: String, port: Int): PunchRegisterOutcome {
        val now = clock()
        maybeSweep(now)
        synchronized(writeLock) {
            var existing = entries[fingerprint]
            if (existing != null && isStale(existing, now)) {
                entries.remove(fingerprint)
                decrementTenantLocked(existing.tenant)
                existing = null
            }

            val isRefresh = existing?.tenant == tenant
            if (!isRefresh && ((tenantCounts[tenant] ?: 0) >= maxEntriesPerTenant || entries.size >= maxTableTotal)) {
                // Reclaim any entries that expired since the last throttled sweep before returning 429.
                sweepLocked(now)
                existing = entries[fingerprint]
                val refreshAfterSweep = existing?.tenant == tenant
                if (!refreshAfterSweep && (tenantCounts[tenant] ?: 0) >= maxEntriesPerTenant) {
                    return PunchRegisterOutcome.TENANT_CAP_REACHED
                }
                if (!refreshAfterSweep && entries.size >= maxTableTotal) {
                    return PunchRegisterOutcome.TABLE_FULL
                }
            }

            if (existing == null) {
                incrementTenantLocked(tenant)
            } else if (existing.tenant != tenant) {
                decrementTenantLocked(existing.tenant)
                incrementTenantLocked(tenant)
            }

            entries[fingerprint] = PunchEntry(tenant, ip, port, now)
            return PunchRegisterOutcome.OK
        }
    }

    fun resolve(tenant: String, fingerprint: String): PunchEntry? {
        val now = clock()
        maybeSweep(now)
        val entry = entries[fingerprint] ?: return null
        if (isStale(entry, now)) {
            synchronized(writeLock) {
                if (entries[fingerprint] == entry) {
                    entries.remove(fingerprint)
                    decrementTenantLocked(entry.tenant)
                }
            }
            return null
        }
        if (entry.tenant != tenant) return null
        return entry
    }

    internal fun size(): Int = entries.size

    internal fun tenantCount(tenant: String): Int = synchronized(writeLock) { tenantCounts[tenant] ?: 0 }
}

private val defaultPunchTable = PunchTable()

fun Route.punchRoutes(verifier: IdTokenVerifier) = punchRoutes(verifier, defaultPunchTable)

internal fun Route.punchRoutes(verifier: IdTokenVerifier, table: PunchTable) {
    route("/punch") {
        get("/register") {
            val bearer = call.request.header("Authorization")?.removePrefix("Bearer ")?.trim()
            if (bearer.isNullOrBlank()) {
                call.respondText("missing bearer token", status = HttpStatusCode.Unauthorized)
                return@get
            }
            val tenant = verifier.verifyToken(bearer)
            if (tenant == null) {
                call.respondText("invalid or expired ID token", status = HttpStatusCode.Unauthorized)
                return@get
            }

            val fingerprint = call.request.queryParameters["fingerprint"]
            val ip = call.request.queryParameters["ip"]
            val port = call.request.queryParameters["port"]?.toIntOrNull()

            if (fingerprint.isNullOrBlank() || fingerprint.length > 256 ||
                ip.isNullOrBlank() || ip.length > 64 ||
                port == null || port !in 1..65535
            ) {
                call.respond(HttpStatusCode.BadRequest)
                return@get
            }

            // Account boundary + DoS bounds: this TENANT's count is capped, and the
            // TABLE total is capped (botnet-of-accounts OOM guard — new tenants are
            // rejected first; established tenants keep refreshing).
            when (table.register(tenant, fingerprint, ip, port)) {
                PunchRegisterOutcome.TENANT_CAP_REACHED -> {
                    call.respondText("punch table cap reached", status = HttpStatusCode.TooManyRequests)
                    return@get
                }

                PunchRegisterOutcome.TABLE_FULL -> {
                    call.respondText("punch table full", status = HttpStatusCode.TooManyRequests)
                    return@get
                }

                PunchRegisterOutcome.OK -> {
                    // Self-contained JSON: no ContentNegotiation dependency, so the route
                    // behaves identically with or without the plugin installed.
                    call.respondText(
                        """{"fingerprint":"$fingerprint","ip":"$ip","port":$port}""",
                        ContentType.Application.Json,
                    )
                }
            }
        }

        get("/resolve") {
            val bearer = call.request.header("Authorization")?.removePrefix("Bearer ")?.trim()
            if (bearer.isNullOrBlank()) {
                call.respondText("missing bearer token", status = HttpStatusCode.Unauthorized)
                return@get
            }
            val tenant = verifier.verifyToken(bearer)
            if (tenant == null) {
                call.respondText("invalid or expired ID token", status = HttpStatusCode.Unauthorized)
                return@get
            }

            val fingerprint = call.request.queryParameters["fingerprint"]
            if (fingerprint.isNullOrBlank()) {
                call.respond(HttpStatusCode.BadRequest)
                return@get
            }

            val entry = table.resolve(tenant, fingerprint)
            if (entry == null) {
                // Unknown, expired, or cross-account: indistinguishable to the caller (no oracle).
                call.respond(HttpStatusCode.NotFound)
            } else {
                call.respondText(
                    """{"fingerprint":"$fingerprint","ip":"${entry.ip}","port":${entry.port}}""",
                    ContentType.Application.Json,
                )
            }
        }
    }
}
