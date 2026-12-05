package com.vaultshot.app.domain.search

import com.vaultshot.app.data.local.PersonClusterEntity
import java.util.Locale

data class ParsedPeopleSearchQuery(
    val matchedClusterIds: List<Long> = emptyList(),
    val remainingQuery: String = ""
) {
    val hasMatchedPeople: Boolean
        get() = matchedClusterIds.isNotEmpty()
}

/**
 * Parses a natural-language search query against all non-hidden named [PersonClusterEntity]
 * records using case-insensitive, whole-word phrase matching (supporting multi-word names).
 *
 * Examples:
 * - `"Alex Sarah"` -> 2 matched clusters, `remainingQuery = ""`
 * - `"Max beach"` -> 1 matched cluster, `remainingQuery = "beach"`
 * - `"Mary Jane birthday cake"` -> matches `"Mary Jane"` first (longest phrase), `remainingQuery = "birthday cake"`
 */
object PeopleSearchQueryParser {

    private val TOKEN_REGEX = Regex("""[\p{L}\p{N}]+(?:['’\-][\p{L}\p{N}]+)*""")

    /**
     * Connector words that may appear between two matched names (e.g. `"Alex and Sarah"`,
     * `"Max with Luna"`). Stripped only when adjacent to matched names and not part of a
     * remaining meaningful keyword phrase.
     */
    private val CONNECTOR_WORDS = setOf("and", "with", "plus")

    private data class QueryToken(
        val original: String,
        val lower: String,
        val start: Int,
        val end: Int
    )

    private data class CandidatePhrase(
        val clusterId: Long,
        val tokens: List<String>,
        val photoCount: Int,
        val rawLength: Int
    )

    fun parse(
        rawQuery: String,
        namedClusters: List<PersonClusterEntity>
    ): ParsedPeopleSearchQuery {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty() || namedClusters.isEmpty()) {
            return ParsedPeopleSearchQuery(
                matchedClusterIds = emptyList(),
                remainingQuery = trimmed
            )
        }

        val queryTokens = tokenize(trimmed)
        if (queryTokens.isEmpty()) {
            return ParsedPeopleSearchQuery(
                matchedClusterIds = emptyList(),
                remainingQuery = trimmed
            )
        }

        val candidates = buildCandidates(namedClusters)
        if (candidates.isEmpty()) {
            return ParsedPeopleSearchQuery(
                matchedClusterIds = emptyList(),
                remainingQuery = trimmed
            )
        }

        val consumed = BooleanArray(queryTokens.size)
        val matchedByPosition = mutableListOf<Pair<Int, Long>>()

        // Greedy longest-phrase-first matching ensures multi-word names like "Mary Jane"
        // match before single-word names like "Mary".
        for (candidate in candidates) {
            val phraseLen = candidate.tokens.size
            if (phraseLen > queryTokens.size) continue

            var i = 0
            while (i <= queryTokens.size - phraseLen) {
                var overlaps = false
                for (k in 0 until phraseLen) {
                    if (consumed[i + k]) {
                        overlaps = true
                        break
                    }
                }
                if (!overlaps && matchesAt(queryTokens, i, candidate.tokens)) {
                    for (k in 0 until phraseLen) {
                        consumed[i + k] = true
                    }
                    matchedByPosition.add(i to candidate.clusterId)
                    i += phraseLen
                } else {
                    i++
                }
            }
        }

        if (matchedByPosition.isEmpty()) {
            return ParsedPeopleSearchQuery(
                matchedClusterIds = emptyList(),
                remainingQuery = trimmed
            )
        }

        val orderedClusterIds = matchedByPosition
            .sortedBy { it.first }
            .map { it.second }
            .distinct()

        // Collect unconsumed tokens, stripping connector-only words ("and", "with") that only
        // joined matched names (e.g. "Alex and Sarah" -> no remaining keywords).
        val remainingTokens = mutableListOf<QueryToken>()
        for (idx in queryTokens.indices) {
            if (consumed[idx]) continue
            val token = queryTokens[idx]
            val isBetweenOrAdjacentToMatched =
                (idx > 0 && consumed[idx - 1]) || (idx + 1 < queryTokens.size && consumed[idx + 1])
            if (token.lower in CONNECTOR_WORDS && isBetweenOrAdjacentToMatched) {
                continue
            }
            remainingTokens.add(token)
        }

        val remainingQuery = if (remainingTokens.all { it.lower in CONNECTOR_WORDS }) {
            ""
        } else {
            remainingTokens.joinToString(" ") { it.original }
        }

