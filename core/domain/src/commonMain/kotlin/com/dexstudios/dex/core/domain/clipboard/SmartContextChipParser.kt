package com.dexstudios.dex.core.domain.clipboard

/** Action category rendered as a one-click pill on incoming clipboard entries. */
enum class SmartChipKind {
    OPEN_URL,
    OPEN_MAP,
    SEND_EMAIL,
    TRACK_PACKAGE,
}

/** Supported parcel carriers recognized by [SmartContextChipParser]. */
enum class ParcelCarrier(val displayName: String) {
    UPS("UPS"),
    FEDEX("FedEx"),
    USPS("USPS"),
    DHL("DHL"),
}

/** One actionable smart context chip extracted from clipboard text. */
data class SmartContextChip(val kind: SmartChipKind, val label: String, val value: String, val carrier: ParcelCarrier? = null, val actionUri: String)

/**
 * Pure-KMP parser recognizing actionable entities in clipboard clips (Phase 3):
 * - Safe web URLs (`http://`, `https://`, `www.`)
 * - Street addresses & `geo:` / lat-lng coordinates
 * - Email addresses
 * - Parcel tracking numbers (UPS, FedEx, USPS, DHL)
 */
object SmartContextChipParser {
    private val urlRegex = Regex(
        """(?<![A-Za-z0-9._%+-])((?:https?://|www\.)[^\s<>"{}|\\^`\[\]]+)""",
        RegexOption.IGNORE_CASE,
    )

    private val emailRegex = Regex(
        """(?<![A-Za-z0-9._%+-/])([A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,})(?![A-Za-z0-9._%+-])""",
    )

    private val geoUriRegex = Regex(
        """\bgeo:(-?\d{1,2}(?:\.\d+)?),(-?\d{1,3}(?:\.\d+)?)(?:\?[^\s]+)?""",
        RegexOption.IGNORE_CASE,
    )

    private val latLngRegex = Regex(
        """(?<![\d.])(-?\d{1,2}\.\d{3,8})\s*,\s*(-?\d{1,3}\.\d{3,8})(?![\d.])""",
    )

    internal val streetAddressRegex = Regex(
        """\b(\d{1,6}[A-Za-z]?\s+(?:[A-Za-z0-9.'-]+\s+){1,4}(?:Street|St\.?|Avenue|Ave\.?|Boulevard|Blvd\.?|Road|Rd\.?|Drive|Dr\.?|Lane|Ln\.?|Court|Ct\.?|Way|Place|Pl\.?|Parkway|Pkwy\.?|Circle|Cir\.?|Terrace|Ter\.?|Highway|Hwy\.?)(?:,\s*[A-Za-z0-9.\s'-]{2,40}){0,3})""",
        RegexOption.IGNORE_CASE,
    )

    // Parcel tracking regexes
    private val upsRegex = Regex("""\b(1Z(?:\s?[0-9A-Z]){16})\b""", RegexOption.IGNORE_CASE)
    private val uspsNumericRegex = Regex("""(?<![+\d])(9[1-5](?:\s?\d){18,20})(?![\d])""")
    private val uspsIntlRegex = Regex("""\b([A-Z]{2}\d{9}US)\b""")
    private val dhlWaybillRegex = Regex("""\b(JJ?D\d{16,20})\b""", RegexOption.IGNORE_CASE)
    private val dhl0034Regex = Regex("""(?<![+\d])(0034\d{16})(?![\d])""")
    private val dhlContextual10Regex = Regex("""\bDHL\b[^0-9A-Za-z]{0,16}(\d{10})\b""", RegexOption.IGNORE_CASE)
    private val fedex20Regex = Regex("""(?<![+\d])((?:96\d{18,20}|0[24]\d{18}))(?![\d])""")
    private val fedex15Regex = Regex("""(?<![+\d-])(\d{15})(?![\d-])""")
    private val fedex12Regex = Regex("""(?<![+\d-])(\d{12})(?![\d-])""")

