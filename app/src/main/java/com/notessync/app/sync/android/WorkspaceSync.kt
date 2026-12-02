package com.notessync.app.sync.android

import androidx.room.withTransaction
import com.notessync.app.data.board.BoardStageFactPayload
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.dao.BoardTemplateEntity
import com.notessync.app.data.local.dao.WorkspaceSyncRow
import com.notessync.app.data.local.entity.NotebookObjectAssignmentEntity
import com.notessync.app.data.local.entity.NotebookObjectEntity
import com.notessync.app.data.local.entity.NotebookObjectModeEntity
import com.notessync.app.notes.board.BoardPayloads
import com.notessync.app.notes.board.BoardRevision
import com.notessync.app.notes.board.BoardTemplatePayload
import com.notessync.app.notes.board.boardFactOrder
import com.notessync.app.sync.protocol.BoardTemplateDto
import com.notessync.app.sync.protocol.NotebookBoardFactDto
import com.notessync.app.sync.protocol.NotebookObjectAssignmentDto
import com.notessync.app.sync.protocol.NotebookObjectDto
import com.notessync.app.sync.protocol.NotebookWorkspaceDto
import com.notessync.app.sync.protocol.WorkspaceChanges
import com.notessync.app.sync.protocol.WorkspaceModeDto
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal fun captureWorkspaceChanges(snapshot: List<WorkspaceSyncRow>): WorkspaceChanges? {
    val rows = snapshot.filter { it.kind >= 0 }
    if (rows.isEmpty()) return null
    val (templates, objects) = rows.partition { it.kind == 3 }
    return WorkspaceChanges(
        notebooks = objects.groupBy { requireNotNull(it.owner) }.map { (owner, group) ->
            NotebookWorkspaceDto(
                owner,
                mode = group.firstOrNull { it.kind == 0 }?.let { WorkspaceModeDto(it.flag, it.revision()) },
                objects = group.filter { it.kind == 1 }.map {
                    NotebookObjectDto(requireNotNull(it.id), requireNotNull(it.name), it.flag, it.revision(), it.payload)
                },
                assignments = group.filter { it.kind == 2 }.map {
                    NotebookObjectAssignmentDto(requireNotNull(it.id), it.parentObject, it.revision())
                },
                facts = group.filter { it.kind == 4 }.map {
                    NotebookBoardFactDto(it.parentObject, BoardStageFactPayload.decode(requireNotNull(it.payload)))
                }
            )
        },
        templates = templates.map { BoardTemplateDto(requireNotNull(it.id), requireNotNull(it.payload)) }
    )
}

private fun WorkspaceSyncRow.revision() = BoardRevision(counter, requireNotNull(replica))

