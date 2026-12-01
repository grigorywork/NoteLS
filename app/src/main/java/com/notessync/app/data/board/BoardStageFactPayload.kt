package com.notessync.app.data.board

import androidx.sqlite.db.SupportSQLiteDatabase
import com.notessync.app.data.json.JsonDepth
import com.notessync.app.data.local.dao.BoardStageFactEntity
import com.notessync.app.notes.board.BoardStageFact
import com.notessync.app.notes.board.isBoardUuid
import com.notessync.app.notes.board.valid
import kotlinx.serialization.json.Json

internal object BoardStageFactPayload {
    const val MAX_BYTES = 16 * 1024
    private val json = Json { encodeDefaults = true }

    fun row(notebookId: Long, objectId: String?, fact: BoardStageFact): BoardStageFactEntity {
        require(fact.valid())
        val payload = json.encodeToString(BoardStageFact.serializer(), fact)
        require(bounded(payload))
        return BoardStageFactEntity(notebookId, objectId.orEmpty(), fact.noteId, fact.columnId, payload)
    }

    fun decode(raw: String): BoardStageFact {
        require(bounded(raw))
        return json.decodeFromString(BoardStageFact.serializer(), JsonDepth.bounded(raw)).also {
            require(it.valid())
        }
    }

    private fun bounded(raw: String): Boolean =
        raw.isNotEmpty() && raw.length <= MAX_BYTES && raw.encodeToByteArray().size <= MAX_BYTES
}

internal fun validateBoardStageFactSnapshot(db: SupportSQLiteDatabase, cancelled: () -> Unit) {
    db.query(
        """SELECT 1 FROM board_stage_facts f
           JOIN notebooks n ON n.id = f.notebookId
           LEFT JOIN notebook_objects o ON o.id = f.boardId AND o.notebookId = f.notebookId
           WHERE n.isDiary != 0 OR (f.boardId != '' AND o.id IS NULL)
              OR typeof(f.boardId) != 'text'
              OR typeof(f.noteSyncId) != 'text' OR typeof(f.columnId) != 'text'
              OR typeof(f.payload) != 'text'
              OR length(CAST(f.payload AS BLOB)) NOT BETWEEN 1 AND ${BoardStageFactPayload.MAX_BYTES}
              OR EXISTS (SELECT 1 FROM notes WHERE syncId = f.noteSyncId AND isPurged = 1)
           LIMIT 1"""
    ).use { require(!it.moveToFirst()) }
    db.query("SELECT boardId, noteSyncId, columnId, payload FROM board_stage_facts").use { rows ->
        while (rows.moveToNext()) {
            cancelled()
            val boardId = rows.getString(0)
            require(boardId.isEmpty() || isBoardUuid(boardId))
            val fact = BoardStageFactPayload.decode(rows.getString(3))
            require(fact.noteId == rows.getString(1) && fact.columnId == rows.getString(2))
        }
    }
}
