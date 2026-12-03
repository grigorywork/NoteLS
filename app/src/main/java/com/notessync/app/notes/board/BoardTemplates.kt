package com.notessync.app.notes.board

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
internal data class BoardTemplateColumn(val id: String, val name: String, val role: BoardColumnRole? = null)

@Serializable
internal data class BoardTemplate(
    val id: String,
    val name: String,
    val columns: List<BoardTemplateColumn>,
    val revision: BoardRevision,
    val deleted: Boolean = false
) {
    fun valid(): Boolean = validTemplateId(id) && name.isNotBlank() && name.length <= 120 &&
        columns.size in 1..128 && columns.map { it.id }.distinct().size == columns.size &&
        columns.all { validTemplateId(it.id) && it.name.isNotBlank() && it.name.length <= 120 } &&
        revision.counter > 0 && validTemplateId(revision.replicaId)
}

private val templateId = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
private fun validTemplateId(id: String): Boolean = templateId.matches(id)

internal data class BoardTemplatePlan(
    val retained: Map<String, String>,
    val removed: List<String>
)

internal fun ObjectBoard.planTemplate(template: BoardTemplate): BoardTemplatePlan {
    val available = visibleColumns().toMutableList()
    val retained = linkedMapOf<String, String>()
    for (stage in template.columns) {
        val matched = available.firstOrNull { it.templateColumnId == stage.id } ?: continue
        available.remove(matched)
        retained[stage.id] = matched.id
    }
    for (stage in template.columns) {
        if (stage.id in retained) continue
        val matched = available.firstOrNull { it.name.equals(stage.name, ignoreCase = true) } ?: continue
        available.remove(matched)
        retained[stage.id] = matched.id
    }
    return BoardTemplatePlan(retained, available.map { it.id })
}

internal fun ObjectBoard.stableTemplateColumnIds(
    notebookSyncId: String,
    objectId: String?,
    template: BoardTemplate,
    plan: BoardTemplatePlan
): Map<String, String> = template.columns.asSequence()
    .filterNot { it.id in plan.retained }
    .associate { stage ->
        // The same scope and stage converge when peers apply a template independently.
        // A removed stage keeps its tombstone and gets a new identity on reapplication.
        val prefix = "notels/template-column/$notebookSyncId/${objectId.orEmpty()}/${stage.id}"
        val id = generateSequence(0) { it + 1 }.map { generation ->
            UUID.nameUUIDFromBytes("$prefix/$generation".toByteArray(Charsets.UTF_8)).toString()
        }.first { it !in columns }
        stage.id to id
    }

internal fun ObjectBoard.applyTemplate(
    template: BoardTemplate,
    preview: BoardTemplatePlan,
    destinations: Map<String, String?>,
    newColumnIds: Map<String, String>,
    revision: BoardRevision
): ObjectBoard? {
    if (!template.valid() || template.deleted || planTemplate(template) != preview) return null
    val stages = template.columns.map { it.id }.toSet()
    if (!preview.removed.all { it in destinations } ||
        destinations.values.any { it != null && it !in stages }) return null
    val ids = newColumnIds + preview.retained
    if (!stages.all { it in ids } || stages.map { ids.getValue(it) }.distinct().size != stages.size) return null
    val removed = preview.removed.toSet()
    var changed = this
    for ((position, stage) in template.columns.withIndex()) {
        val id = ids.getValue(stage.id)
        val previous = columns[id]
        if (previous != null && (previous.deleted || preview.retained[stage.id] != id)) return null
        changed = changed.putColumn(BoardColumn(
            id, stage.name, position.toLong(), revision, color = previous?.color, role = stage.role,
            templateColumnId = stage.id
        ))
    }
    for (placement in placements.values.sortedWith(queuePlacementOrder)) {
        val source = placement.columnId ?: continue
        if (placement.deleted || source !in removed) continue
        val destination = destinations[source]?.let(ids::getValue)
        changed = changed.placeAtEnd(placement.noteId, destination, revision)
        if (changed.placements[placement.noteId]?.columnId != destination) return null
    }
    for (id in preview.removed) changed = changed.putColumn(columns.getValue(id).copy(deleted = true, revision = revision))
    return changed
}

internal val documentStageNames = listOf("В очереди", "В работе", "На подписи", "Подписано", "Сдано")

internal fun documentBoardTemplate(title: String, names: List<String>): BoardTemplate {
    val roles = listOf(BoardColumnRole.QUEUE, null, null, BoardColumnRole.SIGNED, BoardColumnRole.HANDOVER)
    require(names.size == roles.size)
    val id = "918bd626-4327-46be-893f-e17ace5206d0"
    return BoardTemplate(id, title, names.mapIndexed { index, name ->
        BoardTemplateColumn("ad760c6d-6041-4daf-aca3-8780a29b0de${index + 1}", name, roles[index])
    }, BoardRevision(1, id))
}
