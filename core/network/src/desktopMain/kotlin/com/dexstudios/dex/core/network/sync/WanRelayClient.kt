package com.dexstudios.dex.core.network.sync

import com.dexstudios.dex.core.network.RelayCrypto
import com.dexstudios.dex.core.protocol.FieldNames
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.InputStream
import java.io.OutputStream

/**
 * Desktop WAN relay client (plan 032): orchestrates an E2EE transfer through the cloud
 * relay. THE LAW: content is sealed with [RelayCrypto] BEFORE the first byte leaves this
 * process — the relay (and anyone observing it) only ever sees opaque bytes.
 *
 * Wire framing: each sealed chunk is prefixed with its 4-byte big-endian length before
 * it enters the relay stream. The relay forwards the framing verbatim — it learns only
 * chunk sizes (which it already accounts for quota-wise), never content.
 *
 * Memory discipline: BOTH halves stream — the sender reads the source in [CHUNK_SIZE]
 * pieces and the receiver decrypts frame-by-frame straight to [OutputStream]. Neither
 * side ever holds the whole file (a 10 GiB WAN transfer must cost KiB, not GiB).
 *
 * Auth: caller supplies the live Google ID token + relay base URL (settings).
 */
class WanRelayClient(private val client: HttpClient, private val baseUrlProvider: () -> String, private val tokenProvider: suspend () -> String) {
    private val json = Json { ignoreUnknownKeys = true }

    companion object {
        /** Plaintext bytes per sealed chunk (server quota accounts the sealed size). */
        const val CHUNK_SIZE = 256 * 1024

        /** Length-prefix bytes framing every sealed chunk. */
        const val LENGTH_PREFIX_BYTES = 4

        /** Upper bound of a legal frame: sealed chunk = nonce + tag + CHUNK_SIZE plaintext. */
        const val MAX_FRAME_BYTES = CHUNK_SIZE + RelayCrypto.NONCE_LENGTH_BYTES + 64

        /** Control-plane timeout: session open/complete/close + per-frame pushes. */
        const val REQUEST_TIMEOUT_MS = 120_000L

        /**
         * Streaming download guards: connect + inactivity bounds ONLY — a whole-request
         * timeout would abort any transfer whose total duration exceeds it (a multi-GB
         * file over a slow uplink legitimately runs for hours). The 60s socket timeout
         * still catches a dead relay mid-stream; the server's session TTLs bound runaway.
         */
        const val STREAM_CONNECT_TIMEOUT_MS = 10_000L

        const val STREAM_SOCKET_TIMEOUT_MS = 60_000L

        /** Hard ciphertext cap for Pro WAN Control Mailbox items (256 KiB, matching server/rust). */
        const val MAX_MAILBOX_CIPHERTEXT_BYTES = 256 * 1024

        /** Hard TTL cap for Pro WAN Control Mailbox items (24 hours, matching server/rust). */
        const val MAX_MAILBOX_TTL_MS = 24L * 60L * 60L * 1000L
    }

    /** A relay session opened for one E2EE transfer. */
    data class RelaySession(val sessionId: String, val streamToken: String, val targetDeviceId: String)

    /** Opens a relay session for a transfer toward [targetDeviceId]. */
    suspend fun openSession(targetDeviceId: String): RelaySession {
        val base = baseUrlProvider().trim().trimEnd('/')
        require(base.isNotBlank()) { "no relay host configured (Settings)" }
        require(targetDeviceId.isNotBlank()) { "targetDeviceId required" }
        val token = tokenProvider()
        require(token.isNotBlank()) { "sign in required for WAN relay" }

        val response = client.post("$base/relay/v1/session?targetDeviceId=$targetDeviceId") {
            header(HttpHeaders.Authorization, "Bearer $token")
            timeout { requestTimeoutMillis = REQUEST_TIMEOUT_MS }
        }
        if (!response.status.isSuccess()) {
            throw IllegalStateException("relay session open failed: HTTP ${response.status.value}")
        }
        val body = json.parseToJsonElement(response.bodyAsText()).jsonObject
        val sessionId = body[FieldNames.SESSION_ID]?.jsonPrimitive?.content
            ?: throw IllegalStateException("relay session response missing sessionId")
        val streamToken = body[FieldNames.STREAM_TOKEN]?.jsonPrimitive?.content
            ?: throw IllegalStateException("relay session response missing streamToken")
        return RelaySession(sessionId, streamToken, targetDeviceId)
    }

