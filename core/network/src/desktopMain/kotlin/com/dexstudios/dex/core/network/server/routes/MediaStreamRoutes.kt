package com.dexstudios.dex.core.network.server.routes

import com.dexstudios.dex.core.network.server.BearerTrust
import com.dexstudios.dex.core.network.server.MediaStreamRegistry
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.server.request.header
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.head
import io.ktor.server.routing.route
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import java.io.File
import java.io.RandomAccessFile

/** Validated inclusive RFC 9110 byte range `start..end` inside a file of [total] bytes. */
internal data class ResolvedHttpByteRange(val start: Long, val end: Long, val total: Long) {
    val length: Long
        get() = end - start + 1L

    fun contentRangeHeader(): String = "bytes $start-$end/$total"
}

internal sealed interface ParsedRangeHeader {
    data object None : ParsedRangeHeader

    data class Valid(val range: ResolvedHttpByteRange) : ParsedRangeHeader

    data class Unsatisfiable(val total: Long) : ParsedRangeHeader

    data object Invalid : ParsedRangeHeader
}

/** Parses a single RFC 9110 `Range: bytes=start-end` / `bytes=start-` / `bytes=-suffix` header. */
internal fun parseMediaByteRange(rangeHeader: String?, totalLength: Long): ParsedRangeHeader {
    if (rangeHeader.isNullOrBlank()) return ParsedRangeHeader.None
    val trimmed = rangeHeader.trim()
    val spec = when {
        trimmed.startsWith("bytes=", ignoreCase = true) -> trimmed.substring(6)
        else -> return ParsedRangeHeader.Invalid
    }
    if (spec.contains(',')) return ParsedRangeHeader.Invalid
    val dash = spec.indexOf('-')
    if (dash < 0) return ParsedRangeHeader.Invalid
    if (totalLength <= 0L) return ParsedRangeHeader.Unsatisfiable(0L)

    val startStr = spec.substring(0, dash).trim()
    val endStr = spec.substring(dash + 1).trim()

    if (startStr.isEmpty()) {
        val suffix = endStr.toLongOrNull() ?: return ParsedRangeHeader.Invalid
        if (suffix <= 0L) return ParsedRangeHeader.Unsatisfiable(totalLength)
        val start = (totalLength - suffix).coerceAtLeast(0L)
        return ParsedRangeHeader.Valid(ResolvedHttpByteRange(start = start, end = totalLength - 1L, total = totalLength))
    }

    val start = startStr.toLongOrNull() ?: return ParsedRangeHeader.Invalid
    if (start < 0L || start >= totalLength) return ParsedRangeHeader.Unsatisfiable(totalLength)

    val end = if (endStr.isEmpty()) {
        totalLength - 1L
    } else {
        val parsedEnd = endStr.toLongOrNull() ?: return ParsedRangeHeader.Invalid
        if (parsedEnd < start) return ParsedRangeHeader.Unsatisfiable(totalLength)
        parsedEnd.coerceAtMost(totalLength - 1L)
    }

    return ParsedRangeHeader.Valid(ResolvedHttpByteRange(start = start, end = end, total = totalLength))
}

/**
 * Authenticated HTTP byte-range media streaming route for Pro "Play on Phone" local files.
 *
 * Security contract:
 * - Requires trusted Bearer auth via [BearerTrust.isTrustedBearer] (HTTP 401 otherwise).
 * - Never accepts arbitrary file paths: serves ONLY files registered in [registry] under a
 *   cryptographically random token with canonical path confinement.
 * - Supports full RFC 9110 single-range requests (`206 Partial Content`, `416 Range Not Satisfiable`,
 *   `Accept-Ranges: bytes`) streaming in bounded 64 KiB chunks.
 */
fun Route.mediaStreamRoutes(registry: MediaStreamRegistry) {
    route("/api/dex/media") {
        head("/stream/{token}") {
            val bearer = extractBearer(call.request.header(HttpHeaders.Authorization))
            if (!BearerTrust.isTrustedBearer(bearer)) {
                call.response.header(HttpHeaders.WWWAuthenticate, "Bearer")
                call.respond(HttpStatusCode.Unauthorized)
                return@head
            }
            val token = call.parameters["token"].orEmpty()
            val entry = registry.resolve(token)
            if (entry == null) {
                call.respond(HttpStatusCode.NotFound)
                return@head
            }
            val fileLength = entry.canonicalFile.length()
            call.response.header(HttpHeaders.AcceptRanges, "bytes")
            call.response.header(HttpHeaders.ContentLength, fileLength.toString())
            call.response.header(HttpHeaders.ContentType, entry.mimeType)
            call.respond(HttpStatusCode.OK)
        }

        get("/stream/{token}") {
            val bearer = extractBearer(call.request.header(HttpHeaders.Authorization))
            if (!BearerTrust.isTrustedBearer(bearer)) {
                call.response.header(HttpHeaders.WWWAuthenticate, "Bearer")
                call.respond(HttpStatusCode.Unauthorized)
                return@get
            }
            val token = call.parameters["token"].orEmpty()
            val entry = registry.resolve(token)
            if (entry == null) {
                call.respond(HttpStatusCode.NotFound)
                return@get
            }

            val file = entry.canonicalFile
            val totalLength = file.length()
            val contentType = runCatching { ContentType.parse(entry.mimeType) }
                .getOrDefault(ContentType.Application.OctetStream)
            call.response.header(HttpHeaders.AcceptRanges, "bytes")

            when (val parsed = parseMediaByteRange(call.request.header(HttpHeaders.Range), totalLength)) {
                is ParsedRangeHeader.None -> {
                    call.respond(
                        FileRangeOutgoingContent(
                            file = file,
                            start = 0L,
                            length = totalLength,
                            contentType = contentType,
                            status = HttpStatusCode.OK,
                        ),
                    )
                }

                is ParsedRangeHeader.Valid -> {
                    call.response.header(HttpHeaders.ContentRange, parsed.range.contentRangeHeader())
                    call.respond(
                        FileRangeOutgoingContent(
                            file = file,
                            start = parsed.range.start,
                            length = parsed.range.length,
                            contentType = contentType,
                            status = HttpStatusCode.PartialContent,
                        ),
                    )
                }

                is ParsedRangeHeader.Unsatisfiable -> {
                    call.response.header(HttpHeaders.ContentRange, "bytes */${parsed.total}")
                    call.respond(HttpStatusCode.RequestedRangeNotSatisfiable)
                }

                is ParsedRangeHeader.Invalid -> {
                    call.respond(HttpStatusCode.BadRequest)
                }
            }
        }
    }
}

private fun extractBearer(authHeader: String?): String? {
    val raw = authHeader?.trim() ?: return null
    return if (raw.startsWith("Bearer ", ignoreCase = true)) {
        raw.substring(7).trim().takeIf { it.isNotEmpty() }
    } else {
        null
    }
}

private class FileRangeOutgoingContent(private val file: File, private val start: Long, private val length: Long, override val contentType: ContentType, override val status: HttpStatusCode) :
    OutgoingContent.WriteChannelContent() {
    override val contentLength: Long = length

    override suspend fun writeTo(channel: ByteWriteChannel) {
        if (length <= 0L) return
        val buf = ByteArray(STREAM_CHUNK_BYTES)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(start)
            var remaining = length
            while (remaining > 0L) {
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val n = raf.read(buf, 0, toRead)
                if (n <= 0) break
                channel.writeFully(buf, 0, n)
                remaining -= n
            }
        }
    }

    companion object {
        private const val STREAM_CHUNK_BYTES = 64 * 1024
    }
}
