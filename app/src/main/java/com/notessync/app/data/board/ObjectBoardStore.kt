package com.notessync.app.data.board

import android.content.Context
import androidx.room.withTransaction
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.entity.NotebookObjectAssignmentEntity
import com.notessync.app.data.local.entity.ObjectBoardEntity
import com.notessync.app.data.local.model.NoteAccess
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.data.drawing.replaceDrawing
import com.notessync.app.data.subtasks.replaceSubtasks
import com.notessync.app.notes.NotebookTarget
import com.notessync.app.notes.board.BoardPayload
import com.notessync.app.notes.board.BoardPayloads
import com.notessync.app.notes.board.BoardRevision
import com.notessync.app.notes.board.BoardStageFact
import com.notessync.app.notes.board.ObjectBoard
import com.notessync.app.notes.board.boardFactOrder
import com.notessync.app.reminders.AlarmReconciler
import com.notessync.app.security.ProtectionSession
import com.notessync.app.security.ProtectionState
import com.notessync.app.sync.auto.SyncIdentity
import com.notessync.app.ui.tasks.TaskCompletion
import com.notessync.app.widget.CalendarWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.UUID

internal class ObjectBoardStore(private val context: Context, private val db: AppDatabase) {
    fun observeFacts(owner: NotebookEntity, objectId: String?, protection: ProtectionState) =
        db.boardStageFactDao().observe(
            owner.id, owner.syncId, objectId.orEmpty(), owner.id in protection.notebookIds, protection.taskSyncIds.toList()
        ).distinctUntilChanged().map { rows -> rows.map(BoardStageFactPayload::decode) }.flowOn(Dispatchers.Default)

    suspend fun saveFact(
        expected: NotebookEntity,
        active: () -> Boolean,
        card: NoteCardEntry,
        objectId: String?,
        columnId: String,
        expectedFact: BoardStageFact?,
        date: Long?,
        recipient: String,
        comment: String
    ): Boolean {
        val replica = withContext(Dispatchers.IO) { SyncIdentity.id(context) }
        return db.withTransaction {
            val owner = db.notebookDao().getById(expected.id) ?: return@withTransaction false
            val board = readBoard(owner.id, objectId) ?: return@withTransaction false
            val access = db.noteDao().getAccess(card.id) ?: return@withTransaction false
            val task = db.noteDao().getTaskMetadata(card.id)
            val member = isMember(owner.id, card.syncId, objectId)
            val dao = db.boardStageFactDao()
            val row = dao.get(owner.id, objectId.orEmpty(), card.syncId, columnId)
            val imported = board.facts["${card.syncId}/$columnId"]
            val current = listOfNotNull(row?.let { BoardStageFactPayload.decode(it.payload) }, imported)
                .maxWithOrNull(boardFactOrder)
            val protection = ProtectionSession.state.value
            if (!active() || !member || !sameOwner(expected, owner, protection) ||
                !access.canUseCard(card, owner.id, protection) || task?.isTask != true ||
                board.columns[columnId]?.deleted != false || current != expectedFact
            ) return@withTransaction false
            if (current?.dateEpochDay == date && current?.recipient.orEmpty() == recipient &&
                current?.comment.orEmpty() == comment
            ) return@withTransaction true
            val counter = current?.revision?.counter ?: 0L
            if (counter == Long.MAX_VALUE) return@withTransaction false
            val value = BoardStageFact(card.syncId, columnId, date, recipient, comment, BoardRevision(counter + 1, replica))
            dao.put(BoardStageFactPayload.row(owner.id, objectId, value))
            true
        }
    }

    suspend fun canOpen(expected: NotebookEntity, card: NoteCardEntry, objectId: String? = null): Boolean = db.withTransaction {
        val owner = db.notebookDao().getById(expected.id) ?: return@withTransaction false
        val access = db.noteDao().getAccess(card.id) ?: return@withTransaction false
        val member = isMember(owner.id, card.syncId, objectId)
        val session = ProtectionSession.state.value
        member && sameOwner(expected, owner, session) && access.canUseCard(card, owner.id, session)
    }

