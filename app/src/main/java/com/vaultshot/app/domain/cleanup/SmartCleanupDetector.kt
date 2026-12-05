package com.vaultshot.app.domain.cleanup

import android.net.Uri
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.model.ScreenshotCategory
import java.util.Locale

enum class SmartCleanupGroup(
    val title: String,
    val emptySummary: String
) {
    EXPIRED_AND_ONE_TIME(
        title = "Expired & One-Time",
        emptySummary = "Expired codes, deliveries, passes, and past-due screenshots"
    ),
    EXACT_DUPLICATES(
        title = "Exact Duplicates",
        emptySummary = "Byte-identical extra copies (oldest original always kept)"
    ),
    THROWAWAY_SCREENSHOTS(
        title = "Throwaway Screenshots",
        emptySummary = "Old error, loading, settings, cart, or blank captures"
    )
}

data class SmartCleanupCandidate(
    val entity: ScreenshotEntity,
    val group: SmartCleanupGroup,
    val cleanupReason: String
)

data class SmartCleanupResult(
    val candidates: List<SmartCleanupCandidate> = emptyList(),
    val totalReclaimableBytes: Long = 0L
) {
    val totalCount: Int
        get() = candidates.size

    fun groupedCandidates(): Map<SmartCleanupGroup, List<SmartCleanupCandidate>> {
        if (candidates.isEmpty()) return emptyMap()
        val byGroup = candidates.groupBy { it.group }
        return linkedMapOf<SmartCleanupGroup, List<SmartCleanupCandidate>>().apply {
            SmartCleanupGroup.entries.forEach { group ->
                val list = byGroup[group].orEmpty()
                if (list.isNotEmpty()) {
                    put(group, list)
                }
            }
        }
    }
}

/**
 * 100% local, zero-AI-API-call high-precision junk detector with strict safeguards.
 *
 * Hard exclusions (never flagged under ANY rule):
 * - Favorites, Trashed, cleanupDismissed, Lockbox, or Archived items
 * - Videos (targets useless/temporary images only)
 * - Photos linked to any detected face or pet in People & Pets
 * - Camera photos (`DCIM/Camera`) — except exact byte-for-byte duplicates
 * - Items less than 3 days old
 * - Important long-term documents (passport, driver's license, ID, tax, medical, contract,
 *   diploma, insurance, warranty, recovery/backup codes, lease, bank statement, etc.)
 */
object SmartCleanupDetector {

    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val MIN_AGE_MS = 3L * DAY_MS
    private const val PASS_MAX_AGE_MS = 7L * DAY_MS
    private const val THROWAWAY_MIN_AGE_MS = 14L * DAY_MS

    private val IMPORTANT_DOC_PHRASES = listOf(
        "passport",
        "driver's license",
        "drivers license",
        "driver license",
        "driving license",
        "driving licence",
        "driver's licence",
        "national id",
        "government id",
        "photo id",
        "state id",
        "student id",
        "employee id",
        "voter id",
        "tax id",
        "id card",
        "identity card",
        "identification card",
        "social security",
        "ssn",
        "birth certificate",
        "marriage certificate",
        "death certificate",
        "citizenship",
        "green card",
        "residence permit",
        "medical",
        "prescription",
        "diagnosis",
        "lab result",
        "immunization",
        "vaccination",
        "health card",
        "medicare",
        "medicaid",
        "patient portal",
        "hospital",
        "contract",
        "non-disclosure",
        "nda",
        "power of attorney",
        "mortgage",
        "lease",
        "tenancy",
        "rental agreement",
        "diploma",
        "degree certificate",
        "academic transcript",
        "official transcript",
        "insurance",
        "policy number",
        "claim number",
        "warranty",
        "extended protection",
        "recovery code",
        "recovery codes",
        "recovery phrase",
        "seed phrase",
        "backup code",
        "backup codes",
        "2fa backup",
        "master key",
        "private key",
        "secret phrase",
        "mnemonic",
        "bank statement",
        "account statement",
        "routing number",
        "iban",
        "swift code",
        "wire transfer",
        "tax return",
        "tax form",
        "tax statement",
        "tax notice",
        "tax filing",
        "income tax",
        "property tax",
        "federal tax",
        "state tax",
        "turbotax",
        "w-2",
        "1099",
        "1040",
        "irs",
        "taxes"
    )

    private val IMPORTANT_DOC_CATEGORIES = setOf(
        "id",
        "ids",
        "identity",
        "passport",
        "license",
        "tax",
        "taxes",
        "medical",
        "health",
        "contract",
        "legal",
        "diploma",
        "education",
        "insurance",
        "warranty",
        "lease",
        "bank",
        "banking",
        "finance",
        "important",
        "documents"
    )