    /**
     * Sender half: streams [input] into the relay as [len][sealed] frames, then signals
     * completion so the receiver's drain terminates. On FAILURE the session is closed
     * (never completed — completing a partial stream would let the receiver accept a
     * truncated file as complete). The session key derives from [pairedToken] +
     * sessionId — never transmitted.
     */
    suspend fun upload(session: RelaySession, pairedToken: String, input: InputStream, onProgress: (bytesSent: Long) -> Unit = {}) {
        require(pairedToken.isNotBlank()) { "paired token required — unpaired devices cannot relay" }
        val key = RelayCrypto.deriveSessionKey(pairedToken, session.sessionId)
        val base = baseUrlProvider().trim().trimEnd('/')
        val buffer = ByteArray(CHUNK_SIZE)
        val fullFrameSize = LENGTH_PREFIX_BYTES + RelayCrypto.NONCE_LENGTH_BYTES + CHUNK_SIZE + RelayCrypto.TAG_LENGTH_BYTES
        val frameBuffer = ByteArray(fullFrameSize)
        var total = 0L
        var seq = 0L
        try {
            while (true) {
                var read = 0
                while (read < buffer.size) {
                    val n = input.read(buffer, read, buffer.size - read)
                    if (n == -1) break
                    if (n > 0) {
                        read += n
                    }
                }
                if (read == 0) break
                // Frame-sequenced AEAD written straight after the 4-byte length prefix.
                val sealedLen = RelayCrypto.sealFrameInto(
                    key = key,
                    seq = seq,
                    plaintext = buffer,
                    plaintextOffset = 0,
                    plaintextLength = read,
                    out = frameBuffer,
                    outOffset = LENGTH_PREFIX_BYTES,
                )
                frameBuffer[0] = (sealedLen ushr 24).toByte()
                frameBuffer[1] = (sealedLen ushr 16).toByte()
                frameBuffer[2] = (sealedLen ushr 8).toByte()
                frameBuffer[3] = sealedLen.toByte()
                val totalFrameLen = LENGTH_PREFIX_BYTES + sealedLen
                val payload = if (totalFrameLen == frameBuffer.size) frameBuffer else frameBuffer.copyOf(totalFrameLen)
                if (!relayPush(base, session, payload)) {
                    throw IllegalStateException("relay upload rejected mid-stream (quota or TTL)")
                }
                seq++
                total += read
                onProgress(total)
            }
            // Only a fully-pushed stream is completed; the receiver then finishes cleanly.
            if (!signalComplete(base, session)) {
                throw IllegalStateException("relay completion signal failed")
            }
        } catch (e: Exception) {
            // Failure path: hard-close so no receiver can mistake a partial stream for a
            // complete one, and the tenant's session quota is released at once.
            runCatching { closeSession(session) }
            throw e
        }
    }

    /** Tells the relay the sender's stream is finished (closes the frame channel). */
    private suspend fun signalComplete(base: String, session: RelaySession): Boolean = try {
        val response = client.post("$base/relay/v1/session/${session.sessionId}/complete") {
            header("X-DeX-Stream-Token", session.streamToken)
            timeout { requestTimeoutMillis = REQUEST_TIMEOUT_MS }
        }
        response.status.isSuccess()
    } catch (_: Exception) {
        false
    }

    /** Hard session teardown (quota release after failed transfers). Idempotent; best-effort. */
    suspend fun closeSession(session: RelaySession) {
        val base = baseUrlProvider().trim().trimEnd('/')
        runCatching {
            client.post("$base/relay/v1/session/${session.sessionId}/close") {
                header("X-DeX-Stream-Token", session.streamToken)
                timeout { requestTimeoutMillis = REQUEST_TIMEOUT_MS }
            }
        }
    }

