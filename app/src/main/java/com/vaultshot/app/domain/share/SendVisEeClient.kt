package com.vaultshot.app.domain.share

import android.content.Context
import com.vaultshot.app.data.local.ScreenshotEntity
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString

/**
 * Client for `https://send.vis.ee` implementing Firefox Send v3 client-side
 * AES-GCM + ECE (`aes128gcm`, RFC 8188) encryption over `wss://send.vis.ee/api/ws`.
 *
 * The 16-byte secret key is kept exclusively in the URL `#fragment` and never sent to the server.
 */
class SendVisEeClient(
    private val context: Context,
    private val httpClient: OkHttpClient = defaultOkHttpClient()
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun upload(
        items: List<ScreenshotEntity>,
        expiry: ShareExpiryOption,
        stripExif: Boolean = true,
        onProgress: (ShareUploadProgress) -> Unit
    ): ShareLinkResult = withContext(Dispatchers.IO) {
        if (items.isEmpty()) {
            throw IllegalArgumentException("No items selected to upload")
        }

        var tempZipFile: File? = null
        var singleResolved: ResolvedUploadFile? = null

        try {
            val uploadName: String
            val uploadMime: String
            val uploadSize: Long
            val openStream: () -> InputStream

            if (items.size >= 2) {
                onProgress(
                    ShareUploadProgress(
                        stage = "Packaging ${items.size} items into encrypted archive…",
                        fraction = 0.06f,
                        currentItem = 0,
                        totalItems = items.size
                    )
                )
                val zipFile = MediaUploadSource.createZipArchive(
                    context = context,
                    items = items,
                    stripExif = stripExif
                ) { done, total ->
                    onProgress(
                        ShareUploadProgress(
                            stage = "Packaging $done of $total…",
                            fraction = (0.06f + 0.16f * (done.toFloat() / total.coerceAtLeast(1))).coerceIn(0.06f, 0.22f),
                            currentItem = done,
                            totalItems = total
                        )
                    )
                }
                tempZipFile = zipFile
                uploadName = "VaultShot_${items.size}_items.zip"
                uploadMime = "application/zip"
                uploadSize = zipFile.length()
                openStream = { FileInputStream(zipFile).buffered(ECE_PLAINTEXT_CHUNK_BYTES) }
            } else {
                val resolved = MediaUploadSource.resolveFile(context, items.first(), stripExif = stripExif)
                singleResolved = resolved
                uploadName = resolved.displayName
                uploadMime = resolved.mimeType
                uploadSize = resolved.sizeBytes
                openStream = resolved.openInputStream
            }

            currentCoroutineContext().ensureActive()
            onProgress(
                ShareUploadProgress(
                    stage = "Generating encryption keys…",
                    fraction = 0.24f,
                    currentItem = 1,
                    totalItems = items.size
                )
            )

            val secretKey = SendCrypto.generateSecretKey()
            val keyFragment = SendCrypto.base64UrlEncodeNoPad(secretKey)
            val encryptedMetadataB64 = SendCrypto.encryptMetadata(
                secretKey = secretKey,
                fileName = uploadName,
                sizeBytes = uploadSize,
                mimeType = uploadMime
            )
            val authHeader = SendCrypto.deriveAuthHeader(secretKey)

            val metadataJson = buildJsonObject {
                put("fileMetadata", encryptedMetadataB64)
                put("authorization", authHeader)
                put("timeLimit", expiry.seconds)
                put("dlimit", DEFAULT_DOWNLOAD_LIMIT)
            }.toString()

            val fileId = uploadViaWebSocket(
                metadataJson = metadataJson,
                secretKey = secretKey,
                plaintextSize = uploadSize,
                openPlaintextStream = openStream,
                onProgress = { uploadFrac ->
                    val scaled = (0.26f + 0.70f * uploadFrac).coerceIn(0.26f, 0.96f)
                    onProgress(
                        ShareUploadProgress(
                            stage = "Encrypting & uploading privately…",
                            fraction = scaled,
                            currentItem = items.size,
                            totalItems = items.size
                        )
                    )
                }
            )

            onProgress(
                ShareUploadProgress(
                    stage = "Finalizing encrypted link…",
                    fraction = 0.98f,
                    currentItem = items.size,
                    totalItems = items.size
                )
            )

            val shareUrl = "$PUBLIC_BASE_URL/download/$fileId/#$keyFragment"

            ShareLinkResult(
                url = shareUrl,
                backend = ResolvedShareBackend.SEND_VIS_EE,
                itemCount = items.size,
                expiryLabel = "Expires in ${expiry.label.lowercase()}",
                isEncrypted = true,
                totalBytes = uploadSize
            )
        } finally {
            runCatching { singleResolved?.cleanup() }
            runCatching { tempZipFile?.delete() }
        }
    }

    private suspend fun uploadViaWebSocket(
        metadataJson: String,
        secretKey: ByteArray,
        plaintextSize: Long,
        openPlaintextStream: () -> InputStream,
        onProgress: (Float) -> Unit
    ): String {
        val opened = CompletableDeferred<Unit>()
        val incomingMessages = Channel<String>(Channel.UNLIMITED)
        val socketErrors = Channel<Throwable>(Channel.CONFLATED)

        val request = Request.Builder()
            .url(WEBSOCKET_URL)
            .header("Origin", PUBLIC_BASE_URL)
            .build()

        val ws = httpClient.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    opened.complete(Unit)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    incomingMessages.trySend(text)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val err = IOException(t.message ?: "Encrypted upload connection failed", t)
                    if (!opened.isCompleted) {
                        opened.completeExceptionally(err)
                    }
                    socketErrors.trySend(err)
                    incomingMessages.close(err)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (!opened.isCompleted) {
                        opened.completeExceptionally(IOException("Connection closed ($code): $reason"))
                    }
                    incomingMessages.close()
                }
            }
        )

        try {
            opened.await()
            currentCoroutineContext().ensureActive()

            if (!ws.send(metadataJson)) {
                throw IOException("Failed to send upload metadata to send.vis.ee")
            }

            val initReplyText = receiveNextText(incomingMessages, socketErrors)
            val initObj = parseJsonObject(initReplyText)
            initObj.stringField("error")?.let { err ->
                throw IOException("send.vis.ee error: $err")
            }

            val fileId = extractFileId(initObj)
                ?: throw IOException("send.vis.ee did not return a file ID")

            // Stream encrypted ECE content (21-byte header + chunked AES-GCM records + 0x00 EOF)
            val salt = SendCrypto.generateSecretKey()
            val header = SendCrypto.createEceHeader(salt)
            val (cek, nonceBase) = SendCrypto.deriveEceKeyAndNonce(secretKey, salt)

            waitForBackpressure(ws)
            if (!ws.send(header.toByteString())) {
                throw IOException("Failed to stream encryption header")
            }

            val coroutineCtx = currentCoroutineContext()
            val totalBytes = plaintextSize.coerceAtLeast(1L)
            var sentPlaintext = 0L
            var seq = 0L

            openPlaintextStream().use { input ->
                var currentBuf = readExactlyOrEof(input, ECE_PLAINTEXT_CHUNK_BYTES)
                if (currentBuf.isEmpty()) {
                    // Empty payload still gets a single final ECE record with 0x02 delimiter
                    val encrypted = SendCrypto.encryptEceRecord(
                        cek = cek,
                        nonceBase = nonceBase,
                        seq = 0L,
                        plaintext = ByteArray(0),
                        isLast = true
                    )
                    waitForBackpressure(ws)
                    if (!ws.send(encrypted.toByteString())) {
                        throw IOException("Failed to send encrypted data")
                    }
                } else {
                    while (currentBuf.isNotEmpty()) {
                        coroutineCtx.ensureActive()
                        val nextBuf = readExactlyOrEof(input, ECE_PLAINTEXT_CHUNK_BYTES)
                        val isLast = nextBuf.isEmpty()

                        val encrypted = SendCrypto.encryptEceRecord(
                            cek = cek,
                            nonceBase = nonceBase,
                            seq = seq,
                            plaintext = currentBuf,
                            isLast = isLast
                        )

                        waitForBackpressure(ws)
                        if (!ws.send(encrypted.toByteString())) {
                            throw IOException("Failed to send encrypted chunk")
                        }

                        sentPlaintext += currentBuf.size
                        seq += 1L
                        onProgress((sentPlaintext.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
                        currentBuf = nextBuf
                    }
                }
            }

            // Send 1-byte EOF marker expected by Firefox Send WebSocket server
            waitForBackpressure(ws)
            if (!ws.send(byteArrayOf(0x00).toByteString())) {
                throw IOException("Failed to complete encrypted upload")
            }

            val ackText = receiveNextText(incomingMessages, socketErrors)
            val ackObj = parseJsonObject(ackText)
            ackObj.stringField("error")?.let { err ->
                throw IOException("send.vis.ee upload rejected: $err")
            }
            val ok = (ackObj["ok"] as? JsonPrimitive)?.booleanOrNull ?: true
            if (!ok) {
                throw IOException("send.vis.ee did not confirm upload completion")
            }

            return fileId
        } catch (c: CancellationException) {
            ws.cancel()
            throw c
        } finally {
            ws.close(1000, "Done")
        }
    }

    private suspend fun waitForBackpressure(ws: WebSocket) {
        val ctx = currentCoroutineContext()
        while (ws.queueSize() > MAX_WS_QUEUE_BYTES) {
            ctx.ensureActive()
            delay(25L)
        }
    }

    private suspend fun receiveNextText(
        messages: Channel<String>,
        errors: Channel<Throwable>
    ): String {
        val firstErr = errors.tryReceive().getOrNull()
        if (firstErr != null) throw firstErr
        val result = messages.receiveCatching()
        return result.getOrNull()
            ?: throw (errors.tryReceive().getOrNull()
                ?: result.exceptionOrNull()
                ?: IOException("Connection closed unexpectedly by send.vis.ee"))
    }

    private fun parseJsonObject(raw: String): JsonObject {
        return runCatching {
            json.parseToJsonElement(raw).jsonObject
        }.getOrElse {
            throw IOException("Unexpected response from send.vis.ee")
        }
    }

    private fun extractFileId(obj: JsonObject): String? {
        obj.stringField("id", "fileId")?.let { return it }
        val url = obj.stringField("url") ?: return null
        return url.trimEnd('/').substringAfterLast('/').takeIf { it.isNotBlank() }
    }

    private fun readExactlyOrEof(input: InputStream, targetSize: Int): ByteArray {
        val buf = ByteArray(targetSize)
        var offset = 0
        while (offset < targetSize) {
            val read = input.read(buf, offset, targetSize - offset)
            if (read <= 0) break
            offset += read
        }
        return if (offset == targetSize) buf else buf.copyOf(offset)
    }

    private fun JsonObject.stringField(vararg keys: String): String? {
        for (k in keys) {
            val text = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()
            if (!text.isNullOrBlank()) return text
        }
        return null
    }

    companion object {
        private const val PUBLIC_BASE_URL = "https://send.vis.ee"
        private const val WEBSOCKET_URL = "wss://send.vis.ee/api/ws"
        private const val DEFAULT_DOWNLOAD_LIMIT = 5
        private const val MAX_WS_QUEUE_BYTES = 1_048_576L
        const val ECE_RECORD_SIZE = 65_536
        const val ECE_TAG_SIZE = 16
        const val ECE_PLAINTEXT_CHUNK_BYTES = ECE_RECORD_SIZE - 1 - ECE_TAG_SIZE

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }
}