    private val TAX_WORD_REGEX = Regex(
        """(?<!sales\s)(?<!vat\s)(?<!estimated\s)\btax\b(?!\s*:?\s*\$)""",
        RegexOption.IGNORE_CASE
    )

    private val STANDALONE_UPPERCASE_ID_REGEX = Regex(
        """(?<!Order\s)(?<!Transaction\s)(?<!Tracking\s)(?<!User\s)(?<!Session\s)(?<!Apple\s)(?<!Device\s)(?<!Merchant\s)(?<!Ticket\s)(?<!Booking\s)(?<!Receipt\s)(?<!Confirmation\s)\bID\b"""
    )

    private val OTP_PHRASES = listOf(
        "verification code",
        "one-time password",
        "one time password",
        "one-time code",
        "one time code",
        "security code",
        "2fa",
        "two-factor",
        "two factor",
        "otp",
        "login code",
        "sign-in code",
        "signin code",
        "authentication code",
        "do not share this code",
        "code expires in",
        "passcode is",
        "your code is"
    )

    private val OTP_PATTERN_REGEX = Regex(
        """\b(?:verification|security|login|otp|2fa|pass)\s*code\s*(?:is|:|#|-)?\s*\d{4,8}\b""",
        RegexOption.IGNORE_CASE
    )

    private val DELIVERY_PHRASES = listOf(
        "out for delivery",
        "package delivered",
        "has been delivered",
        "was delivered",
        "delivered today",
        "in transit",
        "arriving today",
        "shipment update",
        "delivery update",
        "tracking number",
        "tracking #"
    )

    private val TRACKING_NUMBER_REGEX = Regex(
        """\b1Z[0-9A-Z]{16}\b|\b(?:94|92|93|95)\d{18,22}\b""",
        RegexOption.IGNORE_CASE
    )

    private val DELIVERY_CONTEXT_WORDS = listOf(
        "tracking", "delivery", "delivered", "package", "parcel", "shipment", "ups", "usps", "fedex", "dhl"
    )

    private val PARKING_PHRASES = listOf(
        "parking pass",
        "parking receipt",
        "parking spot",
        "parking garage",
        "parking meter",
        "paybyphone",
        "parkmobile",
        "honkmobile",
        "level p1",
        "level p2",
        "level p3",
        "level p4",
        "parked at"
    )

    private val BOARDING_PHRASES = listOf(
        "boarding pass",
        "boarding time",
        "boarding group",
        "gate closes"
    )

    private val EVENT_PASS_PHRASES = listOf(
        "event pass",
        "concert ticket",
        "admit one",
        "entry pass",
        "day pass",
        "qr ticket"
    )

    private val QR_PHRASES = listOf(
        "temporary qr",
        "one-time qr",
        "qr code",
        "qr pass",
        "scan qr",
        "scan this qr",
        "scan to check in",
        "scan to enter"
    )

    private val ERROR_UI_PHRASES = listOf(
        "something went wrong",
        "error 404",
        "404 not found",
        "500 internal",
        "network error",
        "connection failed",
        "unable to connect",
        "no internet connection",
        "try again later",
        "has stopped",
        "keeps stopping",
        "failed to load",
        "page not found",
        "error occurred"
    )

    private val LOADING_UI_PHRASES = listOf(
        "loading...",
        "please wait",
        "buffering",
        "connecting...",
        "signing in...",
        "loading screen",
        "updating...",
        "preparing..."
    )

    private val SETTINGS_UI_PHRASES = listOf(
        "app settings",
        "settings menu",
        "system settings",
        "developer options",
        "about phone",
        "storage settings",
        "notification settings",
        "privacy settings",
        "display & brightness",
        "sound & vibration",
        "software update",
        "app info",
        "force stop",
        "clear cache"
    )

    private val DIAGNOSTIC_UI_PHRASES = listOf(
        "speedtest",
        "ookla",
        "download mbps",
        "upload mbps",
        "ping ms",
        "battery usage",
        "screen on time",
        "battery health",
        "charging rapidly",
        "signal strength",
        "geekbench"
    )

    private val CART_UI_PHRASES = listOf(
        "add to cart",
        "shopping cart",
        "your cart",
        "cart is empty",
        "proceed to checkout",
        "checkout"
    )

    private val BLANK_CAPTURE_PHRASES = listOf(
        "blank screen",
        "solid color",
        "black screen",
        "accidental screenshot",
        "pocket screenshot"
    )

