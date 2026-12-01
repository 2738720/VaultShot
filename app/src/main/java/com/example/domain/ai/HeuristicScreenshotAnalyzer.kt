package com.example.domain.ai

import com.example.data.model.QuickAction
import com.example.data.model.QuickActionType
import com.example.data.model.ScreenshotCategory
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class HeuristicScreenshotAnalyzer {

    fun analyze(
        ocrText: String,
        displayName: String,
        capturedAtMillis: Long
    ): AiAnalysisResult {
        val combined = "$displayName\n$ocrText".trim()
        val lower = combined.lowercase(Locale.US)

        val category = classifyCategory(lower)
        val (expiryMillis, expiryLabel) = extractExpiration(combined, lower, category, capturedAtMillis)
        val tags = extractTags(combined, lower, category)
        val summary = buildSummary(ocrText, displayName, category, expiryMillis, expiryLabel)

        return AiAnalysisResult(
            summary = summary,
            category = category,
            tags = tags,
            expirationDateMillis = expiryMillis,
            expirationLabel = expiryLabel,
            analyzedByLlm = false
        )
    }

    fun classifyCategory(lower: String): ScreenshotCategory {
        val scores = mutableMapOf(
            ScreenshotCategory.RECEIPTS_RETURNS to 0,
            ScreenshotCategory.PASSWORDS_CODES to 0,
            ScreenshotCategory.TICKETS_EVENTS to 0,
            ScreenshotCategory.RECIPES to 0,
            ScreenshotCategory.PARKING_NOTES to 0
        )

        fun addScore(cat: ScreenshotCategory, keywords: List<String>, weight: Int = 2) {
            keywords.forEach { kw ->
                if (lower.contains(kw)) {
                    scores[cat] = (scores[cat] ?: 0) + weight
                }
            }
        }

        addScore(
            ScreenshotCategory.RECEIPTS_RETURNS,
            listOf(
                "receipt", "subtotal", "total", "tax", "return policy", "return by",
                "return window", "refund", "order #", "order#", "invoice", "purchase",
                "tracking", "shipment", "parcel", "delivery", "ups", "fedex", "usps", "coupon",
                "promo code", "discount", "off your", "valid through", "store credit"
            )
        )
        addScore(
            ScreenshotCategory.PASSWORDS_CODES,
            listOf(
                "wi-fi", "wifi", "ssid", "network", "password", "passcode", "wpa",
                "pin code", "verification code", "2fa", "otp", "access code", "gate code",
                "login", "secret key", "backup code", "guest network"
            ),
            weight = 3
        )
        addScore(
            ScreenshotCategory.TICKETS_EVENTS,
            listOf(
                "ticket", "concert", "admit", "doors", "row", "seat", "section", "venue",
                "theater", "theatre", "arena", "stadium", "boarding", "flight", "gate",
                "event", "showtime", "appointment", "reservation", "check-in", "live at",
                "festival", "pass"
            ),
            weight = 2
        )
        addScore(
            ScreenshotCategory.RECIPES,
            listOf(
                "recipe", "ingredients", "prep", "cook", "servings", "tbsp", "tsp",
                "cloves", "garlic", "lemon", "pasta", "spaghetti", "olive oil", "parmesan",
                "bake", "simmer", "boil", "chop", "whisk", "preheat", "flour", "basil"
            ),
            weight = 2
        )
        addScore(
            ScreenshotCategory.PARKING_NOTES,
            listOf(
                "parking", "garage", "level", "deck", "spot", "stall", "section",
                "elevator", "lot ", "bay ", "floor", "p1", "p2", "p3", "p4", "zone",
                "note", "reminder", "todo", "address"
            ),
            weight = 2
        )

        if (TRACKING_REGEX.containsMatchIn(lower) || lower.contains("tracking")) {
            scores[ScreenshotCategory.RECEIPTS_RETURNS] =
                (scores[ScreenshotCategory.RECEIPTS_RETURNS] ?: 0) + 4
        }

        val best = scores.maxByOrNull { it.value }
        return if (best != null && best.value >= 2) best.key else ScreenshotCategory.OTHER
    }

    fun extractExpiration(
        originalText: String,
        lower: String,
        category: ScreenshotCategory,
        capturedAtMillis: Long
    ): Pair<Long?, String?> {
        if (originalText.isBlank()) return null to null

        val startOfTodayMillis = startOfTodayMillis()
        val maxFutureMillis = startOfTodayMillis + (730L * 24 * 60 * 60 * 1000)

        val isGenericShoppingPage = SHOPPING_PAGE_SIGNALS.any { lower.contains(it) }

        val lines = originalText.lines().map { it.trim() }.filter { it.isNotEmpty() }

        for (idx in lines.indices) {
            val line = lines[idx]
            val lineLower = line.lowercase(Locale.US)

            if (NON_DEADLINE_LINE_SIGNALS.any { lineLower.contains(it) }) continue

            val hasStrictReturnOrCouponKeyword = STRICT_SHOPPING_DEADLINE_KEYWORDS.any {
                lineLower.contains(it)
            }
            val hasExplicitDeadlineKeyword = EXPLICIT_DEADLINE_KEYWORDS.any {
                lineLower.contains(it)
            }

            if (isGenericShoppingPage && !hasStrictReturnOrCouponKeyword) {
                continue
            }
            if (!hasExplicitDeadlineKeyword) {
                continue
            }

            // Check date on this line, or immediately adjacent next line when label ends with ':'
            val candidateLine = if (parseExplicitDate(line) != null) {
                line
            } else if (idx + 1 < lines.size && (line.endsWith(":") || line.length <= 28)) {
                lines[idx + 1]
            } else {
                ""
            }

            val parsed = if (candidateLine.isNotEmpty()) parseExplicitDate(candidateLine) else null
            if (parsed != null && parsed in startOfTodayMillis..maxFutureMillis) {
                val label = inferDeadlineLabel(lineLower, category)
                return parsed to label
            }
        }

        // Only accept relative "expires in X days" / "30-day return window" when not a generic product listing
        if (!isGenericShoppingPage) {
            val inDaysMatch = IN_DAYS_REGEX.find(lower)
            if (inDaysMatch != null) {
                val days = inDaysMatch.groupValues[1].toIntOrNull()
                if (days != null && days in 1..365) {
                    val target = addDaysAtNoon(capturedAtMillis, days)
                    if (target in startOfTodayMillis..maxFutureMillis) {
                        val label = inferDeadlineLabel(inDaysMatch.value.lowercase(Locale.US), category)
                        return target to label
                    }
                }
            }

            val returnDaysMatch = RETURN_WINDOW_REGEX.find(lower)
            if (returnDaysMatch != null && (lower.contains("receipt") || lower.contains("order #") || lower.contains("invoice"))) {
                val days = returnDaysMatch.groupValues[1].toIntOrNull()
                if (days != null && days in 1..180) {
                    val target = addDaysAtNoon(capturedAtMillis, days)
                    if (target in startOfTodayMillis..maxFutureMillis) {
                        return target to "$days-day return deadline"
                    }
                }
            }
        }

        return null to null
    }

    private fun startOfTodayMillis(): Long {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    private fun parseExplicitDate(line: String): Long? {
        MONTH_DAY_YEAR_REGEX.find(line)?.let { match ->
            val monthStr = match.groupValues[1]
            val day = match.groupValues[2].toIntOrNull() ?: return@let
            val year = match.groupValues[3].toIntOrNull() ?: currentYear()
            val monthIndex = parseMonth(monthStr)
            if (monthIndex != null && day in 1..31) {
                return buildDateMillis(year, monthIndex, day)
            }
        }

        ISO_DATE_REGEX.find(line)?.let { match ->
            val year = match.groupValues[1].toIntOrNull() ?: return@let
            val month = match.groupValues[2].toIntOrNull() ?: return@let
            val day = match.groupValues[3].toIntOrNull() ?: return@let
            if (month in 1..12 && day in 1..31 && year in 2020..2035) {
                return buildDateMillis(year, month - 1, day)
            }
        }

        SLASH_DATE_REGEX.find(line)?.let { match ->
            val month = match.groupValues[1].toIntOrNull() ?: return@let
            val day = match.groupValues[2].toIntOrNull() ?: return@let
            val rawYear = match.groupValues[3].toIntOrNull() ?: return@let
            val year = if (rawYear < 100) 2000 + rawYear else rawYear
            if (month in 1..12 && day in 1..31 && year in 2020..2035) {
                return buildDateMillis(year, month - 1, day)
            }
        }

        MONTH_DAY_ONLY_REGEX.find(line)?.let { match ->
            val monthStr = match.groupValues[1]
            val day = match.groupValues[2].toIntOrNull() ?: return@let
            val monthIndex = parseMonth(monthStr)
            if (monthIndex != null && day in 1..31) {
                val cal = Calendar.getInstance()
                val year = cal.get(Calendar.YEAR)
                val candidate = buildDateMillis(year, monthIndex, day)
                val startOfToday = startOfTodayMillis()
                return if (candidate < startOfToday) {
                    null
                } else {
                    candidate
                }
            }
        }

        return null
    }

    private fun inferDeadlineLabel(lower: String, category: ScreenshotCategory): String {
        return when {
            lower.contains("return") || lower.contains("refund") -> "Return deadline"
            lower.contains("coupon") || lower.contains("promo") || lower.contains("discount") ||
                lower.contains("offer") || lower.contains("redeem") -> "Coupon expires"
            lower.contains("due") || lower.contains("pay by") || lower.contains("bill") -> "Bill due"
            lower.contains("concert") || lower.contains("live") || lower.contains("doors") -> "Event date"
            lower.contains("flight") || lower.contains("boarding") || lower.contains("gate closes") -> "Boarding pass"
            lower.contains("appointment") || lower.contains("reservation") || lower.contains("check-in") ||
                lower.contains("check in") -> "Appointment"
            category == ScreenshotCategory.TICKETS_EVENTS -> "Event date"
            category == ScreenshotCategory.RECEIPTS_RETURNS -> "Return deadline"
            else -> "Expires"
        }
    }

    private fun buildSummary(
        ocrText: String,
        displayName: String,
        category: ScreenshotCategory,
        expiryMillis: Long?,
        expiryLabel: String?
    ): String {
        val lines = ocrText.lines().map { it.trim() }.filter { it.length > 2 }
        val lower = ocrText.lowercase(Locale.US)
        val dateStr = expiryMillis?.let {
            SimpleDateFormat("MMM d, yyyy", Locale.US).format(it)
        }

        return when (category) {
            ScreenshotCategory.PASSWORDS_CODES -> {
                val ssid = WIFI_SSID_REGEX.find(ocrText)?.groupValues?.getOrNull(1)?.trim()
                val hasPassword = lower.contains("password") || lower.contains("passcode")
                when {
                    ssid != null && hasPassword ->
                        "Wi-Fi credentials for network \"$ssid\" with saved password."
                    lower.contains("wi-fi") || lower.contains("wifi") ->
                        "Saved Wi-Fi network connection details and access credentials."
                    else ->
                        "Saved access code or login credentials captured for quick lookup."
                }
            }

            ScreenshotCategory.PARKING_NOTES -> {
                val level = PARKING_LEVEL_REGEX.find(ocrText)?.value?.trim()
                val spot = PARKING_SPOT_REGEX.find(ocrText)?.value?.trim()
                when {
                    level != null && spot != null ->
                        "Parking spot saved at $level, $spot."
                    level != null ->
                        "Parking garage reminder saved for $level."
                    lines.isNotEmpty() ->
                        "Saved location note: ${lines.take(2).joinToString(" — ").take(95)}."
                    else ->
                        "Saved parking location or quick reference note."
                }
            }

            ScreenshotCategory.RECEIPTS_RETURNS -> {
                val amount = PRICE_REGEX.findAll(ocrText).lastOrNull()?.value
                val tracking = TRACKING_REGEX.find(ocrText)?.value
                val merchant = lines.firstOrNull { l ->
                    !l.lowercase(Locale.US).contains("receipt") && l.length in 3..42
                }
                when {
                    tracking != null -> {
                        val suffix = dateStr?.let { " Expected by $it." } ?: "."
                        "Package tracking confirmation ($tracking)$suffix"
                    }
                    merchant != null && amount != null && dateStr != null ->
                        "Receipt from $merchant ($amount) with ${(expiryLabel ?: "return deadline").lowercase(Locale.US)} on $dateStr."
                    merchant != null && amount != null ->
                        "Store receipt from $merchant totaling $amount."
                    dateStr != null ->
                        "Purchase receipt with return or offer deadline on $dateStr."
                    else ->
                        "Saved store receipt and purchase details."
                }
            }

            ScreenshotCategory.TICKETS_EVENTS -> {
                val headline = lines.firstOrNull { it.length in 4..48 } ?: "Event ticket"
                val seatInfo = SEAT_REGEX.find(ocrText)?.value?.trim()
                buildString {
                    append("Ticket for $headline")
                    if (seatInfo != null) append(" ($seatInfo)")
                    if (dateStr != null) append(" on $dateStr")
                    append(".")
                }
            }

            ScreenshotCategory.RECIPES -> {
                val title = lines.firstOrNull { l ->
                    !l.lowercase(Locale.US).startsWith("ingredients") && l.length in 4..48
                }
                if (title != null) {
                    "Saved recipe for $title with ingredients and cooking steps."
                } else {
                    "Saved cooking recipe with ingredient list and preparation notes."
                }
            }

            ScreenshotCategory.OTHER -> {
                val snippet = lines.take(2).joinToString(" • ").take(110)
                if (snippet.isNotBlank()) {
                    "Captured screenshot: $snippet."
                } else {
                    "Screenshot \"$displayName\" indexed locally in VaultShot."
                }
            }
        }
    }

    private fun extractTags(
        originalText: String,
        lower: String,
        category: ScreenshotCategory
    ): List<String> {
        val tags = linkedSetOf<String>()
        tags.add(category.shortLabel.lowercase(Locale.US))

        val keywordMap = mapOf(
            "wi-fi" to listOf("wifi", "wi-fi", "network", "internet", "password"),
            "wifi" to listOf("wifi", "network", "internet", "password"),
            "password" to listOf("password", "credentials", "login"),
            "parking" to listOf("parking", "garage", "car", "spot", "level"),
            "garage" to listOf("parking", "garage", "level"),
            "receipt" to listOf("receipt", "purchase", "store", "shopping"),
            "return" to listOf("return", "refund", "deadline", "receipt"),
            "tracking" to listOf("tracking", "package", "delivery", "shipping", "parcel"),
            "concert" to listOf("concert", "music", "ticket", "live", "event"),
            "ticket" to listOf("ticket", "event", "seat", "venue"),
            "recipe" to listOf("recipe", "cooking", "food", "dinner"),
            "pasta" to listOf("pasta", "italian", "recipe"),
            "lemon" to listOf("lemon", "citrus", "garlic"),
            "garlic" to listOf("garlic", "pasta"),
            "coupon" to listOf("coupon", "discount", "promo", "deal"),
            "flight" to listOf("flight", "travel", "boarding", "airport")
        )

        keywordMap.forEach { (needle, mappedTags) ->
            if (lower.contains(needle)) {
                tags.addAll(mappedTags)
            }
        }

        PARKING_LEVEL_REGEX.find(originalText)?.value?.lowercase(Locale.US)?.let { tags.add(it) }
        return tags.take(8)
    }

    private fun addDaysAtNoon(baseMillis: Long, days: Int): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = baseMillis
            add(Calendar.DAY_OF_YEAR, days)
            set(Calendar.HOUR_OF_DAY, 12)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    private fun buildDateMillis(year: Int, monthZeroBased: Int, day: Int): Long {
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, monthZeroBased)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, 18)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    private fun currentYear(): Int = Calendar.getInstance().get(Calendar.YEAR)

    private fun parseMonth(raw: String): Int? = when (raw.lowercase(Locale.US).take(3)) {
        "jan" -> Calendar.JANUARY
        "feb" -> Calendar.FEBRUARY
        "mar" -> Calendar.MARCH
        "apr" -> Calendar.APRIL
        "may" -> Calendar.MAY
        "jun" -> Calendar.JUNE
        "jul" -> Calendar.JULY
        "aug" -> Calendar.AUGUST
        "sep" -> Calendar.SEPTEMBER
        "oct" -> Calendar.OCTOBER
        "nov" -> Calendar.NOVEMBER
        "dec" -> Calendar.DECEMBER
        else -> null
    }

    companion object {
        private val IN_DAYS_REGEX = Regex(
            """(?:expires?|return|valid|due)\s+(?:in\s+)?(\d{1,3})\s+days?""",
            RegexOption.IGNORE_CASE
        )
        private val RETURN_WINDOW_REGEX = Regex(
            """(\d{1,3})[\s-]?days?\s+(?:return|refund|exchange|guarantee)""",
            RegexOption.IGNORE_CASE
        )
        private val MONTH_DAY_YEAR_REGEX = Regex(
            """\b(Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:tember)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)\.?\s+(\d{1,2})(?:st|nd|rd|th)?,?\s+(20\d{2})\b""",
            RegexOption.IGNORE_CASE
        )
        private val MONTH_DAY_ONLY_REGEX = Regex(
            """\b(Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:tember)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)\.?\s+(\d{1,2})(?:st|nd|rd|th)?\b""",
            RegexOption.IGNORE_CASE
        )
        private val ISO_DATE_REGEX = Regex("""\b(20\d{2})-(\d{1,2})-(\d{1,2})\b""")
        private val SLASH_DATE_REGEX = Regex("""\b(\d{1,2})/(\d{1,2})/(20\d{2}|\d{2})\b""")
        private val WIFI_SSID_REGEX = Regex(
            """(?:network|ssid|wi-?fi)\s*[:\-]?\s*([A-Za-z0-9_\-\. ]{2,28})""",
            RegexOption.IGNORE_CASE
        )
        private val PARKING_LEVEL_REGEX = Regex(
            """(?:level|deck|floor)?\s*\bP\d\b(?:\s*[-–]\s*[A-Za-z]+)?""",
            RegexOption.IGNORE_CASE
        )
        private val PARKING_SPOT_REGEX = Regex(
            """(?:spot|row|section|bay|stall)\s*[A-Za-z0-9\-]+""",
            RegexOption.IGNORE_CASE
        )
        private val SEAT_REGEX = Regex(
            """(?:sec(?:tion)?\s*[A-Za-z0-9]+.*?seat\s*\d+|row\s*[A-Za-z0-9]+\s*[•,\-]?\s*seat\s*\d+)""",
            RegexOption.IGNORE_CASE
        )
        private val PRICE_REGEX = Regex("""\$\d{1,5}(?:,\d{3})*(?:\.\d{2})?""")
        private val TRACKING_REGEX = Regex("""\b1Z[0-9A-Z]{10,20}\b|\b(?:94|92|93)\d{18,22}\b""")

        private val EXPLICIT_DEADLINE_KEYWORDS = listOf(
            "expires",
            "expire ",
            "exp.",
            "exp:",
            "exp ",
            "valid until",
            "valid through",
            "valid thru",
            "good thru",
            "use by",
            "return by",
            "return before",
            "return window",
            "return eligible",
            "due date",
            "payment due",
            "pay by",
            "deadline",
            "boarding",
            "flight",
            "gate closes",
            "appointment",
            "check-in",
            "check in",
            "redeem by",
            "offer ends",
            "ends on"
        )

        private val STRICT_SHOPPING_DEADLINE_KEYWORDS = listOf(
            "return by",
            "return before",
            "return window",
            "return eligible",
            "coupon expires",
            "promo expires"
        )

        private val SHOPPING_PAGE_SIGNALS = listOf(
            "add to cart",
            "buy now",
            "in stock",
            "customers also",
            "verified purchase",
            "amazon.com",
            "walmart.com",
            "target.com",
            "ebay.com",
            "free delivery",
            "free shipping",
            "shipped by",
            "sold by",
            "add to list",
            "ratings"
        )

        private val NON_DEADLINE_LINE_SIGNALS = listOf(
            "purchased",
            "order placed",
            "ordered on",
            "delivered on",
            "posted on",
            "published",
            "updated on",
            "last seen",
            "modified",
            "copyright",
            "©",
            "reviewed on"
        )
    }
}