/**
 * Pure JVM + `javax.crypto` implementation of Firefox Send v3 key derivation,
 * metadata AES-GCM encryption, and RFC 8188 (`aes128gcm`) chunked encryption.
 */
object SendCrypto {
    private val secureRandom = SecureRandom()
    private val json = Json { ignoreUnknownKeys = true }

    private val METADATA_INFO = "metadata".toByteArray(Charsets.UTF_8)
    private val AUTH_INFO = "authentication".toByteArray(Charsets.UTF_8)
    private val ECE_KEY_INFO = "Content-Encoding: aes128gcm\u0000".toByteArray(Charsets.UTF_8)
    private val ECE_NONCE_INFO = "Content-Encoding: nonce\u0000".toByteArray(Charsets.UTF_8)

    fun generateSecretKey(): ByteArray = ByteArray(16).also { secureRandom.nextBytes(it) }

    fun hkdfSha256(
        ikm: ByteArray,
        salt: ByteArray,
        info: ByteArray,
        outputLength: Int
    ): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        val effectiveSalt = if (salt.isEmpty()) ByteArray(32) else salt
        mac.init(SecretKeySpec(effectiveSalt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)

        val result = ByteArray(outputLength)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < outputLength) {
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            val toCopy = minOf(t.size, outputLength - offset)
            System.arraycopy(t, 0, result, offset, toCopy)
            offset += toCopy
            counter++
        }
        return result
    }

    fun deriveMetaKey(secretKey: ByteArray): ByteArray =
        hkdfSha256(secretKey, ByteArray(32), METADATA_INFO, 16)

    fun deriveAuthKey(secretKey: ByteArray): ByteArray =
        hkdfSha256(secretKey, ByteArray(32), AUTH_INFO, 64)

    fun deriveAuthHeader(secretKey: ByteArray): String =
        "send-v1 ${base64UrlEncodeNoPad(deriveAuthKey(secretKey))}"

    fun encryptMetadata(
        secretKey: ByteArray,
        fileName: String,
        sizeBytes: Long,
        mimeType: String
    ): String {
        val metaJson = buildJsonObject {
            put("name", fileName)
            put("size", sizeBytes)
            put("type", mimeType)
        }.toString()

        val metaKey = deriveMetaKey(secretKey)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(metaKey, "AES"), GCMParameterSpec(128, ByteArray(12)))
        val ciphertext = cipher.doFinal(metaJson.toByteArray(Charsets.UTF_8))
        return base64UrlEncodeNoPad(ciphertext)
    }

    fun decryptMetadata(secretKey: ByteArray, encryptedMetadataB64: String): Triple<String, Long, String> {
        val metaKey = deriveMetaKey(secretKey)
        val ciphertext = base64UrlDecode(encryptedMetadataB64)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(metaKey, "AES"), GCMParameterSpec(128, ByteArray(12)))
        val plaintext = String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        val obj = json.parseToJsonElement(plaintext).jsonObject
        val name = (obj["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val size = (obj["size"] as? JsonPrimitive)?.longOrNull ?: 0L
        val type = (obj["type"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        return Triple(name, size, type)
    }

    fun createEceHeader(salt: ByteArray, recordSize: Int = SendVisEeClient.ECE_RECORD_SIZE): ByteArray {
        require(salt.size == 16) { "ECE salt must be 16 bytes" }
        val header = ByteArray(21)
        System.arraycopy(salt, 0, header, 0, 16)
        header[16] = ((recordSize ushr 24) and 0xFF).toByte()
        header[17] = ((recordSize ushr 16) and 0xFF).toByte()
        header[18] = ((recordSize ushr 8) and 0xFF).toByte()
        header[19] = (recordSize and 0xFF).toByte()
        header[20] = 0x00
        return header
    }

    fun deriveEceKeyAndNonce(secretKey: ByteArray, salt: ByteArray): Pair<ByteArray, ByteArray> {
        val cek = hkdfSha256(secretKey, salt, ECE_KEY_INFO, 16)
        val nonceBase = hkdfSha256(secretKey, salt, ECE_NONCE_INFO, 12)
        return cek to nonceBase
    }

    fun computeRecordIv(nonceBase: ByteArray, seq: Long): ByteArray {
        val iv = nonceBase.copyOf(12)
        for (i in 0 until 8) {
            val shift = (7 - i) * 8
            val seqByte = ((seq ushr shift) and 0xFFL).toInt()
            iv[4 + i] = (iv[4 + i].toInt() xor seqByte).toByte()
        }
        return iv
    }

    fun encryptEceRecord(
        cek: ByteArray,
        nonceBase: ByteArray,
        seq: Long,
        plaintext: ByteArray,
        isLast: Boolean
    ): ByteArray {
        val padded = ByteArray(plaintext.size + 1)
        System.arraycopy(plaintext, 0, padded, 0, plaintext.size)
        padded[plaintext.size] = if (isLast) 0x02 else 0x01

        val iv = computeRecordIv(nonceBase, seq)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(cek, "AES"), GCMParameterSpec(128, iv))
        return cipher.doFinal(padded)
    }

    fun decryptEcePayload(secretKey: ByteArray, fullEncryptedBytes: ByteArray): ByteArray {
        require(fullEncryptedBytes.size >= 21) { "Invalid ECE payload" }
        val salt = fullEncryptedBytes.copyOfRange(0, 16)
        val recordSize = ((fullEncryptedBytes[16].toInt() and 0xFF) shl 24) or
            ((fullEncryptedBytes[17].toInt() and 0xFF) shl 16) or
            ((fullEncryptedBytes[18].toInt() and 0xFF) shl 8) or
            (fullEncryptedBytes[19].toInt() and 0xFF)
        val idLen = fullEncryptedBytes[20].toInt() and 0xFF
        var offset = 21 + idLen
        val (cek, nonceBase) = deriveEceKeyAndNonce(secretKey, salt)

        val out = ByteArrayOutputStream()
        var seq = 0L
        while (offset < fullEncryptedBytes.size) {
            val end = minOf(offset + recordSize, fullEncryptedBytes.size)
            val recordCipher = fullEncryptedBytes.copyOfRange(offset, end)
            val iv = computeRecordIv(nonceBase, seq)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(cek, "AES"), GCMParameterSpec(128, iv))
            val plainWithDelimiter = cipher.doFinal(recordCipher)
            require(plainWithDelimiter.isNotEmpty()) { "Empty decrypted ECE record" }

            val delimiter = plainWithDelimiter.last().toInt() and 0xFF
            out.write(plainWithDelimiter, 0, plainWithDelimiter.size - 1)
            offset = end
            seq++
            if (delimiter == 0x02) break
        }
        return out.toByteArray()
    }

    private const val BASE64_URL_ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    fun base64UrlEncodeNoPad(data: ByteArray): String {
        if (data.isEmpty()) return ""
        val sb = StringBuilder(((data.size + 2) / 3) * 4)
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 0xFF
            val hasB1 = i + 1 < data.size
            val hasB2 = i + 2 < data.size
            val b1 = if (hasB1) data[i + 1].toInt() and 0xFF else 0
            val b2 = if (hasB2) data[i + 2].toInt() and 0xFF else 0

            sb.append(BASE64_URL_ALPHABET[b0 ushr 2])
            sb.append(BASE64_URL_ALPHABET[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            if (hasB1) {
                sb.append(BASE64_URL_ALPHABET[((b1 and 0x0F) shl 2) or (b2 ushr 6)])
            }
            if (hasB2) {
                sb.append(BASE64_URL_ALPHABET[b2 and 0x3F])
            }
            i += 3
        }
        return sb.toString()
    }

    fun base64UrlDecode(input: String): ByteArray {
        val cleaned = input.trimEnd('=')
        if (cleaned.isEmpty()) return ByteArray(0)
        val reverse = IntArray(128) { -1 }
        BASE64_URL_ALPHABET.forEachIndexed { idx, ch -> reverse[ch.code] = idx }

        val out = ByteArrayOutputStream((cleaned.length * 3) / 4)
        var buffer = 0
        var bits = 0
        for (ch in cleaned) {
            val code = ch.code
            val val6 = if (code < 128) reverse[code] else -1
            require(val6 >= 0) { "Invalid base64url char: $ch" }
            buffer = (buffer shl 6) or val6
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.write((buffer ushr bits) and 0xFF)
            }
        }
        return out.toByteArray()
    }
}
