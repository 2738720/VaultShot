package com.example

import com.example.data.local.ScreenshotEntity
import com.example.data.model.QuickActionType
import com.example.data.model.ScreenshotCategory
import com.example.domain.ai.HeuristicScreenshotAnalyzer
import com.example.domain.ai.QuickActionExtractor
import com.example.domain.search.SemanticSearchRanker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultShotAnalyzerTest {

    private val analyzer = HeuristicScreenshotAnalyzer()
    private val now = System.currentTimeMillis()

    @Test
    fun classifiesAllSixDemoScreenshotsAccurately() {
        val wifi = analyzer.analyze(
            ocrText = "GUEST WI-FI ACCESS\nNetwork: CedarRoast_5G\nPassword: VelvetEspresso#42\nPortal URL: https://cedarroast.local",
            displayName = "Screenshot_WiFi.png",
            capturedAtMillis = now
        )
        assertEquals(ScreenshotCategory.PASSWORDS_CODES, wifi.category)

        val parking = analyzer.analyze(
            ocrText = "METRO CENTER GARAGE\nParking Reminder\nLevel P3 - Blue\nRow B Spot 14",
            displayName = "Screenshot_Parking.png",
            capturedAtMillis = now
        )
        assertEquals(ScreenshotCategory.PARKING_NOTES, parking.category)

        val receipt = analyzer.analyze(
            ocrText = "NORDCRAFT SUPPLY CO.\nSTORE RECEIPT ORDER #NC-88412\nTOTAL PAID $148.50\n30-DAY RETURN POLICY\nReturn by Dec 15, 2026",
            displayName = "Screenshot_Receipt.png",
            capturedAtMillis = now
        )
        assertEquals(ScreenshotCategory.RECEIPTS_RETURNS, receipt.category)
        assertNotNull(receipt.expirationDateMillis)

        val ticket = analyzer.analyze(
            ocrText = "CONCERT TICKET ADMIT ONE\nTHE MIDNIGHT LIVE\nEvent Date: Dec 20, 2026 Doors 7:00 PM\nSec ORCH Row G Seat 12",
            displayName = "Screenshot_Ticket.png",
            capturedAtMillis = now
        )
        assertEquals(ScreenshotCategory.TICKETS_EVENTS, ticket.category)
        assertNotNull(ticket.expirationDateMillis)

        val recipe = analyzer.analyze(
            ocrText = "Creamy Lemon Garlic Pasta\nIngredients:\n12 oz Spaghetti\n2 Fresh Lemons zest and juice\n4 Cloves Garlic\nParmesan Cheese",
            displayName = "Screenshot_Recipe.png",
            capturedAtMillis = now
        )
        assertEquals(ScreenshotCategory.RECIPES, recipe.category)

        val tracking = analyzer.analyze(
            ocrText = "SWIFTPARCEL TRACKING\nTracking Number: 1Z999AA10123456784\nExpected Delivery: Dec 5, 2026\nCarrier Support: (800) 555-0194",
            displayName = "Screenshot_Tracking.png",
            capturedAtMillis = now
        )
        assertEquals(ScreenshotCategory.RECEIPTS_RETURNS, tracking.category)
        assertNotNull(tracking.expirationDateMillis)
    }

    @Test
    fun extractsQuickActionsForWifiAndTracking() {
        val wifiActions = QuickActionExtractor.extract(
            "Network: CedarRoast_5G\nPassword: VelvetEspresso#42\nhttps://cedarroast.local"
        )
        assertTrue(wifiActions.any { it.type == QuickActionType.COPY_WIFI_PASSWORD && it.value == "VelvetEspresso#42" })
        assertTrue(wifiActions.any { it.type == QuickActionType.OPEN_URL && it.value == "https://cedarroast.local" })

        val trackingActions = QuickActionExtractor.extract(
            "Tracking Number: 1Z999AA10123456784\nCarrier Support: (800) 555-0194"
        )
        assertTrue(trackingActions.any { it.type == QuickActionType.COPY_TRACKING && it.value == "1Z999AA10123456784" })
        assertTrue(trackingActions.any { it.type == QuickActionType.CALL_PHONE && it.value == "(800) 555-0194" })
    }

    @Test
    fun semanticSearchRanksNaturalLanguageQueriesFirst() {
        val entities = listOf(
            ScreenshotEntity(
                id = 1,
                contentUri = "file:///wifi.png",
                displayName = "wifi.png",
                capturedAtMillis = now,
                ocrText = "Network: CedarRoast_5G\nPassword: VelvetEspresso#42",
                aiSummary = "Wi-Fi credentials for CedarRoast_5G.",
                category = ScreenshotCategory.PASSWORDS_CODES.name,
                tags = "wifi, password, network"
            ),
            ScreenshotEntity(
                id = 2,
                contentUri = "file:///parking.png",
                displayName = "parking.png",
                capturedAtMillis = now,
                ocrText = "Metro Center Garage Level P3 - Blue Row B Spot 14",
                aiSummary = "Parking spot saved at Level P3 - Blue.",
                category = ScreenshotCategory.PARKING_NOTES.name,
                tags = "parking, garage, level, spot"
            ),
            ScreenshotEntity(
                id = 3,
                contentUri = "file:///recipe.png",
                displayName = "recipe.png",
                capturedAtMillis = now,
                ocrText = "Creamy Lemon Garlic Pasta with 2 fresh lemons and spaghetti",
                aiSummary = "Saved recipe for Creamy Lemon Garlic Pasta.",
                category = ScreenshotCategory.RECIPES.name,
                tags = "recipe, pasta, lemon, garlic"
            )
        )

        val parkingResults = SemanticSearchRanker.rank("parking spot", emptyList(), entities)
        assertEquals(2L, parkingResults.first().id)

        val wifiResults = SemanticSearchRanker.rank("wifi", emptyList(), entities)
        assertEquals(1L, wifiResults.first().id)

        val lemonResults = SemanticSearchRanker.rank("recipe with lemon", emptyList(), entities)
        assertEquals(3L, lemonResults.first().id)
    }
}
