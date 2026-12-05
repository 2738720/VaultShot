package com.vaultshot.app.domain.redaction

import android.graphics.Rect
import com.google.mlkit.vision.text.Text
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

enum class SensitiveType(val label: String) {
    EMAIL("Email"),
    PHONE("Phone"),
    CARD_OR_ACCOUNT("Card / Account"),
    PRICE("Price"),
    ADDRESS("Address"),
    PASSWORD_OR_OTP("Password / OTP"),
    MANUAL("Manual")
}

data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)

    fun contains(nx: Float, ny: Float, tolerance: Float = 0.015f): Boolean {
        return nx >= (left - tolerance) &&
            nx <= (right + tolerance) &&
            ny >= (top - tolerance) &&
            ny <= (bottom + tolerance)
    }
}

data class RedactionBox(
    val id: String = UUID.randomUUID().toString(),
    val rect: NormalizedRect,
    val type: SensitiveType,
    val matchedText: String = "",
    val isEnabled: Boolean = true,
    val isManual: Boolean = false
)

object SensitiveRedactionDetector {

    private val EMAIL_REGEX = Regex(
        """[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"""
    )

    private val PHONE_REGEX = Regex(
        """(?<!\d)(?:\+?\d{1,3}[\s.-]?)?(?:\(\d{3}\)|\d{3})[\s.-]?\d{3}[\s.-]?\d{4}(?!\d)"""
    )

    private val CREDIT_CARD_REGEX = Regex(
        """(?<!\d)(?:\d{4}[\s-]?){3}\d{3,4}(?!\d)"""
    )

    private val MASKED_CARD_REGEX = Regex(
        """(?:[*•xX]{4}[\s-]?){1,3}\d{4}\b"""
    )

    private val SSN_REGEX = Regex(
        """(?<!\d)\d{3}-\d{2}-\d{4}(?!\d)"""
    )

    private val ACCOUNT_LABEL_REGEX = Regex(
        """(?i)(?:account|acct|routing|iban|card\s*(?:no|num|number)?|cvv|cvc|ssn)[\s:#-]*([A-Za-z0-9*•-]{3,24})"""
    )

    private val PRICE_REGEX = Regex(
        """(?:[$€£¥]\s?\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\b\d{1,3}(?:,\d{3})*\.\d{2}\s?(?:USD|EUR|GBP|CAD|AUD)\b)"""
    )

    private val STREET_ADDRESS_REGEX = Regex(
        """(?i)\b\d{1,6}\s+(?:[NSEW]\.?\s+)?[A-Za-z0-9.'-]+\s+(?:[A-Za-z0-9.'-]+\s+){0,3}(?:St|Street|Ave|Avenue|Rd|Road|Blvd|Boulevard|Dr|Drive|Ln|Lane|Way|Ct|Court|Pl|Place|Pkwy|Parkway|Cir|Circle|Ter|Terrace|Hwy|Highway)\b(?:\.?(?:\s+(?:Apt|Suite|Ste|Unit|#)\s*[A-Za-z0-9-]+)?)?"""
    )

    private val CITY_STATE_ZIP_REGEX = Regex(
        """\b[A-Z][a-z]+(?:\s+[A-Z][a-z]+)?,\s*[A-Z]{2}\s+\d{5}(?:-\d{4})?\b"""
    )

    private val PASSWORD_INLINE_REGEX = Regex(
        """(?i)(?:wi-?fi\s+password|password|passcode|passphrase|wpa\d?|psk|pin\s*code|secret\s*key|access\s*code)[\s:=-]+(\S{3,})"""
    )

    private val OTP_INLINE_REGEX = Regex(
        """(?i)(?:otp|verification\s*code|security\s*code|one[- ]time\s*(?:code|passcode|password)|2fa|auth(?:entication)?\s*code|login\s*code|confirm(?:ation)?\s*code)[\s:#=-]*([A-Za-z0-9]{4,8}|\d{3}[\s-]\d{3})"""
    )

