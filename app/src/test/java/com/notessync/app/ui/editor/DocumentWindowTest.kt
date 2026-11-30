package com.notessync.app.ui.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.notessync.app.notes.text.FormatKind
import com.notessync.app.notes.text.TextFormatting
import com.notessync.app.ui.notes.text.FormattedTextTransformation
import com.notessync.app.ui.notes.text.PARAGRAPH_ANCHOR_ANNOTATION
import org.junit.Assert.*
import org.junit.Test

class DocumentWindowTest {
    @Test fun `editing repeated text in a middle window uses actual selection not first or last equal prefix`() {
        val full = TextFieldValue("B".repeat(50000), TextRange(20007))
        val window = DocumentWindow(20000, 22000)
        val next = TextFieldValue("B".repeat(7) + "Q" + "B".repeat(1993), TextRange(8))
        val edited = window.edited(full, next)
        assertEquals("B".repeat(20007) + "Q" + "B".repeat(29993), edited.text)
        assertEquals(TextRange(20008), edited.selection)
    }
    @Test fun `IME composition maps to full original while prefix suffix NUL and supplementary data stay exact`() {
        val full = TextFieldValue("head\u0000😀abcdefgh尾", TextRange(10))
        val window = DocumentWindow(7, 15)
        val next = TextFieldValue("abc日本defgh", TextRange(5), TextRange(3, 5))
        val edited = window.edited(full, next)
        assertEquals("head\u0000😀abc日本defgh尾", edited.text)
        assertEquals(TextRange(12), edited.selection)
        assertEquals(TextRange(10, 12), edited.composition)
    }
    @Test fun `whole document selection replaced from local IME retains neither hidden prefix nor suffix`() {
        val full = TextFieldValue("abcdefghij", TextRange(0, 10))
        val next = DocumentWindow(3, 7).edited(full, TextFieldValue("新😀", TextRange(3)))
        assertEquals("新😀", next.text); assertEquals(TextRange(3), next.selection)
    }
    @Test fun `selection only moves in current window and never changes any original UTF16 data`() {
        val full = TextFieldValue("😀begin\nend\u0000", TextRange(0))
        val next = DocumentWindow(2, 11).edited(full, TextFieldValue(full.text.substring(2, 11), TextRange(3, 7)))
        assertSame(full.text, next.text); assertEquals(TextRange(5, 9), next.selection)
    }
    @Test fun `forward and reverse layout windows never split surrogate pairs or omit data`() {
        val source = ("A😀\u0000尾\n").repeat(2000)
        var offset = 0; val copy = StringBuilder()
        while (offset < source.length) {
            val page = documentWindow(source, offset) { it.end - it.start <= 33 }
            assertEquals(offset, page.start); assertTrue(page.end > page.start)
            val text = source.substring(page.start, page.end)
            assertFalse(text.first().isLowSurrogate()); assertFalse(text.last().isHighSurrogate())
            copy.append(text); offset = page.end
        }
        assertEquals(source, copy.toString())
        val last = documentWindow(source, source.length, true) { it.end - it.start <= 33 }
        assertEquals(source.length, last.end); assertFalse(source[last.start].isLowSurrogate())
    }
    @Test fun `transformed window preserves full document styles and generated newline provenance without raw data aliasing`() {
        val source = "**bold**\nraw\u200Bdata\n- [ ] box"
        val formatting = TextFormatting().apply(0, source.length, FormatKind.ALIGN, "CENTER")
            .apply(0, source.length, FormatKind.COLOR, "FFE53935")
        val full = FormattedTextTransformation(formatting).filter(AnnotatedString(source))
        val window = DocumentWindow(4, source.length)
        val shown = window.rendered(full)
        val start = full.offsetMapping.originalToTransformed(window.start)
        assertEquals(full.text.subSequence(start, full.text.length), shown.text)
        assertTrue(shown.text.spanStyles.isNotEmpty()); assertTrue(shown.text.paragraphStyles.isNotEmpty())
        val anchors = shown.text.getStringAnnotations(PARAGRAPH_ANCHOR_ANNOTATION, 0, shown.text.length)
        assertEquals(2, anchors.size)
        val raw = full.offsetMapping.originalToTransformed(source.indexOf('\u200B')) - start
        assertFalse(anchors.any { it.start == raw })
        for (offset in 0..(window.end - window.start)) {
            assertEquals((full.offsetMapping.originalToTransformed(window.start + offset) - start).coerceIn(0, shown.text.length),
                shown.offsetMapping.originalToTransformed(offset))
        }
    }
}
