package com.example.data.model

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ConfirmationNumber
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.LocalParking
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.RestaurantMenu
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.ui.theme.CategoryGeneralColor
import com.example.ui.theme.CategoryParkingColor
import com.example.ui.theme.CategoryPasswordsColor
import com.example.ui.theme.CategoryReceiptsColor
import com.example.ui.theme.CategoryRecipesColor
import com.example.ui.theme.CategoryTicketsColor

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
            return entries.firstOrNull {
                it.name.equals(value.trim(), ignoreCase = true) ||
                    it.displayName.equals(value.trim(), ignoreCase = true) ||
                    it.shortLabel.equals(value.trim(), ignoreCase = true)
            } ?: OTHER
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
