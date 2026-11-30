package com.notessync.app.data.board

import android.content.Context
import androidx.room.withTransaction
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.entity.ObjectBoardEntity
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.data.drawing.replaceDrawing
import com.notessync.app.data.subtasks.replaceSubtasks
import com.notessync.app.notes.NotebookTarget
import com.notessync.app.notes.board.BoardPayload
import com.notessync.app.notes.board.BoardPayloads
import com.notessync.app.notes.board.BoardPlacement
import com.notessync.app.notes.board.BoardRevision
import com.notessync.app.notes.board.ObjectBoard
import com.notessync.app.reminders.AlarmReconciler
import com.notessync.app.security.ProtectionSession
import com.notessync.app.security.ProtectionState
import com.notessync.app.sync.auto.SyncIdentity
import com.notessync.app.ui.tasks.TaskCompletion
import com.notessync.app.widget.CalendarWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

internal class ObjectBoardStore(private val context: Context, private val db: AppDatabase) {
    suspend fun canOpen(expected: NotebookEntity, card: NoteCardEntry): Boolean = db.withTransaction {
        val owner = db.notebookDao().getById(expected.id) ?: return@withTransaction false
        val access = db.noteDao().getAccess(card.id) ?: return@withTransaction false
        val session = ProtectionSession.state.value
        sameOwner(expected, owner, session) && access.notebookId == owner.id &&
            access.allowed(card.id, card.syncId, session)
    }

    suspend fun edit(
        expected: NotebookEntity,
        active: () -> Boolean,
        card: NoteCardEntry? = null,
        enable: Boolean = false,
        command: (ObjectBoard, BoardRevision) -> ObjectBoard
    ): Boolean {
        val replica = withContext(Dispatchers.IO) { SyncIdentity.id(context) }
        return db.withTransaction {
            val owner = db.notebookDao().getById(expected.id) ?: return@withTransaction false
            val row = db.objectBoardDao().get(expected.id)
            val access = card?.let { db.noteDao().getAccess(it.id) }
            val protection = ProtectionSession.state.value
            if (!active() || !sameOwner(expected, owner, protection)) return@withTransaction false
            if (card != null && (access == null || access.notebookId != owner.id || access.notebookDiary ||
                    !access.allowed(card.id, card.syncId, protection))) return@withTransaction false
            val board = if (row == null && enable) ObjectBoard()
                else (row?.let { BoardPayloads.decode(it.payload) } as? BoardPayload.Editable)?.board
                    ?: return@withTransaction false
            val payload = BoardPayloads.encode(command(board, board.nextRevision(replica)))
            if (row?.payload != payload) db.objectBoardDao().put(ObjectBoardEntity(expected.id, payload))
            true
        }
    }

    suspend fun duplicate(expected: NotebookEntity, active: () -> Boolean, card: NoteCardEntry): Boolean {
        val replica = withContext(Dispatchers.IO) { SyncIdentity.id(context) }
        return db.withTransaction {
            val owner = db.notebookDao().getById(expected.id) ?: return@withTransaction false
            val access = db.noteDao().getAccess(card.id) ?: return@withTransaction false
            val row = db.objectBoardDao().get(owner.id) ?: return@withTransaction false
            val board = (BoardPayloads.decode(row.payload) as? BoardPayload.Editable)?.board ?: return@withTransaction false
            val protection = ProtectionSession.state.value
            if (!active() || !sameOwner(expected, owner, protection) || access.notebookId != owner.id ||
                !access.allowed(card.id, card.syncId, protection)) return@withTransaction false
            val source = db.noteDao().getById(card.id) ?: return@withTransaction false
            if (!active() || !sameOwner(expected, owner, ProtectionSession.state.value) ||
                !access.allowed(card.id, card.syncId, ProtectionSession.state.value)) return@withTransaction false
            val now = System.currentTimeMillis()
            val identity = UUID.randomUUID().toString()
            val copied = source.copy(id = 0, syncId = identity, createdAt = now, updatedAt = now, dirty = true,
                isCompleted = false, taskCompletedAt = null, reminderAt = null, taskElapsedMillis = 0,
                taskTimerStartedAt = null, taskCountdownMillis = 0, taskCountdownEndAt = null)
            val newId = db.noteDao().upsert(copied)
            db.tagDao().copyNoteTags(source.id, newId)
            db.attachmentDao().getByNoteId(source.id).forEach {
                db.attachmentDao().upsert(it.copy(id = 0, noteId = newId, syncId = UUID.randomUUID().toString()))
            }
            val subtasks = db.subtaskDao().get(source.id).map { row ->
                row.item().copy(elapsedMillis = 0, startedAt = null, countdownMillis = 0,
                    countdownEndAt = null, countdownFinishedAt = null)
            }
            if (subtasks.isNotEmpty()) replaceSubtasks(db, newId, subtasks)
            db.drawingDao().get(source.id)?.let { replaceDrawing(db, newId, it.data) }
            val column = board.visibleColumnId(source.syncId)
            val next = board.putPlacement(BoardPlacement(identity, column, board.nextCardPosition(column), board.nextRevision(replica)))
            db.objectBoardDao().put(ObjectBoardEntity(owner.id, BoardPayloads.encode(next)))
            true
        }
    }

