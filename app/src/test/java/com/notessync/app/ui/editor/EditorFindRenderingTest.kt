package com.notessync.app.ui.editor

import android.app.Application
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import com.notessync.app.notes.search.NoteTextSearch
import com.notessync.app.notes.text.TextFormatting
import com.notessync.app.ui.notes.text.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class EditorFindRenderingTest {
    private fun input(source: String, preview: Boolean = false) = EditorFindInput("identity", 1, source,
        TextFormatting(), preview, true, "needle", false)
    @Test fun `highlight preserves formatting and source-line annotations used by preview checkboxes`() {
        val source = "- [x] hidden needle\n- [ ] visible needle"
        val base = formattedPreview(source, TextFormatting(), hideCompleted = true)
        assertFalse(base.text.contains("hidden")); assertTrue(base.text.contains("visible"))
        val result = EditorFindOutput(input(source, true), base.text, NoteTextSearch.find(base.text, "needle"))
        val marked = highlightFind(base, EditorFindPresentation(result, 0, 0), Color.Yellow, Color.Cyan)
        assertEquals(base.text, marked.text)
        assertEquals(base.getStringAnnotations(SOURCE_LINE_ANNOTATION, 0, base.length),
            marked.getStringAnnotations(SOURCE_LINE_ANNOTATION, 0, marked.length))
        assertTrue(marked.spanStyles.containsAll(base.spanStyles))
        assertEquals(1, marked.spanStyles.count { it.item.background == Color.Cyan })
    }
    @Test fun `stale displayed text is never highlighted and original bold survives the matching layer`() {
        val base = AnnotatedString("needle", listOf(AnnotatedString.Range(SpanStyle(fontWeight = FontWeight.Bold), 0, 6)))
        val result = EditorFindOutput(input("needle"), "needle", NoteTextSearch.find("needle", "needle"))
        val find = EditorFindPresentation(result, 0, 0)
        assertEquals(2, highlightFind(base, find, Color.Yellow, Color.Cyan).spanStyles.size)
        val changed = AnnotatedString("changed")
        assertSame(changed, highlightFind(changed, find, Color.Yellow, Color.Cyan))
    }
    @Test fun `navigation wraps both ways and close forgets private query case and generation`() {
        val state = EditorFindState(); state.start(); state.query("private"); state.toggleCase()
        val generation = state.generation
        state.move(-1, 3); assertEquals(2, state.index)
        state.move(1, 3); assertEquals(0, state.index)
        state.close(); assertFalse(state.open); assertEquals("", state.query); assertFalse(state.matchCase)
        state.start(); assertTrue(state.generation > generation); assertEquals(0, state.index)
    }
}