    fun detect(
        items: List<ScreenshotEntity>,
        mediaIdsWithPeopleOrPets: Set<Long>,
        exactContentHashes: Map<Long, String>,
        mediaPathsByUri: Map<String, String> = emptyMap(),
        nowMillis: Long = System.currentTimeMillis()
    ): SmartCleanupResult {
        if (items.isEmpty()) return SmartCleanupResult()

        val candidatesById = LinkedHashMap<Long, SmartCleanupCandidate>()
        val pathById = HashMap<Long, String>(items.size)
        items.forEach { item ->
            pathById[item.id] = resolveFolderPath(item, mediaPathsByUri)
        }

        // Rule 1: Expired / One-Time Info (never Camera photos)
        for (item in items) {
            if (!passesBaseExclusions(item, mediaIdsWithPeopleOrPets, nowMillis)) continue
            val pathLower = pathById[item.id].orEmpty()
            if (isCameraPath(pathLower)) continue

            evaluateExpiredOrOneTime(item, nowMillis)?.let { candidate ->
                candidatesById[item.id] = candidate
            }
        }

        // Rule 2: Exact Duplicates (identical fileSizeBytes + SHA-256; oldest original always kept).
        // Allowed for DCIM/Camera too, while still respecting all other hard exclusions.
        val activePublicImages = items.filter { item ->
            item.mediaType == ScreenshotEntity.MEDIA_TYPE_IMAGE &&
                !item.isLocked &&
                !item.isTrashed &&
                !item.isArchived &&
                item.fileSizeBytes > 0L &&
                !exactContentHashes[item.id].isNullOrBlank()
        }
        val duplicateGroups = activePublicImages.groupBy { item ->
            item.fileSizeBytes to exactContentHashes.getValue(item.id)
        }.values.filter { it.size >= 2 }

        for (group in duplicateGroups) {
            // If any copy in this byte-identical group is linked to People & Pets or is an important doc,
            // protect the whole group so unscanned duplicates of family/pet/document photos are never flagged.
            if (group.any { it.id in mediaIdsWithPeopleOrPets || hasImportantDocumentKeywords(it) }) {
                continue
            }
            val orderedOldestFirst = group.sortedWith(
                compareBy<ScreenshotEntity> { it.capturedAtMillis }
                    .thenBy { it.id }
            )
            val duplicatesOnly = orderedOldestFirst.drop(1)
            for (copy in duplicatesOnly) {
                if (copy.id in candidatesById) continue
                if (!passesBaseExclusions(copy, mediaIdsWithPeopleOrPets, nowMillis)) continue
                candidatesById[copy.id] = SmartCleanupCandidate(
                    entity = copy,
                    group = SmartCleanupGroup.EXACT_DUPLICATES,
                    cleanupReason = "Exact duplicate"
                )
            }
        }

        // Rule 3: Throwaway Screenshots & Downloads (> 14 days old, never Camera photos)
        for (item in items) {
            if (item.id in candidatesById) continue
            if (!passesBaseExclusions(item, mediaIdsWithPeopleOrPets, nowMillis)) continue
            val pathLower = pathById[item.id].orEmpty()
            if (isCameraPath(pathLower)) continue
            if (!isScreenshotOrDownload(item, pathLower)) continue

            evaluateThrowawayScreenshotOrDownload(item, nowMillis)?.let { candidate ->
                candidatesById[item.id] = candidate
            }
        }

        val sortedCandidates = candidatesById.values.sortedWith(
            compareBy<SmartCleanupCandidate> { it.group.ordinal }
                .thenByDescending { it.entity.fileSizeBytes }
                .thenByDescending { it.entity.capturedAtMillis }
        )
        val totalBytes = sortedCandidates.sumOf { it.entity.fileSizeBytes.coerceAtLeast(0L) }
        return SmartCleanupResult(
            candidates = sortedCandidates,
            totalReclaimableBytes = totalBytes
        )
    }

    internal fun passesBaseExclusions(
        item: ScreenshotEntity,
        mediaIdsWithPeopleOrPets: Set<Long>,
        nowMillis: Long
    ): Boolean {
        if (item.mediaType != ScreenshotEntity.MEDIA_TYPE_IMAGE) return false
        if (item.isFavorite) return false
        if (item.isTrashed) return false
        if (item.cleanupDismissed) return false
        if (item.isLocked || item.isArchived) return false
        if (item.id in mediaIdsWithPeopleOrPets) return false
        if (item.capturedAtMillis <= 0L) return false
        val ageMillis = nowMillis - item.capturedAtMillis
        if (ageMillis < MIN_AGE_MS) return false
        if (hasImportantDocumentKeywords(item)) return false
        return true
    }