    /**
     * Receiver half: pulls the opaque frame stream for [session] and writes opened
     * plaintext to [output] FRAME BY FRAME — the whole file is never held in memory.
     * A [com.dexstudios.dex.core.network.RelayCryptoException] (tamper / wrong key /
     * truncation / hostile framing) aborts; the partial output is the caller's to discard.
     */
    suspend fun download(session: RelaySession, pairedToken: String, output: OutputStream, maxBytes: Long = -1L, onProgress: (bytesReceived: Long) -> Unit = {}) {
        require(pairedToken.isNotBlank()) { "paired token required — unpaired devices cannot relay" }
        val key = RelayCrypto.deriveSessionKey(pairedToken, session.sessionId)
        val base = baseUrlProvider().trim().trimEnd('/')
        val response = client.get("$base/relay/v1/session/${session.sessionId}/data") {
            header("X-DeX-Stream-Token", session.streamToken)
            // Streaming guards: connect + inactivity only (a multi-GB pull can legally
            // run for hours; a whole-request timeout here would kill it mid-stream).
            timeout {
                connectTimeoutMillis = STREAM_CONNECT_TIMEOUT_MS
                socketTimeoutMillis = STREAM_SOCKET_TIMEOUT_MS
                requestTimeoutMillis = null
            }
        }
        if (!response.status.isSuccess()) {
            throw IllegalStateException("relay download failed: HTTP ${response.status.value}")
        }
        val channel: ByteReadChannel = response.bodyAsChannel()
        val prefixBuf = ByteArray(LENGTH_PREFIX_BYTES)
        val sealedBuf = ByteArray(MAX_FRAME_BYTES)
        val plainBuf = ByteArray(MAX_FRAME_BYTES)
        var received = 0L
        var expectedSeq = 0L
        while (true) {
            if (!channel.readExactIntoOrNull(prefixBuf, LENGTH_PREFIX_BYTES)) {
                break // clean EOF between frames: the sender completed the stream
            }
            val frameLength = decodeFrameLength(prefixBuf)
            if (frameLength <= 0 || frameLength > MAX_FRAME_BYTES) {
                throw com.dexstudios.dex.core.network.RelayCryptoException("hostile frame length: $frameLength")
            }
            if (!channel.readExactIntoOrNull(sealedBuf, frameLength)) {
                throw com.dexstudios.dex.core.network.RelayCryptoException("relay stream ended mid-frame")
            }
            // Sequenced open: duplicate/reordered/gapped frames fail authentication.
            val plainLen = RelayCrypto.openFrameInto(key, expectedSeq, sealedBuf, 0, frameLength, plainBuf, 0)
            output.write(plainBuf, 0, plainLen)
            expectedSeq++
            received += plainLen
            if (maxBytes >= 0L && received > maxBytes) {
                throw IllegalStateException("relay stream exceeded expected size: $received > $maxBytes")
            }
            onProgress(received)
        }
    }

    /** Reads exactly [count] bytes into [dst]; false on clean EOF before ANY byte (stream end). */
    private suspend fun ByteReadChannel.readExactIntoOrNull(dst: ByteArray, count: Int): Boolean {
        var filled = 0
        while (filled < count) {
            val n = readAvailable(dst, filled, count - filled)
            if (n == -1) {
                if (filled == 0) return false
                throw com.dexstudios.dex.core.network.RelayCryptoException("relay stream ended mid-frame")
            }
            filled += n
        }
        return true
    }

    private fun decodeFrameLength(prefix: ByteArray): Int = ((prefix[0].toInt() and 0xFF) shl 24) or
        ((prefix[1].toInt() and 0xFF) shl 16) or
        ((prefix[2].toInt() and 0xFF) shl 8) or
        (prefix[3].toInt() and 0xFF)

