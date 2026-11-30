package com.notessync.app.data.board

import android.content.Context
import androidx.room.withTransaction
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.entity.ObjectBoardEntity
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.notes.NotebookTarget
import com.notessync.app.notes.board.BoardPayload
import com.notessync.app.notes.board.BoardPayloads
import com.notessync.app.notes.board.BoardPlacement
import com.notessync.app.notes.board.BoardRevision
import com.notessync.app.notes.board.ObjectBoard
import com.notessync.app.security.ProtectionSession
import com.notessync.app.sync.auto.SyncIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class ObjectBoardStore(private val context: Context, private val db: AppDatabase) {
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
            val task = card?.let { db.noteDao().getTaskMetadata(it.id) }
            val protection = ProtectionSession.state.value
            if (!active() || !NotebookTarget(expected.id, expected.syncId).allows(owner, protection) ||
                owner.isProtected != expected.isProtected || owner.passwordHash != expected.passwordHash ||
                owner.passwordSalt != expected.passwordSalt) return@withTransaction false
            if (card != null && (task?.isTask != true || access == null || access.notebookId != owner.id || access.notebookDiary ||
                    !access.allowed(card.id, card.syncId, protection))) return@withTransaction false
            val board = if (row == null && enable) ObjectBoard()
                else (row?.let { BoardPayloads.decode(it.payload) } as? BoardPayload.Editable)?.board
                    ?: return@withTransaction false
            val payload = BoardPayloads.encode(command(board, board.nextRevision(replica)))
            if (row?.payload != payload) db.objectBoardDao().put(ObjectBoardEntity(expected.id, payload))
            true
        }
    }
}

/** Called only while the note insertion and its checked parent are in the same transaction. */
internal suspend fun placeNewTask(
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
