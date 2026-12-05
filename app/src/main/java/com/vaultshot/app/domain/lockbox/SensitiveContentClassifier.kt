package com.vaultshot.app.domain.lockbox

data class SensitiveContentResult(
    val isSensitive: Boolean,
    val reason: String? = null
)

object SensitiveContentClassifier {

    private val PASSWORD_AND_2FA_REGEX = Regex(
        """(?i)\b(?:password|passcode|passphrase|recovery\s+codes?|recovery\s+key|2fa|two[- ]factor|backup\s+codes?|seed\s+phrase|secret\s+key|private\s+key|one[- ]time\s+codes?|authenticator\s+key)\b"""
    )

    private val BANK_AND_CARD_KEYWORD_REGEX = Regex(
        """(?i)\b(?:bank\s+account|routing\s*(?:number|num|#)?|account\s*(?:number|num|#)|iban|swift\s*code|card\s+number|cvv|cvc|security\s+code|debit\s+card|credit\s+card)\b|\bbank\b"""
    )

    private val ID_AND_GOVERNMENT_REGEX = Regex(
        """(?i)\b(?:ssn|social\s+security|sin\s*(?:number|num|#)?|social\s+insurance|passport\s*(?:no|num|number)?|passport|driver'?s?\s+licen[sc]e|national\s+id|tax\s+id)\b"""
    )

    private val CREDIT_CARD_NUMBER_REGEX = Regex(
        """(?<!\d)(?:\d{4}[\s-]?){3}\d{3,4}(?!\d)"""
    )

    private val MASKED_CARD_REGEX = Regex(
        """(?:[*•xX]{4}[\s-]?){1,3}\d{4}\b"""
    )

    private val SSN_PATTERN_REGEX = Regex(
        """(?<!\d)\d{3}-\d{2}-\d{4}(?!\d)"""
    )

    fun evaluate(ocrText: String, displayName: String = "", summary: String = ""): SensitiveContentResult {
        val combined = "$ocrText\n$displayName\n$summary"
        if (combined.isBlank()) return SensitiveContentResult(false)

        if (PASSWORD_AND_2FA_REGEX.containsMatchIn(combined)) {
            return SensitiveContentResult(true, "Passwords, recovery, or 2FA codes detected")
        }
        if (CREDIT_CARD_NUMBER_REGEX.containsMatchIn(combined) ||
            MASKED_CARD_REGEX.containsMatchIn(combined) ||
            BANK_AND_CARD_KEYWORD_REGEX.containsMatchIn(combined)
        ) {
            return SensitiveContentResult(true, "Banking or payment card details detected")
        }
        if (SSN_PATTERN_REGEX.containsMatchIn(combined) ||
            ID_AND_GOVERNMENT_REGEX.containsMatchIn(combined)
        ) {
            return SensitiveContentResult(true, "Personal ID, SIN/SSN, or passport info detected")
        }

        return SensitiveContentResult(false)
    }
}
