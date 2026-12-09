package com.dexstudios.dex.server

import com.dexstudios.dex.core.sync.HlcTimestamp
import com.dexstudios.dex.core.sync.SyncCollections
import com.dexstudios.dex.core.sync.SyncEndpoints
import com.dexstudios.dex.core.sync.SyncExchangeRequest
import com.dexstudios.dex.core.sync.SyncExchangeResponse
import com.dexstudios.dex.core.sync.SyncRecord
import com.dexstudios.dex.server.auth.FixtureIdTokenVerifier
import com.dexstudios.dex.server.sync.SyncHostStore
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.InputStream
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.system.exitProcess

/**
 * Deterministic, finite, authenticated HTTP stress workload for profiling `:server`
 * under realistic sync, punch, and relay traffic via `fast-anything` / JFR.
 */
fun main() {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val tokens = (0 until 40).associate { i -> "tok-t$i" to "sub-t$i" }
    val verifier = FixtureIdTokenVerifier(tokens)
    val store = SyncHostStore()

    val port = ServerSocket(0).use { it.localPort }
    val server = embeddedServer(Netty, port = port, host = "127.0.0.1") {
        configureDeXServer(verifier, store)
    }.start(wait = false)

    val client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .build()
    val baseUrl = "http://127.0.0.1:$port"

    try {
        waitForHealthz(client, baseUrl)

        val t0 = System.nanoTime()
        val syncStats = runSyncPhase(client, baseUrl, json)
        val t1 = System.nanoTime()
        val punchStats = runPunchPhase(client, baseUrl)
        val t2 = System.nanoTime()
        val relayStats = runRelayPhase(client, baseUrl, json)
        val t3 = System.nanoTime()

        val syncMs = (t1 - t0) / 1_000_000.0
        val punchMs = (t2 - t1) / 1_000_000.0
        val relayMs = (t3 - t2) / 1_000_000.0
        val totalMs = (t3 - t0) / 1_000_000.0

        println("=== DeX Server Stress Workload Summary ===")
        println("Phase 1 (Sync) : %.1f ms — %s".format(syncMs, syncStats))
        println("Phase 2 (Punch): %.1f ms — %s".format(punchMs, punchStats))
        println("Phase 3 (Relay): %.1f ms — %s".format(relayMs, relayStats))
        println("Total workload : %.1f ms".format(totalMs))
    } finally {
        server.stop(500, 1000)
    }

    exitProcess(0)
}

private fun waitForHealthz(client: HttpClient, baseUrl: String) {
    val deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos()
    val req = HttpRequest.newBuilder(URI.create("$baseUrl/healthz"))
        .timeout(Duration.ofSeconds(2))
        .GET()
        .build()
    while (System.nanoTime() < deadline) {
        try {
            val resp = client.send(req, HttpResponse.BodyHandlers.ofString())
            if (resp.statusCode() == 200 && resp.body() == "ok") return
        } catch (_: Exception) {
            Thread.sleep(50)
        }
    }
    error("Server failed to answer /healthz within 15s")
}

private fun postExchange(client: HttpClient, baseUrl: String, json: Json, token: String, body: SyncExchangeRequest): SyncExchangeResponse {
    val payload = json.encodeToString(SyncExchangeRequest.serializer(), body)
    val req = HttpRequest.newBuilder(URI.create("$baseUrl${SyncEndpoints.EXCHANGE}"))
        .timeout(Duration.ofSeconds(30))
        .header("Authorization", "Bearer $token")
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(payload))
        .build()
    val resp = client.send(req, HttpResponse.BodyHandlers.ofString())
    check(resp.statusCode() == 200) { "Sync exchange failed: status=${resp.statusCode()} body=${resp.body()}" }
    return json.decodeFromString(SyncExchangeResponse.serializer(), resp.body())
}

