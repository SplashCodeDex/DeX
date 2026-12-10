package com.dexstudios.dex.core.domain.handoff

import com.dexstudios.dex.core.domain.clipboard.SmartContextChipParser
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.HandoffOpenPayload

enum class HandoffKind(val wireValue: String) {
    WEB(FieldNames.KIND_WEB),
    MAP(FieldNames.KIND_MAP),
    VIDEO(FieldNames.KIND_VIDEO),
}

enum class VideoProvider {
    YOUTUBE,
    VIMEO,
    TWITCH,
}

data class ParsedHandoff(val url: String, val kind: HandoffKind, val timestampSec: Long? = null, val title: String? = null, val videoProvider: VideoProvider? = null)

enum class HandoffRejectReason {
    BLANK_INPUT,
    CONTROL_CHARACTERS,
    UNSAFE_SCHEME,
    MALFORMED_URI,
}

sealed interface HandoffParseResult {
    data class Valid(val handoff: ParsedHandoff) : HandoffParseResult

    data class Rejected(val reason: HandoffRejectReason, val detail: String) : HandoffParseResult
}

/**
 * Pure-KMP Full Handoff parser & security validator (Phase 4):
 * - Enforces a strict safe-scheme allowlist: ONLY `http`, `https`, and `geo`. Rejects
 *   `file://`, `javascript:`, `cmd:`, `smb://`, `data:`, `intent:`, local paths, UNC paths,
 *   and control characters.
 * - Extracts and injects exact playback timestamps for YouTube, Vimeo, and Twitch URLs.
 * - Detects map URLs, `geo:` URIs, lat/lng coordinates, and street addresses.
 */
object HandoffParser {
    val ALLOWED_SCHEMES: Set<String> = setOf("http", "https", "geo")

    private val schemePrefixRegex = Regex("""^([A-Za-z][A-Za-z0-9+.-]*):(.*)$""")
    private val windowsDriveRegex = Regex("""^[A-Za-z]:[\\/].*""")
    private val latLngExactRegex = Regex("""^\s*(-?\d{1,2}\.\d{2,8})\s*,\s*(-?\d{1,3}\.\d{2,8})\s*$""")
    private val geoCoordRegex = Regex("""^geo:(-?\d{1,2}(?:\.\d+)?),(-?\d{1,3}(?:\.\d+)?)(\?.*)?$""", RegexOption.IGNORE_CASE)
    private val hmsRegex = Regex("""^(?:(\d+)h)?(?:(\d+)m)?(?:(\d+)s?)?$""", RegexOption.IGNORE_CASE)

    /**
     * Parses user-supplied text or URL into a safe [ParsedHandoff].
     * When [overrideTimestampSec] is supplied and valid (`>= 0`), it is injected into
     * supported video URLs and stored in [ParsedHandoff.timestampSec].
     */
    fun parse(rawInput: String, title: String? = null, overrideTimestampSec: Long? = null): HandoffParseResult {
        if (rawInput.isBlank()) {
            return HandoffParseResult.Rejected(HandoffRejectReason.BLANK_INPUT, "Handoff input is blank")
        }
        if (containsControlCharacters(rawInput)) {
            return HandoffParseResult.Rejected(
                HandoffRejectReason.CONTROL_CHARACTERS,
                "Handoff input contains disallowed control characters",
            )
        }

        val trimmed = rawInput.trim()

        // Explicitly reject Windows drive paths, UNC paths, and Unix filesystem paths.
        if (windowsDriveRegex.matches(trimmed) || trimmed.startsWith("\\\\") || trimmed.startsWith("/")) {
            return HandoffParseResult.Rejected(
                HandoffRejectReason.UNSAFE_SCHEME,
                "Local filesystem and UNC paths are forbidden in Handoff",
            )
        }

        val schemeMatch = schemePrefixRegex.matchEntire(trimmed)
        if (schemeMatch != null) {
            val scheme = schemeMatch.groupValues[1].lowercase()
            if (scheme !in ALLOWED_SCHEMES) {
                return HandoffParseResult.Rejected(
                    HandoffRejectReason.UNSAFE_SCHEME,
                    "Scheme '$scheme:' is not in the Handoff allowlist (http, https, geo)",
                )
            }
            return if (scheme == "geo") {
                parseGeoUri(trimmed, title)
            } else {
                parseHttpUrl(trimmed, title, overrideTimestampSec)
            }
        }

        // Scheme-less www. URLs upgrade to https://
        if (trimmed.startsWith("www.", ignoreCase = true)) {
            return parseHttpUrl("https://$trimmed", title, overrideTimestampSec)
        }

        // Scheme-less decimal coordinates -> geo:
        val latLngMatch = latLngExactRegex.matchEntire(trimmed)
        if (latLngMatch != null) {
            val lat = latLngMatch.groupValues[1].toDoubleOrNull()
            val lng = latLngMatch.groupValues[2].toDoubleOrNull()
            if (lat != null && lng != null && SmartContextChipParser.isValidLatLng(lat, lng)) {
                val coord = "${latLngMatch.groupValues[1]},${latLngMatch.groupValues[2]}"
                return HandoffParseResult.Valid(
                    ParsedHandoff(
                        url = "geo:$coord?q=$coord",
                        kind = HandoffKind.MAP,
                        title = title,
                    ),
                )
            }
        }

        // Scheme-less street address -> geo:0,0?q=...
        val addressMatch = SmartContextChipParser.streetAddressRegex.find(trimmed)
        if (addressMatch != null && addressMatch.range.first == 0) {
            val address = trimmed.trimEnd(',', '.')
            return HandoffParseResult.Valid(
                ParsedHandoff(
                    url = "geo:0,0?q=${SmartContextChipParser.percentEncodeQuery(address)}",
                    kind = HandoffKind.MAP,
                    title = title ?: address,
                ),
            )
        }

        return HandoffParseResult.Rejected(
            HandoffRejectReason.MALFORMED_URI,
            "Input is neither a valid http/https/geo URI nor a recognized address",
        )
    }

