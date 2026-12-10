package com.dexstudios.dex.core.domain.clipboard

/**
 * Pure-KMP heuristic detector for 6–8 digit one-time verification codes (2FA / OTP).
 *
 * Used by [ClipboardPrivacyPolicy] so 2FA codes still sync in real time when the user
 * copies them, while NEVER persisting in clipboard history or the unified timeline.
 */
object OtpDetector {
    private const val MAX_OTP_MESSAGE_LENGTH = 240

    private val standalonePlain = Regex("""^\d{6,8}$""")
    private val standalonePrefixed = Regex("""^[A-Za-z]-\d{6,8}$""")
    private val standaloneSixGrouped = Regex("""^\d{3}[\s-]\d{3}$""")
    private val standaloneEightGrouped = Regex("""^\d{4}[\s-]\d{4}$""")

    private val contextKeywordRegex = Regex(
        """\b(?:otp|2fa|passcode|one[- ]time|verification\s+code|security\s+code|auth(?:entication)?\s+code|login\s+code|sign[- ]?in\s+code|confirm(?:ation)?\s+code|verify\s+code|code\s+is|code\s*:)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val contextualCodeRegex = Regex(
        """(?<![\dA-Za-z.$€£¥+])(?:[A-Za-z]-)?(\d{6,8}|\d{3}[\s-]\d{3}|\d{4}[\s-]\d{4})(?![\dA-Za-z]|\.\d)""",
    )

    /** Returns true when [text] looks like a 6–8 digit OTP/2FA verification code. */
    fun isLikelyOtp(text: String): Boolean = extractOtpCode(text) != null

    /**
     * Extracts the normalized 6–8 digit code when [text] is a standalone OTP or short
     * verification message, or null otherwise.
     */
    fun extractOtpCode(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_OTP_MESSAGE_LENGTH) return null

        if (standalonePlain.matches(trimmed)) {
            return trimmed
        }
        if (standalonePrefixed.matches(trimmed)) {
            return trimmed.substring(2)
        }
        if (standaloneSixGrouped.matches(trimmed) || standaloneEightGrouped.matches(trimmed)) {
            return trimmed.filter { it.isDigit() }
        }

        if (!contextKeywordRegex.containsMatchIn(trimmed)) {
            return null
        }

        val match = contextualCodeRegex.find(trimmed) ?: return null
        val digits = match.groupValues[1].filter { it.isDigit() }
        return if (digits.length in 6..8) digits else null
    }
}