    suspend fun edit(
        expected: NotebookEntity,
        active: () -> Boolean,
        card: NoteCardEntry? = null,
        objectId: String? = null,
        command: (ObjectBoard, BoardRevision) -> ObjectBoard
    ): Boolean {
        val replica = withContext(Dispatchers.IO) { SyncIdentity.id(context) }
        return db.withTransaction {
            val owner = db.notebookDao().getById(expected.id) ?: return@withTransaction false
            val board = readBoard(owner.id, objectId) ?: return@withTransaction false
            val access = card?.let { db.noteDao().getAccess(it.id) }
            val member = card == null || isMember(owner.id, card.syncId, objectId)
            val protection = ProtectionSession.state.value
            if (!active() || !member || !sameOwner(expected, owner, protection)) return@withTransaction false
            if (card != null && access?.canUseCard(card, owner.id, protection) != true) return@withTransaction false
            val updated = command(board, board.nextRevision(replica))
            if (updated != board) writeBoard(owner.id, objectId, updated)
            true
        }
    }

    suspend fun duplicate(expected: NotebookEntity, active: () -> Boolean, card: NoteCardEntry, objectId: String? = null): Boolean {
        val replica = withContext(Dispatchers.IO) { SyncIdentity.id(context) }
        val hasCalendarDate = db.withTransaction {
            val owner = db.notebookDao().getById(expected.id) ?: return@withTransaction null
            val access = db.noteDao().getAccess(card.id) ?: return@withTransaction null
            val board = readBoard(owner.id, objectId) ?: return@withTransaction null
            val member = isMember(owner.id, card.syncId, objectId)
            val protection = ProtectionSession.state.value
            if (!active() || !member || !sameOwner(expected, owner, protection) ||
                !access.canUseCard(card, owner.id, protection)) return@withTransaction null
            val now = System.currentTimeMillis()
            val identity = UUID.randomUUID().toString()
            val newId = db.noteDao().copyBoardNote(card.id, card.syncId, owner.id, identity, now)
            if (newId <= 0) return@withTransaction null
            db.tagDao().copyNoteTags(card.id, newId)
            db.attachmentDao().getByNoteId(card.id).forEach {
                db.attachmentDao().upsert(it.copy(id = 0, noteId = newId, syncId = UUID.randomUUID().toString()))
            }
            val subtasks = db.subtaskDao().get(card.id).map { row ->
                row.item().copy(elapsedMillis = 0, startedAt = null, countdownMillis = 0,
                    countdownEndAt = null, countdownFinishedAt = null)
            }
            if (subtasks.isNotEmpty()) replaceSubtasks(db, newId, subtasks)
            db.drawingDao().get(card.id)?.let { replaceDrawing(db, newId, it.data) }
            val column = board.visibleColumnId(card.syncId)
            val next = board.placeAtEnd(identity, column, board.nextRevision(replica))
            writeBoard(owner.id, objectId, next)
            if (objectId != null) db.notebookObjectDao().putAssignment(
                NotebookObjectAssignmentEntity(identity, owner.id, objectId, 1, replica)
            )
            !owner.isProtected && !access.isProtected && db.noteDao().getCalendarDay(newId) != null
        } ?: return false
        if (hasCalendarDate) runCatching { CalendarWidgetProvider.refreshAll(context) }
        return true
    }

