package com.vaultshot.app.data.model

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ConfirmationNumber
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Label
import androidx.compose.material.icons.rounded.Landscape
import androidx.compose.material.icons.rounded.LocalParking
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.RestaurantMenu
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.SentimentVerySatisfied
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.vaultshot.app.ui.theme.CategoryGeneralColor
import com.vaultshot.app.ui.theme.CategoryParkingColor
import com.vaultshot.app.ui.theme.CategoryPasswordsColor
import com.vaultshot.app.ui.theme.CategoryReceiptsColor
import com.vaultshot.app.ui.theme.CategoryRecipesColor
import com.vaultshot.app.ui.theme.CategoryTicketsColor
import java.util.Locale

enum class ScreenshotCategory(
    val displayName: String,
    val shortLabel: String,
    val icon: ImageVector,
    val accentColor: Color
) {
    RECEIPTS_RETURNS(
        displayName = "Receipts & Returns",
        shortLabel = "Receipts",
        icon = Icons.Rounded.ReceiptLong,
        accentColor = CategoryReceiptsColor
    ),
    PASSWORDS_CODES(
        displayName = "Passwords & Codes",
        shortLabel = "Codes & Wi-Fi",
        icon = Icons.Rounded.Password,
        accentColor = CategoryPasswordsColor
    ),
    TICKETS_EVENTS(
        displayName = "Tickets & Events",
        shortLabel = "Tickets",
        icon = Icons.Rounded.ConfirmationNumber,
        accentColor = CategoryTicketsColor
    ),
    RECIPES(
        displayName = "Recipes",
        shortLabel = "Recipes",
        icon = Icons.Rounded.RestaurantMenu,
        accentColor = CategoryRecipesColor
    ),
    PARKING_NOTES(
        displayName = "Parking & Notes",
        shortLabel = "Parking & Notes",
        icon = Icons.Rounded.LocalParking,
        accentColor = CategoryParkingColor
    ),
    OTHER(
        displayName = "General",
        shortLabel = "General",
        icon = Icons.Rounded.Description,
        accentColor = CategoryGeneralColor
    );

    companion object {
        fun fromStored(value: String): ScreenshotCategory {
            val trimmed = value.trim()
            return entries.firstOrNull {
                it.name.equals(trimmed, ignoreCase = true) ||
                    it.displayName.equals(trimmed, ignoreCase = true) ||
                    it.shortLabel.equals(trimmed, ignoreCase = true)
            } ?: OTHER
        }
    }
}

object DynamicCategoryHelper {
    val ALL_PRESET_LABELS = listOf(
        "Receipts",
        "Codes & Wi-Fi",
        "Tickets",
        "Recipes",
        "Notes",
        "Screenshots",
        "Documents",
        "Travel",
        "Shopping"
    )

    private val IGNORED_LABELS = setOf(
        "",
        "other",
        "general",
        "uncategorized",
        "unknown",
        "none",
        "null",
        "misc",
        "miscellaneous"
    )

    private val PALETTE = listOf(
        CategoryReceiptsColor,
        CategoryPasswordsColor,
        CategoryTicketsColor,
        CategoryRecipesColor,
        CategoryParkingColor,
        Color(0xFF38BDF8),
        Color(0xFFA78BFA),
        Color(0xFF34D399),
        Color(0xFFFB7185),
        Color(0xFFFBBF24)
    )

    /**
     * Converts either a legacy enum constant (e.g. "RECEIPTS_RETURNS") or a dynamic
     * AI-generated label (e.g. "Code & Tech", "Pets", "Screenshots") into a clean
     * display label suitable for the category chip bar. Returns null for empty/generic
     * categories ("OTHER", "General", etc.) so empty placeholder buckets never clutter the UI.
     */
    fun normalizeDisplayCategory(raw: String): String? {
        val trimmed = raw.trim().replace(Regex("\\s+"), " ")
        if (trimmed.isEmpty()) return null

        val upper = trimmed.uppercase(Locale.US)
        when (upper) {
            "RECEIPTS_RETURNS" -> return "Receipts"
            "PASSWORDS_CODES" -> return "Codes & Wi-Fi"
            "TICKETS_EVENTS" -> return "Tickets"
            "RECIPES" -> return "Recipes"
            "PARKING_NOTES" -> return "Notes"
            "OTHER" -> return null
        }

        if (trimmed.lowercase(Locale.US) in IGNORED_LABELS) return null

        // Keep concise 1–3 word Title Case label
        val cleaned = trimmed
            .replace('_', ' ')
            .trim()
            .take(26)
        if (cleaned.lowercase(Locale.US) in IGNORED_LABELS) return null

        return cleaned.split(" ").joinToString(" ") { word ->
            when {
                word.equals("&", ignoreCase = true) -> "&"
                word.equals("ai", ignoreCase = true) -> "AI"
                word.equals("wi-fi", ignoreCase = true) || word.equals("wifi", ignoreCase = true) -> "Wi-Fi"
                word.equals("qr", ignoreCase = true) -> "QR"
                word.equals("id", ignoreCase = true) -> "ID"
                word.equals("pdf", ignoreCase = true) -> "PDF"
                word.equals("ui", ignoreCase = true) -> "UI"
                word.any { it.isUpperCase() } && word.any { it.isLowerCase() } -> word
                else -> word.lowercase(Locale.US).replaceFirstChar {
                    if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString()
                }
            }
        }
    }

