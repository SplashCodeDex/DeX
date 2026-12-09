package com.dexstudios.dex.server

import com.dexstudios.dex.server.auth.FixtureIdTokenVerifier
import com.dexstudios.dex.server.auth.GoogleIdTokenVerifierAdapter
import com.dexstudios.dex.server.auth.IdTokenVerifier
import com.dexstudios.dex.server.relay.relayRoutes
import com.dexstudios.dex.server.routes.punchRoutes
import com.dexstudios.dex.server.routes.syncRoutes
import com.dexstudios.dex.server.sync.SyncHostStore
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json

/**
 * The DeX cloud peer (plan 032): streaming E2EE relay + NAT-punch rendezvous + sync host
 * on the self-hosted VPS. Configuration is environment-only (never secrets in git):
 *
 *   DEX_PORT               — listen port            (default 8443)
 *   DEX_DATA_DIR           — persistent directory for metadata-only sync state (optional)
 *   DEX_GOOGLE_CLIENT_ID   — OAuth audience for ID token verification (REQUIRED in prod)
 *   DEX_FIXTURE_AUTH       — "1" enables the fixture verifier; refused unless a dev flag
 *                           is also set. Tests inject their own verifier directly.
 *   DEX_FIXTURE_TOKENS     — dev-only comma-separated `token=sub` pairs loaded only when
 *                           `DEX_FIXTURE_AUTH=1` and `DEX_DEV=1` (and no Google client id).
 */
fun main() {
    val port = System.getenv("DEX_PORT")?.toIntOrNull() ?: 8443
    val clientId = System.getenv("DEX_GOOGLE_CLIENT_ID").orEmpty()
    val dataDir = System.getenv("DEX_DATA_DIR")?.trim()?.takeIf { it.isNotEmpty() }?.let { java.nio.file.Paths.get(it) }

    val verifier: IdTokenVerifier = when {
        clientId.isNotBlank() -> GoogleIdTokenVerifierAdapter(clientId)

        System.getenv("DEX_FIXTURE_AUTH") == "1" && System.getenv("DEX_DEV") == "1" ->
            FixtureIdTokenVerifier(parseFixtureTokens(System.getenv("DEX_FIXTURE_TOKENS")))

        else -> {
            // Refuse to boot without real verification — a silent open relay would be the
            // worst possible failure mode (never-fake-success applies to ops too).
            System.err.println("FATAL: DEX_GOOGLE_CLIENT_ID is required (or DEX_FIXTURE_AUTH=1 + DEX_DEV=1 for local runs)")
            kotlin.system.exitProcess(2)
        }
    }

    val store = SyncHostStore(dataDir)
    embeddedServer(Netty, port = port, host = "0.0.0.0") {
        configureDeXServer(verifier, store)
    }.start(wait = true)
}

internal fun parseFixtureTokens(raw: String?): Map<String, String> {
    if (raw.isNullOrBlank()) return emptyMap()
    val tokens = LinkedHashMap<String, String>()
    for (entry in raw.split(',')) {
        val trimmed = entry.trim()
        if (trimmed.isEmpty()) continue
        val eq = trimmed.indexOf('=')
        if (eq <= 0 || eq >= trimmed.length - 1) continue
        val token = trimmed.substring(0, eq).trim()
        val sub = trimmed.substring(eq + 1).trim()
        if (token.isNotEmpty() && sub.isNotEmpty()) {
            tokens[token] = sub
        }
    }
    return tokens
}

internal fun Application.configureDeXServer(verifier: IdTokenVerifier, store: SyncHostStore = SyncHostStore()) {
    install(ContentNegotiation) {
        json(
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            },
        )
    }
    routing {
        // Unauthenticated liveness probe for Docker/uptime monitors: answers OK
        // whenever the process is serving. Every OTHER route requires auth.
        get("/healthz") {
            call.respondText("ok", io.ktor.http.ContentType.Text.Plain)
        }
        syncRoutes(verifier, store)
        punchRoutes(verifier)
        relayRoutes(verifier)
    }
}
