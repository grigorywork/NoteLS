package com.notessync.app.data.board

import android.content.Context
import androidx.room.withTransaction
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.dao.NotebookObjectSummary
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.entity.NotebookObjectAssignmentEntity
import com.notessync.app.data.local.entity.NotebookObjectEntity
import com.notessync.app.data.local.entity.NotebookObjectModeEntity
import com.notessync.app.notes.NotebookTarget
import com.notessync.app.notes.board.BoardColumnRole
import com.notessync.app.notes.board.BoardPayload
import com.notessync.app.notes.board.BoardPayloads
import com.notessync.app.notes.board.BoardPlacement
import com.notessync.app.security.ProtectionSession
import com.notessync.app.sync.auto.SyncIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

internal class NotebookObjectStore(private val context: Context, private val db: AppDatabase) {
    private val objects = db.notebookObjectDao()

    suspend fun setMode(notebook: NotebookEntity, enabled: Boolean, active: () -> Boolean): Boolean {
        val replicaId = replica()
        return db.withTransaction {
            val stored = db.notebookDao().getById(notebook.id)
            val current = objects.mode(notebook.id)
            if (!active() || !allows(notebook, stored)) return@withTransaction false
            if ((current?.enabled ?: false) != enabled) {
                objects.putMode(NotebookObjectModeEntity(
                    notebook.id, enabled, nextCounter(current?.revisionCounter), replicaId
                ))
            }
            true
        }
    }

    suspend fun create(notebook: NotebookEntity, name: String, active: () -> Boolean): NotebookObjectSummary? {
        val title = name.trim().takeIf { it.isNotEmpty() && it.length <= 120 } ?: return null
        val replicaId = replica()
        val id = UUID.randomUUID().toString()
        return db.withTransaction {
            val stored = db.notebookDao().getById(notebook.id)
            val mode = objects.mode(notebook.id)
            if (!active() || mode?.enabled != true || !allows(notebook, stored)) return@withTransaction null
            objects.putObject(NotebookObjectEntity(id, notebook.id, title, false, 1, replicaId))
            NotebookObjectSummary(id, title)
        }
    }

    suspend fun move(
        notebook: NotebookEntity,
        noteId: Long,
        noteSyncId: String,
        destinationId: String?,
        expectedSourceId: String? = null,
        active: () -> Boolean
    ): Boolean {
        if (noteSyncId.isBlank() || noteSyncId.length > 160) return false
        val replicaId = replica()
        return db.withTransaction {
            val stored = db.notebookDao().getById(notebook.id)
            val mode = objects.mode(notebook.id)
            val target = destinationId?.let { objects.get(notebook.id, it) }
            val note = db.noteDao().getAccess(noteId) ?: return@withTransaction false
            val current = objects.assignment(noteSyncId)
            val previous = current?.takeIf { it.notebookId == notebook.id && it.objectId != destinationId }
                ?.objectId?.let { objects.get(notebook.id, it) }
            if (!active() || mode?.enabled != true || !allows(notebook, stored) ||
                (destinationId != null && target?.deleted != false) ||
                (expectedSourceId != null && (current == null || current.notebookId != notebook.id || current.objectId != expectedSourceId)) ||
                note.notebookId != notebook.id ||
                !note.allowed(noteId, noteSyncId, ProtectionSession.state.value)
            ) return@withTransaction false
            if (current == null || current.notebookId != notebook.id || current.objectId != destinationId) {
                previous?.let { source ->
                    val raw = source.boardPayload ?: return@let
                    val board = (BoardPayloads.decode(raw) as? BoardPayload.Editable)?.board
                    if (board != null && board.placements[noteSyncId]?.deleted == false) {
                        val moved = board.putPlacement(BoardPlacement(
                            noteSyncId, null, 0, board.nextRevision(replicaId), deleted = true
                        ))
                        objects.updateBoard(notebook.id, source.id, BoardPayloads.encode(moved))
                    }
                }
                target?.let { destination ->
                    val raw = destination.boardPayload ?: return@let
                    val board = (BoardPayloads.decode(raw) as? BoardPayload.Editable)?.board
                    if (board != null) {
                        val queue = board.visibleColumns().firstOrNull { it.role == BoardColumnRole.QUEUE }?.id
                        if (queue != null || board.placements[noteSyncId]?.deleted == false) {
                            val moved = board.placeAtEnd(noteSyncId, queue, board.nextRevision(replicaId))
                            if (moved != board) objects.updateBoard(notebook.id, destination.id, BoardPayloads.encode(moved))
                        }
                    }
                }
                objects.putAssignment(NotebookObjectAssignmentEntity(
                    noteSyncId, notebook.id, destinationId, nextCounter(current?.revisionCounter), replicaId
                ))
            }
            true
        }
    }

    private fun allows(expected: NotebookEntity, stored: NotebookEntity?): Boolean =
        stored != null && NotebookTarget(expected.id, expected.syncId).allows(stored, ProtectionSession.state.value) &&
            stored.isProtected == expected.isProtected && stored.passwordHash == expected.passwordHash &&
            stored.passwordSalt == expected.passwordSalt

    private suspend fun replica() = withContext(Dispatchers.IO) { SyncIdentity.id(context) }

    private fun nextCounter(previous: Long?): Long {
        val current = previous ?: 0L
        check(current < Long.MAX_VALUE)
        return current + 1
    }
}