object QuickActionExtractor {

    private val PASSWORD_REGEX = Regex(
        """(?:password|passcode|pass|key|pin)\s*[:\-]\s*([^\s\n]{4,40})""",
        RegexOption.IGNORE_CASE
    )
    private val TRACKING_REGEX = Regex(
        """(?:tracking(?:\s*#|\s*number|\s*id)?\s*[:\-]?\s*)?(\b1Z[0-9A-Z]{10,20}\b|\b(?:94|92|93|95)\d{18,22}\b|\bTBA\d{10,15}\b)""",
        RegexOption.IGNORE_CASE
    )
    private val LABELED_TRACKING_REGEX = Regex(
        """(?:tracking(?:\s*#|\s*number|\s*id)?|waybill|shipment\s*#)\s*[:\-]?\s*([A-Z0-9]{10,24})""",
        RegexOption.IGNORE_CASE
    )
    private val CODE_REGEX = Regex(
        """(?:confirmation|order|code|ticket|promo)\s*(?:#|code|id)?\s*[:\-]?\s*([A-Z0-9][A-Z0-9\-]{4,18})""",
        RegexOption.IGNORE_CASE
    )
    private val URL_REGEX = Regex(
        """(?:https?://[^\s\n<>()\[\]"']+|(?<![@\w])www\.[A-Za-z0-9\-]+(?:\.[A-Za-z0-9\-]+)+(?:/[^\s\n<>()\[\]"']*)?)""",
        RegexOption.IGNORE_CASE
    )
    private val PHONE_REGEX = Regex(
        """(?<!\d)(?:\+?1[\s.\-]?)?(?:\(\d{3}\)|\d{3})[\s.\-]\d{3}[\s.\-]\d{4}(?!\d)"""
    )
    private val EMAIL_REGEX = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")
    private val STREET_ADDRESS_REGEX = Regex(
        """\b(\d{1,5}\s+(?:[NSEW]\.?\s+)?(?:[A-Za-z0-9.'\-]+\s+){1,4}(?:Street|St\.?|Avenue|Ave\.?|Road|Rd\.?|Boulevard|Blvd\.?|Drive|Dr\.?|Lane|Ln\.?|Court|Ct\.?|Way|Place|Pl\.?|Parkway|Pkwy\.?|Trail|Trl\.?|Circle|Cir\.?|Terrace|Ter\.?|Square|Sq\.?|Plaza|Plz\.?)(?:,?\s*(?:Ste|Suite|Apt|Unit|#)\s*[A-Za-z0-9\-]+)?(?:,\s*[A-Za-z .'\-]+(?:,\s*[A-Z]{2}(?:\s+\d{5}(?:-\d{4})?)?)?)?)\b""",
        RegexOption.IGNORE_CASE
    )
    private val PARKING_REGEX = Regex(
        """(?:level\s+)?P\d(?:\s*[-–]\s*[A-Za-z]+)?(?:.*?spot\s*[A-Za-z0-9\-]+)?""",
        RegexOption.IGNORE_CASE
    )
    private val MONTH_DATE_REGEX = Regex(
        """\b(Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:tember)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)\.?\s+(\d{1,2})(?:st|nd|rd|th)?(?:,?\s*(20\d{2}))?\b""",
        RegexOption.IGNORE_CASE
    )
    private val ISO_DATE_REGEX = Regex("""\b(20\d{2})-(\d{1,2})-(\d{1,2})\b""")
    private val SLASH_DATE_REGEX = Regex("""\b(\d{1,2})/(\d{1,2})/(20\d{2})\b""")
    private val TIME_REGEX = Regex("""\b(\d{1,2})(?::(\d{2}))?\s*(AM|PM)\b""", RegexOption.IGNORE_CASE)

