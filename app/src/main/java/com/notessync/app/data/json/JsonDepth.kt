package com.notessync.app.data.json

/** Linear, non-recursive lexical/depth preflight before recursive JSON parsers. */
internal object JsonDepth {
    private const val MAX_DEPTH = 64
    fun bounded(text: String): String {
        val stack = CharArray(MAX_DEPTH)
        var depth = 0
        var index = 0
        while (index < text.length) {
            when (val c = text[index++]) {
                ' ', '\t', '\r', '\n', ',', ':' -> Unit
                '"' -> {
                    var closed = false
                    while (index < text.length) {
                        when (text[index++]) {
                            '\\' -> {
                                require(index < text.length) { "Incomplete JSON string" }
                                index++
                            }
                            '"' -> { closed = true; break }
                        }
                    }
                    require(closed) { "Incomplete JSON string" }
                }
                '{', '[' -> {
                    require(depth < MAX_DEPTH) { "JSON nesting limit exceeded" }
                    stack[depth++] = c
                }
                '}', ']' -> {
                    require(depth > 0 && stack[depth - 1] == (if (c == '}') '{' else '[')) { "Invalid JSON structure" }
                    depth--
                }
                else -> {
                    // org.json also accepts comments, single quotes and bare names. A quote
                    // inside one of those tokens must never hide structural nesting from us.
                    // Accept standard JSON tokens only; the downstream parser checks grammar.
                    val start = index - 1
                    while (index < text.length && !delimiter(text[index])) index++
                    require(text.regionMatches(start, "true", 0, 4) && index - start == 4 ||
                        text.regionMatches(start, "false", 0, 5) && index - start == 5 ||
                        text.regionMatches(start, "null", 0, 4) && index - start == 4 ||
                        number(text, start, index)) { "Unsupported JSON token" }
                }
            }
        }
        require(depth == 0) { "Incomplete JSON structure" }
        return text
    }

    private fun delimiter(c: Char): Boolean = when (c) {
        ' ', '\t', '\r', '\n', '{', '}', '[', ']', ',', ':' -> true
        else -> false
    }

    /** Validate a number without numeric conversion, regex backtracking or recursion. */
    private fun number(text: String, start: Int, end: Int): Boolean {
        var i = start
        if (i < end && text[i] == '-') i++
        if (i == end) return false
        if (text[i] == '0') i++
        else {
            if (text[i] !in '1'..'9') return false
            do { i++ } while (i < end && text[i] in '0'..'9')
        }
        if (i < end && text[i] == '.') {
            i++
            val fraction = i
            while (i < end && text[i] in '0'..'9') i++
            if (i == fraction) return false
        }
        if (i < end && (text[i] == 'e' || text[i] == 'E')) {
            i++
            if (i < end && (text[i] == '+' || text[i] == '-')) i++
            val exponent = i
            while (i < end && text[i] in '0'..'9') i++
            if (i == exponent) return false
        }
        return i == end
    }
}
