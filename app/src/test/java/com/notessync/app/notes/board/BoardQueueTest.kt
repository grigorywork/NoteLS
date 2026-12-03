package com.notessync.app.notes.board

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardQueueTest {
    private val replica = identity(80)
    private val otherReplica = identity(81)
    private val queue = identity(90)
    private val first = identity(1)
    private val second = identity(2)
    private val third = identity(3)

    @Test fun reorderAndRestoreAcrossSerialization() {
        val original = initialBoard()
        val moved = original.moveInQueue(third, queue, QueueTarget.Before(first), original.nextRevision(replica))
        val loaded = (BoardPayloads.decode(BoardPayloads.encode(moved)) as BoardPayload.Editable).board
        assertEquals(listOf(third, first, second), loaded.orderedNoteIds(setOf(first, second, third), queue))
        assertEquals(BoardColumnRole.QUEUE, loaded.columns.getValue(queue).role)
        assertEquals(original.placements.getValue(first), loaded.placements.getValue(first))
        assertEquals(original.placements.getValue(second), loaded.placements.getValue(second))
        val restored = loaded.putPlacement(original.placements.getValue(third).copy(revision = loaded.nextRevision(replica)))
        assertEquals(listOf(first, second, third), restored.orderedNoteIds(setOf(first, second, third), queue))
    }

    @Test fun independentOfflineMovesMergeWithoutRewritingNeighbors() {
        val original = initialBoard()
        val one = original.moveInQueue(third, queue, QueueTarget.First, original.nextRevision(replica))
        val two = original.moveInQueue(first, queue, QueueTarget.Last, original.nextRevision(otherReplica))
        val merged = one.merge(two)
        assertEquals(two.merge(one), merged)
        assertEquals(listOf(third, second, first), merged.orderedNoteIds(setOf(first, second, third), queue))
        assertEquals(original.placements.getValue(second), merged.placements.getValue(second))
    }

    @Test fun concurrentInsertionsIntoOneGapHaveStableOrderAndCanBeReorderedAgain() {
        val original = initialBoard()
        val fourth = identity(4)
        val fifth = identity(5)
        val one = original.moveInQueue(fourth, queue, QueueTarget.Before(second), original.nextRevision(replica))
        val two = original.moveInQueue(fifth, queue, QueueTarget.Before(second), original.nextRevision(otherReplica))
        val merged = one.merge(two)
        val members = setOf(first, second, third, fourth, fifth)
        assertEquals(listOf(first, fourth, fifth, second, third), merged.orderedNoteIds(members, queue))
        val moved = merged.moveInQueue(third, queue, QueueTarget.Before(fifth), merged.nextRevision(replica))
        assertEquals(listOf(first, fourth, third, fifth, second), moved.orderedNoteIds(members, queue))
        assertTrue(moved.isValid())
    }

    @Test fun repeatedReordersContinueWhenTheFullRankSuffixNoLongerFits() {
        val members = listOf(first, second, third)
        for (upward in listOf(true, false)) {
            var board = initialBoard()
            val fixed = if (upward) first else third
            val lowerCard = if (upward) second else first
            val upperCard = if (upward) third else second
            val anchor = board.placements.getValue(fixed)
            val target = if (upward) QueueTarget.After(fixed) else QueueTarget.Before(fixed)
            repeat(6000) { step ->
                val fromRight = (step % 2 == 0) == upward
                val moving = if (fromRight) upperCard else lowerCard
                val waiting = if (fromRight) lowerCard else upperCard
                val unchanged = board.placements.getValue(waiting)
                board = board.moveInQueue(moving, queue, target, board.nextRevision(replica))
                val expected = if (upward) listOf(fixed, moving, waiting) else listOf(waiting, moving, fixed)
                assertEquals(expected, board.orderedNoteIds(members, queue))
                assertEquals(anchor, board.placements.getValue(fixed))
                assertEquals(unchanged, board.placements.getValue(waiting))
            }
            assertEquals(board, (BoardPayloads.decode(BoardPayloads.encode(board)) as BoardPayload.Editable).board)
        }
    }

    @Test fun denseRanksAtBothLongBoundsStillPermitAnAdjacentInsert() {
        val revision = BoardRevision(1, replica)
        val high = "0".repeat(MAX_QUEUE_RANK_LENGTH - 1) + "2"
        val low = "z".repeat(MAX_QUEUE_RANK_LENGTH - 1) + "y"
        val before = ObjectBoard().putColumn(BoardColumn(queue, "Очередь", 0, revision, role = BoardColumnRole.QUEUE))
            .putPlacement(BoardPlacement(first, queue, Long.MIN_VALUE, revision, queueRank = high))
            .putPlacement(BoardPlacement(third, queue, Long.MAX_VALUE, revision, queueRank = low))
        val placedFirst = before.moveInQueue(second, queue, QueueTarget.First, before.nextRevision(replica))
        assertEquals(listOf(second, first, third), placedFirst.orderedNoteIds(listOf(first, second, third), queue))
        val placedLast = before.moveInQueue(second, queue, QueueTarget.Last, before.nextRevision(replica))
        assertEquals(listOf(first, third, second), placedLast.orderedNoteIds(listOf(first, second, third), queue))
        assertTrue(placedFirst.isValid() && placedLast.isValid())
    }

    @Test fun exhaustedLeftRankUsesSpaceAtTheAdjacentRightPosition() {
        val revision = BoardRevision(1, replica)
        val smallestRank = "0".repeat(MAX_QUEUE_RANK_LENGTH - 1) + "1"
        val before = ObjectBoard().putColumn(BoardColumn(queue, "Очередь", 0, revision, role = BoardColumnRole.QUEUE))
            .putPlacement(BoardPlacement(second, queue, 10, revision, queueRank = "z".repeat(MAX_QUEUE_RANK_LENGTH)))
        for (rightRank in listOf("k", smallestRank)) {
            val right = BoardPlacement(third, queue, 11, revision, queueRank = rightRank)
            val original = before.putPlacement(right)
            val moved = original.moveInQueue(first, queue, QueueTarget.After(second), original.nextRevision(replica))
            assertEquals(listOf(second, first, third), moved.orderedNoteIds(listOf(first, second, third), queue))
            assertEquals(11L, moved.placements.getValue(first).position)
            assertEquals(original.placements.getValue(second), moved.placements.getValue(second))
            assertEquals(right, moved.placements.getValue(third))
            assertEquals(moved, (BoardPayloads.decode(BoardPayloads.encode(moved)) as BoardPayload.Editable).board)
        }
    }

    @Test fun aSharedRankUsesNoteIdAndReportsWhenNoPlacementFits() {
        val rank = "1"
        val before = initialBoard()
        val withEqualRanks = listOf(first, third).fold(before) { board, id ->
            board.putPlacement(BoardPlacement(id, queue, 0, board.nextRevision(replica), queueRank = rank))
        }
        val moved = withEqualRanks.moveInQueue(second, queue, QueueTarget.After(first), withEqualRanks.nextRevision(replica))
        assertEquals(rank, moved.placements.getValue(second).queueRank)
        assertEquals(listOf(first, second, third), moved.orderedNoteIds(listOf(first, second, third), queue))
        assertThrows(IllegalStateException::class.java) {
            withEqualRanks.moveInQueue(identity(4), queue, QueueTarget.After(first), withEqualRanks.nextRevision(replica))
        }
    }

    private fun initialBoard(): ObjectBoard {
        val board = ObjectBoard().putColumn(BoardColumn(
            queue, "В очереди", 0, BoardRevision(1, replica), role = BoardColumnRole.QUEUE
        ))
        return listOf(first, second, third).fold(board) { current, note ->
            current.placeAtEnd(note, queue, current.nextRevision(replica))
        }
    }

    private fun identity(end: Int): String = "10000000-0000-0000-0000-" + end.toString().padStart(12, '0')
}