    suspend fun toggleCompletion(expected: NotebookEntity, active: () -> Boolean, card: NoteCardEntry,
        moveToColumn: Boolean = false, columnId: String? = null, objectId: String? = null): Boolean {
        val replica = if (moveToColumn) withContext(Dispatchers.IO) { SyncIdentity.id(context) } else null
        val hasCalendarDate = db.withTransaction {
            val noteDao = db.noteDao()
            val owner = db.notebookDao().getById(expected.id) ?: return@withTransaction null
            val access = noteDao.getAccess(card.id) ?: return@withTransaction null
            val task = noteDao.getTaskMetadata(card.id) ?: return@withTransaction null
            val member = isMember(owner.id, card.syncId, objectId)
            if (!member) return@withTransaction null
            val session = ProtectionSession.state.value
            if (!active() || !sameOwner(expected, owner, session) || !access.canUseCard(card, owner.id, session) ||
                !task.isTask || task.isCompleted != card.isCompleted) return@withTransaction null
            val placement = if (moveToColumn) {
                if (!task.isCompleted) return@withTransaction null
                val board = readBoard(owner.id, objectId) ?: return@withTransaction null
                if (columnId != null && board.columns[columnId]?.deleted != false) return@withTransaction null
                board.placeAtEnd(task.syncId, columnId, board.nextRevision(requireNotNull(replica)))
            } else null
            if (task.reminderAt != null || task.taskCountdownEndAt != null) AlarmReconciler.requireRecovery(context)
            val freshSession = ProtectionSession.state.value
            if (!active() || !sameOwner(expected, owner, freshSession) ||
                !access.canUseCard(card, owner.id, freshSession)) return@withTransaction null
            val now = System.currentTimeMillis()
            val updated = TaskCompletion.toggle(task, now)
            val changed = noteDao.setBoardCompletion(task.id, task.syncId, owner.id, updated.isCompleted,
                updated.taskCompletedAt, updated.reminderAt, updated.taskElapsedMillis, updated.taskTimerStartedAt,
                updated.taskCountdownMillis, updated.taskCountdownEndAt, now) == 1
            if (!changed) return@withTransaction null
            if (updated.isCompleted) noteDao.pauseSubtasks(task.id, now)
            if (placement != null) writeBoard(owner.id, objectId, placement)
            !owner.isProtected && !access.isProtected && noteDao.getCalendarDay(task.id) != null
        } ?: return false
        try {
            AlarmReconciler.refreshNotes(context, db, setOf(card.id))
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (_: Exception) {
            // Durable alarm recovery can retry after a transient scheduler failure.
        } finally {
            if (hasCalendarDate) runCatching { CalendarWidgetProvider.refreshAll(context) }
        }
        return true
    }

    private fun sameOwner(expected: NotebookEntity, current: NotebookEntity, protection: ProtectionState): Boolean =
        NotebookTarget(expected.id, expected.syncId).allows(current, protection) &&
            current.isProtected == expected.isProtected && current.passwordHash == expected.passwordHash &&
            current.passwordSalt == expected.passwordSalt

    private suspend fun isMember(notebookId: Long, noteSyncId: String, objectId: String?): Boolean =
        objectId == null || db.notebookObjectDao().isMember(notebookId, noteSyncId, objectId)

    private suspend fun readBoard(notebookId: Long, objectId: String?): ObjectBoard? {
        val payload = if (objectId == null) {
            db.objectBoardDao().get(notebookId)?.payload
        } else {
            val dao = db.notebookObjectDao()
            val item = dao.get(notebookId, objectId) ?: return null
            if (item.deleted || dao.mode(notebookId)?.enabled != true) return null
            item.boardPayload
        }
        return editableBoard(payload)
    }

    private suspend fun writeBoard(notebookId: Long, objectId: String?, board: ObjectBoard) {
        val payload = BoardPayloads.encode(board)
        if (objectId == null) db.objectBoardDao().put(ObjectBoardEntity(notebookId, payload))
        else db.notebookObjectDao().updateBoard(notebookId, objectId, payload)
    }
}

private fun editableBoard(payload: String?): ObjectBoard? =
    if (payload == null) ObjectBoard() else (BoardPayloads.decode(payload) as? BoardPayload.Editable)?.board

private fun NoteAccess.canUseCard(card: NoteCardEntry, ownerId: Long, session: ProtectionState): Boolean =
    notebookId == ownerId && !notebookDiary && allowed(card.id, card.syncId, session)

/** Called only while the note insertion and its checked parent are in the same transaction. */
internal suspend fun placeNewBoardEntry(
    db: AppDatabase, notebookId: Long, noteId: String, columnId: String, replicaId: String,
    objectId: String? = null
) {
    if (objectId != null) {
        val dao = db.notebookObjectDao()
        val item = dao.get(notebookId, objectId)
        check(item != null && !item.deleted && dao.mode(notebookId)?.enabled == true)
        val board = editableBoard(item.boardPayload) ?: error("Unsupported object board")
        dao.putAssignment(NotebookObjectAssignmentEntity(noteId, notebookId, objectId, 1, replicaId))
        if (board.columns[columnId]?.deleted == false) {
            dao.updateBoard(notebookId, objectId, BoardPayloads.encode(
                board.placeAtEnd(noteId, columnId, board.nextRevision(replicaId))
            ))
        }
        return
    }
    val raw = db.objectBoardDao().get(notebookId)?.payload ?: return
    val board = (BoardPayloads.decode(raw) as? BoardPayload.Editable)?.board ?: return
    if (board.columns[columnId]?.deleted != false) return
    val updated = board.placeAtEnd(noteId, columnId, board.nextRevision(replicaId))
    db.objectBoardDao().put(ObjectBoardEntity(notebookId, BoardPayloads.encode(updated)))
}