internal suspend fun AppDatabase.applyWorkspaceChanges(
    workspace: WorkspaceChanges?,
    incomingPurges: Set<String>
): Set<String> {
    if (workspace == null) return emptySet()
    val dao = notebookObjectDao()
    val changed = linkedSetOf<String>()
    for (book in workspace.notebooks) {
        var bookChanged = false
        book.mode?.let { mode ->
            bookChanged = updateWorkspace(book.notebookSyncId) { owner ->
                val local = dao.mode(owner)
                val wins = local == null || compareValuesBy(
                    mode, WorkspaceModeDto(local.enabled, BoardRevision(local.revisionCounter, local.revisionReplicaId)),
                    WorkspaceModeDto::revision, WorkspaceModeDto::enabled
                ) > 0
                if (wins) dao.putMode(NotebookObjectModeEntity(owner, mode.enabled, mode.revision.counter, mode.revision.replicaId))
                wins
            }
        }
        for (group in book.objects.chunked(16)) {
            val updated = updateWorkspace(book.notebookSyncId) { owner ->
                val existing = dao.objectsByIds(group.map { it.id }).associateBy { it.id }
                var wrote = false
                for (entry in group) {
                    val local = existing[entry.id]
                    if (local != null && local.notebookId != owner) continue
                    val result = mergeObject(owner, local, entry)
                    if (local != result) {
                        dao.putObject(result)
                        wrote = true
                    }
                }
                wrote
            }
            bookChanged = bookChanged || updated
        }
        for (group in book.assignments.chunked(64)) {
            val updated = updateWorkspace(book.notebookSyncId) { owner ->
                val targets = dao.objectOwners(group.mapNotNull { it.objectId }.distinct()).associate { it.id to it.notebookId }
                val locals = dao.assignmentsByIds(group.map { it.noteSyncId }).associateBy { it.noteSyncId }
                val parents = notebookDao().getByIds(locals.values.map { it.notebookId }.distinct())
                    .associate { it.id to it.syncId }
                var wrote = false
                for (entry in group) {
                    if (entry.objectId != null && targets[entry.objectId] != owner) continue
                    val local = locals[entry.noteSyncId]
                    if (local != null && !assignmentWins(entry, book.notebookSyncId, local, parents[local.notebookId].orEmpty())) continue
                    dao.putAssignment(NotebookObjectAssignmentEntity(
                        entry.noteSyncId, owner, entry.objectId, entry.revision.counter, entry.revision.replicaId
                    ))
                    wrote = true
                }
                wrote
            }
            bookChanged = bookChanged || updated
        }
        for ((scope, facts) in book.facts.groupBy { it.objectId to it.fact.columnId }) {
            val (objectId, columnId) = scope
            for (group in facts.chunked(64)) {
                val updated = updateWorkspace(book.notebookSyncId) { owner ->
                    if (objectId != null && dao.objectOwners(listOf(objectId)).singleOrNull()?.notebookId != owner) {
                        return@updateWorkspace false
                    }
                    val storage = boardStageFactDao()
                    val noteIds = group.map { it.fact.noteId }.distinct()
                    val purged = storage.purgedNotes(noteIds).toHashSet()
                    val existing = storage.getForStage(owner, objectId.orEmpty(), columnId, noteIds)
                        .associateBy { it.noteSyncId }
                    val writes = group.mapNotNull { entry ->
                        val fact = entry.fact
                        if (fact.noteId in purged || fact.noteId in incomingPurges) return@mapNotNull null
                        val previous = existing[fact.noteId]
                        if (previous != null && boardFactOrder.compare(fact, BoardStageFactPayload.decode(previous.payload)) <= 0) {
                            return@mapNotNull null
                        }
                        BoardStageFactPayload.row(owner, objectId, fact)
                    }
                    if (writes.isNotEmpty()) storage.put(writes)
                    writes.isNotEmpty()
                }
                bookChanged = bookChanged || updated
            }
        }
        if (bookChanged) changed.add(book.notebookSyncId)
    }
    val templates = boardTemplateDao()
    for (item in workspace.templates) {
        currentCoroutineContext().ensureActive()
        val incoming = BoardTemplatePayload.decode(item.id, item.payload)
        withTransaction {
            val local = templates.get(item.id)
            val existing = local?.let { BoardTemplatePayload.decode(it.id, it.payload) }
            if (existing == null || compareValuesBy(incoming, existing, { it.deleted }, { it.revision }) > 0 ||
                (incoming.deleted == existing.deleted && incoming.revision == existing.revision && item.payload > local?.payload.orEmpty())) {
                templates.put(BoardTemplateEntity(item.id, item.payload))
            }
        }
    }
    return changed
}

private suspend fun AppDatabase.updateWorkspace(ownerSyncId: String, edit: suspend (Long) -> Boolean): Boolean {
    currentCoroutineContext().ensureActive()
    return withTransaction {
        val notebook = notebookDao().getBySyncId(ownerSyncId)
        if (notebook == null || notebook.isDiary || notebook.isDeleted) return@withTransaction false
        edit(notebook.id)
    }
}

private fun mergeObject(owner: Long, local: NotebookObjectEntity?, incoming: NotebookObjectDto): NotebookObjectEntity {
    val new = NotebookObjectEntity(incoming.id, owner, incoming.name, incoming.deleted,
        incoming.revision.counter, incoming.revision.replicaId, incoming.boardPayload)
    if (local == null) return new
    val metadata = maxOf(local, new, compareBy(
        NotebookObjectEntity::deleted,
        { BoardRevision(it.revisionCounter, it.revisionReplicaId) },
        NotebookObjectEntity::name
    ))
    val kept = local.boardPayload
    val received = incoming.boardPayload
    val board = when {
        kept == null -> received
        received == null || received == kept -> kept
        else -> BoardPayloads.merge(kept, received)
    }
    return metadata.copy(boardPayload = board)
}

private fun assignmentWins(
    incoming: NotebookObjectAssignmentDto,
    owner: String,
    local: NotebookObjectAssignmentEntity,
    localOwner: String
): Boolean {
    val revision = incoming.revision.compareTo(BoardRevision(local.revisionCounter, local.revisionReplicaId))
    if (revision != 0) return revision > 0
    val notebookOrder = owner.compareTo(localOwner)
    return if (notebookOrder != 0) notebookOrder > 0 else compareValues(incoming.objectId, local.objectId) > 0
}
