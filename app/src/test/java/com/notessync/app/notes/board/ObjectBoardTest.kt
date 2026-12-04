package com.notessync.app.notes.board

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ObjectBoardTest {
    private val firstReplica = id(1)
    private val secondReplica = id(2)
    private val columnId = id(3)
    private val firstNote = id(4)
    private val secondNote = id(5)
    private val column = BoardColumn(columnId, "На подписи", 10, BoardRevision(1, firstReplica))
    private val base = ObjectBoard().putColumn(column)

    @Test
    fun concurrentMovesOfIndependentCardsSurviveInEitherOrder() {
        val first = base.putPlacement(BoardPlacement(firstNote, columnId, 20, base.nextRevision(firstReplica)))
        val second = base.putPlacement(BoardPlacement(secondNote, columnId, 10, base.nextRevision(secondReplica)))

        val merged = first.merge(second)
        assertEquals(merged, second.merge(first))
        assertEquals(merged, merged.merge(merged))
        assertEquals(listOf(secondNote, firstNote), merged.orderedNoteIds(listOf(firstNote, secondNote), columnId))
        assertEquals(3L, merged.nextRevision(firstReplica).counter)
    }

    @Test
    fun replicaIdBreaksConcurrentMoveTieForSameCard() {
        val first = base.putPlacement(BoardPlacement(firstNote, columnId, 20, base.nextRevision(firstReplica)))
        val second = base.putPlacement(BoardPlacement(firstNote, null, 30, base.nextRevision(secondReplica)))

        assertEquals(second, first.merge(second))
        assertEquals(second, second.merge(first))
    }

    @Test
    fun deletedColumnStaysDeletedAndItsCardRemainsVisibleWithoutColumn() {
        val withCard = base.putPlacement(BoardPlacement(firstNote, columnId, 20, base.nextRevision(firstReplica)))
        val removed = withCard.putColumn(column.copy(deleted = true, revision = withCard.nextRevision(firstReplica)))
        val renamed = withCard.putColumn(column.copy(name = "Готово", revision = withCard.nextRevision(secondReplica)))

        val merged = renamed.merge(removed)
        assertEquals(merged, removed.merge(renamed))
        assertEquals(emptyList<BoardColumn>(), merged.visibleColumns())
        assertNull(merged.visibleColumnId(firstNote))
        assertEquals(listOf(firstNote), merged.orderedNoteIds(listOf(firstNote), null))
        assertEquals(emptyList<String>(), merged.orderedNoteIds(emptyList(), null))
    }

    @Test
    fun mismatchedMapIdentityFailsValidation() {
        assertFalse(ObjectBoard(columns = mapOf(id(9) to column)).isValid())
    }

    @Test
    fun newerPayloadUsesOriginalBytesDuringMerge() {
        val future = "{ \"version\" : 2, \"anything\" : [1, 2] }"
        val known = BoardPayloads.encode(base)
        assertEquals(BoardPayload.Editable(base), BoardPayloads.decode(known))
        assertEquals(BoardPayload.Unsupported(2, future), BoardPayloads.decode(future))
        assertEquals(future, BoardPayloads.merge(future, known))
        assertEquals(future, BoardPayloads.merge(known, future))
    }

    @Test
    fun colorVersionMergesLegacyMovesAndKeepsExplicitThemeReset() {
        val moved = base.putPlacement(BoardPlacement(firstNote, columnId, 20, base.nextRevision(firstReplica)))
        val colored = base.putColumn(column.copy(color = "blue", revision = base.nextRevision(secondReplica)))
        val oldPayload = BoardPayloads.encode(moved)
        val colorPayload = BoardPayloads.encode(colored)
        assertTrue(oldPayload.contains("\"version\":1"))
        assertFalse(oldPayload.contains("\"color\""))
        assertTrue(colorPayload.contains("\"version\":2"))
        val combined = BoardPayloads.merge(oldPayload, colorPayload)
        assertEquals(combined, BoardPayloads.merge(colorPayload, oldPayload))
        val merged = (BoardPayloads.decode(combined) as BoardPayload.Editable).board
        assertEquals("blue", merged.visibleColumns().single().color)
        assertEquals(columnId, merged.visibleColumnId(firstNote))

        val reset = merged.putColumn(column.copy(color = "", revision = merged.nextRevision(firstReplica)))
        val resetPayload = BoardPayloads.encode(reset)
        assertTrue(resetPayload.contains("\"version\":2"))
        assertEquals(resetPayload, BoardPayloads.merge(colorPayload, resetPayload))
        assertEquals(BoardPayload.Editable(reset), BoardPayloads.decode(resetPayload))
    }

    @Test
    fun returningColumnToItsOriginalOrderPreservesIndependentRename() {
        val first = BoardColumn(id(8), "First", 0, BoardRevision(1, firstReplica))
        val second = BoardColumn(id(7), "Second", 1, BoardRevision(2, firstReplica))
        val third = BoardColumn(id(6), "Third", 2, BoardRevision(3, firstReplica))
        val before = ObjectBoard().putColumn(first).putColumn(second).putColumn(third)
        val moved = before.placeColumn(first, 1, before.nextRevision(firstReplica))
        assertEquals(listOf(second.id, first.id, third.id), moved.visibleColumns().map { it.id })
        val returned = moved.placeColumn(moved.columns.getValue(first.id), 0, moved.nextRevision(firstReplica))
        assertEquals(listOf(first.id, second.id, third.id), returned.visibleColumns().map { it.id })
        assertEquals(third, returned.columns.getValue(third.id))

        val renamed = third.copy(name = "Renamed", role = BoardColumnRole.SIGNED, revision = before.nextRevision(secondReplica))
        val peer = before.putColumn(renamed)
        assertEquals(renamed, returned.merge(peer).columns.getValue(third.id))
        assertEquals(returned.merge(peer), peer.merge(returned))
    }

    @Test
    fun addingAfterMaximumRankChangesOnlyTheCrowdedEnd() {
        val first = BoardColumn(id(4), "First", 0, BoardRevision(1, firstReplica))
        val last = BoardColumn(id(9), "Last", Long.MAX_VALUE, BoardRevision(2, firstReplica))
        val before = ObjectBoard().putColumn(first).putColumn(last)
        val added = BoardColumn(id(7), "New", Long.MAX_VALUE, before.nextRevision(firstReplica))
        val result = before.placeColumn(added, 2, added.revision)

        assertEquals(listOf(first.id, last.id, added.id), result.visibleColumns().map { it.id })
        assertEquals(first, result.columns.getValue(first.id))
        assertEquals(last.name, result.columns.getValue(last.id).name)
        assertEquals(BoardPayload.Editable(result), BoardPayloads.decode(BoardPayloads.encode(result)))
    }

    private fun id(number: Int): String = "00000000-0000-0000-0000-" + number.toString().padStart(12, '0')
}