    private val PASSWORD_OR_OTP_LABEL_ONLY = Regex(
        """(?i)^(?:wi-?fi\s+password|password|passcode|passphrase|pin\s*code|otp|verification\s*code|security\s*code|one[- ]time\s*code|2fa\s*code)[\s:=-]*$"""
    )

    private val STANDALONE_OTP_VALUE = Regex(
        """^(?:\d{4,8}|\d{3}[\s-]\d{3}|[A-Za-z0-9!@#$%^&*._-]{6,32})$"""
    )

    fun detect(
        visionText: Text,
        imageWidth: Int,
        imageHeight: Int
    ): List<RedactionBox> {
        if (imageWidth <= 0 || imageHeight <= 0) return emptyList()

        val candidates = mutableListOf<RedactionBox>()
        val allLines = visionText.textBlocks.flatMap { it.lines }

        allLines.forEachIndexed { lineIndex, line ->
            val lineText = line.text.trim()
            if (lineText.isEmpty()) return@forEachIndexed

            collectPatternMatches(line, EMAIL_REGEX, SensitiveType.EMAIL, imageWidth, imageHeight, candidates)
            collectPatternMatches(line, PHONE_REGEX, SensitiveType.PHONE, imageWidth, imageHeight, candidates)
            collectPatternMatches(line, CREDIT_CARD_REGEX, SensitiveType.CARD_OR_ACCOUNT, imageWidth, imageHeight, candidates)
            collectPatternMatches(line, MASKED_CARD_REGEX, SensitiveType.CARD_OR_ACCOUNT, imageWidth, imageHeight, candidates)
            collectPatternMatches(line, SSN_REGEX, SensitiveType.CARD_OR_ACCOUNT, imageWidth, imageHeight, candidates)
            collectGroupMatches(line, ACCOUNT_LABEL_REGEX, 1, SensitiveType.CARD_OR_ACCOUNT, imageWidth, imageHeight, candidates)
            collectPatternMatches(line, PRICE_REGEX, SensitiveType.PRICE, imageWidth, imageHeight, candidates)
            collectPatternMatches(line, STREET_ADDRESS_REGEX, SensitiveType.ADDRESS, imageWidth, imageHeight, candidates)
            collectPatternMatches(line, CITY_STATE_ZIP_REGEX, SensitiveType.ADDRESS, imageWidth, imageHeight, candidates)
            collectGroupMatches(line, PASSWORD_INLINE_REGEX, 1, SensitiveType.PASSWORD_OR_OTP, imageWidth, imageHeight, candidates)
            collectGroupMatches(line, OTP_INLINE_REGEX, 1, SensitiveType.PASSWORD_OR_OTP, imageWidth, imageHeight, candidates)

            // Handle label-on-one-line, secret-value-on-next-line layouts (e.g. Wi-Fi cards or 2FA SMS)
            if (PASSWORD_OR_OTP_LABEL_ONLY.matches(lineText) && lineIndex + 1 < allLines.size) {
                val nextLine = allLines[lineIndex + 1]
                val nextText = nextLine.text.trim()
                val nextBox = nextLine.boundingBox
                if (nextBox != null && STANDALONE_OTP_VALUE.matches(nextText)) {
                    candidates.add(
                        RedactionBox(
                            rect = toNormalizedRect(nextBox, imageWidth, imageHeight),
                            type = SensitiveType.PASSWORD_OR_OTP,
                            matchedText = nextText
                        )
                    )
                }
            }
        }

        return deduplicate(candidates)
    }

    private fun collectPatternMatches(
        line: Text.Line,
        regex: Regex,
        type: SensitiveType,
        imageWidth: Int,
        imageHeight: Int,
        out: MutableList<RedactionBox>
    ) {
        val text = line.text
        regex.findAll(text).forEach { match ->
            val rect = resolveMatchRect(line, match.range.first, match.range.last + 1)
                ?: return@forEach
            out.add(
                RedactionBox(
                    rect = toNormalizedRect(rect, imageWidth, imageHeight),
                    type = type,
                    matchedText = match.value.trim()
                )
            )
        }
    }

