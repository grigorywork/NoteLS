package com.notessync.app.notes.board

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardTemplatesTest {
    private val replica = uuid(1)
    private val queue = uuid(2)
    private val oldColumn = uuid(3)
    private val note = uuid(4)
    private val template = documentBoardTemplate("Документы", documentStageNames)

    @Test fun matchingColumnsAreReusedAndRemovedCardNeedsAnExplicitMapping() {
        val before = ObjectBoard()
            .putColumn(BoardColumn(oldColumn, "Передача", 0, BoardRevision(1, replica)))
            .putColumn(BoardColumn(queue, "В очереди", 1, BoardRevision(2, replica)))
            .placeAtEnd(note, oldColumn, BoardRevision(3, replica))
        val preview = before.planTemplate(template)
        val newIds = template.columns.mapIndexed { index, stage -> stage.id to uuid(10 + index) }.toMap()
        val revision = before.nextRevision(replica)
        assertNull(before.applyTemplate(template, preview, emptyMap(), newIds, revision))
        val applied = requireNotNull(before.applyTemplate(
            template, preview, mapOf(oldColumn to template.columns.first().id), newIds, revision
        ))
        assertEquals(documentStageNames, applied.visibleColumns().map { it.name })
        assertEquals(queue, applied.visibleColumnId(note))
        assertEquals(BoardColumnRole.QUEUE, applied.columns.getValue(queue).role)
        assertTrue(applied.columns.getValue(oldColumn).deleted)
        assertEquals(listOf(note), applied.orderedNoteIds(listOf(note), queue))
    }

    @Test fun applyingARenamedStageKeepsCardPlacementAndExistingColumnIdentity() {
        val base = ObjectBoard()
        val created = template.columns.mapIndexed { index, item -> item.id to uuid(20 + index) }.toMap()
        val initial = requireNotNull(base.applyTemplate(
            template, base.planTemplate(template), emptyMap(), created, base.nextRevision(replica)
        ))
        val signedStage = template.columns.first { it.role == BoardColumnRole.SIGNED }
        val signedColumn = created.getValue(signedStage.id)
        assertTrue(initial.columns.containsKey(signedColumn))
        val populated = initial.placeAtEnd(note, signedColumn, initial.nextRevision(replica))
        val renamed = template.copy(columns = template.columns.map {
            if (it.id == signedStage.id) it.copy(name = "Согласовано") else it
        })
        val preview = populated.planTemplate(renamed)
        assertFalse(preview.removed.contains(signedColumn))
        val updated = requireNotNull(populated.applyTemplate(
            renamed, preview, emptyMap(), emptyMap(), populated.nextRevision(replica)
        ))
        assertEquals("Согласовано", updated.columns.getValue(signedColumn).name)
        assertEquals(populated.placements[note], updated.placements[note])
    }

    @Test fun aSameNamedNewStageDoesNotTakeTheExistingStageOrItsData() {
        val handover = BoardTemplateColumn(uuid(40), "Согласование", BoardColumnRole.HANDOVER)
        val waiting = BoardTemplateColumn(uuid(41), "Согласование", BoardColumnRole.QUEUE)
        val current = ObjectBoard().putColumn(BoardColumn(
            oldColumn, handover.name, 0, BoardRevision(1, replica), role = handover.role,
            templateColumnId = handover.id
        )).placeAtEnd(note, oldColumn, BoardRevision(2, replica))
        val fact = BoardStageFact(note, oldColumn, 20000, "Заказчик", "Передано", current.nextRevision(replica))
        val board = current.putFact(fact)
        val updated = template.copy(columns = listOf(waiting, handover))
        val plan = board.planTemplate(updated)
        assertEquals(mapOf(handover.id to oldColumn), plan.retained)
        assertTrue(plan.removed.isEmpty())

        val applied = requireNotNull(board.applyTemplate(
            updated, plan, emptyMap(), mapOf(waiting.id to queue), board.nextRevision(replica)
        ))
        assertEquals(listOf(queue, oldColumn), applied.visibleColumns().map { it.id })
        assertEquals(BoardColumnRole.QUEUE, applied.columns.getValue(queue).role)
        assertEquals(BoardColumnRole.HANDOVER, applied.columns.getValue(oldColumn).role)
        assertEquals(board.placements, applied.placements)
        assertEquals(fact, applied.facts.getValue(fact.key))
    }

    @Test fun independentlyAppliedTemplatesConvergeAndDeletedStagesGetFreshIdentities() {
        val empty = ObjectBoard()
        val preview = empty.planTemplate(template)
        val scope = uuid(30)
        val project = uuid(31)
        val generated = empty.stableTemplateColumnIds(scope, project, template, preview)
        assertFalse(generated == empty.stableTemplateColumnIds(scope, uuid(32), template, preview))
        val first = requireNotNull(empty.applyTemplate(template, preview, emptyMap(), generated, BoardRevision(1, replica)))
        val second = requireNotNull(empty.applyTemplate(template, preview, emptyMap(),
            empty.stableTemplateColumnIds(scope, project, template, preview), BoardRevision(1, uuid(99))))
        assertEquals(documentStageNames, first.merge(second).visibleColumns().map { it.name })

        val removed = first.visibleColumns().first()
        val tombstoned = first.putColumn(removed.copy(deleted = true, revision = first.nextRevision(replica)))
        val newPreview = tombstoned.planTemplate(template)
        val ids = tombstoned.stableTemplateColumnIds(scope, project, template, newPreview)
        assertFalse(removed.id in ids.values)
        val reapplied = requireNotNull(tombstoned.applyTemplate(template, newPreview, emptyMap(), ids, tombstoned.nextRevision(replica)))
        assertTrue(reapplied.columns.getValue(removed.id).deleted)
        assertEquals(documentStageNames, reapplied.visibleColumns().map { it.name })
    }

    private fun uuid(value: Int) = "10000000-0000-0000-0000-" + value.toString().padStart(12, '0')
}