    /** Extracts deduplicated [SmartContextChip] actions from [text]. */
    fun parse(text: String): List<SmartContextChip> {
        if (text.isBlank()) return emptyList()

        val chips = mutableListOf<SmartContextChip>()
        val seenKeys = HashSet<String>()
        val occupiedSpans = mutableListOf<IntRange>()

        fun addUnique(chip: SmartContextChip) {
            val key = "${chip.kind}:${chip.actionUri.lowercase()}"
            if (seenKeys.add(key)) {
                chips.add(chip)
            }
        }

        fun overlapsOccupied(range: IntRange): Boolean = occupiedSpans.any { existing ->
            range.first <= existing.last && existing.first <= range.last
        }

        // 1. Safe HTTP(S) URLs
        for (match in urlRegex.findAll(text)) {
            val cleaned = trimTrailingUrlPunctuation(match.groupValues[1])
            val normalized = if (cleaned.startsWith("www.", ignoreCase = true)) {
                "https://$cleaned"
            } else {
                cleaned
            }
            if (!isSafeHttpUrl(normalized)) continue
            val endIdx = match.range.first + cleaned.length - 1
            occupiedSpans.add(match.range.first..endIdx)
            addUnique(
                SmartContextChip(
                    kind = SmartChipKind.OPEN_URL,
                    label = "Open link",
                    value = normalized,
                    actionUri = normalized,
                ),
            )
        }

        // 2. Email addresses (skip emails embedded inside URLs)
        for (match in emailRegex.findAll(text)) {
            if (overlapsOccupied(match.range)) continue
            val email = match.groupValues[1]
            occupiedSpans.add(match.range)
            addUnique(
                SmartContextChip(
                    kind = SmartChipKind.SEND_EMAIL,
                    label = "Email $email",
                    value = email,
                    actionUri = "mailto:$email",
                ),
            )
        }

        // 3. Explicit geo: URIs
        for (match in geoUriRegex.findAll(text)) {
            if (overlapsOccupied(match.range)) continue
            val lat = match.groupValues[1].toDoubleOrNull() ?: continue
            val lng = match.groupValues[2].toDoubleOrNull() ?: continue
            if (!isValidLatLng(lat, lng)) continue
            occupiedSpans.add(match.range)
            val uri = match.value
            addUnique(
                SmartContextChip(
                    kind = SmartChipKind.OPEN_MAP,
                    label = "Open in Maps",
                    value = uri,
                    actionUri = uri,
                ),
            )
        }

        // 4. Parcel tracking numbers (most specific patterns first)
        extractParcels(text, occupiedSpans, ::overlapsOccupied, ::addUnique)

        // 5. Raw decimal lat/lng coordinates
        for (match in latLngRegex.findAll(text)) {
            if (overlapsOccupied(match.range)) continue
            val lat = match.groupValues[1].toDoubleOrNull() ?: continue
            val lng = match.groupValues[2].toDoubleOrNull() ?: continue
            if (!isValidLatLng(lat, lng)) continue
            occupiedSpans.add(match.range)
            val formatted = "${match.groupValues[1]},${match.groupValues[2]}"
            addUnique(
                SmartContextChip(
                    kind = SmartChipKind.OPEN_MAP,
                    label = "Open in Maps",
                    value = formatted,
                    actionUri = "geo:$formatted?q=$formatted",
                ),
            )
        }

        // 6. Street addresses
        for (match in streetAddressRegex.findAll(text)) {
            if (overlapsOccupied(match.range)) continue
            val address = match.groupValues[1].trim().trimEnd(',', '.')
            if (address.length < 6) continue
            occupiedSpans.add(match.range)
            addUnique(
                SmartContextChip(
                    kind = SmartChipKind.OPEN_MAP,
                    label = "Open in Maps",
                    value = address,
                    actionUri = "geo:0,0?q=${percentEncodeQuery(address)}",
                ),
            )
        }

        return chips
    }

