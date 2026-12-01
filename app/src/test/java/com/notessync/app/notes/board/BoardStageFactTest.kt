package com.notessync.app.notes.board

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardStageFactTest {
    private val replica = identity(80)
    private val peer = identity(81)
    private val signed = identity(90)
    private val handed = identity(91)
    private val note = identity(1)

    @Test fun stageDetailsRoundTripAndDoNotChangeTaskPlacement() {
        val original = initialBoard().placeAtEnd(note, signed, BoardRevision(3, replica))
        val fact = BoardStageFact(note, signed, 20791, "Инженер", "Рег. № 17", original.nextRevision(replica))
        val updated = original.putFact(fact)
        assertEquals(original.placements, updated.placements)
        val moved = updated.placeAtEnd(note, handed, updated.nextRevision(replica))
        val decoded = BoardPayloads.decode(BoardPayloads.encode(moved)) as BoardPayload.Editable
        assertEquals(handed, decoded.board.visibleColumnId(note))
        assertEquals(fact, decoded.board.facts.getValue(fact.key))
        assertTrue(decoded.board.isValid())
    }

    @Test fun differentStageFactsMergeIndependentlyAndUseTheLargestRevision() {
        val base = initialBoard()
        val signedDetails = BoardStageFact(note, signed, 20791, "Исполнитель", "Готово", base.nextRevision(replica))
        val handoverDetails = BoardStageFact(note, handed, 20792, "Технадзор", "", base.nextRevision(peer))
        val local = base.putFact(signedDetails)
        val remote = base.putFact(handoverDetails)
        val merged = local.merge(remote)
        assertEquals(remote.merge(local), merged)
        assertEquals(setOf(signedDetails.key, handoverDetails.key), merged.facts.keys)
        assertEquals(4L, merged.nextRevision(replica).counter)
    }

    private fun initialBoard() = ObjectBoard()
        .putColumn(BoardColumn(signed, "Подписано", 0, BoardRevision(1, replica), role = BoardColumnRole.SIGNED))
        .putColumn(BoardColumn(handed, "Сдано", 1, BoardRevision(2, replica), role = BoardColumnRole.HANDOVER))

    private fun identity(end: Int): String = "10000000-0000-0000-0000-" + end.toString().padStart(12, '0')
}
