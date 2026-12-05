package com.vaultshot.app

import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.domain.share.SendCrypto
import com.vaultshot.app.domain.share.SendVisEeClient
import com.vaultshot.app.domain.share.SensitivityCategory
import com.vaultshot.app.domain.share.SensitivityDetector
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareLinkFeatureTest {

    private fun entity(
        id: Long = 1L,
        isLocked: Boolean = false,
        lockboxPath: String? = null,
        isSensitive: Boolean = false,
        ocrText: String = "",
        aiSummary: String = "",
        category: String = "Photos",
        searchKeywords: String = ""
    ) = ScreenshotEntity(
        id = id,
        contentUri = "content://media/external/images/media/$id",
        displayName = "IMG_$id.png",
        capturedAtMillis = 1_700_000_000_000L,
        ocrText = ocrText,
        aiSummary = aiSummary,
        category = category,
        tags = "",
        isSensitive = isSensitive,
        isLocked = isLocked,
        lockboxPath = lockboxPath,
        searchKeywords = searchKeywords
    )

    @Test
    fun sensitivityDetector_flagsLockboxItemsEvenWithoutKeywords() {
        val result = SensitivityDetector.evaluate(
            listOf(entity(id = 42L, isLocked = true, ocrText = "Sunset at the beach"))
        )
        assertTrue(result.isSensitive)
        assertEquals(SensitivityCategory.LOCKBOX, result.matchedCategory)
        assertEquals(listOf(42L), result.flaggedItemIds)
    }

    @Test
    fun sensitivityDetector_flagsPasswordsAndOtpCodes() {
        val result = SensitivityDetector.evaluate(
            listOf(entity(id = 2L, ocrText = "Your 2FA verification code is 482910. Backup password: ..."))
        )
        assertTrue(result.isSensitive)
        assertEquals(SensitivityCategory.PASSWORDS_OR_OTP, result.matchedCategory)
    }

    @Test
    fun sensitivityDetector_flagsApiKeysAndTokens() {
        val fakeOpenAiKey = "sk-proj-abc1234567890xyzABCDEF"
        val result = SensitivityDetector.evaluate(
            listOf(entity(id = 3L, searchKeywords = "developer config $fakeOpenAiKey"))
        )
        assertTrue(result.isSensitive)
        assertEquals(SensitivityCategory.API_KEYS_OR_TOKENS, result.matchedCategory)
    }

    @Test
    fun sensitivityDetector_flagsCreditCardNumbers() {
        val result = SensitivityDetector.evaluate(
            listOf(entity(id = 4L, ocrText = "Card 4532 1234 5678 9010 Exp 08/29"))
        )
        assertTrue(result.isSensitive)
        assertEquals(SensitivityCategory.PAYMENT_CARD, result.matchedCategory)
    }

    @Test
    fun sensitivityDetector_flagsSsnPassportAndDriverLicense() {
        val ssnRes = SensitivityDetector.evaluate(
            listOf(entity(id = 5L, ocrText = "SSN: 123-45-6789"))
        )
        val passportRes = SensitivityDetector.evaluate(
            listOf(entity(id = 6L, aiSummary = "Photo of Canadian passport and driver's license"))
        )
        assertTrue(ssnRes.isSensitive)
        assertEquals(SensitivityCategory.GOVERNMENT_ID, ssnRes.matchedCategory)
        assertTrue(passportRes.isSensitive)
        assertEquals(SensitivityCategory.GOVERNMENT_ID, passportRes.matchedCategory)
    }

    @Test
    fun sensitivityDetector_flagsBankRoutingAndMedicalTaxDocs() {
        val bankRes = SensitivityDetector.evaluate(
            listOf(entity(id = 7L, ocrText = "ABA Routing # 021000021 Checking Account"))
        )
        val taxRes = SensitivityDetector.evaluate(
            listOf(entity(id = 8L, category = "Tax Document", aiSummary = "2025 IRS Form W-2"))
        )
        val medicalRes = SensitivityDetector.evaluate(
            listOf(entity(id = 9L, aiSummary = "Patient prescription and blood test lab result"))
        )

        assertTrue(bankRes.isSensitive)
        assertEquals(SensitivityCategory.BANKING, bankRes.matchedCategory)
        assertTrue(taxRes.isSensitive)
        assertEquals(SensitivityCategory.MEDICAL_OR_TAX, taxRes.matchedCategory)
        assertTrue(medicalRes.isSensitive)
        assertEquals(SensitivityCategory.MEDICAL_OR_TAX, medicalRes.matchedCategory)
    }

    @Test
    fun sensitivityDetector_flagsSelectionIfAnySingleItemIsSensitive() {
        val result = SensitivityDetector.evaluate(
            listOf(
                entity(id = 10L, aiSummary = "Coffee shop latte art", category = "Food"),
                entity(id = 11L, searchKeywords = "bank routing iban statement")
            )
        )
        assertTrue(result.isSensitive)
        assertEquals(listOf(11L), result.flaggedItemIds)
    }

    @Test
    fun sensitivityDetector_doesNotFlagNormalPhotos() {
        val result = SensitivityDetector.evaluate(
            listOf(
                entity(
                    id = 20L,
                    ocrText = "Welcome to Golden Gate Park Trail Map",
                    aiSummary = "Hiking trail map photo",
                    category = "Travel",
                    searchKeywords = "park map trail nature"
                ),
                entity(
                    id = 21L,
                    ocrText = "Latte $5.25 Blueberry Muffin $3.50 Total $8.75",
                    aiSummary = "Cafe receipt",
                    category = "Receipts",
                    searchKeywords = "coffee cafe breakfast"
                )
            )
        )
        assertFalse(result.isSensitive)
        assertTrue(result.flaggedItemIds.isEmpty())
    }

    @Test
    fun sendCrypto_metadataEncryptDecryptRoundTrip() {
        val secretKey = SendCrypto.generateSecretKey()
        val encrypted = SendCrypto.encryptMetadata(
            secretKey = secretKey,
            fileName = "secret_bundle.zip",
            sizeBytes = 123_456L,
            mimeType = "application/zip"
        )
        val authHeader = SendCrypto.deriveAuthHeader(secretKey)
        assertTrue(authHeader.startsWith("send-v1 "))

        val (name, size, type) = SendCrypto.decryptMetadata(secretKey, encrypted)
        assertEquals("secret_bundle.zip", name)
        assertEquals(123_456L, size)
        assertEquals("application/zip", type)
    }

    @Test
    fun sendCrypto_multiChunkEceEncryptDecryptRoundTrip() {
        val secretKey = SendCrypto.generateSecretKey()
        val salt = SendCrypto.generateSecretKey()
        val plaintext = Random(99).nextBytes(150_000) // spans 3 ECE records (> 2 * 65519)

        val header = SendCrypto.createEceHeader(salt)
        val (cek, nonceBase) = SendCrypto.deriveEceKeyAndNonce(secretKey, salt)

        val fullStream = ByteArrayOutputStream()
        fullStream.write(header)

        var offset = 0
        var seq = 0L
        val chunkLimit = SendVisEeClient.ECE_PLAINTEXT_CHUNK_BYTES
        while (offset < plaintext.size) {
            val end = minOf(offset + chunkLimit, plaintext.size)
            val slice = plaintext.copyOfRange(offset, end)
            val isLast = end >= plaintext.size
            val record = SendCrypto.encryptEceRecord(cek, nonceBase, seq, slice, isLast)
            fullStream.write(record)
            offset = end
            seq++
        }

        assertEquals(3L, seq)
        val decrypted = SendCrypto.decryptEcePayload(secretKey, fullStream.toByteArray())
        assertArrayEquals(plaintext, decrypted)
    }

    @Test
    fun sendCrypto_emptyPayloadEceRoundTrip() {
        val secretKey = SendCrypto.generateSecretKey()
        val salt = SendCrypto.generateSecretKey()
        val header = SendCrypto.createEceHeader(salt)
        val (cek, nonceBase) = SendCrypto.deriveEceKeyAndNonce(secretKey, salt)
        val record = SendCrypto.encryptEceRecord(cek, nonceBase, 0L, ByteArray(0), isLast = true)

        val payload = header + record
        val decrypted = SendCrypto.decryptEcePayload(secretKey, payload)
        assertEquals(0, decrypted.size)
    }
}