    private fun extractParcels(text: String, occupiedSpans: MutableList<IntRange>, overlapsOccupied: (IntRange) -> Boolean, addUnique: (SmartContextChip) -> Unit) {
        fun recordParcel(range: IntRange, raw: String, carrier: ParcelCarrier, urlBuilder: (String) -> String) {
            if (overlapsOccupied(range)) return
            val cleaned = raw.replace(" ", "").uppercase()
            occupiedSpans.add(range)
            addUnique(
                SmartContextChip(
                    kind = SmartChipKind.TRACK_PACKAGE,
                    label = "Track ${carrier.displayName}",
                    value = cleaned,
                    carrier = carrier,
                    actionUri = urlBuilder(cleaned),
                ),
            )
        }

        for (match in upsRegex.findAll(text)) {
            recordParcel(match.range, match.groupValues[1], ParcelCarrier.UPS) {
                "https://www.ups.com/track?tracknum=$it"
            }
        }
        for (match in uspsNumericRegex.findAll(text)) {
            val digits = match.groupValues[1].filter { it.isDigit() }
            if (digits.length in 20..22) {
                recordParcel(match.range, digits, ParcelCarrier.USPS) {
                    "https://tools.usps.com/go/TrackConfirmAction?tLabels=$it"
                }
            }
        }
        for (match in uspsIntlRegex.findAll(text)) {
            recordParcel(match.range, match.groupValues[1], ParcelCarrier.USPS) {
                "https://tools.usps.com/go/TrackConfirmAction?tLabels=$it"
            }
        }
        for (match in dhlWaybillRegex.findAll(text)) {
            recordParcel(match.range, match.groupValues[1], ParcelCarrier.DHL) {
                "https://www.dhl.com/en/express/tracking.html?AWB=$it"
            }
        }
        for (match in dhl0034Regex.findAll(text)) {
            recordParcel(match.range, match.groupValues[1], ParcelCarrier.DHL) {
                "https://www.dhl.com/en/express/tracking.html?AWB=$it"
            }
        }
        for (match in dhlContextual10Regex.findAll(text)) {
            val groupRange = match.groups[1]?.range ?: match.range
            recordParcel(groupRange, match.groupValues[1], ParcelCarrier.DHL) {
                "https://www.dhl.com/en/express/tracking.html?AWB=$it"
            }
        }
        for (match in fedex20Regex.findAll(text)) {
            recordParcel(match.range, match.groupValues[1], ParcelCarrier.FEDEX) {
                "https://www.fedex.com/fedextrack/?trknbr=$it"
            }
        }
        for (match in fedex15Regex.findAll(text)) {
            recordParcel(match.range, match.groupValues[1], ParcelCarrier.FEDEX) {
                "https://www.fedex.com/fedextrack/?trknbr=$it"
            }
        }
        for (match in fedex12Regex.findAll(text)) {
            recordParcel(match.range, match.groupValues[1], ParcelCarrier.FEDEX) {
                "https://www.fedex.com/fedextrack/?trknbr=$it"
            }
        }
    }

    internal fun isValidLatLng(lat: Double, lng: Double): Boolean = lat in -90.0..90.0 && lng in -180.0..180.0

    internal fun percentEncodeQuery(value: String): String {
        val bytes = value.encodeToByteArray()
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val code = b.toInt() and 0xFF
            val ch = code.toChar()
            when {
                ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '_' || ch == '.' || ch == '~' -> sb.append(ch)

                ch == ' ' -> sb.append("%20")

                else -> {
                    sb.append('%')
                    sb.append(HEX_CHARS[code ushr 4])
                    sb.append(HEX_CHARS[code and 0x0F])
                }
            }
        }
        return sb.toString()
    }

    private const val HEX_CHARS = "0123456789ABCDEF"

    private fun trimTrailingUrlPunctuation(raw: String): String {
        var result = raw
        while (result.isNotEmpty()) {
            val last = result.last()
            val shouldStrip = when (last) {
                '.', ',', ';', ':', '!', '?', '\'', '"' -> true
                ')' -> result.count { it == ')' } > result.count { it == '(' }
                else -> false
            }
            if (!shouldStrip) break
            result = result.dropLast(1)
        }
        return result
    }

    private fun isSafeHttpUrl(url: String): Boolean {
        val lower = url.lowercase()
        val afterScheme = when {
            lower.startsWith("https://") -> url.substring(8)
            lower.startsWith("http://") -> url.substring(7)
            else -> return false
        }
        val hostPort = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = hostPort.substringBefore(':')
        return host.isNotBlank() && (host.contains('.') || host.equals("localhost", ignoreCase = true))
    }
}
