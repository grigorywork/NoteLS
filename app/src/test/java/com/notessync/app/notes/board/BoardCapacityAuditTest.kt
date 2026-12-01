package com.notessync.app.notes.board

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Diagnostic reproduction for the current APK draft's board document size limit. */
class BoardCapacityAuditTest {
    private fun stableId(value: Long) = UUID(0, value).toString()

    @Test
    fun twoIndividuallyWritableBoardsCannotMergeDisjointManualRecords() {
        val template = documentBoardTemplate("Документы", documentStageNames)
        val stageIds = template.columns.mapIndexed { index, column -> column.id to stableId(index + 1L) }.toMap()
        val initialRevision = BoardRevision(1, stableId(20_000))
        var shared = requireNotNull(ObjectBoard().applyTemplate(
            template, ObjectBoard().planTemplate(template), emptyMap(), stageIds, initialRevision
        ))
        val stages = shared.visibleColumns()
        repeat(150) { index ->
            val stage = stages[index % stages.size]
            shared = shared.placeAtEnd(stableId(100L + index), stage.id, initialRevision)
        }
        val leftRevision = BoardRevision(2, stableId(20_001))
        val rightRevision = BoardRevision(2, stableId(20_002))
        var left = shared
        var right = shared
        for ((ordinal, entry) in shared.placements.values.withIndex()) {
            stages.forEachIndexed { index, stage ->
                val isLeft = (ordinal * stages.size + index) % 2 == 0
                val revision = if (isLeft) leftRevision else rightRevision
                val written = BoardStageFact(
                    entry.noteId, stage.id, 20791, "Управляющая компания",
                    "Копия отправлена по электронной почте, оригинал передан на подпись.", revision
                )
                if (isLeft) left = left.putFact(written) else right = right.putFact(written)
            }
        }
        assertEquals(375, left.facts.size)
        assertEquals(375, right.facts.size)
        val encodedLeft = BoardPayloads.encode(left)
        val encodedRight = BoardPayloads.encode(right)
        val merged = left.merge(right)
        assertEquals(750, merged.facts.size)
        assertEquals(merged, right.merge(left))
        assertTrue(encodedLeft.encodeToByteArray().size < BoardPayloads.MAX_BYTES)
        assertTrue(encodedRight.encodeToByteArray().size < BoardPayloads.MAX_BYTES)
        val rejected = runCatching { BoardPayloads.merge(encodedLeft, encodedRight) }.exceptionOrNull()
        assertTrue("The whole-board cap rejects separate valid edits during actual production merge", rejected is IllegalArgumentException)
        println("Actual current JSON sizes: ${encodedLeft.encodeToByteArray().size}, ${encodedRight.encodeToByteArray().size}")
    }
}
