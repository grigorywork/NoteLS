package com.notessync.app.notes.search

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

class NoteTextSearchTest {
    @Test fun `Cyrillic Greek Kelvin and supplementary case retain UTF16 positions`() {
        val text = "😀ПрИвЕт Σσς KkK 𐐀𐐨"
        assertEquals(listOf(TextMatch(2, 8)), NoteTextSearch.find(text, "привет").ranges)
        assertEquals(3, NoteTextSearch.find(text, "σ").ranges.size)
        assertEquals(3, NoteTextSearch.find(text, "k").ranges.size)
        val start = text.indexOf("𐐀")
        assertEquals(listOf(TextMatch(start, start + 2), TextMatch(start + 2, start + 4)), NoteTextSearch.find(text, "𐐨").ranges)
        assertEquals(1, NoteTextSearch.find(text, "𐐨", true).ranges.size)
    }
    @Test fun `literal punctuation combining marks and surrogate pairs are not normalized or expanded`() {
        assertEquals(listOf(TextMatch(1, 4)), NoteTextSearch.find("x.*[y", ".*[").ranges)
        assertEquals(listOf(TextMatch(2, 4)), NoteTextSearch.find("é é", "é").ranges)
        assertTrue(NoteTextSearch.find("ß", "ss").ranges.isEmpty())
        assertEquals(listOf(TextMatch(1, 5)), NoteTextSearch.find("x😀😀y", "😀😀").ranges)
    }
    @Test fun `overlapping matches and case sensitivity have exact ranges`() {
        assertEquals(listOf(TextMatch(1, 4), TextMatch(3, 6)), NoteTextSearch.find("banana", "ana").ranges)
        assertEquals(listOf(TextMatch(0, 4)), NoteTextSearch.find("note NOTE", "note", true).ranges)
        assertEquals(2, NoteTextSearch.find("note NOTE", "note").ranges.size)
        assertTrue(NoteTextSearch.find("text", "").ranges.isEmpty())
    }
    @Test fun `query bound never splits supplementary characters and overflow is rejected`() {
        val query = "😀".repeat(257)
        assertEquals("😀".repeat(256), NoteTextSearch.boundedQuery(query))
        try { NoteTextSearch.find("x", query); fail("Oversized query") } catch (_: IllegalArgumentException) { }
    }
    @Test fun `result cap is honest and exact cap alone is not called truncated`() {
        val exact = NoteTextSearch.find("a".repeat(1000), "a")
        assertEquals(1000, exact.ranges.size); assertFalse(exact.truncated)
        val more = NoteTextSearch.find("a".repeat(5000), "a")
        assertEquals(1000, more.ranges.size); assertTrue(more.truncated)
        assertEquals(TextMatch(999, 1000), more.ranges.last())
    }
    @Test fun `large adversarial source cancels while scanning instead of waiting for completion`() {
        var checks = 0
        try {
            NoteTextSearch.find("a".repeat(2_000_000), "a".repeat(255) + "b") {
                if (++checks == 5) throw CancellationException("fixture cancellation")
            }
            fail("Cancellation must escape")
        } catch (_: CancellationException) { assertEquals(5, checks) }
        val text = "x".repeat(100_000) + "needle"
        assertEquals(listOf(TextMatch(100_000, 100_006)), NoteTextSearch.find(text, "needle").ranges)
    }
    @Test fun `paragraph formatting anchor matches a source newline without offset expansion`() {
        assertEquals(listOf(TextMatch(0, 3)), NoteTextSearch.find(SearchDocument("a\u200Bb", setOf(1)), "a\nb").ranges)
    }
}
