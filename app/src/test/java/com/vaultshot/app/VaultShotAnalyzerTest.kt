package com.vaultshot.app

import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.local.VideoMomentEntity
import com.vaultshot.app.data.model.QuickActionType
import com.vaultshot.app.data.model.ScreenshotCategory
import com.vaultshot.app.domain.ai.HeuristicScreenshotAnalyzer
import com.vaultshot.app.domain.ai.QuickActionExtractor
import com.vaultshot.app.domain.media.VideoKeyframeExtractor
import com.vaultshot.app.domain.search.SemanticSearchRanker
import com.vaultshot.app.ui.components.computeVideoSeekLeadInMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultShotAnalyzerTest {

    private val analyzer = HeuristicScreenshotAnalyzer()
    private val now = System.currentTimeMillis()

    @Test
    fun classifiesCommonScreenshotTypesAccurately() {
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
            ocrText = "SWIFTPARCEL TRACKING\nTracking Number: 1Z999AA10123456784\nExpected Delivery: Dec 25, 2026\nCarrier Support: (800) 555-0194",
            displayName = "Screenshot_Tracking.png",
            capturedAtMillis = now
        )
        assertEquals(ScreenshotCategory.RECEIPTS_RETURNS, tracking.category)
        assertNull(tracking.expirationDateMillis)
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

    @Test
    fun searchQueriesAcrossAllFieldsAndRanksExactOcrPhraseHighest() {
        val entities = listOf(
            ScreenshotEntity(
                id = 10,
                contentUri = "file:///dark_photo.png",
                displayName = "IMG_0010.png",
                capturedAtMillis = now + 5000,
                ocrText = "",
                aiSummary = "Mobile chat interface.",
                category = "Screenshots",
                tags = "chat, messaging",
                searchKeywords = "dark mode, night theme, indoor, low light, screenshot, mobile screen, charcoal, minimal, ui, black background"
            ),
            ScreenshotEntity(
                id = 11,
                contentUri = "file:///note_match.png",
                displayName = "IMG_0011.png",
                capturedAtMillis = now + 4000,
                ocrText = "Display Settings Brightness 50%",
                aiSummary = "Phone display settings page.",
                category = "Screenshots",
                tags = "settings, display",
                userNote = "Enable dark mode at sunset",
                searchKeywords = "settings, phone, screenshot, light mode, ui"
            ),
            ScreenshotEntity(
                id = 12,
                contentUri = "file:///ocr_exact.png",
                displayName = "IMG_0012.png",
                capturedAtMillis = now,
                ocrText = "Appearance\nDark Mode\nScheduled Sunset to Sunrise",
                aiSummary = "Appearance menu.",
                category = "Screenshots",
                tags = "appearance, menu",
                searchKeywords = "interface, toggle, screenshot, mobile"
            ),
            ScreenshotEntity(
                id = 13,
                contentUri = "file:///cozy_cafe.png",
                displayName = "IMG_0013.png",
                capturedAtMillis = now,
                ocrText = "",
                aiSummary = "Latte on a wooden table.",
                category = "Food",
                tags = "coffee, latte",
                searchKeywords = "warm lighting, indoor, cafe, coffee shop, cozy, beverage, afternoon, brown, photo, education"
            )
        )

        // Exact OCR phrase ("dark mode") must rank #1 ahead of personalNote (#2) and hidden searchKeywords (#3)
        val darkModeResults = SemanticSearchRanker.rank("dark mode", entities.take(3), entities)
        assertEquals(listOf(12L, 11L, 10L), darkModeResults.map { it.id })

        // Hidden searchKeywords alone ("warm lighting") must find the photo
        val lightingResults = SemanticSearchRanker.rank("warm lighting", listOf(entities[3]), entities)
        assertEquals(listOf(13L), lightingResults.map { it.id })

        // Avoid noisy mid-word collisions inside searchKeywords ("cat" should not match "education")
        val noFalseCatResults = SemanticSearchRanker.rank("cat", emptyList(), entities)
        assertTrue(noFalseCatResults.isEmpty())
    }

    @Test
    fun cloudAiClientParsesSearchKeywordsFromStringAndArray() {
        val client = com.vaultshot.app.domain.ai.CloudAiClient()
        val batchJson = """
            {
              "items": [
                {
                  "index": 0,
                  "summary": "A golden retriever sitting in a sunlit park.",
                  "tags": ["dog", "park", "pet"],
                  "category": "Pets",
                  "ocrText": "",
                  "searchKeywords": "dog, puppy, canine, golden retriever, pet, animal, outdoor, park, grass, green, golden, warm tones, natural light, sunny, daylight, photo, portrait, happy, playful, nature, recreation, companion, furry, coat, sunny day, afternoon",
                  "deadlineDate": null,
                  "deadlineLabel": null
                },
                {
                  "index": 1,
                  "summary": "Dark mode code editor screenshot.",
                  "tags": ["code", "ide"],
                  "category": "Code & Tech",
                  "ocrText": "fun main() {}",
                  "search_keywords": ["dark mode", "screenshot", "programming", "software", "indoor", "low light", "dark mode"]
                }
              ]
            }
        """.trimIndent()

        val parsed = client.parseBatchJson(batchJson, expectedCount = 2)
        assertEquals(2, parsed.size)
        val firstTerms = parsed[0].searchKeywords.split(", ").filter { it.isNotBlank() }
        assertTrue("Expected at least 25 parsed searchKeywords, got ${firstTerms.size}", firstTerms.size >= 25)
        assertTrue(firstTerms.contains("natural light"))
        assertTrue(firstTerms.contains("outdoor"))

        // Second item tests snake_case + JSON array fallback + deduplication
        assertEquals("dark mode, screenshot, programming, software, indoor, low light", parsed[1].searchKeywords)
    }

    @Test
    fun cloudAiClientParsesExpandedQueryJsonArrayAndFiltersFillerWords() {
        val client = com.vaultshot.app.domain.ai.CloudAiClient()
        val rawArray = """
            ```json
            ["flex", "flexing", "photo", "biceps", "cool", "muscles", "pose", "gym", "screenshot", "physique", "bodybuilding", "workout", "meme", "style"]
            ```
        """.trimIndent()
        val parsed = client.parseExpandedTermsJson(rawArray, originalQuery = "flex")
        // Original query "flex" and generic filler words excluded, capped at 6 tight visual synonyms
        assertEquals(listOf("flexing", "biceps", "muscles", "gym", "physique", "bodybuilding"), parsed)

        val wrappedObj = """{"terms": ["receipts", "invoice", "image", "bill", "purchase", "action"]}"""
        val parsedWrapped = client.parseExpandedTermsJson(wrappedObj, originalQuery = "receipt")
        assertEquals(listOf("receipts", "invoice", "bill", "purchase"), parsedWrapped)
    }

    @Test
    fun wholeWordSearchRejectsSubstringCollisionsLikeReflectionForFlex() {
        val reflectionPhoto = ScreenshotEntity(
            id = 200L,
            contentUri = "file:///reflection.png",
            displayName = "IMG_reflection.png",
            capturedAtMillis = now + 5_000L,
            ocrText = "Mirror reflection and reflex test with flexible schedule",
            aiSummary = "Window reflection at dusk showing flexible hours.",
            category = "Travel",
            tags = "reflection, window, reflex",
            searchKeywords = "reflection, reflex, flexible, glass, sunset"
        )
        val gymFlexPhoto = ScreenshotEntity(
            id = 201L,
            contentUri = "file:///gym_flex.png",
            displayName = "IMG_gym.png",
            capturedAtMillis = now,
            ocrText = "",
            aiSummary = "Mirror selfie after an arm workout.",
            category = "Fitness",
            tags = "gym, workout",
            searchKeywords = "flexing, biceps, muscles, gym, mirror selfie, physique, bodybuilding"
        )
        val exactFlexPhoto = ScreenshotEntity(
            id = 202L,
            contentUri = "file:///exact_flex.png",
            displayName = "IMG_flex.png",
            capturedAtMillis = now - 1_000L,
            ocrText = "Friday flex check",
            aiSummary = "Post-workout check-in.",
            category = "Fitness",
            tags = "flex, gym",
            searchKeywords = "muscles, workout, physique"
        )

        val allActive = listOf(reflectionPhoto, gymFlexPhoto, exactFlexPhoto)
        // Direct search for "flex" must match ONLY whole-word "flex" (#202), never "reflection"/"reflex"/"flexible" (#200)
        // even if FTS4 returned #200 as a prefix candidate for "flexible".
        val direct = SemanticSearchRanker.rank("flex", ftsCandidates = allActive, allActive = allActive)
        assertEquals(listOf(202L), direct.map { it.id })

        // Expanded search with tight synonyms finds #201 below #202 and still excludes #200
        val expanded = listOf("flexing", "biceps", "muscles", "gym", "physique", "bodybuilding")
        val merged = SemanticSearchRanker.mergeExpandedResults(
            directMatches = direct,
            expandedTerms = expanded,
            ftsCandidates = listOf(gymFlexPhoto, exactFlexPhoto),
            allActive = allActive
        )
        assertEquals(listOf(202L, 201L), merged.map { it.id })
    }

    @Test
    fun expandedFtsResultsMergeBelowDirectMatchesWithMinimumRelevanceThreshold() {
        val directMatch = ScreenshotEntity(
            id = 100L,
            contentUri = "file:///direct.png",
            displayName = "direct.png",
            capturedAtMillis = now,
            ocrText = "Dog vaccination record",
            aiSummary = "Vet card for dog.",
            category = "Documents",
            tags = "dog, vet",
            searchKeywords = "canine, puppy, pet, animal"
        )
        // Only 1 hit in hidden searchKeywords (and NOT in summary/ocrText/tags) -> must be filtered out
        val singleKeywordOnlyHit = ScreenshotEntity(
            id = 101L,
            contentUri = "file:///single_hit.png",
            displayName = "single.png",
            capturedAtMillis = now + 9_000L,
            ocrText = "",
            aiSummary = "Backyard lawn.",
            category = "Nature",
            tags = "yard",
            searchKeywords = "outdoor, grass, pet"
        )
        // 1 hit in primary field (aiSummary / tags) -> meets threshold
        val singleSummaryHit = ScreenshotEntity(
            id = 104L,
            contentUri = "file:///summary_hit.png",
            displayName = "summary_hit.png",
            capturedAtMillis = now + 2_000L,
            ocrText = "",
            aiSummary = "Playful hound resting on a rug.",
            category = "Pets",
            tags = "hound",
            searchKeywords = "indoor, rug, cozy"
        )
        // Multi-hit across expanded terms -> ranks above single primary hit
        val multiHitOlder = ScreenshotEntity(
            id = 102L,
            contentUri = "file:///multi_hit.png",
            displayName = "multi.png",
            capturedAtMillis = now - 5_000L,
            ocrText = "",
            aiSummary = "Golden retriever puppy running outdoors.",
            category = "Pets",
            tags = "puppy, golden retriever",
            searchKeywords = "canine, pet, animal, outdoor, happy"
        )
        val unrelated = ScreenshotEntity(
            id = 103L,
            contentUri = "file:///unrelated.png",
            displayName = "invoice.png",
            capturedAtMillis = now + 10_000L,
            ocrText = "Electricity Bill $65",
            aiSummary = "Monthly utility bill.",
            category = "Bills",
            tags = "utility, bill",
            searchKeywords = "document, finance"
        )

        val allActive = listOf(directMatch, singleKeywordOnlyHit, singleSummaryHit, multiHitOlder, unrelated)
        val expandedTerms = listOf("puppy", "canine", "golden retriever", "pet", "hound", "dogs")
        val ftsQuery = SemanticSearchRanker.buildFtsQueryFromTerms(expandedTerms)
        assertTrue(ftsQuery.contains("puppy*"))
        assertTrue(ftsQuery.contains("canine*"))

        val merged = SemanticSearchRanker.mergeExpandedResults(
            directMatches = listOf(directMatch),
            expandedTerms = expandedTerms,
            ftsCandidates = listOf(directMatch, singleKeywordOnlyHit, singleSummaryHit, multiHitOlder),
            allActive = allActive
        )

        // Direct #100 first, then multi-hit #102, then primary-field hit #104;
        // single hidden-keyword-only #101 and unrelated #103 are excluded.
        assertEquals(listOf(100L, 102L, 104L), merged.map { it.id })
    }

    @Test
    fun videoKeyframeExtractorComputesBetweenThreeAndSixEvenlySpacedTimestamps() {
        val shortClip = VideoKeyframeExtractor.computeKeyframeTimestampsMs(12_000L)
        assertTrue("Expected 3 frames for 12s clip, got $shortClip", shortClip.size == 3)
        assertTrue(shortClip == shortClip.sorted())
        assertTrue(shortClip.all { it in 0L..12_000L })

        val mediumClip = VideoKeyframeExtractor.computeKeyframeTimestampsMs(45_000L)
        assertTrue("Expected 3..6 frames for 45s clip, got $mediumClip", mediumClip.size in 3..6)
        assertTrue(mediumClip == mediumClip.sorted())
        assertTrue(mediumClip.all { it in 0L..45_000L })

        val longClip = VideoKeyframeExtractor.computeKeyframeTimestampsMs(120_000L)
        assertEquals(6, longClip.size)
        assertTrue(longClip == longClip.sorted())
        assertTrue(longClip.all { it in 0L..120_000L })

        assertEquals("00:42", VideoKeyframeExtractor.formatContactSheetTimestamp(42_000L))
        assertEquals("01:05", VideoKeyframeExtractor.formatContactSheetTimestamp(65_000L))
        assertEquals("1:01:05", VideoKeyframeExtractor.formatContactSheetTimestamp(3_665_000L))
    }

    @Test
    fun cloudAiClientParsesVideoMomentsFromStrictArrayWrapperAndClockFormats() {
        val client = com.vaultshot.app.domain.ai.CloudAiClient()

        val rawFencedArray = """
            ```json
            [
              {
                "timestampMs": 42000,
                "summary": "Speaker displays Q4 revenue chart on slide.",
                "ocrText": "Q4 REVENUE $4.2M",
                "keywords": "chart, revenue, slide, presentation"
              },
              {
                "timestampMs": "00:12",
                "summary": "Title screen with speaker introduction.",
                "ocr_text": "Annual Keynote",
                "keywords": ["keynote", "stage", "title"]
              },
              {
                "timestampMs": 999000,
                "summary": "Closing Q&A slide at the end.",
                "ocrText": "",
                "keywords": "closing, questions"
              }
            ]
            ```
        """.trimIndent()

        val parsed = client.parseVideoMomentsJson(
            raw = rawFencedArray,
            maxDurationMillis = 60_000L,
            fallbackFrameTimestampsMs = listOf(12_000L, 42_000L, 58_000L)
        )
        assertEquals(3, parsed.size)
        assertEquals(12_000L, parsed[0].timestampMs)
        assertEquals("Annual Keynote", parsed[0].ocrText)
        assertEquals("keynote, stage, title", parsed[0].keywords)

        assertEquals(42_000L, parsed[1].timestampMs)
        assertEquals("Q4 REVENUE $4.2M", parsed[1].ocrText)

        // Clamped to video duration (60_000ms)
        assertEquals(60_000L, parsed[2].timestampMs)

        // OpenAI-compatible wrapped object fallback + "42s" / "1:02:05" formats + fallback index timestamp
        val wrappedJson = """
            {
              "moments": [
                {
                  "timestamp": "1:02:05",
                  "summary": "Whiteboard diagram of database schema.",
                  "ocrText": "video_moments FK CASCADE",
                  "keywords": "whiteboard, database, diagram"
                },
                {
                  "summary": "Kitchen counter with espresso machine.",
                  "ocrText": "",
                  "keywords": "coffee, espresso, kitchen"
                }
              ]
            }
        """.trimIndent()
        val parsedWrapped = client.parseVideoMomentsJson(
            raw = wrappedJson,
            maxDurationMillis = 4_000_000L,
            fallbackFrameTimestampsMs = listOf(5_000L, 25_000L)
        )
        assertEquals(2, parsedWrapped.size)
        assertEquals(25_000L, parsedWrapped[0].timestampMs)
        assertEquals(3_725_000L, parsedWrapped[1].timestampMs)
    }

    @Test
    fun semanticSearchMatchesVideoMomentsAndSelectsBestTimestamp() {
        val videoEntity = ScreenshotEntity(
            id = 500L,
            contentUri = "file:///lecture.mp4",
            displayName = "VID_lecture.mp4",
            capturedAtMillis = now,
            ocrText = "Annual Keynote | Q4 REVENUE $4.2M",
            aiSummary = "Company presentation video.",
            category = "Videos",
            tags = "presentation, video",
            mediaType = ScreenshotEntity.MEDIA_TYPE_VIDEO,
            durationMillis = 90_000L,
            searchKeywords = "presentation, keynote, video"
        )
        val unrelatedPhoto = ScreenshotEntity(
            id = 501L,
            contentUri = "file:///park.jpg",
            displayName = "IMG_park.jpg",
            capturedAtMillis = now + 5_000L,
            ocrText = "",
            aiSummary = "Trees in a park.",
            category = "Nature",
            tags = "trees, park"
        )
        val moments = listOf(
            VideoMomentEntity(
                id = 1L,
                mediaId = 500L,
                timestampMs = 10_000L,
                summary = "Intro title screen on stage.",
                ocrText = "Annual Keynote",
                keywords = "stage, speaker, intro"
            ),
            VideoMomentEntity(
                id = 2L,
                mediaId = 500L,
                timestampMs = 42_000L,
                summary = "Slide showing blue bar chart for quarterly revenue.",
                ocrText = "Q4 REVENUE $4.2M",
                keywords = "bar chart, slide, finance, revenue"
            ),
            VideoMomentEntity(
                id = 3L,
                mediaId = 500L,
                timestampMs = 75_000L,
                summary = "Speaker demonstrates espresso latte art during break.",
                ocrText = "",
                keywords = "coffee, espresso, latte"
            )
        )

        val momentsMap = mapOf(500L to moments)

        // Searching "latte" is ONLY present in moment #3 (not on ScreenshotEntity parent fields directly)
        val latteResults = SemanticSearchRanker.rank(
            rawQuery = "latte",
            ftsCandidates = emptyList(),
            allActive = listOf(videoEntity, unrelatedPhoto),
            momentsByMediaId = momentsMap
        )
        assertEquals(listOf(500L), latteResults.map { it.id })
        assertEquals(
            75_000L,
            SemanticSearchRanker.findBestMatchingMomentTimestamp(moments, "latte")
        )

        // Searching "revenue" matches moment #2 OCR + summary + keywords -> 42_000L
        assertEquals(
            42_000L,
            SemanticSearchRanker.findBestMatchingMomentTimestamp(moments, "Q4 revenue")
        )

        // Unmatched query returns null timestamp
        assertNull(SemanticSearchRanker.findBestMatchingMomentTimestamp(moments, "helicopter"))
    }

    @Test
    fun computeVideoSeekLeadInAppliesOneSecondLeadInAndClampsAtZero() {
        assertEquals(41_000L, computeVideoSeekLeadInMs(42_000L))
        assertEquals(0L, computeVideoSeekLeadInMs(500L))
        assertEquals(0L, computeVideoSeekLeadInMs(0L))
        assertEquals(0L, computeVideoSeekLeadInMs(-1L))
    }
}
