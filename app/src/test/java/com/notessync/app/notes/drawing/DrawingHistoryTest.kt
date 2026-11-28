package com.notessync.app.notes.drawing

import com.notessync.app.notes.history.*
import com.notessync.app.notes.text.TextFormatting
import org.junit.Assert.*
import org.junit.Test

class DrawingHistoryTest {
    private fun stroke(id: String) = InkStroke(id, listOf(InkPoint(100,200), InkPoint(800,900)))
    private fun snapshot(drawing: DrawingState) = EditorSnapshot("Title", "Body", TextFormatting(), EditorCursor(), drawing = drawing)
    @Test fun `each completed stroke and resize is atomic while text undo retains peer ink`() {
        val history = EditorHistory()
        val blank = snapshot(DrawingState(InkDocument()))
        val ink = snapshot(DrawingState(InkDocument(strokes=listOf(stroke("a")))))
        val resized = ink.copy(drawing=DrawingState(ink.drawing.document!!.copy(height=10_000)))
        history.record(blank,ink,EditKind.ATOMIC); history.record(ink,resized,EditKind.ATOMIC)
        assertEquals(ink,history.undo(resized)); assertEquals(blank,history.undo(ink))
        assertEquals(ink,history.redo(blank)); assertEquals(resized,history.redo(ink))
        val typed = resized.copy(content="Body typed")
        history.record(resized,typed,EditKind.INPUT)
        val peer = typed.copy(drawing=DrawingState(typed.drawing.document!!.copy(strokes=listOf(stroke("a"),stroke("peer")))))
        assertEquals(peer.copy(content="Body"),history.undo(peer))
    }
    @Test fun `undo stroke keeps independent peer stroke and budget charges vectors`() {
        val history=EditorHistory(maxBytes=4096)
        val blank=snapshot(DrawingState(InkDocument()))
        val ink=blank.copy(drawing=DrawingState(InkDocument(strokes=listOf(stroke("a")))))
        history.record(blank,ink,EditKind.ATOMIC)
        val peer=ink.copy(drawing=DrawingState(InkDocument(strokes=listOf(stroke("a"),stroke("peer")))))
        assertEquals(listOf(stroke("peer")),history.undo(peer)!!.drawing.document!!.strokes)
        val huge=ink.copy(drawing=DrawingState(InkDocument(strokes=listOf(stroke("many").copy(points=List(1000){InkPoint(1,1)})))))
        assertEquals(HistoryResult.TOO_LARGE,history.record(blank,huge,EditKind.ATOMIC))
        assertFalse(history.canUndo);assertEquals(0L,history.estimatedBytes)
    }
}
