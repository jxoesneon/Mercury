package dev.mercury.launcher.core.search

import dev.mercury.launcher.core.index.TextNormalizer

enum class SearchDocumentKind {
    APP,
    SHORTCUT,
    CONTACT,
    CALENDAR_EVENT,
    LOCAL_FILE,
    PLUGIN_ITEM,
}

data class SearchDocument(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val kind: SearchDocumentKind,
    val usageWeight: Int = 0,
    val targetUri: String = "",
) {
    init {
        require(id.isNotBlank()) { "id must not be blank" }
        require(title.isNotBlank()) { "title must not be blank" }
        require(usageWeight >= 0) { "usageWeight must be non-negative" }
    }
}

data class SearchHit(
    val document: SearchDocument,
    val score: Int,
)

object UniversalSearchEngine {

    fun toT9Digits(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in TextNormalizer.normalizeForIndex(text).lowercase()) {
            val digit = when (ch) {
                'a', 'b', 'c' -> '2'
                'd', 'e', 'f' -> '3'
                'g', 'h', 'i' -> '4'
                'j', 'k', 'l' -> '5'
                'm', 'n', 'o' -> '6'
                'p', 'q', 'r', 's' -> '7'
                't', 'u', 'v' -> '8'
                'w', 'x', 'y', 'z' -> '9'
                in '0'..'9' -> ch
                else -> null
            }
            if (digit != null) sb.append(digit)
        }
        return sb.toString()
    }

    fun scoreText(rawQuery: String, rawCandidate: String): Int {
        val query = TextNormalizer.normalizeForIndex(rawQuery).lowercase()
        val candidate = TextNormalizer.normalizeForIndex(rawCandidate).lowercase()
        if (query.isEmpty() || candidate.isEmpty()) return 0

        if (candidate == query) return 1000
        if (candidate.startsWith(query)) return 800 + (query.length * 100 / candidate.length)

        val words = candidate.split(' ', '-', '_', '.')
        val acronym = words.mapNotNull { it.firstOrNull() }.joinToString("")
        if (acronym.startsWith(query) && query.length >= 2) return 700

        // A contiguous match inside a word or later word is much stronger
        // evidence than a scattered subsequence, but weaker than acronym and
        // prefix matches. Keep the fixed tiers ordered:
        // exact(1000) > prefix(800+) > acronym(700) > substring(650) > T9(620) > fuzzy(<=450).
        if (candidate.contains(query)) return 650

        if (query.all { it in '2'..'9' }) {
            val t9 = toT9Digits(candidate)
            if (t9.startsWith(query)) return 620
        }

        val subseqGap = subsequenceGapPenalty(query, candidate)
        if (subseqGap >= 0) {
            return (450 - subseqGap.coerceAtMost(200)).coerceAtLeast(100)
        }
        return 0
    }

    private fun subsequenceGapPenalty(query: String, candidate: String): Int {
        var qi = 0
        var lastMatch = -1
        var gap = 0
        for (ci in candidate.indices) {
            if (candidate[ci] == query[qi]) {
                if (lastMatch >= 0) gap += (ci - lastMatch - 1)
                lastMatch = ci
                qi++
                if (qi == query.length) return gap
            }
        }
        return -1
    }

    fun search(
        query: String,
        documents: List<SearchDocument>,
        limit: Int = 20,
    ): List<SearchHit> {
        require(limit > 0) { "limit must be positive" }
        if (query.isBlank()) return emptyList()
        return documents.mapNotNull { doc ->
            val titleScore = scoreText(query, doc.title)
            val subScore = if (doc.subtitle.isNotBlank()) scoreText(query, doc.subtitle) / 2 else 0
            val best = maxOf(titleScore, subScore)
            if (best <= 0) null else SearchHit(doc, best + doc.usageWeight.coerceAtMost(50))
        }.sortedWith(
            compareByDescending<SearchHit> { it.score }
                .thenBy { it.document.title.lowercase() }
                .thenBy { it.document.id }
        ).take(limit)
    }
}
