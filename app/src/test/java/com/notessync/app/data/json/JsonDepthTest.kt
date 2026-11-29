package com.notessync.app.data.json

import org.junit.Test
import org.junit.Assert.*

class JsonDepthTest {
    @Test fun `depth64 is accepted and65 safely refused without recursive work`() {
        val supported = "[".repeat(64) + "0" + "]".repeat(64)
        assertSame(supported, JsonDepth.bounded(supported))
        val rejected = "[".repeat(65) + "0" + "]".repeat(65)
        assertThrows(IllegalArgumentException::class.java) { JsonDepth.bounded(rejected) }
    }
    @Test fun `long structural-looking text inside a string does not consume depth`() {
        val text = "{\"value\":\"" + "[{]}".repeat(20000) + "\"}"
        assertSame(text, JsonDepth.bounded(text))
    }
    @Test fun `escaped quote and backslash keep bracket characters inside their string`() {
        val text = """{"value":"escaped quote: \" [{ } and backslash: \\"}"""
        assertSame(text, JsonDepth.bounded(text))
    }
    @Test fun `mismatched closed and unfinished structures are normal validation failures`() {
        for (text in listOf("{]", "]", "[[]", "{\"value\":\"unfinished")) {
            assertThrows(IllegalArgumentException::class.java) { JsonDepth.bounded(text) }
        }
    }
}