    private suspend fun relayPush(base: String, session: RelaySession, frame: ByteArray): Boolean = try {
        val response = client.post("$base/relay/v1/session/${session.sessionId}/data") {
            header("X-DeX-Stream-Token", session.streamToken)
            contentType(ContentType.Application.OctetStream)
            setBody(frame)
            timeout { requestTimeoutMillis = REQUEST_TIMEOUT_MS }
        }
        response.status.isSuccess()
    } catch (_: Exception) {
        false
    }

    /** Decrypted control mailbox item received via [drainControlMailbox]. */
    data class DecryptedMailboxItem(
        val id: String,
        val senderFingerprint: String,
        val recipientFingerprint: String,
        val kind: String,
        val plaintextUtf8: String,
        val createdAtMs: Long,
        val expiresAtMs: Long,
    )

    /**
     * Pro WAN Offline-Queue E2EE Control Mailbox enqueue (`POST /relay/v1/mailbox/enqueue`).
     *
     * THE LAW: [plaintextEnvelopeJson] is sealed with AES-256-GCM ([RelayCrypto]) BEFORE leaving
     * this device; only opaque `ciphertextB64` travels to the cloud relay.
     */
    suspend fun enqueueControlMailbox(
        itemId: String,
        senderFingerprint: String,
        recipientFingerprint: String,
        kind: String,
        plaintextEnvelopeJson: String,
        pairedToken: String,
        ttlMs: Long? = null,
    ): Boolean {
        val base = baseUrlProvider().trim().trimEnd('/')
        if (base.isBlank() || itemId.isBlank() || senderFingerprint.isBlank() || recipientFingerprint.isBlank() || pairedToken.isBlank()) {
            return false
        }
        val token = tokenProvider()
        if (token.isBlank()) return false

        val plainBytes = plaintextEnvelopeJson.encodeToByteArray()
        val key = RelayCrypto.deriveSessionKey(pairedToken, "mailbox:$itemId")
        val maxCiphertext = MAX_MAILBOX_CIPHERTEXT_BYTES
        val expectedSealedSize = RelayCrypto.NONCE_LENGTH_BYTES + plainBytes.size + RelayCrypto.TAG_LENGTH_BYTES
        if (expectedSealedSize > maxCiphertext) return false

        val sealedBuf = ByteArray(expectedSealedSize)
        val sealedLen = RelayCrypto.sealFrameInto(
            key = key,
            seq = 0L,
            plaintext = plainBytes,
            plaintextOffset = 0,
            plaintextLength = plainBytes.size,
            out = sealedBuf,
            outOffset = 0,
        )
        if (sealedLen > maxCiphertext) return false
        val ciphertextB64 = java.util.Base64.getEncoder().encodeToString(sealedBuf.copyOf(sealedLen))

        val effectiveTtlMs = ttlMs?.coerceIn(1L, MAX_MAILBOX_TTL_MS)
        val bodyJson = buildJsonObject {
            put("itemId", itemId)
            put("senderFingerprint", senderFingerprint)
            put("recipientFingerprint", recipientFingerprint)
            put("kind", kind)
            put("ciphertextB64", ciphertextB64)
            if (effectiveTtlMs != null) {
                put("ttlMs", effectiveTtlMs)
            }
        }.toString()

        return runCatching {
            val response = client.post("$base/relay/v1/mailbox/enqueue") {
                header(HttpHeaders.Authorization, "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody(bodyJson)
                timeout { requestTimeoutMillis = REQUEST_TIMEOUT_MS }
            }
            response.status.isSuccess()
        }.getOrDefault(false)
    }

    /**
     * Drains and locally decrypts pending E2EE control mailbox items for [recipientFingerprint]
     * (`GET /relay/v1/mailbox/drain`). Items that fail AEAD authentication are skipped safely.
     */
    suspend fun drainControlMailbox(recipientFingerprint: String, pairedTokenForSender: (senderFingerprint: String) -> String?, limit: Int = 50): List<DecryptedMailboxItem> {
        val base = baseUrlProvider().trim().trimEnd('/')
        if (base.isBlank() || recipientFingerprint.isBlank()) return emptyList()
        val token = tokenProvider()
        if (token.isBlank()) return emptyList()

        val encodedRecipient = java.net.URLEncoder.encode(recipientFingerprint, "UTF-8")
        val boundedLimit = limit.coerceIn(1, 100)
        val responseText = runCatching {
            val response = client.get("$base/relay/v1/mailbox/drain?recipientFingerprint=$encodedRecipient&limit=$boundedLimit") {
                header(HttpHeaders.Authorization, "Bearer $token")
                timeout { requestTimeoutMillis = REQUEST_TIMEOUT_MS }
            }
            if (response.status.isSuccess()) response.bodyAsText() else null
        }.getOrNull() ?: return emptyList()

        val root = runCatching { json.parseToJsonElement(responseText).jsonObject }.getOrNull() ?: return emptyList()
        val itemsArray = root["items"] as? JsonArray ?: return emptyList()
        val results = mutableListOf<DecryptedMailboxItem>()
        for (elem in itemsArray) {
            val obj = elem as? JsonObject ?: continue
            val id = obj["id"]?.jsonPrimitive?.content ?: continue
            val senderFp = obj["senderFingerprint"]?.jsonPrimitive?.content ?: continue
            val recipientFp = obj["recipientFingerprint"]?.jsonPrimitive?.content ?: recipientFingerprint
            val kind = obj["kind"]?.jsonPrimitive?.content ?: "control"
            val ciphertextB64 = obj["ciphertextB64"]?.jsonPrimitive?.content ?: continue
            val createdAtMs = obj["createdAtMs"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
            val expiresAtMs = obj["expiresAtMs"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
            val pairedToken = pairedTokenForSender(senderFp)?.takeIf { it.isNotBlank() } ?: continue

            val sealed = runCatching { java.util.Base64.getDecoder().decode(ciphertextB64) }.getOrNull() ?: continue
            if (sealed.size < RelayCrypto.NONCE_LENGTH_BYTES + RelayCrypto.TAG_LENGTH_BYTES) continue
            val key = RelayCrypto.deriveSessionKey(pairedToken, "mailbox:$id")
            val plainOut = ByteArray(sealed.size)
            val plainLen = runCatching {
                RelayCrypto.openFrameInto(key, 0L, sealed, 0, sealed.size, plainOut, 0)
            }.getOrNull() ?: continue
            val plaintext = plainOut.copyOf(plainLen).decodeToString()
            results.add(
                DecryptedMailboxItem(
                    id = id,
                    senderFingerprint = senderFp,
                    recipientFingerprint = recipientFp,
                    kind = kind,
                    plaintextUtf8 = plaintext,
                    createdAtMs = createdAtMs,
                    expiresAtMs = expiresAtMs,
                ),
            )
        }
        return results
    }

    /** Deletes/cancels a queued E2EE control mailbox item (`DELETE /relay/v1/mailbox/{id}`). */
    suspend fun deleteControlMailboxItem(itemId: String, senderFingerprint: String? = null, recipientFingerprint: String? = null): Boolean {
        val base = baseUrlProvider().trim().trimEnd('/')
        if (base.isBlank() || itemId.isBlank()) return false
        val token = tokenProvider()
        if (token.isBlank()) return false
        val encodedId = java.net.URLEncoder.encode(itemId, "UTF-8")
        val params = buildList {
            if (!senderFingerprint.isNullOrBlank()) add("senderFingerprint=${java.net.URLEncoder.encode(senderFingerprint, "UTF-8")}")
            if (!recipientFingerprint.isNullOrBlank()) add("recipientFingerprint=${java.net.URLEncoder.encode(recipientFingerprint, "UTF-8")}")
        }
        val query = if (params.isEmpty()) "" else "?${params.joinToString("&")}"
        return runCatching {
            val response = client.delete("$base/relay/v1/mailbox/$encodedId$query") {
                header(HttpHeaders.Authorization, "Bearer $token")
                timeout { requestTimeoutMillis = REQUEST_TIMEOUT_MS }
            }
            response.status.isSuccess()
        }.getOrDefault(false)
    }
}