    /**
     * Validates an inbound wire [HandoffOpenPayload] on the receiving device BEFORE invoking
     * any OS launcher. Rejects any unsafe scheme even if sent by a buggy or compromised peer.
     */
    fun validateInbound(payload: HandoffOpenPayload): HandoffParseResult {
        val result = parse(
            rawInput = payload.url,
            title = payload.title,
            overrideTimestampSec = payload.timestampSec?.takeIf { it >= 0L },
        )
        return when (result) {
            is HandoffParseResult.Rejected -> result

            is HandoffParseResult.Valid -> {
                val effectiveKind = when {
                    result.handoff.kind == HandoffKind.MAP -> HandoffKind.MAP
                    result.handoff.kind == HandoffKind.VIDEO -> HandoffKind.VIDEO
                    payload.kind == FieldNames.KIND_MAP -> HandoffKind.MAP
                    payload.kind == FieldNames.KIND_VIDEO -> HandoffKind.VIDEO
                    else -> HandoffKind.WEB
                }
                HandoffParseResult.Valid(result.handoff.copy(kind = effectiveKind))
            }
        }
    }

    /** Converts a validated [ParsedHandoff] into the canonical `handoff-open` wire DTO. */
    fun toPayload(handoff: ParsedHandoff): HandoffOpenPayload = HandoffOpenPayload(
        url = handoff.url,
        kind = handoff.kind.wireValue,
        timestampSec = handoff.timestampSec,
        title = handoff.title,
    )

    /**
     * Parses duration tokens such as `"90"`, `"90s"`, `"2m15s"`, or `"1h2m3s"` into seconds.
     * Returns null for negative, empty, or malformed values.
     */
    fun parseTimestampSeconds(raw: String): Long? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        trimmed.toLongOrNull()?.let { return it.takeIf { sec -> sec >= 0L } }

        val match = hmsRegex.matchEntire(trimmed) ?: return null
        val hStr = match.groupValues[1]
        val mStr = match.groupValues[2]
        val sStr = match.groupValues[3]
        if (hStr.isEmpty() && mStr.isEmpty() && sStr.isEmpty()) return null

