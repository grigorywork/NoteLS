package com.notessync.app.notes.board

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardColumnOperationsTest {
    private val replica = id(1)
    private val source = BoardColumn(id(2), "Source", 0, BoardRevision(1, replica))
    private val target = BoardColumn(id(3), "Target", 1, BoardRevision(2, replica))
    private val first = id(4)
    private val second = id(5)
    private val existing = id(6)
    private val removed = id(7)
    private val unchanged = id(8)

    @Test
    fun movesAllLiveSourceCardsInOrderAndKeepsTheColumnTombstone() {
        val board = boardWith(target)
            .putPlacement(placement(first, source.id, 12))
            .putPlacement(placement(second, source.id, 6))
            .putPlacement(placement(existing, target.id, 8))
            .putPlacement(placement(removed, source.id, 9).copy(deleted = true))
            .putPlacement(placement(unchanged, null, 4))
        val result = requireNotNull(board.removeColumnTo(source.id, target.id, board.nextRevision(replica)))

        assertTrue(result.columns.getValue(source.id).deleted)
        assertEquals(listOf(target), result.visibleColumns())
        assertEquals(listOf(existing, second, first), result.orderedNoteIds(result.placements.keys, target.id))
        assertEquals(board.placements[existing], result.placements[existing])
        assertEquals(board.placements[removed], result.placements[removed])
        assertEquals(board.placements[unchanged], result.placements[unchanged])
        assertEquals(result, board.merge(result))
        assertEquals(result, result.merge(board))
        assertEquals(BoardPayload.Editable(result), BoardPayloads.decode(BoardPayloads.encode(result)))
    }

    @Test
    fun explicitUnassignedMovesThePlacementsAndStaleTargetsFailWithoutDeletion() {
        val board = boardWith(target).putPlacement(placement(first, source.id, 0))
        val revision = board.nextRevision(replica)
        assertNull(board.removeColumnTo(source.id, source.id, revision))
        assertNull(board.removeColumnTo(source.id, id(99), revision))
        assertNull(board.removeColumnTo(source.id, target.id, source.revision))
        val stale = board.putColumn(target.copy(deleted = true, revision = revision))
        assertNull(stale.removeColumnTo(source.id, target.id, stale.nextRevision(replica)))
        assertFalse(stale.columns.getValue(source.id).deleted)

        val result = requireNotNull(board.removeColumnTo(source.id, null, revision))
        assertTrue(result.columns.getValue(source.id).deleted)
        assertEquals(placement(first, null, 0).copy(revision = revision), result.placements[first])
    }

    @Test
    fun ordinaryDestinationMakesRoomAtTheNumericCapWithoutRewritingOtherRows() {
        val board = boardWith(target)
            .putPlacement(placement(second, source.id, -1))
            .putPlacement(placement(first, source.id, 0))
            .putPlacement(placement(existing, target.id, Long.MAX_VALUE))
            .putPlacement(placement(unchanged, target.id, 8))
        val result = requireNotNull(board.removeColumnTo(source.id, target.id, board.nextRevision(replica)))

        assertEquals(listOf(unchanged, existing, second, first),
            result.orderedNoteIds(result.placements.keys, target.id))
        assertEquals(Long.MAX_VALUE - 2, result.placements.getValue(existing).position)
        assertEquals(Long.MAX_VALUE, result.placements.getValue(first).position)
        assertEquals(board.placements[unchanged], result.placements[unchanged])
    }

    @Test
    fun queueAppendKeepsSourceOrderAtTheNumericCapAndMatchesSingleMoves() {
        val queue = target.copy(role = BoardColumnRole.QUEUE)
        val board = boardWith(queue)
            .putPlacement(placement(existing, queue.id, Long.MAX_VALUE).copy(queueRank = "q"))
            .putPlacement(placement(first, source.id, 10))
            .putPlacement(placement(second, source.id, 3))
        val revision = board.nextRevision(replica)
        val result = requireNotNull(board.removeColumnTo(source.id, queue.id, revision))
        val singleMoves = board.placeAtEnd(second, queue.id, revision).placeAtEnd(first, queue.id, revision)

        assertTrue(result.columns.getValue(source.id).deleted)
        assertEquals(singleMoves.placements, result.placements)
        assertEquals(listOf(existing, second, first), result.orderedNoteIds(result.placements.keys, queue.id))
    }

    @Test
    fun exhaustedQueueRanksKeepTheEntireSourceColumnWhenAnAppendWouldFail() {
        val queue = target.copy(role = BoardColumnRole.QUEUE)
        val board = boardWith(queue)
            .putPlacement(placement(existing, queue.id, Long.MAX_VALUE).copy(queueRank = "z".repeat(MAX_QUEUE_RANK_LENGTH)))
            .putPlacement(placement(first, source.id, 10))
        assertNull(board.removeColumnTo(source.id, queue.id, board.nextRevision(replica)))
        assertFalse(board.columns.getValue(source.id).deleted)
        assertEquals(source.id, board.visibleColumnId(first))
    }

    private fun boardWith(destination: BoardColumn) = ObjectBoard().putColumn(source).putColumn(destination)

    private fun placement(id: String, column: String?, position: Long) =
        BoardPlacement(id, column, position, BoardRevision(3, replica))

    private fun id(number: Int) = "00000000-0000-0000-0000-" + number.toString().padStart(12, '0')
}
