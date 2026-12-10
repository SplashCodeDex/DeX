package com.dexstudios.dex.network

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.dexstudios.dex.core.domain.clipboard.SmartChipKind
import com.dexstudios.dex.core.domain.clipboard.SmartContextChip
import com.dexstudios.dex.core.domain.handoff.HandoffKind
import com.dexstudios.dex.core.domain.handoff.HandoffParseResult
import com.dexstudios.dex.core.domain.handoff.HandoffParser
import com.dexstudios.dex.core.domain.handoff.ParsedHandoff
import com.dexstudios.dex.core.protocol.HandoffOpenPayload
import timber.log.Timber

/**
 * Play-Store-safe Android Handoff launcher (Phase 4).
 *
 * Security invariant: inbound `handoff-open` payloads are ALWAYS validated through
 * [HandoffParser.validateInbound] and restricted strictly to the `http`, `https`, and `geo`
 * scheme allowlist. Local files (`file://`, `content://`), `intent://`, `javascript:`,
 * UNC paths, and control characters are rejected before any Android [Intent] is created.
 */
class HandoffLauncher(
    private val context: Context,
    private val intentStarter: (Intent) -> Boolean = { intent ->
        runCatching {
            context.startActivity(intent)
            true
        }.onFailure { Timber.w(it, "HandoffLauncher: failed to launch intent for %s", intent.dataString) }
            .getOrDefault(false)
    },
) {
    /**
     * Validates an inbound wire [HandoffOpenPayload] via [HandoffParser.validateInbound]
     * and opens it in the user's browser, Maps, or video app (at the exact timestamp).
     */
    fun handleInbound(payload: HandoffOpenPayload): Boolean {
        val validated = HandoffParser.validateInbound(payload)
        if (validated is HandoffParseResult.Rejected) {
            Timber.w("HandoffLauncher: rejected inbound handoff (%s: %s)", validated.reason, validated.detail)
            return false
        }
        val handoff = (validated as HandoffParseResult.Valid).handoff
        return launch(handoff)
    }

    /** Opens a validated [ParsedHandoff] (`http`, `https`, or `geo` ONLY). */
    fun launch(handoff: ParsedHandoff): Boolean {
        val safeUrl = validateSafeHandoffUrl(handoff.url) ?: run {
            Timber.w("HandoffLauncher: blocked unsafe handoff URL")
            return false
        }
        val intent = buildViewIntent(safeUrl, handoff.kind) ?: return false
        return intentStarter(intent)
    }

    /**
     * Launches a local Smart Context Chip tap (from Clipboard Hub or Unified Timeline).
     * Web/map/tracking chips pass through [HandoffParser]; `mailto:` chips launch `ACTION_SENDTO`.
     */
    fun launchSmartChip(chip: SmartContextChip): Boolean {
        if (chip.actionUri.isBlank() || containsControlChars(chip.actionUri)) return false
        return when (chip.kind) {
            SmartChipKind.SEND_EMAIL -> {
                val uri = chip.actionUri.trim()
                if (!uri.startsWith("mailto:", ignoreCase = true)) return false
                val parsed = runCatching { Uri.parse(uri) }.getOrNull() ?: return false
                val intent = Intent(Intent.ACTION_SENDTO, parsed).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                intentStarter(intent)
            }

            SmartChipKind.OPEN_URL,
            SmartChipKind.OPEN_MAP,
            SmartChipKind.TRACK_PACKAGE,
            -> {
                val parsed = HandoffParser.parse(chip.actionUri, title = chip.label)
                if (parsed is HandoffParseResult.Valid) {
                    launch(parsed.handoff)
                } else {
                    false
                }
            }
        }
    }

    internal fun buildViewIntent(safeUrl: String, kind: HandoffKind): Intent? {
        val uri = runCatching { Uri.parse(safeUrl) }.getOrNull() ?: return null
        val scheme = extractScheme(safeUrl) ?: return null
        if (scheme !in HandoffParser.ALLOWED_SCHEMES) return null

        return Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (scheme == "http" || scheme == "https") {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }
            if (kind == HandoffKind.MAP && scheme == "geo") {
                // Standard Android geo: intent routes cleanly to Google Maps or the default map app.
            }
        }
    }

    companion object {
        internal fun validateSafeHandoffUrl(url: String): String? {
            val trimmed = url.trim()
            if (trimmed.isEmpty() || containsControlChars(trimmed)) return null
            val scheme = extractScheme(trimmed) ?: return null
            if (scheme !in HandoffParser.ALLOWED_SCHEMES) return null
            val parsed = HandoffParser.parse(trimmed)
            return if (parsed is HandoffParseResult.Valid) parsed.handoff.url else null
        }

        private fun extractScheme(url: String): String? {
            val idx = url.indexOf(':')
            if (idx <= 0) return null
            return url.substring(0, idx).lowercase()
        }

        private fun containsControlChars(input: String): Boolean = input.any { ch ->
            ch.code in 0x00..0x1F || ch.code == 0x7F
        }
    }
}