    private fun collectGroupMatches(
        line: Text.Line,
        regex: Regex,
        groupIndex: Int,
        type: SensitiveType,
        imageWidth: Int,
        imageHeight: Int,
        out: MutableList<RedactionBox>
    ) {
        val text = line.text
        regex.findAll(text).forEach { match ->
            val group = match.groups[groupIndex] ?: return@forEach
            val rect = resolveMatchRect(line, group.range.first, group.range.last + 1)
                ?: return@forEach
            out.add(
                RedactionBox(
                    rect = toNormalizedRect(rect, imageWidth, imageHeight),
                    type = type,
                    matchedText = group.value.trim()
                )
            )
        }
    }

    private fun resolveMatchRect(
        line: Text.Line,
        startChar: Int,
        endCharExclusive: Int
    ): Rect? {
        val lineText = line.text
        val elements = line.elements
        if (elements.isEmpty()) return line.boundingBox

        var cursor = 0
        var unionRect: Rect? = null

        for (element in elements) {
            val token = element.text
            val idx = lineText.indexOf(token, startIndex = cursor)
            if (idx < 0) continue
            val tokenEnd = idx + token.length
            cursor = tokenEnd

            val overlaps = idx < endCharExclusive && tokenEnd > startChar
            if (overlaps) {
                val box = element.boundingBox ?: continue
                unionRect = if (unionRect == null) {
                    Rect(box)
                } else {
                    Rect(
                        min(unionRect.left, box.left),
                        min(unionRect.top, box.top),
                        max(unionRect.right, box.right),
                        max(unionRect.bottom, box.bottom)
                    )
                }
            }
        }

        if (unionRect != null) return unionRect

        val lineBox = line.boundingBox ?: return null
        val len = lineText.length.coerceAtLeast(1)
        val fracStart = (startChar.toFloat() / len).coerceIn(0f, 1f)
        val fracEnd = (endCharExclusive.toFloat() / len).coerceIn(fracStart, 1f)
        val left = lineBox.left + (lineBox.width() * fracStart).toInt()
        val right = lineBox.left + (lineBox.width() * fracEnd).toInt()
        return Rect(left, lineBox.top, max(right, left + 8), lineBox.bottom)
    }

    private fun toNormalizedRect(
        rect: Rect,
        imageWidth: Int,
        imageHeight: Int
    ): NormalizedRect {
        val padX = max(4, (rect.height() * 0.14f).toInt())
        val padY = max(3, (rect.height() * 0.12f).toInt())
        val left = ((rect.left - padX).toFloat() / imageWidth).coerceIn(0f, 1f)
        val top = ((rect.top - padY).toFloat() / imageHeight).coerceIn(0f, 1f)
        val right = ((rect.right + padX).toFloat() / imageWidth).coerceIn(left, 1f)
        val bottom = ((rect.bottom + padY).toFloat() / imageHeight).coerceIn(top, 1f)
        return NormalizedRect(left, top, right, bottom)
    }

    private fun deduplicate(boxes: List<RedactionBox>): List<RedactionBox> {
        val accepted = mutableListOf<RedactionBox>()
        for (candidate in boxes) {
            val duplicate = accepted.any { existing ->
                intersectionOverUnion(existing.rect, candidate.rect) > 0.6f
            }
            if (!duplicate) {
                accepted.add(candidate)
            }
        }
        return accepted
    }

    private fun intersectionOverUnion(a: NormalizedRect, b: NormalizedRect): Float {
        val interLeft = max(a.left, b.left)
        val interTop = max(a.top, b.top)
        val interRight = min(a.right, b.right)
        val interBottom = min(a.bottom, b.bottom)
        val interW = (interRight - interLeft).coerceAtLeast(0f)
        val interH = (interBottom - interTop).coerceAtLeast(0f)
        val interArea = interW * interH
        if (interArea <= 0f) return 0f
        val unionArea = (a.width * a.height) + (b.width * b.height) - interArea
        return if (unionArea > 0f) interArea / unionArea else 0f
    }
}