    suspend fun toggleCompletion(expected: NotebookEntity, active: () -> Boolean, card: NoteCardEntry,
        moveToColumn: Boolean = false, columnId: String? = null): Boolean {
        val replica = if (moveToColumn) withContext(Dispatchers.IO) { SyncIdentity.id(context) } else null
        val changed = db.withTransaction {
            val owner = db.notebookDao().getById(expected.id) ?: return@withTransaction false
            val access = db.noteDao().getAccess(card.id) ?: return@withTransaction false
            val note = db.noteDao().getById(card.id) ?: return@withTransaction false
            val session = ProtectionSession.state.value
            if (!active() || !sameOwner(expected, owner, session) || access.notebookId != owner.id ||
                !access.allowed(card.id, card.syncId, session) || !note.isTask || note.isCompleted != card.isCompleted)
                return@withTransaction false
            if (moveToColumn) {
                if (!note.isCompleted) return@withTransaction false
                val row = db.objectBoardDao().get(owner.id) ?: return@withTransaction false
                val board = (BoardPayloads.decode(row.payload) as? BoardPayload.Editable)?.board ?: return@withTransaction false
                if (columnId != null && board.columns[columnId]?.deleted != false) return@withTransaction false
                val moved = board.putPlacement(BoardPlacement(note.syncId, columnId, board.nextCardPosition(columnId),
                    board.nextRevision(requireNotNull(replica))))
                db.objectBoardDao().put(ObjectBoardEntity(owner.id, BoardPayloads.encode(moved)))
            }
            if (note.reminderAt != null || note.taskCountdownEndAt != null) AlarmReconciler.requireRecovery(context)
            db.noteDao().update(TaskCompletion.toggle(note))
            true
        }
        if (changed) {
            runCatching { AlarmReconciler.refreshNotes(context, db, setOf(card.id)) }
            CalendarWidgetProvider.refreshAll(context)
        }
        return changed
    }

    private fun sameOwner(expected: NotebookEntity, current: NotebookEntity, protection: ProtectionState): Boolean =
        NotebookTarget(expected.id, expected.syncId).allows(current, protection) &&
            current.isProtected == expected.isProtected && current.passwordHash == expected.passwordHash &&
            current.passwordSalt == expected.passwordSalt
}

/** Called only while the note insertion and its checked parent are in the same transaction. */
internal suspend fun placeNewBoardEntry(
    db: AppDatabase, notebookId: Long, noteId: String, columnId: String, replicaId: String
) {
    val raw = db.objectBoardDao().get(notebookId)?.payload ?: return
    val board = (BoardPayloads.decode(raw) as? BoardPayload.Editable)?.board ?: return
    if (board.columns[columnId]?.deleted != false) return
    val position = board.nextCardPosition(columnId)
    val updated = board.putPlacement(BoardPlacement(noteId, columnId, position, board.nextRevision(replicaId)))
    db.objectBoardDao().put(ObjectBoardEntity(notebookId, BoardPayloads.encode(updated)))
}

internal fun ObjectBoard.nextCardPosition(columnId: String?): Long =
    (placements.values.filter { !it.deleted && visibleColumnId(it.noteId) == columnId }
        .maxOfOrNull { it.position } ?: -1L).let { if (it == Long.MAX_VALUE) it else it + 1 }
