package com.notessync.app.notes.search

/** The renderer explicitly identifies only newline anchors it generated, never literal user data. */
data class SearchDocument(val text: String, val paragraphAnchors: Set<Int> = emptySet()) {
    init { require(paragraphAnchors.all { it in text.indices && text[it] == '\u200B' }) }
}

data class TextMatch(val start: Int, val end: Int)
data class TextMatches(val ranges: List<TextMatch>, val truncated: Boolean = false)

/** Literal, overlapping code-point matches with original UTF-16 offsets. No regex or expanded lowercase copy. */
object NoteTextSearch {
    const val MAX_QUERY_POINTS = 256
    const val MAX_MATCHES = 1000

    fun boundedQuery(query: String): String {
        val count = query.codePointCount(0, query.length)
        return if (count <= MAX_QUERY_POINTS) query else query.substring(0, query.offsetByCodePoints(0, MAX_QUERY_POINTS))
    }

    // Simple Unicode case comparison: deliberately no normalization or multi-character folding (ß != ss).
    private fun key(point: Int, matchCase: Boolean): Int {
        return if (matchCase) point else Character.toLowerCase(Character.toUpperCase(point))
    }

    fun find(text: String, query: String, matchCase: Boolean = false, checkCancelled: () -> Unit = {}): TextMatches =
        find(SearchDocument(text), query, matchCase, checkCancelled)

    fun find(document: SearchDocument, query: String, matchCase: Boolean = false, checkCancelled: () -> Unit = {}): TextMatches {
        val text = document.text
        checkCancelled()
        require(query.codePointCount(0, query.length) <= MAX_QUERY_POINTS)
        if (query.isEmpty()) return TextMatches(emptyList())
        val pattern = query.codePoints().toArray().map { key(it, matchCase) }.toIntArray()
        val prefix = IntArray(pattern.size)
        for (i in 1 until pattern.size) {
            var j = prefix[i - 1]
            while (j > 0 && pattern[i] != pattern[j]) j = prefix[j - 1]
            if (pattern[i] == pattern[j]) j++
            prefix[i] = j
        }
        val starts = IntArray(pattern.size)
        val matches = ArrayList<TextMatch>()
        var offset = 0
        var points = 0
        var matched = 0
        while (offset < text.length) {
            if (points % 512 == 0) checkCancelled()
            val point = text.codePointAt(offset)
            starts[points % starts.size] = offset
            val value = key(if (offset in document.paragraphAnchors) '\n'.code else point, matchCase)
            while (matched > 0 && value != pattern[matched]) matched = prefix[matched - 1]
            if (value == pattern[matched]) matched++
            offset += Character.charCount(point)
            points++
            if (matched == pattern.size) {
                if (matches.size == MAX_MATCHES) return TextMatches(matches, truncated = true)
                matches.add(TextMatch(starts[(points - pattern.size) % starts.size], offset))
                matched = prefix[matched - 1]
            }
        }
        checkCancelled()
        return TextMatches(matches)
    }
}
