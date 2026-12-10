package com.dexstudios.dex.core.domain.clipboard

/** Metadata captured alongside a clipboard change on desktop or mobile. */
data class ClipboardCaptureContext(
    val text: String? = null,
    val mimeType: String? = null,
    val byteSize: Long = 0L,
    /**
     * True when the OS flagged the clip as sensitive / concealed:
     * - Android 13+: `ClipDescription.EXTRA_IS_SENSITIVE`
     * - Windows: `ExcludeClipboardContentFromMonitorProcessing` / `CanIncludeInClipboardHistory = 0`
     * - macOS: `org.nspasteboard.ConcealedType` / `org.nspasteboard.TransientType`
     */
    val isSensitive: Boolean = false,
    /** Foreground application process name (Windows), bundle ID (macOS), or package name (Android). */
    val sourceApp: String? = null,
    /** True when the user toggled Incognito pause (sync without saving to history/timeline). */
    val isIncognito: Boolean = false,
)

/** User-configurable privacy policy for Clipboard Hub. */
data class ClipboardPolicyConfig(
    /** Case-insensitive process names / bundle IDs / package names excluded from clipboard capture. */
    val excludedApps: Set<String> = emptySet(),
    /** Hard cap on clipboard image payload size (default 15 MB per IMPLEMENTATION_PLAN Phase 3). */
    val maxImageBytes: Long = DEFAULT_MAX_IMAGE_BYTES,
    /** When true, 6–8 digit OTP codes still sync in real time but are never persisted in history. */
    val blockOtpInHistory: Boolean = true,
    /** When false (default), excluded apps are skipped for both sync and history. */
    val syncExcludedApps: Boolean = false,
) {
    companion object {
        const val DEFAULT_MAX_IMAGE_BYTES = 15L * 1024L * 1024L
    }
}

enum class ClipboardPolicyReason {
    ALLOWED,
    EMPTY_CONTENT,
    SENSITIVE_CONTENT,
    EXCLUDED_APP,
    IMAGE_TOO_LARGE,
    INCOGNITO_MODE,
    OTP_CODE_DETECTED,
}

/** Verdict determining whether a clip may be synced P2P, stored in history, or added to timeline. */
data class ClipboardPolicyDecision(val allowSync: Boolean, val allowHistory: Boolean, val allowTimeline: Boolean, val reason: ClipboardPolicyReason)

/**
 * Enforces DeX's automatic clipboard privacy guard across desktop and mobile:
 * - Password-manager sensitive flags are NEVER synced, saved to history, or shown in timeline.
 * - Excluded apps are kept out of history/timeline (and out of sync by default).
 * - Incognito mode syncs in real time without saving to history or timeline.
 * - 6–8 digit OTP verification codes sync in real time but never persist in history or timeline.
 * - Oversized clipboard images exceeding [ClipboardPolicyConfig.maxImageBytes] are rejected.
 */
class ClipboardPrivacyPolicy(private val configProvider: () -> ClipboardPolicyConfig = { ClipboardPolicyConfig() }) {
    constructor(config: ClipboardPolicyConfig) : this({ config })

    fun evaluate(context: ClipboardCaptureContext): ClipboardPolicyDecision {
        val config = configProvider()
        val hasText = !context.text.isNullOrBlank()
        val hasImage = !context.mimeType.isNullOrBlank()

        if (!hasText && !hasImage) {
            return ClipboardPolicyDecision(
                allowSync = false,
                allowHistory = false,
                allowTimeline = false,
                reason = ClipboardPolicyReason.EMPTY_CONTENT,
            )
        }

        if (context.isSensitive) {
            return ClipboardPolicyDecision(
                allowSync = false,
                allowHistory = false,
                allowTimeline = false,
                reason = ClipboardPolicyReason.SENSITIVE_CONTENT,
            )
        }

        if (isAppExcluded(context.sourceApp, config.excludedApps)) {
            return ClipboardPolicyDecision(
                allowSync = config.syncExcludedApps,
                allowHistory = false,
                allowTimeline = false,
                reason = ClipboardPolicyReason.EXCLUDED_APP,
            )
        }

        if (hasImage && context.byteSize > config.maxImageBytes) {
            return ClipboardPolicyDecision(
                allowSync = false,
                allowHistory = false,
                allowTimeline = false,
                reason = ClipboardPolicyReason.IMAGE_TOO_LARGE,
            )
        }

        if (context.isIncognito) {
            return ClipboardPolicyDecision(
                allowSync = true,
                allowHistory = false,
                allowTimeline = false,
                reason = ClipboardPolicyReason.INCOGNITO_MODE,
            )
        }

        if (config.blockOtpInHistory && context.text != null && OtpDetector.isLikelyOtp(context.text)) {
            return ClipboardPolicyDecision(
                allowSync = true,
                allowHistory = false,
                allowTimeline = false,
                reason = ClipboardPolicyReason.OTP_CODE_DETECTED,
            )
        }

        return ClipboardPolicyDecision(
            allowSync = true,
            allowHistory = true,
            allowTimeline = true,
            reason = ClipboardPolicyReason.ALLOWED,
        )
    }

    private fun isAppExcluded(sourceApp: String?, excludedApps: Set<String>): Boolean {
        val candidate = sourceApp?.trim()?.lowercase().orEmpty()
        if (candidate.isEmpty() || excludedApps.isEmpty()) return false
        return excludedApps.any { it.trim().lowercase() == candidate }
    }
}