    internal fun hasImportantDocumentKeywords(item: ScreenshotEntity): Boolean {
        val rawCombined = "${item.ocrText}\n${item.aiSummary}\n${item.category}".trim()
        if (rawCombined.isBlank()) return false

        val categoryLower = item.category.trim().lowercase(Locale.US)
        if (categoryLower in IMPORTANT_DOC_CATEGORIES ||
            IMPORTANT_DOC_CATEGORIES.any { token ->
                token.length >= 4 && categoryLower.contains(token)
            }
        ) {
            return true
        }

        val lower = rawCombined.lowercase(Locale.US)
        if (IMPORTANT_DOC_PHRASES.any { lower.contains(it) }) {
            return true
        }
        if (TAX_WORD_REGEX.containsMatchIn(rawCombined)) {
            return true
        }
        if (STANDALONE_UPPERCASE_ID_REGEX.containsMatchIn(rawCombined)) {
            return true
        }
        return false
    }

    private fun evaluateExpiredOrOneTime(
        item: ScreenshotEntity,
        nowMillis: Long
    ): SmartCleanupCandidate? {
        val expiry = item.expirationDateMillis
        // Never flag items whose deadline is still active or in the future
        if (expiry != null && expiry >= nowMillis) {
            return null
        }

        val ageDays = ((nowMillis - item.capturedAtMillis) / DAY_MS).toInt().coerceAtLeast(1)
        val ageLabel = formatAgeDays(ageDays)
        val combinedText = "${item.ocrText}\n${item.aiSummary}"
        val lower = combinedText.lowercase(Locale.US)

        val isOtp = OTP_PHRASES.any { lower.contains(it) } || OTP_PATTERN_REGEX.containsMatchIn(combinedText)
        if (isOtp) {
            return SmartCleanupCandidate(
                entity = item,
                group = SmartCleanupGroup.EXPIRED_AND_ONE_TIME,
                cleanupReason = "Expired 2FA code • $ageLabel"
            )
        }

        if (expiry != null && expiry < nowMillis) {
            val cleanLabel = item.expirationLabel?.trim()?.takeIf { it.isNotBlank() }
            val reason = if (cleanLabel != null) {
                "Expired ${cleanLabel.lowercase(Locale.US)} • $ageLabel"
            } else {
                val expiredDays = ((nowMillis - expiry) / DAY_MS).toInt().coerceAtLeast(1)
                "Expired ${expiredDays}d ago • $ageLabel"
            }
            return SmartCleanupCandidate(
                entity = item,
                group = SmartCleanupGroup.EXPIRED_AND_ONE_TIME,
                cleanupReason = reason
            )
        }

        val isDelivery = DELIVERY_PHRASES.any { lower.contains(it) } ||
            (TRACKING_NUMBER_REGEX.containsMatchIn(combinedText) &&
                DELIVERY_CONTEXT_WORDS.any { lower.contains(it) })
        if (isDelivery) {
            return SmartCleanupCandidate(
                entity = item,
                group = SmartCleanupGroup.EXPIRED_AND_ONE_TIME,
                cleanupReason = "Old delivery update • $ageLabel"
            )
        }

        val ageMillis = nowMillis - item.capturedAtMillis
        if (ageMillis >= PASS_MAX_AGE_MS) {
            val isParking = item.categoryEnum == ScreenshotCategory.PARKING_NOTES ||
                item.category.contains("parking", ignoreCase = true) ||
                PARKING_PHRASES.any { lower.contains(it) }
            if (isParking) {
                return SmartCleanupCandidate(
                    entity = item,
                    group = SmartCleanupGroup.EXPIRED_AND_ONE_TIME,
                    cleanupReason = "Old parking pass • $ageLabel"
                )
            }

            val isBoarding = BOARDING_PHRASES.any { lower.contains(it) } ||
                (lower.contains("flight") && (lower.contains("boarding") || lower.contains("gate ") || lower.contains("seat ")))
            if (isBoarding) {
                return SmartCleanupCandidate(
                    entity = item,
                    group = SmartCleanupGroup.EXPIRED_AND_ONE_TIME,
                    cleanupReason = "Old boarding pass • $ageLabel"
                )
            }

            val isEventPass = item.categoryEnum == ScreenshotCategory.TICKETS_EVENTS ||
                EVENT_PASS_PHRASES.any { lower.contains(it) }
            if (isEventPass) {
                return SmartCleanupCandidate(
                    entity = item,
                    group = SmartCleanupGroup.EXPIRED_AND_ONE_TIME,
                    cleanupReason = "Old event pass • $ageLabel"
                )
            }
        }

        val tagsAndTextLower = "$lower\n${item.tags.lowercase(Locale.US)}"
        val isWifi = tagsAndTextLower.contains("wi-fi") ||
            tagsAndTextLower.contains("wifi") ||
            tagsAndTextLower.contains("ssid")
        val isTempQr = !isWifi && QR_PHRASES.any { tagsAndTextLower.contains(it) }
        if (isTempQr) {
            return SmartCleanupCandidate(
                entity = item,
                group = SmartCleanupGroup.EXPIRED_AND_ONE_TIME,
                cleanupReason = "Temporary QR code • $ageLabel"
            )
        }

        return null
    }

