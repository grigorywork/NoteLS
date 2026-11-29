package com.notessync.app.notes.history

import com.notessync.app.notes.text.*
import com.notessync.app.notes.tables.*
import org.junit.Test
import org.junit.Assert.*

class EditorHistoryExternalMergeTest {
    private fun state(title:String="Title",body:String="Body",format:TextFormatting=TextFormatting())=
        EditorSnapshot(title,body,format,EditorCursor())
    @Test fun `adopting content removes obsolete undo and redo patches but preserves title steps`() {
        val h=EditorHistory();val a=state();val b=a.copy(title="Local title");val c=b.copy(content="Local body")
        h.record(a,b,EditKind.ATOMIC);h.record(b,c,EditKind.ATOMIC);assertEquals(b,h.undo(c));assertTrue(h.canRedo)
        val peer=b.copy(content="Peer 😀",formatting=TextFormatting().apply(0,4,FormatKind.BOLD,"1"))
        h.rebaseExternal(false,true,false)
        assertFalse(h.canRedo);assertEquals(1,h.stepCount)
        val undone=h.undo(peer)!!;assertEquals(a.title,undone.title);assertEquals(peer.content,undone.content);assertEquals(peer.formatting,undone.formatting)
        val redo=h.redo(undone)!!;assertEquals(peer,redo)
    }
    @Test fun `adopting tables removes old cell patches while independent content history remains usable`() {
        val h=EditorHistory();val a=state();val b=a.copy(content="Local body")
        val c=b.copy(tables=NoteTables().add("old",1,1));h.record(a,b,EditKind.ATOMIC);h.record(b,c,EditKind.ATOMIC)
        val peer=c.copy(tables=NoteTables().add("new",1,2));h.rebaseExternal(false,false,true)
        val restored=h.undo(peer)!!;assertEquals(a.content,restored.content);assertEquals(peer.tables,restored.tables)
        assertFalse(h.canUndo);assertTrue(h.estimatedBytes in 1..2L*1024*1024)
    }
}
