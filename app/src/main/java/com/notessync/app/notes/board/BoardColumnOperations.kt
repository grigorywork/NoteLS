package com.notessync.app.notes.board

/** Move every live placement, including cards outside the current view, before tombstoning the column. */
internal fun ObjectBoard.removeColumnTo(
    columnId: String,
    destinationId: String?,
    revision: BoardRevision
): ObjectBoard? {
    val source = columns[columnId]?.takeUnless { it.deleted } ?: return null
    if (destinationId == columnId || revision <= source.revision) return null
    val destination = destinationId?.let { columns[it]?.takeUnless(BoardColumn::deleted) ?: return null }
    val noteIds = orderedNoteIds(placements.keys, columnId)
    if (noteIds.any { revision <= placements.getValue(it).revision }) return null
    val changed = when {
        noteIds.isEmpty() -> emptyMap()
        destination?.role == BoardColumnRole.QUEUE -> {
            val appended = appendQueuePlacements(noteIds, destination.id, revision) ?: return null
            appended.associateBy(BoardPlacement::noteId)
        }
        else -> appendOrdinaryPlacements(noteIds, destinationId, revision) ?: return null
    }
    return copy(placements = placements + changed).putColumn(source.copy(deleted = true, revision = revision))
}

private fun ObjectBoard.appendOrdinaryPlacements(
    noteIds: List<String>,
    destinationId: String?,
    revision: BoardRevision
): Map<String, BoardPlacement>? {
    val last = placements.values.asSequence().filter { !it.deleted && visibleColumnId(it.noteId) == destinationId }
        .maxOfOrNull(BoardPlacement::position) ?: -1L
    val changes = LinkedHashMap<String, BoardPlacement>(noteIds.size)
    val ceiling = Long.MAX_VALUE - noteIds.size
    if (last > ceiling) {
        // Make room only in the saturated suffix, leaving other placements' clocks untouched.
        var maximum = ceiling
        val liveIds = placements.values.filterNot(BoardPlacement::deleted).map(BoardPlacement::noteId)
        for (id in orderedNoteIds(liveIds, destinationId).asReversed()) {
            val row = placements.getValue(id)
            if (row.position <= maximum) break
            if (revision <= row.revision) return null
            // Use a real unassigned placement if this row was dangling from another deleted column.
            changes[id] = row.copy(columnId = destinationId, position = maximum--, revision = revision)
        }
    }
    val base = minOf(last, ceiling)
    noteIds.forEachIndexed { index, id ->
        changes[id] = BoardPlacement(id, destinationId, base + index + 1L, revision)
    }
    return changes
}
