package com.notessync.app.data.json

/** Linear, non-recursive structural preflight before parsers that recursively read unknown values. */
internal object JsonDepth {
    private const val MAX_DEPTH = 64
    fun bounded(text: String): String {
        val stack = CharArray(MAX_DEPTH)
        var depth = 0
        var quoted = false
        var escaped = false
        for (c in text) {
            if (quoted) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') quoted = false
            } else when (c) {
                '"' -> quoted = true
                '{', '[' -> {
                    require(depth < MAX_DEPTH) { "JSON nesting limit exceeded" }
                    stack[depth++] = c
                }
                '}', ']' -> {
                    require(depth > 0 && stack[depth - 1] == (if (c == '}') '{' else '[')) { "Invalid JSON structure" }
                    depth--
                }
            }
        }
        require(!quoted && depth == 0) { "Incomplete JSON structure" }
        return text
    }
}
