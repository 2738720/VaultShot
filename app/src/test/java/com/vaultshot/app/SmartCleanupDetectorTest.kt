package com.vaultshot.app

import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.model.ScreenshotCategory
import com.vaultshot.app.domain.cleanup.SmartCleanupDetector
import com.vaultshot.app.domain.cleanup.SmartCleanupGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartCleanupDetectorTest {

    private val dayMs = 24L * 60L * 60L * 1000L
    private val now = 1_800_000_000_000L

    private fun item(
        id: Long,
        uri: String = "file:///storage/emulated/0/Pictures/Screenshots/Screenshot_$id.png",
        displayName: String = "Screenshot_$id.png",
        ageDays: Int = 10,
        ocrText: String = "",
        aiSummary: String = "",
        category: String = "Screenshots",
        tags: String = "",
        expirationDateMillis: Long? = null,
        expirationLabel: String? = null,
        isFavorite: Boolean = false,
        isTrashed: Boolean = false,
        cleanupDismissed: Boolean = false,
        isLocked: Boolean = false,
        isArchived: Boolean = false,
        mediaType: String = ScreenshotEntity.MEDIA_TYPE_IMAGE,
        fileSizeBytes: Long = 512_000L,
        perceptualHash: Long? = 0x55AA55AA55AA55AAL
    ): ScreenshotEntity {
        return ScreenshotEntity(
            id = id,
            contentUri = uri,
            displayName = displayName,
            capturedAtMillis = now - ageDays * dayMs,
            indexedAtMillis = now - ageDays * dayMs,
            ocrText = ocrText,
            aiSummary = aiSummary,
            category = category,
            tags = tags,
            expirationDateMillis = expirationDateMillis,
            expirationLabel = expirationLabel,
            isFavorite = isFavorite,
            isTrashed = isTrashed,
            cleanupDismissed = cleanupDismissed,
            isLocked = isLocked,
            isArchived = isArchived,
            mediaType = mediaType,
            fileSizeBytes = fileSizeBytes,
            perceptualHash = perceptualHash
        )
    }

    @Test
    fun `hard exclusions never flag favorites trashed dismissed lockbox archived or recent items`() {
        val otpText = "Your verification code is 492817. Do not share this code."
        val items = listOf(
            item(id = 1, ocrText = otpText, isFavorite = true),
            item(id = 2, ocrText = otpText, isTrashed = true),
            item(id = 3, ocrText = otpText, cleanupDismissed = true),
            item(id = 4, ocrText = otpText, isLocked = true),
            item(id = 5, ocrText = otpText, isArchived = true),
            item(id = 6, ocrText = otpText, ageDays = 2), // < 3 days old
            item(id = 7, ocrText = otpText, mediaType = ScreenshotEntity.MEDIA_TYPE_VIDEO),
            item(id = 8, ocrText = otpText, ageDays = 5) // eligible control item
        )

        val result = SmartCleanupDetector.detect(
            items = items,
            mediaIdsWithPeopleOrPets = emptySet(),
            exactContentHashes = emptyMap(),
            nowMillis = now
        )

        assertEquals(listOf(8L), result.candidates.map { it.entity.id })
        assertEquals("Expired 2FA code • 5 days old", result.candidates.first().cleanupReason)
    }

    @Test
    fun `hard exclusions never flag items with detected face or pet in People and Pets`() {
        val otpWithFace = item(
            id = 10,
            ageDays = 12,
            ocrText = "Verification code: 882104"
        )
        val duplicateOriginalWithPet = item(
            id = 11,
            ageDays = 20,
            fileSizeBytes = 1_024_000L
        )
        val duplicateCopyOfPetPhoto = item(
            id = 12,
            ageDays = 10,
            fileSizeBytes = 1_024_000L
        )

        val result = SmartCleanupDetector.detect(
            items = listOf(otpWithFace, duplicateOriginalWithPet, duplicateCopyOfPetPhoto),
            mediaIdsWithPeopleOrPets = setOf(10L, 11L),
            exactContentHashes = mapOf(
                11L to "sha256_same_pet_photo",
                12L to "sha256_same_pet_photo"
            ),
            nowMillis = now
        )

        assertTrue(result.candidates.isEmpty())
    }

    @Test
    fun `camera photos in DCIM Camera are excluded except exact byte-for-byte duplicates`() {
        val cameraUri1 = "content://media/external/images/media/101"
        val cameraUri2 = "content://media/external/images/media/102"
        val cameraUri3 = "content://media/external/images/media/103"

        val cameraWithOtpText = item(
            id = 101,
            uri = cameraUri1,
            displayName = "IMG_20261101_01.jpg",
            ageDays = 18,
            ocrText = "Your verification code is 774120. Network errorsomething went wrong."
        )
        val cameraOriginal = item(
            id = 102,
            uri = cameraUri2,
            displayName = "IMG_20261101_02.jpg",
            ageDays = 20,
            fileSizeBytes = 2_400_000L
        )
        val cameraExactDup = item(
            id = 103,
            uri = cameraUri3,
            displayName = "IMG_20261101_02_copy.jpg",
            ageDays = 15,
            fileSizeBytes = 2_400_000L
        )

        val result = SmartCleanupDetector.detect(
            items = listOf(cameraWithOtpText, cameraOriginal, cameraExactDup),
            mediaIdsWithPeopleOrPets = emptySet(),
            exactContentHashes = mapOf(
                102L to "sha256_camera_bytes",
                103L to "sha256_camera_bytes"
            ),
            mediaPathsByUri = mapOf(
                cameraUri1 to "DCIM/Camera/",
                cameraUri2 to "DCIM/Camera/",
                cameraUri3 to "DCIM/Camera/"
            ),
            nowMillis = now
        )

        // cameraWithOtpText (101) and cameraOriginal (102) are NOT flagged; only cameraExactDup (103) is flagged
        assertEquals(listOf(103L), result.candidates.map { it.entity.id })
        assertEquals(SmartCleanupGroup.EXACT_DUPLICATES, result.candidates.first().group)
        assertEquals("Exact duplicate", result.candidates.first().cleanupReason)
    }

    @Test
    fun `important long-term document keywords are strictly excluded while sales tax on expired receipt is allowed`() {
        val expiredMillis = now - 5 * dayMs
        val protectedDocs = listOf(
            item(id = 201, ageDays = 30, ocrText = "UNITED STATES OF AMERICA PASSPORT", expirationDateMillis = expiredMillis),
            item(id = 202, ageDays = 30, aiSummary = "California Driver's License photo", expirationDateMillis = expiredMillis),
            item(id = 203, ageDays = 30, ocrText = "Employee ID Badge #4491", expirationDateMillis = expiredMillis),
            item(id = 204, ageDays = 30, ocrText = "Form 1040 U.S. Individual Income Tax Return", expirationDateMillis = expiredMillis),
            item(id = 205, ageDays = 30, aiSummary = "Medical lab results and immunization record", expirationDateMillis = expiredMillis),
            item(id = 206, ageDays = 30, ocrText = "Residential Lease Agreement & Contract", expirationDateMillis = expiredMillis),
            item(id = 207, ageDays = 30, aiSummary = "University Diploma Certificate", expirationDateMillis = expiredMillis),
            item(id = 208, ageDays = 30, ocrText = "Auto Insurance Policy Number 994-12", expirationDateMillis = expiredMillis),
            item(id = 209, ageDays = 30, ocrText = "2-Year Limited Warranty Receipt", expirationDateMillis = expiredMillis),
            item(id = 210, ageDays = 30, ocrText = "2FA Recovery Codes - Keep in a safe place", expirationDateMillis = expiredMillis),
            item(id = 211, ageDays = 30, aiSummary = "Monthly Bank Statement", expirationDateMillis = expiredMillis)
        )
        val expiredCouponWithSalesTax = item(
            id = 212,
            ageDays = 15,
            ocrText = "Order ID: #9981\nSubtotal $12.00\nSales Tax: $1.08\nCoupon expired",
            category = ScreenshotCategory.RECEIPTS_RETURNS.displayName,
            expirationDateMillis = expiredMillis,
            expirationLabel = "Return window"
        )

        val result = SmartCleanupDetector.detect(
            items = protectedDocs + expiredCouponWithSalesTax,
            mediaIdsWithPeopleOrPets = emptySet(),
            exactContentHashes = emptyMap(),
            nowMillis = now
        )

        assertEquals(listOf(212L), result.candidates.map { it.entity.id })
        assertEquals(SmartCleanupGroup.EXPIRED_AND_ONE_TIME, result.candidates.first().group)
    }

    @Test
    fun `flags expired and one-time items accurately and respects 7-day pass threshold and future expiry`() {
        val futureEvent = item(
            id = 301,
            ageDays = 10,
            ocrText = "Concert Ticket Admit One",
            category = ScreenshotCategory.TICKETS_EVENTS.displayName,
            expirationDateMillis = now + 3 * dayMs
        )
        val recentParkingPass5Days = item(
            id = 302,
            ageDays = 5,
            ocrText = "Parking Garage Level P2 Spot 18",
            category = ScreenshotCategory.PARKING_NOTES.displayName
        )
        val oldParkingPass9Days = item(
            id = 303,
            ageDays = 9,
            ocrText = "Parking Garage Level P2 Spot 18",
            category = ScreenshotCategory.PARKING_NOTES.displayName
        )
        val oldBoardingPass10Days = item(
            id = 304,
            ageDays = 10,
            ocrText = "BOARDING PASS Flight UA 419 Gate B12 Seat 14A"
        )
        val deliveryUpdate = item(
            id = 305,
            ageDays = 6,
            ocrText = "Your package is out for delivery today via UPS"
        )
        val tempQrPass = item(
            id = 306,
            ageDays = 4,
            aiSummary = "Temporary QR code to scan to check in at visitor kiosk"
        )
        val wifiQrCode = item(
            id = 307,
            ageDays = 20,
            ocrText = "Guest Wi-Fi QR code SSID: HomeNet"
        )

        val result = SmartCleanupDetector.detect(
            items = listOf(
                futureEvent,
                recentParkingPass5Days,
                oldParkingPass9Days,
                oldBoardingPass10Days,
                deliveryUpdate,
                tempQrPass,
                wifiQrCode
            ),
            mediaIdsWithPeopleOrPets = emptySet(),
            exactContentHashes = emptyMap(),
            nowMillis = now
        )

        val byId = result.candidates.associateBy { it.entity.id }
        assertFalse(301L in byId) // future expiration date never flagged
        assertFalse(302L in byId) // parking pass < 7 days old not flagged
        assertFalse(307L in byId) // Wi-Fi QR code not flagged as temporary QR
        assertEquals("Old parking pass • 9 days old", byId[303L]?.cleanupReason)
        assertEquals("Old boarding pass • 10 days old", byId[304L]?.cleanupReason)
        assertEquals("Old delivery update • 6 days old", byId[305L]?.cleanupReason)
        assertEquals("Temporary QR code • 4 days old", byId[306L]?.cleanupReason)
    }

    @Test
    fun `exact duplicates always keep oldest original and flag only extra copies`() {
        val oldestOriginal = item(id = 401, ageDays = 30, fileSizeBytes = 777_000L)
        val copy1 = item(id = 402, ageDays = 12, fileSizeBytes = 777_000L)
        val copy2 = item(id = 403, ageDays = 5, fileSizeBytes = 777_000L)
        val sameSizeDifferentHash = item(id = 404, ageDays = 15, fileSizeBytes = 777_000L)

        val result = SmartCleanupDetector.detect(
            items = listOf(copy2, oldestOriginal, copy1, sameSizeDifferentHash),
            mediaIdsWithPeopleOrPets = emptySet(),
            exactContentHashes = mapOf(
                401L to "sha256_identical_abc",
                402L to "sha256_identical_abc",
                403L to "sha256_identical_abc",
                404L to "sha256_different_xyz"
            ),
            nowMillis = now
        )

        assertEquals(setOf(402L, 403L), result.candidates.map { it.entity.id }.toSet())
        assertTrue(result.candidates.all { it.group == SmartCleanupGroup.EXACT_DUPLICATES })
    }

    @Test
    fun `throwaway screenshots and downloads older than 14 days are flagged while newer ones are kept`() {
        val error10Days = item(
            id = 501,
            ageDays = 10,
            ocrText = "Something went wrong. Error 404 page not found."
        )
        val error16Days = item(
            id = 502,
            ageDays = 16,
            ocrText = "Something went wrong. Error 404 page not found."
        )
        val speedtest20Days = item(
            id = 503,
            uri = "file:///storage/emulated/0/Download/speedtest_result.png",
            displayName = "speedtest_result.png",
            ageDays = 20,
            ocrText = "Speedtest by Ookla Download Mbps 412.5 Ping ms 11"
        )
        val settings18Days = item(
            id = 504,
            ageDays = 18,
            aiSummary = "Android system settings and developer options menu"
        )
        val blankSolid15Days = item(
            id = 505,
            ageDays = 15,
            ocrText = "",
            aiSummary = "",
            perceptualHash = 0L // degenerate all-zero dHash = solid-color capture
        )

        val result = SmartCleanupDetector.detect(
            items = listOf(error10Days, error16Days, speedtest20Days, settings18Days, blankSolid15Days),
            mediaIdsWithPeopleOrPets = emptySet(),
            exactContentHashes = emptyMap(),
            nowMillis = now
        )

        val byId = result.candidates.associateBy { it.entity.id }
        assertFalse(501L in byId) // < 14 days old not flagged
        assertNotNull(byId[502L])
        assertEquals("Old error screenshot • 16 days old", byId[502L]?.cleanupReason)
        assertEquals("Old speedtest/battery capture • 20 days old", byId[503L]?.cleanupReason)
        assertEquals("Old settings screenshot • 18 days old", byId[504L]?.cleanupReason)
        assertEquals("Blank/accidental capture • 15 days old", byId[505L]?.cleanupReason)
    }
}
