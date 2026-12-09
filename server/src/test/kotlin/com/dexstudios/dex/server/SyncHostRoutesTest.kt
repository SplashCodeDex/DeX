package com.dexstudios.dex.server

import com.dexstudios.dex.core.sync.HlcTimestamp
import com.dexstudios.dex.core.sync.SyncCollections
import com.dexstudios.dex.core.sync.SyncEndpoints
import com.dexstudios.dex.core.sync.SyncExchangeRequest
import com.dexstudios.dex.core.sync.SyncExchangeResponse
import com.dexstudios.dex.core.sync.SyncRecord
import com.dexstudios.dex.server.auth.FixtureIdTokenVerifier
import com.dexstudios.dex.server.auth.IdTokenVerifier
import com.dexstudios.dex.server.routes.syncRoutes
import com.dexstudios.dex.server.sync.SyncHostStore
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Plan 032 contract suite for the sync host surface: auth gates, tenant isolation,
 * the deterministic HLC-LWW merge law (same [SyncRecord.supersedes] every peer uses),
 * and legal-collection enforcement.
 */
class SyncHostRoutesTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val verifier: IdTokenVerifier = FixtureIdTokenVerifier(
        mapOf(
            "token-alice" to "sub-alice",
            "token-bob" to "sub-bob",
        ),
    )

    private fun Application.installSync(store: SyncHostStore) {
        install(ContentNegotiation) { json(json) }
        routing { syncRoutes(verifier, store) }
    }

    private fun payload(alias: String) = buildJsonObject { put("alias", alias) }

    private fun record(collection: String = SyncCollections.SETTINGS, key: String, physical: Long, deviceId: String, alias: String? = "x") =
        SyncRecord(collection, key, HlcTimestamp(physical, 0L), deviceId, alias?.let { buildJsonObject { put("alias", it) } })

    private suspend fun io.ktor.client.HttpClient.push(token: String, vararg deltas: SyncRecord): String {
        val response = post(SyncEndpoints.EXCHANGE) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(json.encodeToString(SyncExchangeRequest.serializer(), SyncExchangeRequest("device-a", deltas.toList())))
        }
        return response.bodyAsText()
    }

    private suspend fun io.ktor.client.HttpClient.pushSince(token: String, sinceHostSeq: Long): String {
        val response = post(SyncEndpoints.EXCHANGE) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(
                json.encodeToString(
                    SyncExchangeRequest.serializer(),
                    SyncExchangeRequest("device-a", emptyList(), sinceHostSeq = sinceHostSeq),
                ),
            )
        }
        return response.bodyAsText()
    }

    @Test
    fun `exchange without bearer is rejected`() = testApplication {
        val store = SyncHostStore()
        application { installSync(store) }

        val response = client.post(SyncEndpoints.EXCHANGE) {
            contentType(ContentType.Application.Json)
            setBody("""{"deviceId":"d","deltas":[]}""")
        }
        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test
    fun `exchange with invalid token is rejected`() = testApplication {
        val store = SyncHostStore()
        application { installSync(store) }

        val response = client.post(SyncEndpoints.EXCHANGE) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer forged-token")
            setBody("""{"deviceId":"d","deltas":[]}""")
        }
        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test
    fun `authenticated exchange stores deltas and echoes the snapshot`() = testApplication {
        val store = SyncHostStore()
        application { installSync(store) }

        val delta = record(key = "theme", physical = 1_000L, deviceId = "device-a", alias = "dark")
        val body = client.push("token-alice", delta)

        val echoed = json.decodeFromString(SyncExchangeResponse.serializer(), body)
        assertEquals(listOf(delta), echoed.records)
        assertEquals(delta, store.record("sub-alice", SyncCollections.SETTINGS, "theme"))
    }

    @Test
    fun `tenants are isolated - bobs token never sees alices subtree`() = testApplication {
        val store = SyncHostStore()
        application { installSync(store) }

        val aliceRecord = record(key = "theme", physical = 1_000L, deviceId = "device-a", alias = "dark")
        client.push("token-alice", aliceRecord)

        // Bob exchanges: his snapshot must NOT contain Alice's record.
        val bobBody = client.push("token-bob")
        val bobSnapshot = json.decodeFromString(SyncExchangeResponse.serializer(), bobBody)
        assertTrue(bobSnapshot.records.none { it.key == "theme" }, "cross-tenant leak")
        assertNull(store.record("sub-bob", SyncCollections.SETTINGS, "theme"))
    }

    @Test
    fun `the host applies the same supersedes law as every peer`() = testApplication {
        val store = SyncHostStore()
        application { installSync(store) }

        val older = record(key = "theme", physical = 1_000L, deviceId = "device-a", alias = "old")
        val newer = record(key = "theme", physical = 2_000L, deviceId = "device-a", alias = "new")
        val staleResend = older.copy(deviceId = "device-b")

        client.push("token-alice", older)
        client.push("token-alice", newer)
        client.push("token-alice", staleResend) // delayed re-delivery of the superseded record

        val stored = store.record("sub-alice", SyncCollections.SETTINGS, "theme")
        assertEquals("new", (stored?.payload as? JsonObject)?.get("alias")?.let { (it as kotlinx.serialization.json.JsonPrimitive).content })
    }

    @Test
    fun `illegal collections are dropped at the door`() = testApplication {
        val store = SyncHostStore()
        application { installSync(store) }

        val evil = record(collection = "clipboard-content", key = "c1", physical = 1_000L, deviceId = "device-a")
        client.push("token-alice", evil)

        assertNull(store.record("sub-alice", "clipboard-content", "c1"))
    }

    @Test
    fun `an up-to-date cursor yields an empty delta window instead of the full snapshot`() = testApplication {
        val store = SyncHostStore()
        application { installSync(store) }

        // Alice writes two records; the full snapshot path sees both.
        val r1 = record(key = "theme", physical = 1_000L, deviceId = "device-a", alias = "dark")
        val r2 = record(key = "alias", physical = 1_100L, deviceId = "device-a", alias = "Pixel")
        client.push("token-alice", r1, r2)
        val first = json.decodeFromString(SyncExchangeResponse.serializer(), client.push("token-alice"))
        assertEquals(2, first.records.size, "no cursor = full snapshot")

        // No new writes: the next exchange with the returned cursor gets NOTHING.
        val idle = json.decodeFromString(
            SyncExchangeResponse.serializer(),
            client.pushSince("token-alice", sinceHostSeq = first.hostSeq),
        )
        assertEquals(0, idle.records.size, "an up-to-date client's exchange is a no-op pull")
        assertEquals(first.hostSeq, idle.hostSeq)

        // One new write: exactly that record arrives.
        val r3 = record(key = "locale", physical = 2_000L, deviceId = "device-a", alias = "en-US")
        client.push("token-alice", r3)
        val delta = json.decodeFromString(
            SyncExchangeResponse.serializer(),
            client.pushSince("token-alice", sinceHostSeq = first.hostSeq),
        )
        assertEquals(listOf("locale"), delta.records.map { it.key }, "delta windows return only newer records")
    }

    @Test
    fun `parseFixtureTokens handles blank, valid, and malformed entries`() {
        assertEquals(emptyMap(), parseFixtureTokens(null))
        assertEquals(emptyMap(), parseFixtureTokens("   "))
        assertEquals(
            mapOf("tok-a" to "sub-a", "tok-b" to "sub=b"),
            parseFixtureTokens(" tok-a = sub-a , , badentry , =missingKey , missingVal= , tok-b=sub=b "),
        )
    }

    @Test
    fun `SyncHostStore superseding a key removes old seq and avoids duplicate keys`() {
        val store = SyncHostStore()
        val r1 = record(key = "k1", physical = 100L, deviceId = "dev-a", alias = "v1")
        val r2 = record(key = "k2", physical = 200L, deviceId = "dev-a", alias = "v2")
        val r1Updated = record(key = "k1", physical = 300L, deviceId = "dev-a", alias = "v1-new")

        assertTrue(store.merge("sub-a", r1))
        assertTrue(store.merge("sub-a", r2))
        assertTrue(store.merge("sub-a", r1Updated))

        assertEquals(3L, store.currentSeq("sub-a"))
        assertEquals(listOf(r2, r1Updated), store.snapshot("sub-a"))
        val page = store.snapshotSince("sub-a", since = 0L)
        assertEquals(listOf(r2, r1Updated), page.records)
        assertEquals(3L, page.hostSeq)
        assertTrue(!page.hasMore)
    }

    @Test
    fun `SyncHostStore snapshotSince paginates strictly ascending seq and handles currentSeq`() {
        val store = SyncHostStore()
        val items = (1..10).map { i ->
            record(key = "k-$i", physical = i * 100L, deviceId = "dev-a", alias = "v-$i")
        }
        assertEquals(10, store.mergeAll("sub-a", items))

        val page1 = store.snapshotSince("sub-a", since = 0L, limit = 3)
        assertEquals(items.subList(0, 3), page1.records)
        assertEquals(3L, page1.hostSeq)
        assertTrue(page1.hasMore)

        val page2 = store.snapshotSince("sub-a", since = page1.hostSeq, limit = 3)
        assertEquals(items.subList(3, 6), page2.records)
        assertEquals(6L, page2.hostSeq)
        assertTrue(page2.hasMore)

        val page3 = store.snapshotSince("sub-a", since = page2.hostSeq, limit = 3)
        assertEquals(items.subList(6, 9), page3.records)
        assertEquals(9L, page3.hostSeq)
        assertTrue(page3.hasMore)

        val page4 = store.snapshotSince("sub-a", since = page3.hostSeq, limit = 3)
        assertEquals(items.subList(9, 10), page4.records)
        assertEquals(10L, page4.hostSeq)
        assertTrue(!page4.hasMore)

        val tip = store.snapshotSince("sub-a", since = store.currentSeq("sub-a"), limit = 3)
        assertTrue(tip.records.isEmpty())
        assertEquals(10L, tip.hostSeq)
        assertTrue(!tip.hasMore)
    }

    @Test
    fun `SyncHostStore enforces MAX_RECORDS_PER_TENANT while allowing existing key updates`() {
        val store = SyncHostStore()
        val batchSize = 1_000
        for (b in 0 until SyncHostStore.MAX_RECORDS_PER_TENANT / batchSize) {
            val batch = (0 until batchSize).map { offset ->
                val idx = b * batchSize + offset
                record(key = "key-$idx", physical = 1_000L + idx, deviceId = "dev-a", alias = "v-$idx")
            }
            assertEquals(batchSize, store.mergeAll("sub-cap", batch))
        }

        // 20,001st distinct key must be rejected.
        val overflow = record(key = "key-overflow", physical = 50_000L, deviceId = "dev-a", alias = "overflow")
        assertTrue(!store.merge("sub-cap", overflow))
        assertNull(store.record("sub-cap", SyncCollections.SETTINGS, "key-overflow"))

        // Updating an existing key must still succeed even at cap.
        val updateExisting = record(key = "key-0", physical = 99_999L, deviceId = "dev-a", alias = "updated")
        assertTrue(store.merge("sub-cap", updateExisting))
        assertEquals(updateExisting, store.record("sub-cap", SyncCollections.SETTINGS, "key-0"))
    }

    @Test
    fun `SyncHostStore supports concurrent mergeAll and snapshotSince without loss or errors`() {
        val store = SyncHostStore()
        val distinctKeys = 100
        val pool = java.util.concurrent.Executors.newFixedThreadPool(6)
        try {
            val writers = (0 until 4).map { writerId ->
                java.util.concurrent.Callable<Unit> {
                    for (round in 1..20) {
                        val deltas = (0 until 50).map { j ->
                            val k = (writerId * 25 + j) % distinctKeys
                            record(
                                key = "k-$k",
                                physical = round * 1_000L + writerId,
                                deviceId = "dev-$writerId",
                                alias = "w$writerId-r$round",
                            )
                        }
                        store.mergeAll("sub-conc", deltas)
                    }
                }
            }
            val readers = (0 until 2).map {
                java.util.concurrent.Callable<Unit> {
                    repeat(100) {
                        val page = store.snapshotSince("sub-conc", since = 0L, limit = 250)
                        assertTrue(page.records.size <= 250)
                    }
                }
            }
            val futures = (writers + readers).map { pool.submit(it) }
            futures.forEach { it.get() }
        } finally {
            pool.shutdownNow()
        }

        val finalSnap = store.snapshot("sub-conc")
        assertEquals(distinctKeys, finalSnap.size)
        assertEquals(finalSnap.size, finalSnap.map { it.key }.toSet().size)
    }

    @Test
    fun `pagination over 5000 records delivers all pages without drops`() = testApplication {
        val store = SyncHostStore()
        application { installSync(store) }

        for (batchIdx in 0 until 6) {
            val count = if (batchIdx < 5) 1_000 else 2
            val deltas = (0 until count).map { i ->
                record(collection = SyncCollections.HISTORY, key = "k-$batchIdx-$i", physical = 1_000L + batchIdx, deviceId = "dev-b", alias = "v-$i")
            }
            client.push("token-alice", *deltas.toTypedArray())
        }

        val p1 = json.decodeFromString(SyncExchangeResponse.serializer(), client.pushSince("token-alice", 0L))
        assertEquals(5_000, p1.records.size)
        assertTrue(p1.hasMore)
        assertEquals(5_000L, p1.hostSeq)

        val p2 = json.decodeFromString(SyncExchangeResponse.serializer(), client.pushSince("token-alice", p1.hostSeq))
        assertEquals(2, p2.records.size)
        assertTrue(!p2.hasMore)
        assertEquals(5_002L, p2.hostSeq)
        assertEquals(5_002, (p1.records + p2.records).map { it.key }.toSet().size)
    }

    @Test
    fun `server restart without persistence recovers stale client cursor and epoch mismatch`() {
        val store1 = SyncHostStore()
        val epoch1 = store1.epoch
        val deltas5 = (0 until 5).map { i -> record(key = "s-$i", physical = 1_000L + i, deviceId = "dev-a") }
        val r1 = store1.exchangeDeltas("sub-alice", deltas5, since = 0L)
        assertEquals(5L, r1.hostSeq)

        val store2 = SyncHostStore()
        val deltas2 = (0 until 2).map { i -> record(key = "n-$i", physical = 2_000L + i, deviceId = "dev-b") }
        store2.exchangeDeltas("sub-alice", deltas2, since = 0L)

        // Legacy client without hostEpoch: since=5 > seq=2 must still return both records.
        val legacyCatchup = store2.exchangeDeltas("sub-alice", emptyList(), since = 5L)
        assertEquals(2, legacyCatchup.records.size)
        assertEquals(2L, legacyCatchup.hostSeq)

        // Even after dev-b pushes 10 more records (seq=12 > 5), stale hostEpoch triggers full catch-up.
        val deltas10 = (0 until 10).map { i -> record(key = "m-$i", physical = 3_000L + i, deviceId = "dev-b") }
        store2.exchangeDeltas("sub-alice", deltas10, since = 2L)
        val epochCatchup = store2.exchangeDeltas("sub-alice", emptyList(), since = 5L, clientEpoch = epoch1)
        assertEquals(12, epochCatchup.records.size)
        assertEquals(12L, epochCatchup.hostSeq)
    }

    @Test
    fun `persistent SyncHostStore preserves epoch, cursor, and records across reopen`() {
        val dir = java.nio.file.Files.createTempDirectory("dex_kotlin_sync_persist")
        try {
            val store1 = SyncHostStore(dir)
            val epoch1 = store1.epoch
            val deltas5 = (0 until 5).map { i -> record(key = "p-$i", physical = 1_000L + i, deviceId = "dev-a") }
            val r1 = store1.exchangeDeltas("sub-alice", deltas5, since = 0L)
            assertEquals(5L, r1.hostSeq)

            val store2 = SyncHostStore(dir)
            assertEquals(epoch1, store2.epoch)
            val deltas2 = (0 until 2).map { i -> record(key = "q-$i", physical = 2_000L + i, deviceId = "dev-b") }
            val r2 = store2.exchangeDeltas("sub-alice", deltas2, since = 5L, clientEpoch = epoch1)
            assertEquals(2, r2.records.size)
            assertEquals(7L, r2.hostSeq)
            assertEquals(7, store2.snapshot("sub-alice").size)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
