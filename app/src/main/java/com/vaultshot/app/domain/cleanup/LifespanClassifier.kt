package com.vaultshot.app.domain.cleanup

import com.vaultshot.app.data.model.ScreenshotCategory

enum class ItemLifespan(
    val label: String,
    val shortLabel: String
) {
    TEMPORARY_24H("Temporary (24h)", "24h Temp"),
    SHORT_TERM_7D("Short-Term (7d)", "7d Short-Term"),
    EVENT_BASED("Event-Based", "Event +24h"),
    CUSTOM_30D("30-Day Timer", "30d Timer"),
    PERMANENT("Permanent", "Permanent");

    companion object {
        fun fromStored(value: String?): ItemLifespan {
            if (value.isNullOrBlank()) return PERMANENT
            return entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) } ?: PERMANENT
        }
    }
}

enum class SelfDestructPreset(
    val label: String,
    val durationMillis: Long?,
    val lifespan: ItemLifespan
) {
    HOURS_24("24h", 24L * 60L * 60L * 1000L, ItemLifespan.TEMPORARY_24H),
    DAYS_7("7d", 7L * 24L * 60L * 60L * 1000L, ItemLifespan.SHORT_TERM_7D),
    DAYS_30("30d", 30L * 24L * 60L * 60L * 1000L, ItemLifespan.CUSTOM_30D),
    NEVER("Never", null, ItemLifespan.PERMANENT)
}

data class LifespanResult(
    val lifespan: ItemLifespan,
    val selfDestructAtMillis: Long?,
    val reason: String
)

object LifespanClassifier {

    private const val HOUR_MS = 60L * 60L * 1000L
    private const val DAY_MS = 24L * HOUR_MS

    private val permanentIdKeywords = listOf(
        "passport",
        "driver license",
        "driver's license",
        "drivers license",
        "national id",
        "government id",
        "identity card",
        "social security",
        "social insurance",
        "health card",
        "medicare",
        "birth certificate",
        "insurance policy",
        "insurance card",
        "vaccination record"
    )

    private val otpAnd2faKeywords = listOf(
        "verification code",
        "security code",
        "one-time",
        "one time code",
        "one time password",
        "otp",
        "2fa",
        "two-factor",
        "two factor",
        "authenticator",
        "login code",
        "sign-in code",
        "passcode",
        "confirmation code",
        "do not share this code",
        "code expires in"
    )

    private val parkingKeywords = listOf(
        "parking",
        "garage",
        "parked",
        "parking meter",
        "paybyphone",
        "parkmobile",
        "honkmobile",
        "spot#",
        "stall ",
        "deck ",
        "valet"
    )

    private val parkingSpotRegex = Regex(
        """\b(?:level|floor|row|bay|zone|section|deck|lot|spot|stall)\s*[:#-]?\s*[A-Z0-9]{1,4}\b""",
        RegexOption.IGNORE_CASE
    )

    private val otpSixDigitRegex = Regex(
        """\b(?:code|otp|pin)\s*(?:is|:|#|-)?\s*\d{4,8}\b""",
        RegexOption.IGNORE_CASE
    )

    private val eventKeywords = listOf(
        "ticket",
        "admit one",
        "concert",
        "boarding pass",
        "flight",
        "gate ",
        "seat ",
        "showtime",
        "event",
        "reservation",
        "coupon",
        "promo code",
        "voucher",
        "discount",
        "expires",
        "valid until",
        "valid thru",
        "return by",
        "return window",
        "return policy",
        "exchange by",
        "refund"
    )

    private val trackingKeywords = listOf(
        "tracking",
        "tracking #",
        "out for delivery",
        "in transit",
        "shipped",
        "delivered",
        "usps",
        "ups",
        "fedex",
        "dhl",
        "canada post",
        "purolator",
        "royal mail",
        "parcel",
        "shipment"
    )

    private val upsTrackingRegex = Regex("""\b1Z[0-9A-Z]{16}\b""", RegexOption.IGNORE_CASE)

    private val memeAndSocialKeywords = listOf(
        "meme",
        "lmao",
        "lmfao",
        "bruh",
        "pov:",
        "nobody:",
        "me when",
        "when you",
        "retweet",
        "reposts",
        "r/",
        "reddit",
        "9gag",
        "imgur",
        "tiktok",
        "shitpost",
        "relatable"
    )

