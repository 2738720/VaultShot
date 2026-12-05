package com.vaultshot.app

import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.domain.share.GoFileClient
import com.vaultshot.app.domain.share.LitterboxClient
import com.vaultshot.app.domain.share.MediaUploadSource
import com.vaultshot.app.domain.share.ResolvedShareBackend
import com.vaultshot.app.domain.share.ResolvedUploadFile
import com.vaultshot.app.domain.share.SelectionSensitivityResult
import com.vaultshot.app.domain.share.SendCrypto
import com.vaultshot.app.domain.share.SendVisEeClient
import com.vaultshot.app.domain.share.SensitivityCategory
import com.vaultshot.app.domain.share.SensitivityDetector
import com.vaultshot.app.domain.share.ShareExpiryOption
import com.vaultshot.app.domain.share.ShareLinkManager
import com.vaultshot.app.domain.share.SharingMode
import com.vaultshot.app.domain.share.StorageToClient
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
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
    fun sendCrypto_derivesThreeDistinctKeysAndIncludesManifestInMetadata() {
        val secretKey = SendCrypto.generateSecretKey()
        assertEquals(16, secretKey.size)
        assertEquals(22, SendCrypto.base64UrlEncodeNoPad(secretKey).length)

        val authKey = SendCrypto.deriveAuthKey(secretKey)
        val metaKey = SendCrypto.deriveMetaKey(secretKey)
        val encryptKey = SendCrypto.deriveEncryptKey(secretKey)
        assertEquals(64, authKey.size)
        assertEquals(16, metaKey.size)
        assertEquals(16, encryptKey.size)
        assertFalse(metaKey.contentEquals(encryptKey))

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

        val rawJson = SendCrypto.decryptMetadataJson(secretKey, encrypted)
        val manifest = rawJson["manifest"] as JsonObject
        val files = manifest["files"] as JsonArray
        assertEquals(1, files.size)
        val firstFile = files[0] as JsonObject
        assertEquals("secret_bundle.zip", (firstFile["name"] as JsonPrimitive).contentOrNull)
        assertEquals(123_456L, (firstFile["size"] as JsonPrimitive).longOrNull)
        assertEquals("application/zip", (firstFile["type"] as JsonPrimitive).contentOrNull)
    }

    @Test
    fun sendCrypto_multiChunkEceEncryptDecryptRoundTrip() {
        val secretKey = SendCrypto.generateSecretKey()
        val encryptKey = SendCrypto.deriveEncryptKey(secretKey)
        val salt = SendCrypto.generateSecretKey()
        val plaintext = Random(99).nextBytes(150_000) // spans 3 ECE records (> 2 * 65519)

        val header = SendCrypto.createEceHeader(salt)
        val (cek, nonceBase) = SendCrypto.deriveEceKeyAndNonce(encryptKey, salt)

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
        val encryptKey = SendCrypto.deriveEncryptKey(secretKey)
        val salt = SendCrypto.generateSecretKey()
        val header = SendCrypto.createEceHeader(salt)
        val (cek, nonceBase) = SendCrypto.deriveEceKeyAndNonce(encryptKey, salt)
        val record = SendCrypto.encryptEceRecord(cek, nonceBase, 0L, ByteArray(0), isLast = true)

        val payload = header + record
        val decrypted = SendCrypto.decryptEcePayload(secretKey, payload)
        assertEquals(0, decrypted.size)
    }

    @Test
    fun shareLinkManager_smartAutoRoutingPriorityOrder() {
        val mb = 1024L * 1024L
        val sensitive = SelectionSensitivityResult(isSensitive = true, reason = "OTP detected")
        val normal = SelectionSensitivityResult(isSensitive = false)

        // 1. Sensitive item always routes to send.vis.ee regardless of size or expiry
        assertEquals(
            ResolvedShareBackend.SEND_VIS_EE,
            ShareLinkManager.resolveBackend(
                mode = SharingMode.AUTO,
                sensitivity = sensitive,
                totalBytes = 3 * mb,
                expiry = ShareExpiryOption.THREE_DAYS
            )
        )
        assertEquals(
            ResolvedShareBackend.SEND_VIS_EE,
            ShareLinkManager.resolveBackend(
                mode = SharingMode.AUTO,
                sensitivity = sensitive,
                totalBytes = 50 * mb,
                expiry = ShareExpiryOption.SEVEN_DAYS
            )
        )

        // 2. Non-sensitive with 7-day expiry and size <= 100 MB routes to gofile.io
        assertEquals(
            ResolvedShareBackend.GOFILE_IO,
            ShareLinkManager.resolveBackend(
                mode = SharingMode.AUTO,
                sensitivity = normal,
                totalBytes = 5 * mb,
                expiry = ShareExpiryOption.SEVEN_DAYS
            )
        )

        // 3. Non-sensitive with size <= 25 MB (and not 7-day expiry) routes to storage.to
        assertEquals(
            ResolvedShareBackend.STORAGE_TO,
            ShareLinkManager.resolveBackend(
                mode = SharingMode.AUTO,
                sensitivity = normal,
                totalBytes = 10 * mb,
                expiry = ShareExpiryOption.THREE_DAYS
            )
        )

        // 4. Non-sensitive with 25 MB < size <= 100 MB routes to gofile.io
        assertEquals(
            ResolvedShareBackend.GOFILE_IO,
            ShareLinkManager.resolveBackend(
                mode = SharingMode.AUTO,
                sensitivity = normal,
                totalBytes = 60 * mb,
                expiry = ShareExpiryOption.THREE_DAYS
            )
        )

        // 5. Non-sensitive with size > 100 MB (up to 1 GB) routes to litterbox.catbox.moe
        assertEquals(
            ResolvedShareBackend.LITTERBOX,
            ShareLinkManager.resolveBackend(
                mode = SharingMode.AUTO,
                sensitivity = normal,
                totalBytes = 180 * mb,
                expiry = ShareExpiryOption.THREE_DAYS
            )
        )
    }

    @Test
    fun shareLinkManager_autoFallbackChainAndNeverFallbackWhenSensitive() {
        val mb = 1024L * 1024L
        val sensitive = SelectionSensitivityResult(isSensitive = true, reason = "Lockbox")
        val normal = SelectionSensitivityResult(isSensitive = false)

        // Sensitive Auto upload NEVER falls back to unencrypted providers
        assertEquals(
            listOf(ResolvedShareBackend.SEND_VIS_EE),
            ShareLinkManager.buildCandidateBackends(
                mode = SharingMode.AUTO,
                sensitivity = sensitive,
                totalBytes = 4 * mb,
                expiry = ShareExpiryOption.THREE_DAYS
            )
        )

        // Non-sensitive <= 25 MB Auto upload falls back storage.to -> gofile.io -> litterbox.catbox.moe
        assertEquals(
            listOf(
                ResolvedShareBackend.STORAGE_TO,
                ResolvedShareBackend.GOFILE_IO,
                ResolvedShareBackend.LITTERBOX
            ),
            ShareLinkManager.buildCandidateBackends(
                mode = SharingMode.AUTO,
                sensitivity = normal,
                totalBytes = 4 * mb,
                expiry = ShareExpiryOption.THREE_DAYS
            )
        )

        // Non-sensitive 60 MB Auto upload falls back gofile.io -> litterbox.catbox.moe
        assertEquals(
            listOf(
                ResolvedShareBackend.GOFILE_IO,
                ResolvedShareBackend.LITTERBOX
            ),
            ShareLinkManager.buildCandidateBackends(
                mode = SharingMode.AUTO,
                sensitivity = normal,
                totalBytes = 60 * mb,
                expiry = ShareExpiryOption.THREE_DAYS
            )
        )
    }

    @Test
    fun shareLinkManager_liveAutoHelperTextMatchesExamples() {
        val mb = 1024L * 1024L
        val sensitive = SelectionSensitivityResult(isSensitive = true)
        val normal = SelectionSensitivityResult(isSensitive = false)

        assertEquals(
            "Sensitive info detected → Private Encrypted",
            ShareLinkManager.buildAutoStatusText(
                sensitivity = sensitive,
                totalBytes = (3.2 * mb).toLong(),
                expiry = ShareExpiryOption.THREE_DAYS,
                itemCount = 1,
                hasVideo = false
            )
        )

        assertEquals(
            "Photo (3.2 MB) → Quick Preview",
            ShareLinkManager.buildAutoStatusText(
                sensitivity = normal,
                totalBytes = (3.2 * mb).toLong(),
                expiry = ShareExpiryOption.THREE_DAYS,
                itemCount = 1,
                hasVideo = false
            )
        )

        assertEquals(
            "7-day expiry → Extended Link",
            ShareLinkManager.buildAutoStatusText(
                sensitivity = normal,
                totalBytes = (3.2 * mb).toLong(),
                expiry = ShareExpiryOption.SEVEN_DAYS,
                itemCount = 1,
                hasVideo = false
            )
        )

        assertEquals(
            "Large video (180 MB) → Large Files",
            ShareLinkManager.buildAutoStatusText(
                sensitivity = normal,
                totalBytes = 180 * mb,
                expiry = ShareExpiryOption.THREE_DAYS,
                itemCount = 1,
                hasVideo = true
            )
        )
    }

    @Test
    fun mediaUploadSource_zipFileNameFollowsYyyyMmDdFormat() {
        val zipName = MediaUploadSource.buildShareZipFileName()
        assertTrue(zipName.matches(Regex("""^VaultShot_Share_\d{8}\.zip$""")))
    }

    @Test
    fun storageToClient_sendsActualMimeTypeOnMultipartFilePartInsteadOfOctetStream() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val pngBytes = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52
        )
        var capturedRequest: Request? = null
        var capturedPartContentType: String? = null

        val testHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedRequest = req
                val multipart = req.body as? MultipartBody
                val firstPart = multipart?.part(0)
                capturedPartContentType = firstPart?.body?.contentType()?.toString()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"url":"https://storage.to/abc123"}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val client = StorageToClient(context = context, httpClient = testHttpClient)
        val payload = ResolvedUploadFile(
            displayName = "screenshot.png",
            mimeType = "application/octet-stream",
            sizeBytes = pngBytes.size.toLong(),
            openInputStream = { ByteArrayInputStream(pngBytes) }
        )

        val result = client.uploadPayload(payload = payload, itemCount = 1) {}
        assertEquals("https://storage.to/abc123", result.url)
        assertNotNull(capturedRequest)
        assertEquals("https://storage.to/api/sharex/upload", capturedRequest?.url?.toString())
        assertEquals("image/png", capturedPartContentType)
    }

    @Test
    fun litterboxClient_usesHttp11BrowserUserAgentAndRetryOnConnectionFailure() = runBlocking {
        val defaultClient = LitterboxClient.defaultOkHttpClient()
        assertEquals(listOf(Protocol.HTTP_1_1), defaultClient.protocols)
        assertTrue(defaultClient.retryOnConnectionFailure)

        val context = RuntimeEnvironment.getApplication()
        var capturedUserAgent: String? = null
        val testHttpClient = defaultClient.newBuilder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedUserAgent = req.header("User-Agent")
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("https://litter.catbox.moe/xyz987.mp4".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()

        val client = LitterboxClient(context = context, httpClient = testHttpClient)
        val payload = ResolvedUploadFile(
            displayName = "clip.mp4",
            mimeType = "video/mp4",
            sizeBytes = 16L,
            openInputStream = { ByteArrayInputStream(ByteArray(16)) }
        )

        val result = client.uploadPayload(payload = payload, itemCount = 1) {}
        assertEquals("https://litter.catbox.moe/xyz987.mp4", result.url)
        assertEquals(ResolvedShareBackend.LITTERBOX, result.backend)
        assertNotNull(capturedUserAgent)
        assertTrue(capturedUserAgent!!.contains("Mozilla/5.0"))
        assertTrue(capturedUserAgent!!.contains("AppleWebKit/537.36"))
    }

    @Test
    fun goFileClient_uploadsMultipartFileWithActualMimeTypeAndParsesDataDownloadPage() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val jpegBytes = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
            0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01
        )
        var capturedUrl: String? = null
        var capturedPartContentType: String? = null
        var capturedContentDisposition: String? = null

        val testHttpClient = GoFileClient.defaultOkHttpClient().newBuilder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedUrl = req.url.toString()
                val multipart = req.body as? MultipartBody
                val firstPart = multipart?.part(0)
                capturedPartContentType = firstPart?.body?.contentType()?.toString()
                capturedContentDisposition = firstPart?.headers?.get("Content-Disposition")
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        """{"status":"ok","data":{"downloadPage":"https://gofile.io/d/vShot77"}}"""
                            .toResponseBody("application/json".toMediaType())
                    )
                    .build()
            }
            .build()

        val client = GoFileClient(context = context, httpClient = testHttpClient)
        val payload = ResolvedUploadFile(
            displayName = "photo.jpg",
            mimeType = "application/octet-stream",
            sizeBytes = jpegBytes.size.toLong(),
            openInputStream = { ByteArrayInputStream(jpegBytes) }
        )

        val result = client.uploadPayload(payload = payload, itemCount = 1) {}
        assertEquals("https://upload.gofile.io/uploadfile", capturedUrl)
        assertEquals("image/jpeg", capturedPartContentType)
        assertTrue(capturedContentDisposition?.contains("""name="file"""") == true)
        assertEquals("https://gofile.io/d/vShot77", result.url)
        assertEquals(ResolvedShareBackend.GOFILE_IO, result.backend)
        assertEquals("gofile.io", result.backend.hostName)
    }
}