        return ParsedPeopleSearchQuery(
            matchedClusterIds = orderedClusterIds,
            remainingQuery = remainingQuery
        )
    }

    /**
     * Removes a single matched cluster's name occurrence(s) from [rawQuery] while preserving
     * any other matched people/pets and remaining keywords.
     */
    fun removeClusterFromQuery(
        rawQuery: String,
        clusterIdToRemove: Long,
        namedClusters: List<PersonClusterEntity>
    ): String {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return ""

        val queryTokens = tokenize(trimmed)
        if (queryTokens.isEmpty()) return ""

        val candidates = buildCandidates(namedClusters)
        val ownerByTokenIndex = LongArray(queryTokens.size) { -1L }

        for (candidate in candidates) {
            val phraseLen = candidate.tokens.size
            if (phraseLen > queryTokens.size) continue
            var i = 0
            while (i <= queryTokens.size - phraseLen) {
                var overlaps = false
                for (k in 0 until phraseLen) {
                    if (ownerByTokenIndex[i + k] != -1L) {
                        overlaps = true
                        break
                    }
                }
                if (!overlaps && matchesAt(queryTokens, i, candidate.tokens)) {
                    for (k in 0 until phraseLen) {
                        ownerByTokenIndex[i + k] = candidate.clusterId
                    }
                    i += phraseLen
                } else {
                    i++
                }
            }
        }

        val kept = mutableListOf<QueryToken>()
        for (idx in queryTokens.indices) {
            if (ownerByTokenIndex[idx] == clusterIdToRemove) continue
            val token = queryTokens[idx]
            val adjacentToRemoved =
                (idx > 0 && ownerByTokenIndex[idx - 1] == clusterIdToRemove) ||
                    (idx + 1 < queryTokens.size && ownerByTokenIndex[idx + 1] == clusterIdToRemove)
            if (token.lower in CONNECTOR_WORDS && adjacentToRemoved) {
                continue
            }
            kept.add(token)
        }

        // Trim any stray leading or trailing connector words
        while (kept.isNotEmpty() && kept.first().lower in CONNECTOR_WORDS) {
            kept.removeAt(0)
        }
        while (kept.isNotEmpty() && kept.last().lower in CONNECTOR_WORDS) {
            kept.removeAt(kept.lastIndex)
        }

        return kept.joinToString(" ") { it.original }
    }

    private fun tokenize(input: String): List<QueryToken> {
        return TOKEN_REGEX.findAll(input).map { match ->
            QueryToken(
                original = match.value,
                lower = match.value.lowercase(Locale.US),
                start = match.range.first,
                end = match.range.last + 1
            )
        }.toList()
    }

    private fun buildCandidates(namedClusters: List<PersonClusterEntity>): List<CandidatePhrase> {
        // Keep only non-hidden clusters with non-blank names; if duplicate names exist before
        // merging, pick the primary cluster (highest photoCount, lowest id) per normalized phrase
        // so a single name token doesn't falsely require two distinct cluster IDs.
        val dedupedByPhrase = LinkedHashMap<List<String>, CandidatePhrase>()
        val sortedInput = namedClusters
            .asSequence()
            .filter { !it.isHidden && !it.name.isNullOrBlank() }
            .sortedWith(
                compareByDescending<PersonClusterEntity> { it.photoCount }
                    .thenBy { it.id }
            )

        for (cluster in sortedInput) {
            val rawName = cluster.name?.trim().orEmpty()
            val nameTokens = tokenize(rawName).map { it.lower }
            if (nameTokens.isEmpty()) continue
            if (!dedupedByPhrase.containsKey(nameTokens)) {
                dedupedByPhrase[nameTokens] = CandidatePhrase(
                    clusterId = cluster.id,
                    tokens = nameTokens,
                    photoCount = cluster.photoCount,
                    rawLength = rawName.length
                )
            }
        }

        return dedupedByPhrase.values.sortedWith(
            compareByDescending<CandidatePhrase> { it.tokens.size }
                .thenByDescending { it.rawLength }
                .thenByDescending { it.photoCount }
                .thenBy { it.clusterId }
        )
    }

    private fun matchesAt(
        queryTokens: List<QueryToken>,
        startIndex: Int,
        phraseTokens: List<String>
    ): Boolean {
        for (k in phraseTokens.indices) {
            if (queryTokens[startIndex + k].lower != phraseTokens[k]) {
                return false
            }
        }
        return true
    }
}
