package com.notessync.app.sync.core

import com.notessync.app.notes.board.BoardPayloads
import com.notessync.app.notes.board.BoardRevision
import com.notessync.app.notes.board.BoardTemplatePayload
import com.notessync.app.notes.board.valid
import com.notessync.app.sync.protocol.WorkspaceChanges

private val stableObjectId = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")

internal fun validateWorkspaceChanges(workspace: WorkspaceChanges) {
    val owners = HashSet<String>()
    val objectIds = HashSet<String>()
    val noteIds = HashSet<String>()
    val templateIds = HashSet<String>()
    for (book in workspace.notebooks) {
        require(validSyncParent(book.notebookSyncId) && owners.add(book.notebookSyncId))
        book.mode?.let { require(validRevision(it.revision)) }
        for (entry in book.objects) {
            require(stableObjectId.matches(entry.id) && objectIds.add(entry.id) &&
                entry.name.isNotBlank() && entry.name.length <= 120 && validRevision(entry.revision))
            entry.boardPayload?.let(BoardPayloads::decode)
        }
        val factKeys = HashSet<Triple<String?, String, String>>()
        for (entry in book.facts) {
            require((entry.objectId == null || stableObjectId.matches(entry.objectId)) && entry.fact.valid() &&
                factKeys.add(Triple(entry.objectId, entry.fact.noteId, entry.fact.columnId)))
        }
        for (entry in book.assignments) {
            require(validSyncParent(entry.noteSyncId) && noteIds.add(entry.noteSyncId) &&
                (entry.objectId == null || stableObjectId.matches(entry.objectId)) && validRevision(entry.revision))
        }
    }
    for (template in workspace.templates) {
        require(templateIds.add(template.id))
        BoardTemplatePayload.decode(template.id, template.payload)
    }
}

private fun validSyncParent(id: String) = id.isNotBlank() && id.length <= 160
private fun validRevision(revision: BoardRevision) =
    revision.counter > 0 && stableObjectId.matches(revision.replicaId)