    fun extract(
        ocrText: String,
        fallbackDateMillis: Long? = null,
        fallbackEventTitle: String? = null,
        userNote: String? = null
    ): List<QuickAction> {
        val combinedText = buildString {
            if (ocrText.isNotBlank()) append(ocrText)
            if (!userNote.isNullOrBlank()) {
                if (isNotEmpty()) append('\n')
                append(userNote)
            }
        }
        val actions = mutableListOf<QuickAction>()
        val seenKeys = mutableSetOf<String>()

        fun addUnique(
            type: QuickActionType,
            label: String,
            value: String,
            subtitle: String? = null,
            eventTimeMillis: Long? = null
        ) {
            val clean = value.trim().trimEnd('.', ',', ';', ')', ']')
            if (clean.isNotEmpty() && seenKeys.add("${type.name}:${clean.lowercase(Locale.US)}")) {
                actions.add(
                    QuickAction(
                        type = type,
                        label = label,
                        value = clean,
                        subtitle = subtitle,
                        eventTimeMillis = eventTimeMillis
                    )
                )
            }
        }

        // 1. URLs -> "Open Link"
        URL_REGEX.find(combinedText)?.value?.let { rawUrl ->
            val cleanUrl = rawUrl.trimEnd('.', ',', ';', ')', ']', '"', '\'')
            val normalizedUrl = if (cleanUrl.startsWith("http://", ignoreCase = true) ||
                cleanUrl.startsWith("https://", ignoreCase = true)
            ) {
                cleanUrl
            } else {
                "https://$cleanUrl"
            }
            val hostPreview = normalizedUrl
                .removePrefix("https://")
                .removePrefix("http://")
                .removePrefix("www.")
                .substringBefore('/')
            addUnique(
                type = QuickActionType.OPEN_URL,
                label = "Open Link",
                value = normalizedUrl,
                subtitle = hostPreview.take(26)
            )
        }

        // 2. Street Addresses -> "Open in Maps"
        STREET_ADDRESS_REGEX.find(combinedText)?.groupValues?.getOrNull(1)?.let { address ->
            val cleanAddress = address.replace(Regex("\\s+"), " ").trim()
            if (cleanAddress.length >= 8) {
                addUnique(
                    type = QuickActionType.OPEN_MAPS,
                    label = "Open in Maps",
                    value = cleanAddress,
                    subtitle = cleanAddress.take(28)
                )
            }
        }

        // 3. Event Dates -> "Add to Calendar"
        val detectedEvent = extractEventDate(combinedText, fallbackDateMillis)
        if (detectedEvent != null) {
            val (eventMillis, formattedDate) = detectedEvent
            addUnique(
                type = QuickActionType.ADD_TO_CALENDAR,
                label = "Add to Calendar",
                value = formattedDate,
                subtitle = fallbackEventTitle?.takeIf { it.isNotBlank() }?.take(60),
                eventTimeMillis = eventMillis
            )
        }

        // 4. Phone Numbers -> "Call"
        PHONE_REGEX.find(combinedText)?.value?.let { phone ->
            addUnique(
                type = QuickActionType.CALL_PHONE,
                label = "Call",
                value = phone,
                subtitle = phone
            )
        }

        // 5. Email Addresses -> "Email"
        EMAIL_REGEX.find(combinedText)?.value?.let { email ->
            addUnique(
                type = QuickActionType.SEND_EMAIL,
                label = "Email",
                value = email,
                subtitle = email.take(26)
            )
        }

        // 6. Tracking Numbers -> "Copy Tracking #"
        val tracking = TRACKING_REGEX.find(combinedText)?.groupValues?.getOrNull(1)
            ?: LABELED_TRACKING_REGEX.find(combinedText)?.groupValues?.getOrNull(1)
        if (!tracking.isNullOrBlank()) {
            addUnique(
                type = QuickActionType.COPY_TRACKING,
                label = "Copy Tracking #",
                value = tracking,
                subtitle = tracking.take(18)
            )
        }

        // 7. Wi-Fi password, parking spot, confirmation codes
        PASSWORD_REGEX.find(combinedText)?.groupValues?.getOrNull(1)?.let { pw ->
            addUnique(QuickActionType.COPY_WIFI_PASSWORD, "Copy Password", pw, subtitle = pw.take(16))
        }

        PARKING_REGEX.find(combinedText)?.value?.let { spot ->
            addUnique(QuickActionType.COPY_PARKING_SPOT, "Copy Spot", spot, subtitle = spot.take(20))
        }

        CODE_REGEX.find(combinedText)?.groupValues?.getOrNull(1)?.let { code ->
            if (!seenKeys.any { it.endsWith(code.lowercase(Locale.US)) }) {
                addUnique(QuickActionType.COPY_CODE, "Copy Code", code, subtitle = code.take(18))
            }
        }

        return actions.take(8)
    }

