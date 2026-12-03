package com.example.domain.search

import com.example.data.local.ScreenshotEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object SemanticSearchRanker {

    private val stopWords = setOf(
        "a", "an", "the", "with", "for", "from", "of", "in", "on", "at", "to", "my",
        "me", "is", "are", "was", "find", "show", "where", "what", "when", "that", "this"
    )

    private val tokenSplitRegex = Regex("[^\\p{L}\\p{N}]+")

    private val synonymGroups: List<Set<String>> = listOf(
        setOf("wifi", "wi-fi", "internet", "network", "ssid", "router", "hotspot", "password", "passcode"),
        setOf("parking", "garage", "spot", "car", "level", "deck", "stall", "lot", "parked", "p1", "p2", "p3"),
        setOf("receipt", "receipts", "return", "returns", "refund", "store", "purchase", "bought", "invoice", "order"),
        setOf("ticket", "tickets", "concert", "show", "event", "venue", "seat", "theater", "music", "live"),
        setOf("recipe", "recipes", "cook", "cooking", "pasta", "spaghetti", "ingredients", "meal", "dinner", "food"),
        setOf("lemon", "citrus", "garlic", "parmesan", "basil"),
        setOf("tracking", "package", "parcel", "delivery", "shipment", "shipping", "courier", "ups", "fedex", "usps"),
        setOf("expiring", "expires", "expire", "deadline", "soon", "due", "coupon", "promo")
    )

    fun buildFtsQuery(rawQuery: String): String {
        val tokens = tokenize(rawQuery)
        if (tokens.isEmpty()) return ""
        return tokens.joinToString(" OR ") { "${it}*" }
    }

    fun buildFtsQueryFromTerms(expandedTerms: List<String>): String {
        val tokens = expandedTerms
            .flatMap { tokenize(it) }
            .distinct()
            .take(24)
        if (tokens.isEmpty()) return ""
        return tokens.joinToString(" OR ") { "${it}*" }
    }

    fun rank(
        rawQuery: String,
        ftsCandidates: List<ScreenshotEntity>,
        allActive: List<ScreenshotEntity>
    ): List<ScreenshotEntity> {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return allActive

        val tokens = tokenize(trimmed)
        if (tokens.isEmpty()) return allActive

        val ftsIds = ftsCandidates.map { it.id }.toSet()
        val expandedTokens = tokens.flatMap { expandSynonyms(it) }.toSet()
        val lowerQuery = trimmed.lowercase(Locale.US)

        return allActive
            .map { entity ->
                val score = scoreEntity(entity, lowerQuery, tokens, expandedTokens, ftsIds.contains(entity.id))
                entity to score
            }
            .filter { (_, score) -> score > 0 }
            .sortedWith(
                compareByDescending<Pair<ScreenshotEntity, Int>> { it.second }
                    .thenByDescending { it.first.capturedAtMillis }
            )
            .map { it.first }
    }

    fun mergeExpandedResults(
        directMatches: List<ScreenshotEntity>,
        expandedTerms: List<String>,
        ftsCandidates: List<ScreenshotEntity>,
        allActive: List<ScreenshotEntity>
    ): List<ScreenshotEntity> {
        val expandedOnly = rankExpandedOnly(
            expandedTerms = expandedTerms,
            directMatches = directMatches,
            ftsCandidates = ftsCandidates,
            allActive = allActive
        )
        return directMatches + expandedOnly
    }

    fun rankExpandedOnly(
        expandedTerms: List<String>,
        directMatches: List<ScreenshotEntity>,
        ftsCandidates: List<ScreenshotEntity>,
        allActive: List<ScreenshotEntity>
    ): List<ScreenshotEntity> {
        val normalizedTerms = expandedTerms
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.isNotEmpty() }
            .distinct()
        if (normalizedTerms.isEmpty()) return emptyList()

        val directIds = directMatches.mapTo(HashSet()) { it.id }
        val ftsIds = ftsCandidates.mapTo(HashSet()) { it.id }
        val parsedTerms = normalizedTerms.map { term -> term to tokenize(term) }

        return allActive
            .asSequence()
            .filter { it.id !in directIds }
            .mapNotNull { entity ->
                val scored = scoreExpandedCandidate(
                    entity = entity,
                    parsedTerms = parsedTerms,
                    matchedByFts = entity.id in ftsIds
                )
                if (scored.keywordHits > 0) Triple(entity, scored.keywordHits, scored.tieBreakScore) else null
            }
            .sortedWith(
                compareByDescending<Triple<ScreenshotEntity, Int, Int>> { it.second }
                    .thenByDescending { it.third }
                    .thenByDescending { it.first.capturedAtMillis }
            )
            .map { it.first }
            .toList()
    }

    private data class ExpandedHitScore(
        val keywordHits: Int,
        val tieBreakScore: Int
    )

    private fun scoreExpandedCandidate(
        entity: ScreenshotEntity,
        parsedTerms: List<Pair<String, List<String>>>,
        matchedByFts: Boolean
    ): ExpandedHitScore {
        val ocr = entity.ocrText.lowercase(Locale.US)
        val summary = entity.aiSummary.lowercase(Locale.US)
        val category = "${entity.displayCategoryLabel} ${entity.categoryEnum.displayName}".lowercase(Locale.US)
        val note = entity.userNote.orEmpty().lowercase(Locale.US)
        val tags = entity.tags.lowercase(Locale.US)
        val keywordTerms = entity.searchKeywords
            .split(',', ';', '\n')
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.isNotEmpty() }
        val keywordWords = keywordTerms.flatMap { term ->
            term.split(tokenSplitRegex).filter { it.isNotEmpty() }
        }
        val name = entity.displayName.lowercase(Locale.US)

        var hits = 0
        var tieBreak = if (matchedByFts) 15 else 0

        for ((term, termTokens) in parsedTerms) {
            var termScore = 0
            if (containsWholePhrase(ocr, term)) termScore += 45
            if (containsWholePhrase(note, term)) termScore += 35
            if (containsWholePhrase(summary, term)) termScore += 30
            if (containsWholePhrase(tags, term)) termScore += 28
            if (containsWholePhrase(category, term)) termScore += 22
            if (keywordTerms.any { it == term || containsWholePhrase(it, term) || it.startsWith(term) }) {
                termScore += 20
            }
            if (containsWholePhrase(name, term)) termScore += 12

            if (termScore == 0 && termTokens.isNotEmpty()) {
                val allTokensMatch = termTokens.all { tok ->
                    containsWordOrPrefix(ocr, tok) ||
                        containsWordOrPrefix(note, tok) ||
                        containsWordOrPrefix(summary, tok) ||
                        containsWordOrPrefix(tags, tok) ||
                        containsWordOrPrefix(category, tok) ||
                        matchesKeywordToken(keywordTerms, keywordWords, tok) ||
                        containsWordOrPrefix(name, tok)
                }
                if (allTokensMatch) {
                    if (termTokens.any { containsWordOrPrefix(ocr, it) }) termScore += 26
                    if (termTokens.any { containsWordOrPrefix(note, it) }) termScore += 22
                    if (termTokens.any { containsWordOrPrefix(summary, it) }) termScore += 18
                    if (termTokens.any { containsWordOrPrefix(tags, it) }) termScore += 16
                    if (termTokens.any { containsWordOrPrefix(category, it) }) termScore += 14
                    if (termTokens.any { matchesKeywordToken(keywordTerms, keywordWords, it) }) termScore += 12
                    if (termScore == 0) termScore = 10
                }
            }

            if (termScore > 0) {
                hits++
                tieBreak += termScore
            }
        }

        return ExpandedHitScore(keywordHits = hits, tieBreakScore = tieBreak)
    }

    private fun containsWordOrPrefix(text: String, token: String): Boolean {
        if (text.isEmpty() || token.isEmpty()) return false
        var startIndex = text.indexOf(token)
        while (startIndex >= 0) {
            val beforeOk = startIndex == 0 || !text[startIndex - 1].isLetterOrDigit()
            if (beforeOk) return true
            startIndex = text.indexOf(token, startIndex + 1)
        }
        return false
    }

    private fun scoreEntity(
        entity: ScreenshotEntity,
        lowerQuery: String,
        tokens: List<String>,
        expandedTokens: Set<String>,
        matchedByFts: Boolean
    ): Int {
        var score = if (matchedByFts) 20 else 0

        val ocr = entity.ocrText.lowercase(Locale.US)
        val summary = entity.aiSummary.lowercase(Locale.US)
        val category = "${entity.displayCategoryLabel} ${entity.categoryEnum.displayName}".lowercase(Locale.US)
        val note = entity.userNote.orEmpty().lowercase(Locale.US)
        val tags = entity.tags.lowercase(Locale.US)
        val keywordTerms = entity.searchKeywords
            .split(',', ';', '\n')
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.isNotEmpty() }
        val keywordWords = keywordTerms.flatMap { term ->
            term.split(tokenSplitRegex).filter { it.isNotEmpty() }
        }
        val name = entity.displayName.lowercase(Locale.US)
        val dateText = entity.expirationDateMillis?.let {
            SimpleDateFormat("MMMM MMM dd yyyy", Locale.US).format(Date(it)).lowercase(Locale.US)
        }.orEmpty()
        val expLabel = entity.expirationLabel.orEmpty().lowercase(Locale.US)

        // Exact OCR / phrase matches rank highest
        if (ocr.contains(lowerQuery)) {
            score += 180
            if (containsWholePhrase(ocr, lowerQuery)) {
                score += 40
            }
        }
        if (note.contains(lowerQuery)) {
            score += 130
            if (containsWholePhrase(note, lowerQuery)) {
                score += 20
            }
        }
        if (summary.contains(lowerQuery)) {
            score += 115
            if (containsWholePhrase(summary, lowerQuery)) {
                score += 15
            }
        }
        if (tags.contains(lowerQuery)) {
            score += 100
        }
        if (category.contains(lowerQuery)) {
            score += 90
        }
        if (keywordTerms.any { it == lowerQuery || containsWholePhrase(it, lowerQuery) || it.startsWith(lowerQuery) }) {
            score += 75
        }
        if (name.contains(lowerQuery)) {
            score += 50
        }

        var directTokenHits = 0
        var ocrTokenHits = 0
        for (token in tokens) {
            var hit = false
            if (ocr.contains(token)) {
                score += if (containsWholePhrase(ocr, token)) 36 else 30
                hit = true
                ocrTokenHits++
            }
            if (note.contains(token)) { score += 28; hit = true }
            if (summary.contains(token)) { score += 24; hit = true }
            if (tags.contains(token)) { score += 22; hit = true }
            if (category.contains(token)) { score += 18; hit = true }
            if (matchesKeywordToken(keywordTerms, keywordWords, token)) { score += 14; hit = true }
            if (name.contains(token)) { score += 10; hit = true }
            if (dateText.contains(token) || expLabel.contains(token)) { score += 12; hit = true }
            if (hit) directTokenHits++
        }

        if (tokens.size > 1) {
            if (ocrTokenHits == tokens.size) {
                score += 70
            }
            if (directTokenHits == tokens.size) {
                score += 45
            }
        }

        for (syn in expandedTokens) {
            if (syn !in tokens) {
                if (ocr.contains(syn)) score += 8
                if (note.contains(syn)) score += 8
                if (tags.contains(syn)) score += 7
                if (summary.contains(syn)) score += 6
                if (category.contains(syn)) score += 5
                if (matchesKeywordToken(keywordTerms, keywordWords, syn)) score += 5
            }
        }

        return score
    }

    private fun matchesKeywordToken(
        keywordTerms: List<String>,
        keywordWords: List<String>,
        token: String
    ): Boolean {
        if (keywordTerms.isEmpty()) return false
        return keywordTerms.any { it == token || it.startsWith(token) } ||
            keywordWords.any { it == token || it.startsWith(token) }
    }

    private fun containsWholePhrase(text: String, phrase: String): Boolean {
        if (text.isEmpty() || phrase.isEmpty()) return false
        var startIndex = text.indexOf(phrase)
        while (startIndex >= 0) {
            val endIndex = startIndex + phrase.length
            val beforeOk = startIndex == 0 || !text[startIndex - 1].isLetterOrDigit()
            val afterOk = endIndex == text.length || !text[endIndex].isLetterOrDigit()
            if (beforeOk && afterOk) return true
            startIndex = text.indexOf(phrase, startIndex + 1)
        }
        return false
    }

    private fun tokenize(query: String): List<String> {
        val rawTokens = query
            .lowercase(Locale.US)
            .split(tokenSplitRegex)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        val filtered = rawTokens.filter { it.length >= 2 && it !in stopWords }
        return if (filtered.isNotEmpty()) {
            filtered
        } else {
            rawTokens.filter { it.length >= 2 }.ifEmpty { rawTokens }
        }
    }

    private fun expandSynonyms(token: String): Set<String> {
        val result = mutableSetOf(token)
        if (token.endsWith("s") && token.length > 3) {
            result.add(token.dropLast(1))
        }
        synonymGroups.forEach { group ->
            if (group.any { it == token || it.startsWith(token) || token.startsWith(it) }) {
                result.addAll(group)
            }
        }
        return result
    }
}
