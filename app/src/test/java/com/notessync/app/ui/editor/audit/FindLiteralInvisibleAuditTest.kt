package com.notessync.app.ui.editor.audit

import android.app.Application
import androidx.compose.ui.text.AnnotatedString
import com.notessync.app.notes.search.NoteTextSearch
import com.notessync.app.notes.search.TextMatch
import com.notessync.app.notes.text.FormatKind
import com.notessync.app.notes.text.TextFormatting
import com.notessync.app.ui.notes.text.FormattedTextTransformation
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Literal source characters and renderer-generated paragraph anchors have different origins. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class)
class FindLiteralInvisibleAuditTest {
    private fun rendered(source:String,formatting:TextFormatting=TextFormatting())=
        FormattedTextTransformation(formatting).filter(AnnotatedString(source)).text.text
    @Test fun `literal user zero width space is not a source newline in an unformatted body`() {
        val raw="a\u200Bb a\nb";val visible=rendered(raw)
        assertEquals(raw,visible)
        val matches=NoteTextSearch.find(visible,"a\u200Bb").ranges
        println("AUDIT_LITERAL_U200B query=literal expectedOne=true actualRanges=$matches")
        assertEquals("Literal invisible character matches only its own source text",listOf(TextMatch(0,3)),matches)
    }
    @Test fun `source newline query does not match a literal zero width character`() {
        val raw="a\u200Bb a\nb";val visible=rendered(raw)
        assertEquals(raw,visible)
        val matches=NoteTextSearch.find(visible,"a\nb").ranges
        println("AUDIT_LITERAL_U200B query=newline expectedOne=true actualRanges=$matches")
        assertEquals("Newline query must keep the distinct original newline offset",listOf(TextMatch(4,7)),matches)
    }
    @Test fun `actual paragraph generated anchor keeps its original newline match and UTF16 range`() {
        val raw="a\nb";val visible=rendered(raw,TextFormatting().apply(0,3,FormatKind.ALIGN,"CENTER"))
        assertEquals("a\u200Bb",visible)
        assertEquals(listOf(TextMatch(0,3)),NoteTextSearch.find(visible,raw).ranges)
    }
}
