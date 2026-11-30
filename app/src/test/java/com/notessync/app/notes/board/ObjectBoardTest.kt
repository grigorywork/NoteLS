package com.notessync.app.notes.board

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    private fun id(number: Int): String = "00000000-0000-0000-0000-" + number.toString().padStart(12, '0')
}
