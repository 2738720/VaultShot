package com.vaultshot.app.domain.share

import com.vaultshot.app.data.local.ScreenshotEntity

enum class SensitivityCategory(val label: String) {
    LOCKBOX("Lockbox item"),
    PASSWORDS_OR_OTP("Passwords or 2FA/OTP codes"),
    API_KEYS_OR_TOKENS("API keys or access tokens"),
    PAYMENT_CARD("Credit or debit card details"),
    GOVERNMENT_ID("SSN/SIN, passport, or government ID"),
    BANKING("Bank account or routing details"),
    MEDICAL_OR_TAX("Medical or tax documents"),
    MARKED_SENSITIVE("Marked sensitive")
}

data class SelectionSensitivityResult(
    val isSensitive: Boolean,
    val reason: String? = null,
    val matchedCategory: SensitivityCategory? = null,
    val flaggedItemIds: List<Long> = emptyList()
)

/**
 * 100% local, zero-network sensitivity detector inspecting Room [ScreenshotEntity] metadata.
 */
object SensitivityDetector {

    private val PASSWORD_AND_OTP_KEYWORD_REGEX = Regex(
        """(?i)\b(?:password|passwd|passcode|passphrase|recovery\s+codes?|recovery\s+key|2fa|two[- ]factor|mfa|multi[- ]factor|totp|otp|one[- ]time\s+(?:code|passcode|password|pin)|verification\s+code|security\s+code|backup\s+codes?|seed\s+phrase|mnemonic|secret\s+phrase|authenticator\s+(?:key|code)|pin\s*(?:code|number|#)?\s*[:=]\s*\d{4,8})\b"""
    )

    private val CONTEXTUAL_OTP_CODE_REGEX = Regex(
        """(?i)\b(?:code|otp|token|pin)\s*(?:is|:|-)?\s*\d{4,8}\b"""
    )

    private val API_KEY_OR_TOKEN_KEYWORD_REGEX = Regex(
        """(?i)\b(?:api[-_\s]?key|api[-_\s]?secret|access[-_\s]?token|refresh[-_\s]?token|auth[-_\s]?token|client[-_\s]?secret|secret[-_\s]?key|private[-_\s]?key|signing[-_\s]?key|webhook[-_\s]?secret|bearer\s+[A-Za-z0-9._~+/-]{12,}|authorization:\s*bearer)\b|-----BEGIN\s+(?:RSA|EC|OPENSSH|DSA|PGP)?\s*PRIVATE\s+KEY-----"""
    )

    private val API_KEY_VALUE_REGEX = Regex(
        """\b(?:sk-[A-Za-z0-9_-]{16,}|sk-ant-[A-Za-z0-9_-]{16,}|sk-proj-[A-Za-z0-9_-]{16,}|pk_live_[A-Za-z0-9]{16,}|sk_live_[A-Za-z0-9]{16,}|ghp_[A-Za-z0-9]{20,}|gho_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|glpat-[A-Za-z0-9_-]{16,}|AKIA[0-9A-Z]{16}|AIza[0-9A-Za-z_-]{30,}|xox[baprs]-[0-9A-Za-z-]{10,}|eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,})\b"""
    )

    private val CREDIT_CARD_NUMBER_REGEX = Regex(
        """(?<!\d)(?:\d{4}[\s-]?){3}\d{3,4}(?!\d)|(?<!\d)3[47]\d{2}[\s-]?\d{6}[\s-]?\d{5}(?!\d)"""
    )

    private val MASKED_CARD_REGEX = Regex(
        """(?:[*•xX]{4}[\s-]?){1,3}\d{4}\b"""
    )

    private val PAYMENT_CARD_KEYWORD_REGEX = Regex(
        """(?i)\b(?:credit\s+card|debit\s+card|card\s+number|cardholder|cvv|cvc|cid|exp(?:iry|iration)?\s*date|mastercard|american\s+express|amex|discover\s+card|visa\s+card)\b"""
    )

    private val SSN_SIN_PATTERN_REGEX = Regex(
        """(?<!\d)\d{3}[-\s]\d{2}[-\s]\d{4}(?!\d)"""
    )

    private val GOVERNMENT_ID_KEYWORD_REGEX = Regex(
        """(?i)\b(?:ssn|social\s+security(?:\s+number)?|sin\s*(?:number|num|#)|social\s+insurance(?:\s+number)?|passport(?:\s+(?:no|num|number|card))?|driver'?s?\s+licen[sc]e|driving\s+licen[sc]e|national\s+id|government\s+id|state\s+id|identity\s+card|id\s*(?:card|number|no\.?)|green\s+card|resident\s+card|birth\s+certificate)\b"""
    )

