package com.notessync.app.notes.drawing

import org.junit.Assert.*
import org.junit.Test

class NoteDrawingTest {
    private fun stroke(id: String, y: Int = 2_000) = InkStroke(id, listOf(InkPoint(100, y), InkPoint(9_000, y)))
    private fun state(vararg rows: InkStroke) = DrawingState(InkDocument(strokes = rows.toList()))
    private fun invalid(block: () -> Unit) {
        try { block(); fail("Invalid drawing accepted") } catch (_: DrawingException) { }
    }

    @Test fun `codec roundtrip preserves stable strokes and height extends paper without stretching coordinates`() {
        val original = state(stroke("finger"), stroke("stylus", 6_000))
        assertEquals(original, Drawings.decode(Drawings.encode(original)))
        val taller = DrawingState(original.document!!.copy(height = 10_000))
        assertEquals(original.document!!.strokes, taller.document!!.strokes)
        assertEquals(7_500, taller.document!!.minimumHeight)
        invalid { Drawings.checked(taller.document!!.copy(height = 5_000)) }
    }

    @Test fun `known malformed vectors ids styles and out of paper coordinates fail closed`() {
        for (row in listOf(stroke("bad id"), stroke("a").copy(points = emptyList()),
            stroke("a").copy(points = listOf(InkPoint(-1, 0))), stroke("a").copy(points = listOf(InkPoint(1, 8_000))),
            stroke("a").copy(color = 0), stroke("a").copy(width = 0))) invalid { Drawings.encode(state(row)) }
        invalid { Drawings.encode(state(stroke("a"), stroke("a"))) }
        invalid { Drawings.decode("{\"strokes\":[{\"id\":\"a\",\"points\":[{\"x\":NaN,\"y\":0}]}]}") }
    }

    @Test fun `wide drawings retain absolute ink positions and merge with legacy width edits`() {
        val original = state(stroke("left"))
        val legacy = Drawings.encode(original)
        assertFalse(legacy.contains("\"width\":10000"))
        assertEquals(Drawings.WIDTH, Drawings.decode(legacy).document!!.width)
        val right = InkStroke("right", listOf(InkPoint(12_000, 2_000)), width = 200)
        val wider = DrawingState(original.document!!.copy(version = 2, width = 12_500,
            strokes = original.document.strokes + right))
        assertEquals(wider, Drawings.decode(Drawings.encode(wider)))
        assertEquals(12_500, wider.document!!.minimumWidth)
        val fresh = state(stroke("left"), stroke("peer"))
        val merged = Drawings.merge(wider, original, fresh).document!!
        assertEquals(12_500, merged.width)
        assertEquals(listOf(stroke("left"), right, stroke("peer")), merged.strokes)
    }

    @Test fun `future payload and extended valid current payload stay byte exact read only`() {
        val raw = " { \"version\": 2, \"future\": [1,2] } "
        val decoded = Drawings.decode(raw)
        assertNull(decoded.document); assertTrue(decoded.present); assertEquals(raw, Drawings.encode(decoded))
        val extended = Drawings.encode(state(stroke("a"))).replace("\"x\":100", "\"pressure\":0.5,\"x\":100")
        assertNull(Drawings.decode(extended).document); assertEquals(extended, Drawings.encode(Drawings.decode(extended)))
        invalid { Drawings.decode(extended.replace("\"x\":100", "\"x\":-1")) }
    }

    @Test fun `byte depth stroke and point budgets reject oversized data before persistence`() {
        invalid { Drawings.decode("{\"version\":2,\"extra\":\"" + "x".repeat(Drawings.MAX_BYTES) + "\"}") }
        invalid { Drawings.decode("[".repeat(13) + "0" + "]".repeat(13)) }
        invalid { Drawings.encode(state(*Array(Drawings.MAX_STROKES + 1) { stroke("s$it") })) }
        invalid { Drawings.encode(state(stroke("a").copy(points = List(Drawings.MAX_STROKE_POINTS + 1) { InkPoint(0,0) }))) }
        val maximum = DrawingState(InkDocument(version = 2, width = Drawings.MAX_WIDTH, height = Drawings.MAX_HEIGHT,
            strokes = List(Drawings.MAX_STROKES) { index ->
                val extra = if (index < Drawings.MAX_POINTS % Drawings.MAX_STROKES) 1 else 0
                val points = List(Drawings.MAX_POINTS / Drawings.MAX_STROKES + extra) {
                    InkPoint(Drawings.MAX_WIDTH, Drawings.MAX_HEIGHT)
                }
                InkStroke(index.toString().padStart(80, 's'), points, color = 0xffffffffL, width = 300)
            }))
        val raw = Drawings.encode(maximum)
        assertTrue(raw.toByteArray().size <= Drawings.MAX_BYTES)
        assertEquals(maximum, Drawings.decode(raw))
    }

    @Test fun `merge preserves peer style changes additions and removes without reviving old strokes`() {
        val a=stroke("a");val b=stroke("b");val c=stroke("c")
        val old=state(a,b);val local=state(a,b,c)
        val peerA=a.copy(color=0xff0066ffL)
        val peer=state(peerA,stroke("peer"))
        val merged=Drawings.merge(local,old,peer).document!!.strokes
        assertEquals(listOf(peerA,c,stroke("peer")),merged)
        assertEquals(DrawingState(),Drawings.merge(local,old,DrawingState()))
    }

    @Test fun `unrelated local edit adopts fresh drawing while explicit stale removal cannot erase peer data`() {
        val old=state(stroke("a"));val fresh=state(stroke("a"),stroke("peer"))
        assertEquals(fresh,Drawings.merge(old,old,fresh))
        invalid { Drawings.merge(DrawingState(),old,fresh) }
        val future=Drawings.decode("{\"version\":2}")
        assertEquals(future,Drawings.merge(old,old,future))
        invalid { Drawings.merge(state(stroke("a"),stroke("b")),old,future) }
    }
}
