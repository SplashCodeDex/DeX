package com.dexstudios.dex.platform

import co.touchlab.kermit.Logger
import com.dexstudios.dex.core.domain.handoff.HandoffKind
import com.dexstudios.dex.core.domain.handoff.HandoffParseResult
import com.dexstudios.dex.core.domain.handoff.HandoffParser
import com.dexstudios.dex.core.domain.handoff.ParsedHandoff
import java.awt.Desktop
import java.net.URI

/**
 * Security-hardened desktop launcher for Full Handoff and Smart Context Chips.
 *
 * Strictly enforces [HandoffParser.validateInbound] (only `http`, `https`, and `geo`
 * schemes are ever opened via `Desktop.getDesktop().browse(...)`, plus `mailto:` strictly
 * for explicit user-clicked email chips). Never invokes shell commands or opens local
 * file paths.
 */
class DesktopHandoffLauncher(
    private val browseHandler: (URI) -> Boolean = ::defaultBrowse,
    private val mailHandler: (URI) -> Boolean = ::defaultMail,
) {
    /**
     * Re-validates [handoff] through [HandoffParser.validateInbound] before launching the
     * OS browser or Maps handler. For `geo:` URIs, attempts native `geo:` browse first and
     * falls back to a safe HTTPS Maps query URL if the OS lacks a `geo:` handler.
     */
    fun openValidatedHandoff(handoff: ParsedHandoff): Boolean {
        val validated = HandoffParser.validateInbound(HandoffParser.toPayload(handoff))
        if (validated !is HandoffParseResult.Valid) {
            val detail = (validated as? HandoffParseResult.Rejected)?.detail ?: "validation failed"
            Logger.w("[DesktopHandoffLauncher] Blocked unsafe handoff: $detail")
            return false
        }
        return openSafeParsed(validated.handoff)
    }

    /**
     * Parses and opens a raw URL/address/video string strictly through [HandoffParser.parse].
     */
    fun openRawHandoff(rawInput: String, title: String? = null, overrideTimestampSec: Long? = null): Boolean {
        val parsed = HandoffParser.parse(rawInput, title = title, overrideTimestampSec = overrideTimestampSec)
        if (parsed !is HandoffParseResult.Valid) {
            val detail = (parsed as? HandoffParseResult.Rejected)?.detail ?: "invalid input"
            Logger.w("[DesktopHandoffLauncher] Blocked invalid raw URI: $detail")
            return false
        }
        return openSafeParsed(parsed.handoff)
    }

    /**
     * Opens a user-clicked `mailto:` email chip after validating the address format and
     * rejecting control characters or extra schemes.
     */
    fun openEmailChip(emailOrMailto: String): Boolean {
        val trimmed = emailOrMailto.trim()
        if (trimmed.isEmpty() || trimmed.any { it.code in 0x00..0x1F || it.code == 0x7F }) return false
        val address = if (trimmed.startsWith("mailto:", ignoreCase = true)) {
            trimmed.substring(7)
        } else {
            trimmed
        }
        if (!SAFE_EMAIL_REGEX.matches(address)) return false
        val uri = runCatching { URI("mailto:$address") }.getOrNull() ?: return false
        return runCatching { mailHandler(uri) }.getOrDefault(false)
    }

    private fun openSafeParsed(handoff: ParsedHandoff): Boolean {
        val primaryUri = runCatching { URI(handoff.url) }.getOrNull() ?: return false
        val scheme = primaryUri.scheme?.lowercase() ?: return false
        if (scheme !in HandoffParser.ALLOWED_SCHEMES) {
            Logger.w("[DesktopHandoffLauncher] Rejected disallowed scheme '$scheme'")
            return false
        }

        if (scheme == "geo") {
            val geoOpened = runCatching { browseHandler(primaryUri) }.getOrDefault(false)
            if (geoOpened) return true
            val webMapsUri = buildMapsFallbackUri(handoff.url) ?: return false
            return runCatching { browseHandler(webMapsUri) }.getOrDefault(false)
        }

        return runCatching { browseHandler(primaryUri) }.getOrDefault(false)
    }

    companion object {
        private val SAFE_EMAIL_REGEX = Regex("""^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$""")

        /** Converts a validated `geo:` URI into a safe `https://` Google Maps query URI. */
        internal fun buildMapsFallbackUri(geoUrl: String): URI? {
            if (!geoUrl.startsWith("geo:", ignoreCase = true)) return null
            val body = geoUrl.substring(4)
            val queryIdx = body.indexOf("?q=", ignoreCase = true)
            val queryValue = if (queryIdx >= 0) {
                body.substring(queryIdx + 3).substringBefore('&')
            } else {
                body.substringBefore('?')
            }
            if (queryValue.isBlank()) return null
            return runCatching {
                URI("https://www.google.com/maps/search/?api=1&query=$queryValue")
            }.getOrNull()
        }

        private fun defaultBrowse(uri: URI): Boolean {
            if (!Desktop.isDesktopSupported()) return false
            val desktop = Desktop.getDesktop()
            if (!desktop.isSupported(Desktop.Action.BROWSE)) return false
            desktop.browse(uri)
            return true
        }

        private fun defaultMail(uri: URI): Boolean {
            if (!Desktop.isDesktopSupported()) return false
            val desktop = Desktop.getDesktop()
            if (desktop.isSupported(Desktop.Action.MAIL)) {
                desktop.mail(uri)
                return true
            }
            if (desktop.isSupported(Desktop.Action.BROWSE)) {
                desktop.browse(uri)
                return true
            }
            return false
        }
    }
}