    private val tempNoteKeywords = listOf(
        "todo",
        "to-do",
        "shopping list",
        "grocery list",
        "groceries",
        "note to self",
        "quick note",
        "don't forget",
        "dont forget",
        "remind me",
        "checklist",
        "errands"
    )

    private val ticketProtectionKeywords = listOf(
        "concert",
        "ticket",
        "admit one",
        "boarding pass",
        "flight",
        "showtime",
        "arena",
        "stadium",
        "festival",
        "warranty",
        "reservation"
    )

    fun classify(
        ocrText: String,
        displayName: String,
        summary: String,
        category: ScreenshotCategory,
        detectedExpirationMillis: Long?,
        capturedAtMillis: Long
    ): LifespanResult {
        val combined = "$displayName\n$summary\n$ocrText"
        val lower = combined.lowercase()
        val nowMillis = System.currentTimeMillis()

        if (category == ScreenshotCategory.RECIPES ||
            permanentIdKeywords.any { lower.contains(it) }
        ) {
            return LifespanResult(
                lifespan = ItemLifespan.PERMANENT,
                selfDestructAtMillis = null,
                reason = if (category == ScreenshotCategory.RECIPES) "Recipe (Permanent)" else "ID / Important record"
            )
        }

        // Never auto-assign a 24h or premature self-destruct timer to items with a future deadline
        // (e.g., upcoming concert tickets, flights, coupons, return deadlines, warranties).
        if (detectedExpirationMillis != null && detectedExpirationMillis > nowMillis) {
            return LifespanResult(
                lifespan = ItemLifespan.PERMANENT,
                selfDestructAtMillis = null,
                reason = "Kept permanently (upcoming deadline)"
            )
        }

        val isProtectedTicketOrEvent = category == ScreenshotCategory.TICKETS_EVENTS ||
            ticketProtectionKeywords.any { lower.contains(it) }

        val isOtp = otpAnd2faKeywords.any { lower.contains(it) } || otpSixDigitRegex.containsMatchIn(combined)
        val isParking = parkingKeywords.any { lower.contains(it) } ||
            (category == ScreenshotCategory.PARKING_NOTES && parkingSpotRegex.containsMatchIn(combined))

        if ((isOtp || isParking) && !isProtectedTicketOrEvent) {
            return LifespanResult(
                lifespan = ItemLifespan.TEMPORARY_24H,
                selfDestructAtMillis = capturedAtMillis + DAY_MS,
                reason = if (isOtp) "2FA / OTP code (24h)" else "Parking spot (24h)"
            )
        }

        val isEventOrReturn = isProtectedTicketOrEvent ||
            category == ScreenshotCategory.RECEIPTS_RETURNS ||
            eventKeywords.any { lower.contains(it) }

        if (detectedExpirationMillis != null && isEventOrReturn) {
            return LifespanResult(
                lifespan = ItemLifespan.EVENT_BASED,
                selfDestructAtMillis = detectedExpirationMillis + DAY_MS,
                reason = "Expires 24h after event date"
            )
        }

        val isTracking = trackingKeywords.any { lower.contains(it) } || upsTrackingRegex.containsMatchIn(combined)
        val isMeme = memeAndSocialKeywords.any { lower.contains(it) }
        val isTempNote = tempNoteKeywords.any { lower.contains(it) } ||
            category == ScreenshotCategory.PARKING_NOTES

        if ((isTracking || isMeme || isTempNote) && !isProtectedTicketOrEvent) {
            val reason = when {
                isTracking -> "Tracking info (7d)"
                isMeme -> "Meme / social clip (7d)"
                else -> "Temporary note (7d)"
            }
            return LifespanResult(
                lifespan = ItemLifespan.SHORT_TERM_7D,
                selfDestructAtMillis = capturedAtMillis + (7L * DAY_MS),
                reason = reason
            )
        }

        if (detectedExpirationMillis != null) {
            return LifespanResult(
                lifespan = ItemLifespan.EVENT_BASED,
                selfDestructAtMillis = detectedExpirationMillis + DAY_MS,
                reason = "Expires 24h after detected date"
            )
        }

        return LifespanResult(
            lifespan = ItemLifespan.PERMANENT,
            selfDestructAtMillis = null,
            reason = "Kept permanently"
        )
    }
}