private fun runSyncPhase(client: HttpClient, baseUrl: String, json: Json): String {
    val collections = listOf(SyncCollections.HISTORY, SyncCollections.SETTINGS, SyncCollections.DEVICES)
    var latestHostSeq = 0L

    // Seed 12,000 records for sub-t0 in 12 batches of 1,000
    for (batch in 0 until 12) {
        val deltas = (0 until 1_000).map { offset ->
            val idx = batch * 1_000 + offset
            val col = collections[idx % collections.size]
            SyncRecord(
                collection = col,
                key = "key-$idx",
                hlc = HlcTimestamp(1_000_000L + idx, 0L),
                deviceId = "dev-seed",
                payload = buildJsonObject {
                    put("alias", "item-$idx")
                    put("seq", idx)
                },
            )
        }
        val resp = postExchange(
            client,
            baseUrl,
            json,
            "tok-t0",
            SyncExchangeRequest(deviceId = "dev-seed", deltas = deltas, sinceHostSeq = latestHostSeq),
        )
        latestHostSeq = resp.hostSeq
    }
    check(latestHostSeq == 12_000L) { "Expected hostSeq=12000 after seeding, got $latestHostSeq" }

    // 20 full bootstrap pulls (sinceHostSeq = 0 -> capped at 5000, hasMore = true)
    repeat(20) {
        val resp = postExchange(
            client,
            baseUrl,
            json,
            "tok-t0",
            SyncExchangeRequest(deviceId = "dev-pull", deltas = emptyList(), sinceHostSeq = 0L),
        )
        check(resp.records.size == 5_000 && resp.hasMore) {
            "Expected 5000 records + hasMore=true, got size=${resp.records.size} hasMore=${resp.hasMore}"
        }
    }

    // 20 incremental delta pulls (last 500 records, hasMore = false)
    val deltaCursor = latestHostSeq - 500L
    repeat(20) {
        val resp = postExchange(
            client,
            baseUrl,
            json,
            "tok-t0",
            SyncExchangeRequest(deviceId = "dev-pull", deltas = emptyList(), sinceHostSeq = deltaCursor),
        )
        check(resp.records.size == 500 && !resp.hasMore) {
            "Expected 500 records + hasMore=false, got size=${resp.records.size} hasMore=${resp.hasMore}"
        }
    }

    // 20 delta-merge + pull requests (100 newer winning writes + 100 stale losing writes each)
    for (round in 0 until 20) {
        val deltas = (0 until 200).map { k ->
            val idx = k
            val col = collections[idx % collections.size]
            val newer = (k % 2 == 0)
            SyncRecord(
                collection = col,
                key = "key-$idx",
                hlc = HlcTimestamp(if (newer) 2_000_000L + round * 1_000L + k else 500L, 0L),
                deviceId = if (newer) "dev-writer" else "dev-stale",
                payload = buildJsonObject {
                    put("alias", "round-$round-$k")
                    put("newer", newer)
                },
            )
        }
        val resp = postExchange(
            client,
            baseUrl,
            json,
            "tok-t0",
            SyncExchangeRequest(deviceId = "dev-writer", deltas = deltas, sinceHostSeq = latestHostSeq),
        )
        check(resp.records.size == 100) { "Expected 100 updated records in round $round, got ${resp.records.size}" }
        latestHostSeq = resp.hostSeq
    }

    // 10 tenant-isolation exchanges on tok-t1 (empty subtree)
    repeat(10) {
        val resp = postExchange(
            client,
            baseUrl,
            json,
            "tok-t1",
            SyncExchangeRequest(deviceId = "dev-bob", deltas = emptyList(), sinceHostSeq = 0L),
        )
        check(resp.records.isEmpty() && resp.hostSeq == 0L) {
            "Tenant isolation failed for tok-t1: size=${resp.records.size} hostSeq=${resp.hostSeq}"
        }
    }

    return "12,000 seeded + 60 sub-t0 exchanges (20 full, 20 delta, 20 merge) + 10 sub-t1 isolation checks (final hostSeq=$latestHostSeq)"
}

private fun runPunchPhase(client: HttpClient, baseUrl: String): String {
    val entries = ArrayList<Triple<String, String, String>>(2_000)

    // Register 2,000 endpoints across tok-t0..tok-t39 (50 per tenant)
    for (t in 0 until 40) {
        val token = "tok-t$t"
        for (i in 0 until 50) {
            val fp = "fp-t$t-$i"
            val ip = "198.51.${t % 250}.${i + 1}"
            val port = 40_000 + i
            val req = HttpRequest.newBuilder(URI.create("$baseUrl/punch/register?fingerprint=$fp&ip=$ip&port=$port"))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer $token")
                .GET()
                .build()
            val resp = client.send(req, HttpResponse.BodyHandlers.ofString())
            check(resp.statusCode() == 200) { "Punch register failed for $fp: status=${resp.statusCode()} body=${resp.body()}" }
            entries.add(Triple(token, fp, "\"ip\":\"$ip\",\"port\":$port"))
        }
    }

    // Resolve 1,500 registered endpoints
    for (k in 0 until 1_500) {
        val (token, fp, expectedFragment) = entries[(k * 7) % entries.size]
        val req = HttpRequest.newBuilder(URI.create("$baseUrl/punch/resolve?fingerprint=$fp"))
            .timeout(Duration.ofSeconds(10))
            .header("Authorization", "Bearer $token")
            .GET()
            .build()
        val resp = client.send(req, HttpResponse.BodyHandlers.ofString())
        check(resp.statusCode() == 200 && resp.body().contains(expectedFragment)) {
            "Punch resolve failed for $fp: status=${resp.statusCode()} body=${resp.body()}"
        }
    }

    return "2,000 registrations + 1,500 resolves across 40 tenants"
}

