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

    private fun scoreEntity(
        entity: ScreenshotEntity,
        lowerQuery: String,
        tokens: List<String>,
        expandedTokens: Set<String>,
        matchedByFts: Boolean
    ): Int {
        var score = if (matchedByFts) 25 else 0

        val summary = entity.aiSummary.lowercase(Locale.US)
        val ocr = entity.ocrText.lowercase(Locale.US)
        val tags = entity.tags.lowercase(Locale.US)
        val note = entity.userNote.orEmpty().lowercase(Locale.US)
        val category = "${entity.displayCategoryLabel} ${entity.categoryEnum.displayName}".lowercase(Locale.US)
        val name = entity.displayName.lowercase(Locale.US)
        val dateText = entity.expirationDateMillis?.let {
            SimpleDateFormat("MMMM MMM dd yyyy", Locale.US).format(Date(it)).lowercase(Locale.US)
        }.orEmpty()
        val expLabel = entity.expirationLabel.orEmpty().lowercase(Locale.US)

        if (note.contains(lowerQuery)) score += 70
        if (summary.contains(lowerQuery)) score += 60
        if (ocr.contains(lowerQuery)) score += 50
        if (tags.contains(lowerQuery)) score += 45
        if (category.contains(lowerQuery)) score += 35

        var directTokenHits = 0
        for (token in tokens) {
            var hit = false
            if (note.contains(token)) { score += 30; hit = true }
            if (summary.contains(token)) { score += 24; hit = true }
            if (tags.contains(token)) { score += 22; hit = true }
            if (ocr.contains(token)) { score += 18; hit = true }
            if (category.contains(token)) { score += 16; hit = true }
            if (name.contains(token)) { score += 10; hit = true }
            if (dateText.contains(token) || expLabel.contains(token)) { score += 14; hit = true }
            if (hit) directTokenHits++
        }

        if (directTokenHits == tokens.size && tokens.size > 1) {
            score += 40
        }

        for (syn in expandedTokens) {
            if (syn !in tokens) {
                if (note.contains(syn)) score += 12
                if (tags.contains(syn)) score += 10
                if (summary.contains(syn)) score += 8
                if (ocr.contains(syn)) score += 6
                if (category.contains(syn)) score += 7
            }
        }

        return score
    }

    private fun tokenize(query: String): List<String> {
        return query
            .lowercase(Locale.US)
            .split(Regex("[^a-z0-9]+"))
            .map { it.trim() }
            .filter { it.length >= 2 && it !in stopWords }
            .distinct()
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