    private fun extractEventDate(text: String, fallbackDateMillis: Long?): Pair<Long, String>? {
        val dateFormat = java.text.SimpleDateFormat("MMM d, yyyy", Locale.US)
        if (fallbackDateMillis != null && fallbackDateMillis > 0L) {
            return fallbackDateMillis to dateFormat.format(java.util.Date(fallbackDateMillis))
        }

        val cal = Calendar.getInstance()
        val currentYear = cal.get(Calendar.YEAR)

        fun applyOptionalTime(target: Calendar) {
            val timeMatch = TIME_REGEX.find(text)
            if (timeMatch != null) {
                val rawHour = timeMatch.groupValues[1].toIntOrNull() ?: 9
                val minute = timeMatch.groupValues[2].toIntOrNull() ?: 0
                val amPm = timeMatch.groupValues[3].uppercase(Locale.US)
                val hour24 = when {
                    amPm == "PM" && rawHour in 1..11 -> rawHour + 12
                    amPm == "AM" && rawHour == 12 -> 0
                    else -> rawHour.coerceIn(0, 23)
                }
                target.set(Calendar.HOUR_OF_DAY, hour24)
                target.set(Calendar.MINUTE, minute.coerceIn(0, 59))
            } else {
                target.set(Calendar.HOUR_OF_DAY, 9)
                target.set(Calendar.MINUTE, 0)
            }
            target.set(Calendar.SECOND, 0)
            target.set(Calendar.MILLISECOND, 0)
        }

        MONTH_DATE_REGEX.find(text)?.let { match ->
            val monthIndex = parseMonthIndex(match.groupValues[1]) ?: return@let
            val day = match.groupValues[2].toIntOrNull() ?: return@let
            if (day !in 1..31) return@let
            val year = match.groupValues[3].toIntOrNull() ?: currentYear
            val target = Calendar.getInstance().apply {
                set(Calendar.YEAR, year)
                set(Calendar.MONTH, monthIndex)
                set(Calendar.DAY_OF_MONTH, day)
            }
            applyOptionalTime(target)
            val millis = target.timeInMillis
            return millis to dateFormat.format(java.util.Date(millis))
        }

        ISO_DATE_REGEX.find(text)?.let { match ->
            val year = match.groupValues[1].toIntOrNull() ?: return@let
            val month = match.groupValues[2].toIntOrNull() ?: return@let
            val day = match.groupValues[3].toIntOrNull() ?: return@let
            if (month in 1..12 && day in 1..31) {
                val target = Calendar.getInstance().apply {
                    set(Calendar.YEAR, year)
                    set(Calendar.MONTH, month - 1)
                    set(Calendar.DAY_OF_MONTH, day)
                }
                applyOptionalTime(target)
                val millis = target.timeInMillis
                return millis to dateFormat.format(java.util.Date(millis))
            }
        }

        SLASH_DATE_REGEX.find(text)?.let { match ->
            val month = match.groupValues[1].toIntOrNull() ?: return@let
            val day = match.groupValues[2].toIntOrNull() ?: return@let
            val year = match.groupValues[3].toIntOrNull() ?: return@let
            if (month in 1..12 && day in 1..31) {
                val target = Calendar.getInstance().apply {
                    set(Calendar.YEAR, year)
                    set(Calendar.MONTH, month - 1)
                    set(Calendar.DAY_OF_MONTH, day)
                }
                applyOptionalTime(target)
                val millis = target.timeInMillis
                return millis to dateFormat.format(java.util.Date(millis))
            }
        }

        return null
    }

    private fun parseMonthIndex(token: String): Int? = when (token.lowercase(Locale.US).take(3)) {
        "jan" -> Calendar.JANUARY
        "feb" -> Calendar.FEBRUARY
        "mar" -> Calendar.MARCH
        "apr" -> Calendar.APRIL
        "may" -> Calendar.MAY
        "jun" -> Calendar.JUNE
        "jul" -> Calendar.JULY
        "aug" -> Calendar.AUGUST
        "sep" -> Calendar.SEPTEMBER
        "oct" -> Calendar.OCTOBER
        "nov" -> Calendar.NOVEMBER
        "dec" -> Calendar.DECEMBER
        else -> null
    }
}