    private val BANKING_KEYWORD_REGEX = Regex(
        """(?i)\b(?:bank\s+account|checking\s+account|savings\s+account|routing\s*(?:number|num|#)|aba\s+routing|account\s*(?:number|num|#)|iban|swift\s*(?:code|bic)|bic\s+code|wire\s+transfer|direct\s+deposit|sort\s+code|transit\s+number|institution\s+number)\b"""
    )

    private val IBAN_VALUE_REGEX = Regex(
        """\b[A-Z]{2}\d{2}[A-Z0-9]{11,30}\b"""
    )

    private val MEDICAL_AND_TAX_REGEX = Regex(
        """(?i)\b(?:medical\s+record|patient\s*(?:id|name|portal)|diagnosis|prescription|rx\s*(?:number|#)|lab\s+results?|blood\s+test|pathology|radiology|hipaa|health\s+insurance|insurance\s+policy|tax\s+return|tax\s+document|tax\s+form|tax\s+id|irs|w-?2\b|1099(?:-[a-z]+)?\b|1040\b|t4\s+slip|ein\b|itin\b|pay\s*stub|paystub)\b"""
    )

    fun evaluate(items: List<ScreenshotEntity>): SelectionSensitivityResult {
        if (items.isEmpty()) {
            return SelectionSensitivityResult(isSensitive = false)
        }

        val flaggedIds = mutableListOf<Long>()
        var firstCategory: SensitivityCategory? = null
        var firstReason: String? = null

        for (item in items) {
            val itemMatch = evaluateItem(item)
            if (itemMatch != null) {
                flaggedIds += item.id
                if (firstCategory == null) {
                    firstCategory = itemMatch.first
                    firstReason = itemMatch.second
                }
            }
        }

        return SelectionSensitivityResult(
            isSensitive = flaggedIds.isNotEmpty(),
            reason = firstReason,
            matchedCategory = firstCategory,
            flaggedItemIds = flaggedIds
        )
    }

    fun evaluateItem(item: ScreenshotEntity): Pair<SensitivityCategory, String>? {
        if (item.isLocked || !item.lockboxPath.isNullOrBlank()) {
            return SensitivityCategory.LOCKBOX to "Item is stored in Lockbox"
        }

        val metadataCorpus = buildString {
            if (item.ocrText.isNotBlank()) appendLine(item.ocrText)
            if (item.aiSummary.isNotBlank()) appendLine(item.aiSummary)
            if (item.category.isNotBlank()) appendLine(item.category)
            if (item.searchKeywords.isNotBlank()) appendLine(item.searchKeywords)
            if (item.tags.isNotBlank()) appendLine(item.tags)
        }

        if (metadataCorpus.isNotBlank()) {
            if (PASSWORD_AND_OTP_KEYWORD_REGEX.containsMatchIn(metadataCorpus) ||
                CONTEXTUAL_OTP_CODE_REGEX.containsMatchIn(metadataCorpus)
            ) {
                return SensitivityCategory.PASSWORDS_OR_OTP to
                    "Passwords or 2FA/OTP codes detected"
            }

            if (API_KEY_VALUE_REGEX.containsMatchIn(metadataCorpus) ||
                API_KEY_OR_TOKEN_KEYWORD_REGEX.containsMatchIn(metadataCorpus)
            ) {
                return SensitivityCategory.API_KEYS_OR_TOKENS to
                    "API keys or access tokens detected"
            }

            if (CREDIT_CARD_NUMBER_REGEX.containsMatchIn(metadataCorpus) ||
                MASKED_CARD_REGEX.containsMatchIn(metadataCorpus) ||
                PAYMENT_CARD_KEYWORD_REGEX.containsMatchIn(metadataCorpus)
            ) {
                return SensitivityCategory.PAYMENT_CARD to
                    "Payment card details detected"
            }

            if (SSN_SIN_PATTERN_REGEX.containsMatchIn(metadataCorpus) ||
                GOVERNMENT_ID_KEYWORD_REGEX.containsMatchIn(metadataCorpus)
            ) {
                return SensitivityCategory.GOVERNMENT_ID to
                    "ID, passport, or SSN/SIN info detected"
            }

            if (IBAN_VALUE_REGEX.containsMatchIn(metadataCorpus) ||
                BANKING_KEYWORD_REGEX.containsMatchIn(metadataCorpus)
            ) {
                return SensitivityCategory.BANKING to
                    "Bank account or routing info detected"
            }

            if (MEDICAL_AND_TAX_REGEX.containsMatchIn(metadataCorpus)) {
                return SensitivityCategory.MEDICAL_OR_TAX to
                    "Medical or tax document detected"
            }
        }

        if (item.isSensitive) {
            return SensitivityCategory.MARKED_SENSITIVE to "Sensitive content detected"
        }

        return null
    }
}
