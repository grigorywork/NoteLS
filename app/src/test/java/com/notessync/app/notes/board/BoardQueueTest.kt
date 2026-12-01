package com.notessync.app.notes.board

import org.junit.Assert.assertEquals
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