    fun displayLabel(raw: String): String = normalizeDisplayCategory(raw) ?: "General"

    fun iconFor(raw: String): ImageVector {
        val label = (normalizeDisplayCategory(raw) ?: raw).lowercase(Locale.US)
        return when {
            label.contains("screenshot") || label.contains("screen") -> Icons.Rounded.Screenshot
            label.contains("pet") || label.contains("dog") || label.contains("cat") || label.contains("animal") -> Icons.Rounded.Pets
            label.contains("code") || label.contains("tech") || label.contains("dev") || label.contains("software") -> Icons.Rounded.Code
            label.contains("doc") || label.contains("pdf") || label.contains("note") || label.contains("study") || label.contains("book") -> Icons.Rounded.Description
            label.contains("people") || label.contains("portrait") || label.contains("selfie") || label.contains("family") || label.contains("friend") -> Icons.Rounded.People
            label.contains("game") || label.contains("gaming") -> Icons.Rounded.SportsEsports
            label.contains("food") || label.contains("recipe") || label.contains("drink") || label.contains("dining") || label.contains("coffee") -> Icons.Rounded.RestaurantMenu
            label.contains("receipt") || label.contains("bill") || label.contains("finance") || label.contains("invoice") -> Icons.Rounded.ReceiptLong
            label.contains("shop") || label.contains("product") || label.contains("order") -> Icons.Rounded.ShoppingBag
            label.contains("ticket") || label.contains("event") || label.contains("concert") || label.contains("pass") -> Icons.Rounded.ConfirmationNumber
            label.contains("travel") || label.contains("flight") || label.contains("trip") || label.contains("vacation") -> Icons.Rounded.Flight
            label.contains("wi-fi") || label.contains("wifi") || label.contains("password") -> Icons.Rounded.Password
            label.contains("parking") || label.contains("car") || label.contains("vehicle") -> Icons.Rounded.DirectionsCar
            label.contains("meme") || label.contains("funny") || label.contains("comic") -> Icons.Rounded.SentimentVerySatisfied
            label.contains("nature") || label.contains("landscape") || label.contains("outdoor") || label.contains("sky") -> Icons.Rounded.Landscape
            label.contains("art") || label.contains("design") || label.contains("wallpaper") -> Icons.Rounded.Palette
            label.contains("music") || label.contains("audio") -> Icons.Rounded.MusicNote
            label.contains("fitness") || label.contains("sport") || label.contains("workout") -> Icons.Rounded.FitnessCenter
            label.contains("video") -> Icons.Rounded.Videocam
            else -> Icons.Rounded.Label
        }
    }

    fun accentColorFor(raw: String): Color {
        val normalized = normalizeDisplayCategory(raw) ?: return CategoryGeneralColor
        val lower = normalized.lowercase(Locale.US)
        return when {
            lower.contains("receipt") || lower.contains("bill") || lower.contains("finance") -> CategoryReceiptsColor
            lower.contains("wi-fi") || lower.contains("code") || lower.contains("tech") || lower.contains("password") -> CategoryPasswordsColor
            lower.contains("ticket") || lower.contains("event") || lower.contains("travel") || lower.contains("gaming") -> CategoryTicketsColor
            lower.contains("food") || lower.contains("recipe") || lower.contains("nature") -> CategoryRecipesColor
            lower.contains("note") || lower.contains("doc") || lower.contains("parking") -> CategoryParkingColor
            else -> PALETTE[kotlin.math.abs(lower.hashCode()) % PALETTE.size]
        }
    }
}

enum class VaultFilter(val label: String) {
    ALL("All"),
    RECEIPTS_RETURNS("Receipts & Returns"),
    PASSWORDS_CODES("Passwords & Codes"),
    TICKETS_EVENTS("Tickets & Events"),
    RECIPES("Recipes"),
    PARKING_NOTES("Parking & Notes"),
    EXPIRING_SOON("Expiring Soon");

    fun toCategoryOrNull(): ScreenshotCategory? = when (this) {
        RECEIPTS_RETURNS -> ScreenshotCategory.RECEIPTS_RETURNS
        PASSWORDS_CODES -> ScreenshotCategory.PASSWORDS_CODES
        TICKETS_EVENTS -> ScreenshotCategory.TICKETS_EVENTS
        RECIPES -> ScreenshotCategory.RECIPES
        PARKING_NOTES -> ScreenshotCategory.PARKING_NOTES
        ALL, EXPIRING_SOON -> null
    }
}