        val h = hStr.toLongOrNull() ?: 0L
        val m = mStr.toLongOrNull() ?: 0L
        val s = sStr.toLongOrNull() ?: 0L
        return h * 3600L + m * 60L + s
    }

    /** Formats seconds into Twitch's canonical `0h2m15s` timestamp query value. */
    fun formatTwitchTimestamp(seconds: Long): String {
        val clamped = seconds.coerceAtLeast(0L)
        val hours = clamped / 3600L
        val minutes = (clamped % 3600L) / 60L
        val secs = clamped % 60L
        return "${hours}h${minutes}m${secs}s"
    }

    /** Injects [timestampSec] into a supported YouTube, Vimeo, or Twitch URL. */
    fun injectTimestamp(url: String, provider: VideoProvider, timestampSec: Long): String {
        val clamped = timestampSec.coerceAtLeast(0L)
        return when (provider) {
            VideoProvider.YOUTUBE -> {
                val (beforeFrag, frag) = splitFragment(url)
                val cleanFrag = if (frag != null && frag.startsWith("t=", ignoreCase = true)) null else frag
                val updated = upsertQueryParam(beforeFrag, listOf("t", "start"), "t", clamped.toString())
                if (cleanFrag != null) "$updated#$cleanFrag" else updated
            }

            VideoProvider.VIMEO -> {
                val (beforeFrag, _) = splitFragment(url)
                val withoutQueryT = removeQueryParams(beforeFrag, setOf("t"))
                "$withoutQueryT#t=${clamped}s"
            }

            VideoProvider.TWITCH -> {
                val (beforeFrag, frag) = splitFragment(url)
                val updated = upsertQueryParam(beforeFrag, listOf("t"), "t", formatTwitchTimestamp(clamped))
                if (frag != null) "$updated#$frag" else updated
            }
        }
    }

    private fun parseGeoUri(uri: String, title: String?): HandoffParseResult {
        val match = geoCoordRegex.matchEntire(uri)
            ?: return HandoffParseResult.Rejected(HandoffRejectReason.MALFORMED_URI, "Malformed geo: URI")
        val lat = match.groupValues[1].toDoubleOrNull()
        val lng = match.groupValues[2].toDoubleOrNull()
        if (lat == null || lng == null || !SmartContextChipParser.isValidLatLng(lat, lng)) {
            return HandoffParseResult.Rejected(HandoffRejectReason.MALFORMED_URI, "Coordinates out of range in geo: URI")
        }
        return HandoffParseResult.Valid(
            ParsedHandoff(
                url = uri,
                kind = HandoffKind.MAP,
                title = title,
            ),
        )
    }

    private fun parseHttpUrl(url: String, title: String?, overrideTimestampSec: Long?): HandoffParseResult {
        val afterScheme = when {
            url.startsWith("https://", ignoreCase = true) -> url.substring(8)
            url.startsWith("http://", ignoreCase = true) -> url.substring(7)
            else -> return HandoffParseResult.Rejected(HandoffRejectReason.MALFORMED_URI, "Missing '//' after http/https scheme")
        }
        if (afterScheme.any { it.isWhitespace() }) {
            return HandoffParseResult.Rejected(HandoffRejectReason.MALFORMED_URI, "URL contains whitespace")
        }

        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostPart = authority.substringAfter('@').substringBefore(':').lowercase()
        if (hostPart.isBlank() || (!hostPart.contains('.') && hostPart != "localhost")) {
            return HandoffParseResult.Rejected(HandoffRejectReason.MALFORMED_URI, "Missing or invalid host in URL")
        }

        val pathAndRest = afterScheme.substring(authority.length)
        val path = pathAndRest.substringBefore('?').substringBefore('#').lowercase()

        val provider = detectVideoProvider(hostPart, path)
        if (provider != null) {
            val extracted = extractVideoTimestamp(url, provider)
            val effectiveSec = overrideTimestampSec?.takeIf { it >= 0L } ?: extracted
            val finalUrl = if (overrideTimestampSec != null && overrideTimestampSec >= 0L) {
                injectTimestamp(url, provider, overrideTimestampSec)
            } else {
                url
            }
            return HandoffParseResult.Valid(
                ParsedHandoff(
                    url = finalUrl,
                    kind = HandoffKind.VIDEO,
                    timestampSec = effectiveSec,
                    title = title,
                    videoProvider = provider,
                ),
            )
        }

        val kind = if (isMapUrl(hostPart, path)) HandoffKind.MAP else HandoffKind.WEB
        return HandoffParseResult.Valid(
            ParsedHandoff(
                url = url,
                kind = kind,
                timestampSec = overrideTimestampSec?.takeIf { it >= 0L },
                title = title,
            ),
        )
    }

    private fun detectVideoProvider(host: String, path: String): VideoProvider? = when {
        host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com") -> VideoProvider.YOUTUBE
        host == "vimeo.com" || host.endsWith(".vimeo.com") -> VideoProvider.VIMEO
        (host == "twitch.tv" || host.endsWith(".twitch.tv")) && (path.startsWith("/videos/") || path.contains("/clip/")) -> VideoProvider.TWITCH
        else -> null
    }

    private val googleMapDomains: Set<String> = setOf(
        "google.com",
        "google.co.uk",
        "google.de",
        "google.fr",
        "google.es",
        "google.it",
        "google.ca",
        "google.co.jp",
        "google.co.in",
        "google.com.au",
        "google.com.br",
        "google.com.mx",
        "google.nl",
        "google.pl",
        "google.se",
        "google.ch",
        "google.at",
        "google.be",
        "google.co.kr",
        "google.com.sg",
        "google.com.hk",
        "google.com.tw",
        "google.ie",
        "google.co.nz",
        "google.co.za",
        "google.pt",
        "google.dk",
        "google.no",
        "google.fi",
        "google.cz",
        "google.ae",
        "google.com.tr",
        "google.com.ar",
        "google.cl",
        "google.co.id",
        "google.com.ph",
        "google.com.vn",
        "google.co.th",
        "google.com.my",
    )

    private fun isMapUrl(host: String, path: String): Boolean {
        if (host == "maps.apple.com" || host == "maps.app.goo.gl") return true
        if (host == "goo.gl" && path.startsWith("/maps")) return true
        if (host == "openstreetmap.org" || host.endsWith(".openstreetmap.org")) return true
        if ((host == "waze.com" || host.endsWith(".waze.com")) && path.startsWith("/ul")) return true
        if ((host == "bing.com" || host.endsWith(".bing.com")) && path.startsWith("/maps")) return true

        val isGoogleMapsSubdomain = host.startsWith("maps.") && host.removePrefix("maps.") in googleMapDomains
        if (isGoogleMapsSubdomain) return true

        val isGoogleMapsPath = (host in googleMapDomains || (host.startsWith("www.") && host.removePrefix("www.") in googleMapDomains)) &&
            path.startsWith("/maps")
        return isGoogleMapsPath
    }

    private fun extractVideoTimestamp(url: String, provider: VideoProvider): Long? {
        val (beforeFrag, frag) = splitFragment(url)
        val params = parseQueryParams(beforeFrag)
        val fragmentTime = frag?.takeIf { it.startsWith("t=", ignoreCase = true) }?.substring(2)

        return when (provider) {
            VideoProvider.YOUTUBE -> {
                val raw = params["t"] ?: params["start"] ?: fragmentTime
                raw?.let(::parseTimestampSeconds)
            }

            VideoProvider.VIMEO -> {
                val raw = fragmentTime ?: params["t"]
                raw?.let(::parseTimestampSeconds)
            }

            VideoProvider.TWITCH -> {
                val raw = params["t"]
                raw?.let(::parseTimestampSeconds)
            }
        }
    }

    private fun splitFragment(url: String): Pair<String, String?> {
        val hashIdx = url.indexOf('#')
        return if (hashIdx < 0) url to null else url.substring(0, hashIdx) to url.substring(hashIdx + 1)
    }

    private fun parseQueryParams(urlWithoutFragment: String): Map<String, String> {
        val qIdx = urlWithoutFragment.indexOf('?')
        if (qIdx < 0) return emptyMap()
        val query = urlWithoutFragment.substring(qIdx + 1)
        val map = LinkedHashMap<String, String>()
        for (part in query.split('&')) {
            if (part.isEmpty()) continue
            val eqIdx = part.indexOf('=')
            if (eqIdx > 0) {
                map[part.substring(0, eqIdx).lowercase()] = part.substring(eqIdx + 1)
            }
        }
        return map
    }

    private fun removeQueryParams(urlWithoutFragment: String, keysToRemove: Set<String>): String {
        val qIdx = urlWithoutFragment.indexOf('?')
        if (qIdx < 0) return urlWithoutFragment
        val base = urlWithoutFragment.substring(0, qIdx)
        val kept = urlWithoutFragment.substring(qIdx + 1)
            .split('&')
            .filter { part ->
                part.isNotEmpty() && part.substringBefore('=').lowercase() !in keysToRemove
            }
        return if (kept.isEmpty()) base else "$base?${kept.joinToString("&")}"
    }

    private fun upsertQueryParam(urlWithoutFragment: String, replaceKeys: List<String>, key: String, value: String): String {
        val cleaned = removeQueryParams(urlWithoutFragment, replaceKeys.map { it.lowercase() }.toSet())
        val separator = if ('?' in cleaned) "&" else "?"
        return "$cleaned$separator$key=$value"
    }

    private fun containsControlCharacters(input: String): Boolean = input.any { ch ->
        ch.code in 0x00..0x1F || ch.code == 0x7F
    }
}
