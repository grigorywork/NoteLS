package com.notessync.app.data.json

import org.junit.Assert.*
import org.junit.Test

class JsonDepthLexicalTest {
    @Test fun `standard strings preserve apostrophes comments URLs escaped quotes and brackets`() {
        val text = """{"text":"don't /* comment */ // # https://example.test/a'b \\\" [{]}","escaped":"\\\\"}"""
        assertSame(text, JsonDepth.bounded(text))
    }

    @Test fun `standard primitive tokens retain exact arbitrarily large numeric spelling`() {
        val text = "[true,false,null,0,-0,17,-98,0.25,-1.5e+20000,1E-9," + "9".repeat(20000) + "]"
        assertSame(text, JsonDepth.bounded(text))
    }

    @Test fun `nonstandard names quotes and comments cannot mask nested arrays`() {
        val nesting = "[".repeat(20000) + "0" + "]".repeat(20000)
        for (text in listOf("{'a':'\"','b':$nesting,'c':'\"'}",
            "{/*\"*/a:$nesting,/*\"*/b:0}", "{a\":$nesting,b\":0}",
            "{#\"\na:$nesting,\n#\"\nb:0}")) {
            assertThrows(IllegalArgumentException::class.java) { JsonDepth.bounded(text) }
        }
    }

    @Test fun `invalid primitive spelling is safely refused before permissive parsing`() {
        for (token in listOf("bare", "'string'", "01", "-", ".1", "1.", "+1", "1e", "NaN", "Infinity", "true\"x\"")) {
            assertThrows(IllegalArgumentException::class.java) { JsonDepth.bounded("[$token]") }
        }
    }
}