    private fun evaluateThrowawayScreenshotOrDownload(
        item: ScreenshotEntity,
        nowMillis: Long
    ): SmartCleanupCandidate? {
        val ageMillis = nowMillis - item.capturedAtMillis
        if (ageMillis < THROWAWAY_MIN_AGE_MS) return null
        if (item.expirationDateMillis != null && item.expirationDateMillis >= nowMillis) return null

        val ageDays = (ageMillis / DAY_MS).toInt().coerceAtLeast(14)
        val ageLabel = formatAgeDays(ageDays)
        val textLower = "${item.aiSummary}\n${item.ocrText}".lowercase(Locale.US)

        return when {
            ERROR_UI_PHRASES.any { textLower.contains(it) } -> SmartCleanupCandidate(
                entity = item,
                group = SmartCleanupGroup.THROWAWAY_SCREENSHOTS,
                cleanupReason = "Old error screenshot • $ageLabel"
            )
            LOADING_UI_PHRASES.any { textLower.contains(it) } -> SmartCleanupCandidate(
                entity = item,
                group = SmartCleanupGroup.THROWAWAY_SCREENSHOTS,
                cleanupReason = "Old loading screen • $ageLabel"
            )
            SETTINGS_UI_PHRASES.any { textLower.contains(it) } -> SmartCleanupCandidate(
                entity = item,
                group = SmartCleanupGroup.THROWAWAY_SCREENSHOTS,
                cleanupReason = "Old settings screenshot • $ageLabel"
            )
            DIAGNOSTIC_UI_PHRASES.any { textLower.contains(it) } -> SmartCleanupCandidate(
                entity = item,
                group = SmartCleanupGroup.THROWAWAY_SCREENSHOTS,
                cleanupReason = "Old speedtest/battery capture • $ageLabel"
            )
            CART_UI_PHRASES.any { textLower.contains(it) } ||
                (textLower.contains("order summary") &&
                    !textLower.contains("receipt") &&
                    !textLower.contains("invoice")) -> SmartCleanupCandidate(
                entity = item,
                group = SmartCleanupGroup.THROWAWAY_SCREENSHOTS,
                cleanupReason = "Old cart/order screen • $ageLabel"
            )
            (item.perceptualHash != null &&
                !PerceptualHasher.isValidPerceptualHash(item.perceptualHash) &&
                item.ocrText.isBlank()) ||
                BLANK_CAPTURE_PHRASES.any { textLower.contains(it) } -> SmartCleanupCandidate(
                entity = item,
                group = SmartCleanupGroup.THROWAWAY_SCREENSHOTS,
                cleanupReason = "Blank/accidental capture • $ageLabel"
            )
            else -> null
        }
    }

    internal fun resolveFolderPath(
        item: ScreenshotEntity,
        mediaPathsByUri: Map<String, String>
    ): String {
        val mapped = mediaPathsByUri[item.contentUri]
        val raw = mapped?.takeIf { it.isNotBlank() }
            ?: runCatching { Uri.parse(item.contentUri).path }.getOrNull().orEmpty()
        return raw.replace('\\', '/').lowercase(Locale.US)
    }

    internal fun isCameraPath(pathLower: String): Boolean {
        if (pathLower.isBlank()) return false
        return pathLower.contains("dcim/camera") ||
            (pathLower.startsWith("dcim/") && !pathLower.contains("screenshot"))
    }

    internal fun isScreenshotOrDownload(item: ScreenshotEntity, pathLower: String): Boolean {
        if (pathLower.contains("screenshot") || pathLower.contains("download")) {
            return true
        }
        if (pathLower.isNotBlank()) {
            return false
        }
        return item.displayName.contains("screenshot", ignoreCase = true) ||
            item.displayName.startsWith("download", ignoreCase = true) ||
            item.category.equals("Screenshots", ignoreCase = true)
    }

    private fun formatAgeDays(days: Int): String =
        if (days == 1) "1 day old" else "$days days old"
}