private fun runRelayPhase(client: HttpClient, baseUrl: String, json: Json): String {
    val streamBytes = 8 * 1024 * 1024
    val payload = ByteArray(streamBytes) { i -> ((i * 31 + 7) and 0xFF).toByte() }
    val pool = Executors.newFixedThreadPool(4)
    var totalStreamed = 0L

    try {
        // 4 rounds x 2 concurrent streams = 8 streams x 8 MiB = 64 MiB
        for (round in 0 until 4) {
            val sessions = (0 until 2).map { s ->
                val openReq = HttpRequest.newBuilder(URI.create("$baseUrl/relay/v1/session?targetDeviceId=target-$round-$s"))
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer tok-t0")
                    .POST(HttpRequest.BodyPublishers.noBody())
                    .build()
                val openResp = client.send(openReq, HttpResponse.BodyHandlers.ofString())
                check(openResp.statusCode() == 200) {
                    "Relay open failed: status=${openResp.statusCode()} body=${openResp.body()}"
                }
                val obj = json.parseToJsonElement(openResp.body()).jsonObject
                obj["sessionId"]!!.jsonPrimitive.content to obj["streamToken"]!!.jsonPrimitive.content
            }

            val tasks = sessions.flatMap { (sid, tok) ->
                val recvTask = Callable<Long> {
                    val getReq = HttpRequest.newBuilder(URI.create("$baseUrl/relay/v1/session/$sid/data"))
                        .timeout(Duration.ofSeconds(30))
                        .header("X-DeX-Stream-Token", tok)
                        .GET()
                        .build()
                    val resp = client.send(getReq, HttpResponse.BodyHandlers.ofInputStream())
                    check(resp.statusCode() == 200) { "Relay GET failed for $sid: status=${resp.statusCode()}" }
                    drainAndCount(resp.body())
                }
                val sendTask = Callable<Long> {
                    val postReq = HttpRequest.newBuilder(URI.create("$baseUrl/relay/v1/session/$sid/data"))
                        .timeout(Duration.ofSeconds(30))
                        .header("X-DeX-Stream-Token", tok)
                        .header("Content-Type", "application/octet-stream")
                        .POST(HttpRequest.BodyPublishers.ofByteArray(payload))
                        .build()
                    val postResp = client.send(postReq, HttpResponse.BodyHandlers.ofString())
                    check(postResp.statusCode() == 200) {
                        "Relay POST data failed for $sid: status=${postResp.statusCode()} body=${postResp.body()}"
                    }

                    val completeReq = HttpRequest.newBuilder(URI.create("$baseUrl/relay/v1/session/$sid/complete"))
                        .timeout(Duration.ofSeconds(10))
                        .header("X-DeX-Stream-Token", tok)
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build()
                    val completeResp = client.send(completeReq, HttpResponse.BodyHandlers.ofString())
                    check(completeResp.statusCode() == 200) {
                        "Relay complete failed for $sid: status=${completeResp.statusCode()} body=${completeResp.body()}"
                    }
                    streamBytes.toLong()
                }
                listOf(pool.submit(recvTask), pool.submit(sendTask))
            }

            for (fut in tasks) {
                val n = fut.get()
                check(n == streamBytes.toLong()) { "Expected $streamBytes bytes, got $n" }
            }
            totalStreamed += 2L * streamBytes
        }
    } finally {
        pool.shutdownNow()
    }

    return "8 streams (2 concurrent x 4 rounds), ${totalStreamed / (1024 * 1024)} MiB total"
}

private fun drainAndCount(input: InputStream): Long {
    val buf = ByteArray(64 * 1024)
    var total = 0L
    input.use { stream ->
        while (true) {
            val read = stream.read(buf)
            if (read <= 0) break
            total += read
        }
    }
    return total
}
