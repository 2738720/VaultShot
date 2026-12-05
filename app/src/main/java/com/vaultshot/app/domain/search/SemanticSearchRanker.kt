package com.vaultshot.app.domain.search

import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.local.VideoMomentEntity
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
            .take(18)
        if (tokens.isEmpty()) return ""
        return tokens.joinToString(" OR ") { "${it}*" }
    }

    fun rank(
        rawQuery: String,
        ftsCandidates: List<ScreenshotEntity>,
        allActive: List<ScreenshotEntity>,
        momentsByMediaId: Map<Long, List<VideoMomentEntity>> = emptyMap()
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
                val moments = momentsByMediaId[entity.id].orEmpty()
                val score = scoreEntity(
                    entity = entity,
                    moments = moments,
                    lowerQuery = lowerQuery,
                    tokens = tokens,
                    expandedTokens = expandedTokens,
                    matchedByFts = ftsIds.contains(entity.id)
                )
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
        allActive: List<ScreenshotEntity>,
        momentsByMediaId: Map<Long, List<VideoMomentEntity>> = emptyMap()
    ): List<ScreenshotEntity> {
        val expandedOnly = rankExpandedOnly(
            expandedTerms = expandedTerms,
            directMatches = directMatches,
            ftsCandidates = ftsCandidates,
            allActive = allActive,
            momentsByMediaId = momentsByMediaId
        )
        return directMatches + expandedOnly
    }

    fun rankExpandedOnly(
        expandedTerms: List<String>,
        directMatches: List<ScreenshotEntity>,
        ftsCandidates: List<ScreenshotEntity>,
        allActive: List<ScreenshotEntity>,
        momentsByMediaId: Map<Long, List<VideoMomentEntity>> = emptyMap()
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
                    moments = momentsByMediaId[entity.id].orEmpty(),
                    parsedTerms = parsedTerms,
                    matchedByFts = entity.id in ftsIds
                )
                if (scored.meetsThreshold) {
                    Triple(entity, scored.keywordHits, scored.tieBreakScore)
                } else {
                    null
                }
            }
            .sortedWith(
                compareByDescending<Triple<ScreenshotEntity, Int, Int>> { it.second }
                    .thenByDescending { it.third }
                    .thenByDescending { it.first.capturedAtMillis }
            )
            .map { it.first }
            .toList()
    }

    /**
     * Returns the timestamp (in milliseconds) of the best-matching [VideoMomentEntity] inside a video
     * for [query] (and optional AI [expandedTerms]), or null if no moment matches.
     */
    fun findBestMatchingMomentTimestamp(
        moments: List<VideoMomentEntity>,
        query: String,
        expandedTerms: List<String> = emptyList()
    ): Long? {
        if (moments.isEmpty()) return null
        val trimmed = query.trim()
        val lowerQuery = trimmed.lowercase(Locale.US)
        val tokens = if (trimmed.isNotEmpty()) tokenize(trimmed) else emptyList()
        val expandedTokens = tokens.flatMap { expandSynonyms(it) }.toSet()
        val parsedExpandedTerms = expandedTerms
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.isNotEmpty() }
            .distinct()
            .map { term -> term to tokenize(term) }

        if (tokens.isEmpty() && parsedExpandedTerms.isEmpty()) return null

        var bestMoment: VideoMomentEntity? = null
        var bestScore = 0

        for (moment in moments) {
            val score = scoreSingleMoment(
                moment = moment,
                lowerQuery = lowerQuery,
                tokens = tokens,
                synonymTokens = expandedTokens,
                parsedExpandedTerms = parsedExpandedTerms
            )
            if (score > bestScore || (score == bestScore && score > 0 && bestMoment != null && moment.timestampMs < bestMoment.timestampMs)) {
                bestScore = score
                bestMoment = moment
            }
        }
        return bestMoment?.timestampMs
    }

    private fun scoreSingleMoment(
        moment: VideoMomentEntity,
        lowerQuery: String,
        tokens: List<String>,
        synonymTokens: Set<String>,
        parsedExpandedTerms: List<Pair<String, List<String>>>
    ): Int {
        val mOcr = moment.ocrText.lowercase(Locale.US)
        val mSummary = moment.summary.lowercase(Locale.US)
        val mKeywordTerms = moment.keywords
            .split(',', ';', '\n')
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.isNotEmpty() }
        val mKeywordWords = mKeywordTerms
            .flatMapTo(HashSet()) { term -> term.split(tokenSplitRegex).filter { it.isNotEmpty() } }
        val mOcrWords = extractWordSet(mOcr)
        val mSummaryWords = extractWordSet(mSummary)

        var score = 0
        if (lowerQuery.isNotEmpty()) {
            if (containsWholePhrase(mOcr, lowerQuery)) score += 220
            if (containsWholePhrase(mSummary, lowerQuery)) score += 140
            if (mKeywordTerms.any { it == lowerQuery || containsWholePhrase(it, lowerQuery) }) score += 90
        }

        var directTokenHits = 0
        var ocrTokenHits = 0
        for (token in tokens) {
            var hit = false
            if (matchesWholeWord(mOcrWords, token) || containsWholePhrase(mOcr, token)) {
                score += 42
                hit = true
                ocrTokenHits++
            }
            if (matchesWholeWord(mSummaryWords, token) || containsWholePhrase(mSummary, token)) {
                score += 28
                hit = true
            }
            if (matchesWholeWord(mKeywordWords, token) || mKeywordTerms.any { it == token || containsWholePhrase(it, token) }) {
                score += 18
                hit = true
            }
            if (hit) directTokenHits++
        }

        if (tokens.size > 1) {
            if (ocrTokenHits == tokens.size) score += 70
            if (directTokenHits == tokens.size) score += 45
        }

        for (syn in synonymTokens) {
            if (syn !in tokens) {
                if (matchesWholeWord(mOcrWords, syn) || containsWholePhrase(mOcr, syn)) score += 10
                if (matchesWholeWord(mSummaryWords, syn) || containsWholePhrase(mSummary, syn)) score += 8
                if (matchesWholeWord(mKeywordWords, syn) || mKeywordTerms.any { it == syn || containsWholePhrase(it, syn) }) score += 6
            }
        }

        for ((term, termTokens) in parsedExpandedTerms) {
            if (containsWholePhrase(mOcr, term)) score += 18
            if (containsWholePhrase(mSummary, term)) score += 14
            if (mKeywordTerms.any { it == term || containsWholePhrase(it, term) }) score += 10
            if (termTokens.isNotEmpty() && termTokens.all { tok ->
                    matchesWholeWord(mOcrWords, tok) ||
                        matchesWholeWord(mSummaryWords, tok) ||
                        matchesWholeWord(mKeywordWords, tok)
                }
            ) {
                if (termTokens.any { matchesWholeWord(mOcrWords, it) }) score += 8
                if (termTokens.any { matchesWholeWord(mSummaryWords, it) }) score += 6
                if (termTokens.any { matchesWholeWord(mKeywordWords, it) }) score += 4
            }
        }

        return score
    }

    private data class ExpandedHitScore(
        val keywordHits: Int,
        val tieBreakScore: Int,
        val meetsThreshold: Boolean
    )

    private fun scoreExpandedCandidate(
        entity: ScreenshotEntity,
        moments: List<VideoMomentEntity>,
        parsedTerms: List<Pair<String, List<String>>>,
        matchedByFts: Boolean
    ): ExpandedHitScore {
        val momentOcrJoined = moments.joinToString("\n") { it.ocrText }
        val momentSummaryJoined = moments.joinToString(" ") { it.summary }
        val momentKeywordsJoined = moments.joinToString(", ") { it.keywords }

        val ocr = "${entity.ocrText}\n$momentOcrJoined".lowercase(Locale.US)
        val summary = "${entity.aiSummary} $momentSummaryJoined".lowercase(Locale.US)
        val category = "${entity.displayCategoryLabel} ${entity.categoryEnum.displayName}".lowercase(Locale.US)
        val note = entity.userNote.orEmpty().lowercase(Locale.US)
        val tags = entity.tags.lowercase(Locale.US)
        val keywordTerms = "${entity.searchKeywords},$momentKeywordsJoined"
            .split(',', ';', '\n')
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.isNotEmpty() }
        val keywordWords = keywordTerms
            .flatMapTo(HashSet()) { term -> term.split(tokenSplitRegex).filter { it.isNotEmpty() } }
        val name = entity.displayName.lowercase(Locale.US)

        val ocrWords = extractWordSet(ocr)
        val summaryWords = extractWordSet(summary)
        val tagsWords = extractWordSet(tags)
        val noteWords = extractWordSet(note)
        val categoryWords = extractWordSet(category)
        val nameWords = extractWordSet(name)

        var hits = 0
        var matchedPrimaryField = false
        var tieBreak = 0

        for ((term, termTokens) in parsedTerms) {
            var termScore = 0
            var termMatchedPrimary = false

            if (containsWholePhrase(ocr, term)) {
                termScore += 45
                termMatchedPrimary = true
            }
            if (containsWholePhrase(note, term)) termScore += 35
            if (containsWholePhrase(summary, term)) {
                termScore += 30
                termMatchedPrimary = true
            }
            if (containsWholePhrase(tags, term)) {
                termScore += 28
                termMatchedPrimary = true
            }
            if (containsWholePhrase(category, term)) termScore += 22
            if (keywordTerms.any { it == term || containsWholePhrase(it, term) }) {
                termScore += 20
            }
            if (containsWholePhrase(name, term)) termScore += 12

            if (termScore == 0 && termTokens.isNotEmpty()) {
                val allTokensMatch = termTokens.all { tok ->
                    matchesWholeWord(ocrWords, tok) ||
                        matchesWholeWord(noteWords, tok) ||
                        matchesWholeWord(summaryWords, tok) ||
                        matchesWholeWord(tagsWords, tok) ||
                        matchesWholeWord(categoryWords, tok) ||
                        matchesWholeWord(keywordWords, tok) ||
                        matchesWholeWord(nameWords, tok)
                }
                if (allTokensMatch) {
                    if (termTokens.any { matchesWholeWord(ocrWords, it) }) {
                        termScore += 26
                        termMatchedPrimary = true
                    }
                    if (termTokens.any { matchesWholeWord(noteWords, it) }) termScore += 22
                    if (termTokens.any { matchesWholeWord(summaryWords, it) }) {
                        termScore += 18
                        termMatchedPrimary = true
                    }
                    if (termTokens.any { matchesWholeWord(tagsWords, it) }) {
                        termScore += 16
                        termMatchedPrimary = true
                    }
                    if (termTokens.any { matchesWholeWord(categoryWords, it) }) termScore += 14
                    if (termTokens.any { matchesWholeWord(keywordWords, it) }) termScore += 12
                    if (termScore == 0) termScore = 10
                }
            }

            if (termScore > 0) {
                hits++
                if (termMatchedPrimary) {
                    matchedPrimaryField = true
                }
                tieBreak += termScore
            }
        }

        // Minimum relevance threshold for expanded-only matches:
        // must match at least 2 distinct expanded terms, OR match inside summary/extractedText/tags
        // (never just a single hidden searchKeywords hit).
        val meetsThreshold = hits >= 2 || (hits >= 1 && matchedPrimaryField)
        if (meetsThreshold && matchedByFts) {
            tieBreak += 15
        }

        return ExpandedHitScore(
            keywordHits = hits,
            tieBreakScore = tieBreak,
            meetsThreshold = meetsThreshold
        )
    }

    private fun scoreEntity(
        entity: ScreenshotEntity,
        moments: List<VideoMomentEntity>,
        lowerQuery: String,
        tokens: List<String>,
        expandedTokens: Set<String>,
        matchedByFts: Boolean
    ): Int {
        var score = 0

        val momentOcrJoined = moments.joinToString("\n") { it.ocrText }
        val momentSummaryJoined = moments.joinToString(" ") { it.summary }
        val momentKeywordsJoined = moments.joinToString(", ") { it.keywords }

        val ocr = "${entity.ocrText}\n$momentOcrJoined".lowercase(Locale.US)
        val summary = "${entity.aiSummary} $momentSummaryJoined".lowercase(Locale.US)
        val category = "${entity.displayCategoryLabel} ${entity.categoryEnum.displayName}".lowercase(Locale.US)
        val note = entity.userNote.orEmpty().lowercase(Locale.US)
        val tags = entity.tags.lowercase(Locale.US)
        val keywordTerms = "${entity.searchKeywords},$momentKeywordsJoined"
            .split(',', ';', '\n')
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.isNotEmpty() }
        val keywordWords = keywordTerms
            .flatMapTo(HashSet()) { term -> term.split(tokenSplitRegex).filter { it.isNotEmpty() } }
        val name = entity.displayName.lowercase(Locale.US)
        val dateText = entity.expirationDateMillis?.let {
            SimpleDateFormat("MMMM MMM dd yyyy", Locale.US).format(Date(it)).lowercase(Locale.US)
        }.orEmpty()
        val expLabel = entity.expirationLabel.orEmpty().lowercase(Locale.US)

        val ocrWords = extractWordSet(ocr)
        val noteWords = extractWordSet(note)
        val summaryWords = extractWordSet(summary)
        val tagsWords = extractWordSet(tags)
        val categoryWords = extractWordSet(category)
        val nameWords = extractWordSet(name)
        val dateWords = extractWordSet("$dateText $expLabel")

        // Exact OCR / whole-phrase matches rank highest (strictly whole-word boundaries)
        if (containsWholePhrase(ocr, lowerQuery)) {
            score += 220
        }
        if (containsWholePhrase(note, lowerQuery)) {
            score += 150
        }
        if (containsWholePhrase(summary, lowerQuery)) {
            score += 130
        }
        if (containsWholePhrase(tags, lowerQuery)) {
            score += 100
        }
        if (containsWholePhrase(category, lowerQuery)) {
            score += 90
        }
        if (keywordTerms.any { it == lowerQuery || containsWholePhrase(it, lowerQuery) }) {
            score += 75
        }
        if (containsWholePhrase(name, lowerQuery)) {
            score += 50
        }

        var directTokenHits = 0
        var ocrTokenHits = 0
        for (token in tokens) {
            var hit = false
            if (matchesWholeWord(ocrWords, token) || containsWholePhrase(ocr, token)) {
                score += 36
                hit = true
                ocrTokenHits++
            }
            if (matchesWholeWord(noteWords, token) || containsWholePhrase(note, token)) {
                score += 28
                hit = true
            }
            if (matchesWholeWord(summaryWords, token) || containsWholePhrase(summary, token)) {
                score += 24
                hit = true
            }
            if (matchesWholeWord(tagsWords, token) || containsWholePhrase(tags, token)) {
                score += 22
                hit = true
            }
            if (matchesWholeWord(categoryWords, token) || containsWholePhrase(category, token)) {
                score += 18
                hit = true
            }
            if (matchesWholeWord(keywordWords, token) || keywordTerms.any { it == token || containsWholePhrase(it, token) }) {
                score += 14
                hit = true
            }
            if (matchesWholeWord(nameWords, token) || containsWholePhrase(name, token)) {
                score += 10
                hit = true
            }
            if (matchesWholeWord(dateWords, token)) {
                score += 12
                hit = true
            }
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
                if (matchesWholeWord(ocrWords, syn) || containsWholePhrase(ocr, syn)) score += 8
                if (matchesWholeWord(noteWords, syn) || containsWholePhrase(note, syn)) score += 8
                if (matchesWholeWord(tagsWords, syn) || containsWholePhrase(tags, syn)) score += 7
                if (matchesWholeWord(summaryWords, syn) || containsWholePhrase(summary, syn)) score += 6
                if (matchesWholeWord(categoryWords, syn) || containsWholePhrase(category, syn)) score += 5
                if (matchesWholeWord(keywordWords, syn) || keywordTerms.any { it == syn || containsWholePhrase(it, syn) }) score += 5
            }
        }

        // Only award FTS boost when at least one whole-word/phrase/synonym match occurred
        if (score > 0 && matchedByFts) {
            score += 20
        }

        return score
    }

    private fun extractWordSet(text: String): Set<String> {
        if (text.isEmpty()) return emptySet()
        return text.split(tokenSplitRegex).filterTo(HashSet()) { it.isNotEmpty() }
    }

    private fun matchesWholeWord(wordSet: Set<String>, token: String): Boolean {
        if (wordSet.isEmpty() || token.isEmpty()) return false
        return token in wordSet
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
        } else if (token.length >= 3 && !token.endsWith("s")) {
            result.add("${token}s")
        }
        synonymGroups.forEach { group ->
            if (token in group) {
                result.addAll(group)
            }
        }
        return result
    }
}
