package com.vaultshot.app.domain.backup

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import okhttp3.HttpUrl
import okhttp3.Request

/**
 * Lightweight AWS Signature Version 4 (HMAC-SHA256) request signer for S3-compatible object storage.
 */
object AwsSigV4Signer {

    val EMPTY_PAYLOAD_SHA256: String =
        "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

    private const val SERVICE = "s3"
    private const val ALGORITHM = "AWS4-HMAC-SHA256"

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(bytes).toHex()
    }

    fun signRequest(
        request: Request,
        accessKey: String,
        secretKey: String,
        region: String,
        payloadSha256Hex: String = EMPTY_PAYLOAD_SHA256,
        nowMillis: Long = System.currentTimeMillis()
    ): Request {
        val utc = TimeZone.getTimeZone("UTC")
        val amzDateFormat = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply { timeZone = utc }
        val dateStampFormat = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = utc }
        val nowDate = Date(nowMillis)
        val amzDate = amzDateFormat.format(nowDate)
        val dateStamp = dateStampFormat.format(nowDate)

        val url = request.url
        val hostHeader = buildHostHeader(url)
        val canonicalUri = buildCanonicalUri(url)
        val canonicalQuery = buildCanonicalQuery(url)

        val headersToSign = sortedMapOf<String, String>(String.CASE_INSENSITIVE_ORDER)
        headersToSign["host"] = hostHeader
        headersToSign["x-amz-content-sha256"] = payloadSha256Hex
        headersToSign["x-amz-date"] = amzDate

        val contentType = request.header("Content-Type") ?: request.body?.contentType()?.toString()
        if (!contentType.isNullOrBlank()) {
            headersToSign["content-type"] = contentType.trim()
        }

        val canonicalHeaders = buildString {
            headersToSign.forEach { (k, v) ->
                append(k.lowercase(Locale.US)).append(':').append(v.trim()).append('\n')
            }
        }
        val signedHeaders = headersToSign.keys.joinToString(";") { it.lowercase(Locale.US) }

        val canonicalRequest = buildString {
            append(request.method.uppercase(Locale.US)).append('\n')
            append(canonicalUri).append('\n')
            append(canonicalQuery).append('\n')
            append(canonicalHeaders).append('\n')
            append(signedHeaders).append('\n')
            append(payloadSha256Hex)
        }

        val credentialScope = "$dateStamp/$region/$SERVICE/aws4_request"
        val stringToSign = buildString {
            append(ALGORITHM).append('\n')
            append(amzDate).append('\n')
            append(credentialScope).append('\n')
            append(sha256Hex(canonicalRequest.toByteArray(Charsets.UTF_8)))
        }

        val signingKey = deriveSigningKey(secretKey, dateStamp, region, SERVICE)
        val signature = hmacSha256(signingKey, stringToSign.toByteArray(Charsets.UTF_8)).toHex()

        val authorization =
            "$ALGORITHM Credential=$accessKey/$credentialScope, SignedHeaders=$signedHeaders, Signature=$signature"

        val builder = request.newBuilder()
            .header("Host", hostHeader)
            .header("x-amz-date", amzDate)
            .header("x-amz-content-sha256", payloadSha256Hex)
            .header("Authorization", authorization)

        if (!contentType.isNullOrBlank() && request.header("Content-Type") == null) {
            builder.header("Content-Type", contentType)
        }
        return builder.build()
    }

    private fun buildHostHeader(url: HttpUrl): String {
        val defaultPort = if (url.isHttps) 443 else 80
        return if (url.port != defaultPort) "${url.host}:${url.port}" else url.host
    }

    private fun buildCanonicalUri(url: HttpUrl): String {
        val segments = url.pathSegments
        if (segments.isEmpty() || (segments.size == 1 && segments[0].isEmpty())) {
            return "/"
        }
        val joined = segments.joinToString("/") { segment -> uriEncode(segment, encodeSlash = true) }
        return "/$joined"
    }

    private fun buildCanonicalQuery(url: HttpUrl): String {
        val count = url.querySize
        if (count == 0) return ""
        val pairs = ArrayList<Pair<String, String>>(count)
        for (i in 0 until count) {
            val name = uriEncode(url.queryParameterName(i), encodeSlash = true)
            val value = uriEncode(url.queryParameterValue(i).orEmpty(), encodeSlash = true)
            pairs.add(name to value)
        }
        pairs.sortWith(compareBy<Pair<String, String>> { it.first }.thenBy { it.second })
        return pairs.joinToString("&") { (k, v) -> "$k=$v" }
    }

    private fun deriveSigningKey(
        secretKey: String,
        dateStamp: String,
        region: String,
        service: String
    ): ByteArray {
        val kSecret = ("AWS4$secretKey").toByteArray(Charsets.UTF_8)
        val kDate = hmacSha256(kSecret, dateStamp.toByteArray(Charsets.UTF_8))
        val kRegion = hmacSha256(kDate, region.toByteArray(Charsets.UTF_8))
        val kService = hmacSha256(kRegion, service.toByteArray(Charsets.UTF_8))
        return hmacSha256(kService, "aws4_request".toByteArray(Charsets.UTF_8))
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    internal fun uriEncode(input: String, encodeSlash: Boolean): String {
        if (input.isEmpty()) return ""
        val bytes = input.toByteArray(Charsets.UTF_8)
        val out = StringBuilder(bytes.size)
        for (byte in bytes) {
            val ch = byte.toInt() and 0xFF
            val isUnreserved = (ch in 'A'.code..'Z'.code) ||
                (ch in 'a'.code..'z'.code) ||
                (ch in '0'.code..'9'.code) ||
                ch == '_'.code || ch == '-'.code || ch == '~'.code || ch == '.'.code
            when {
                isUnreserved -> out.append(ch.toChar())
                ch == '/'.code && !encodeSlash -> out.append('/')
                else -> {
                    out.append('%')
                    out.append(HEX_DIGITS[(ch ushr 4) and 0x0F])
                    out.append(HEX_DIGITS[ch and 0x0F])
                }
            }
        }
        return out.toString()
    }

    private fun ByteArray.toHex(): String {
        val chars = CharArray(size * 2)
        for (i in indices) {
            val v = this[i].toInt() and 0xFF
            chars[i * 2] = HEX_LOWER[v ushr 4]
            chars[i * 2 + 1] = HEX_LOWER[v and 0x0F]
        }
        return String(chars)
    }

    private val HEX_DIGITS = "0123456789ABCDEF".toCharArray()
    private val HEX_LOWER = "0123456789abcdef".toCharArray()
}
