package com.notessync.app.data.board

import androidx.sqlite.db.SupportSQLiteDatabase
import com.notessync.app.notes.board.BoardPayloads
import com.notessync.app.notes.board.isBoardUuid

internal fun validateNotebookObjectSnapshot(db: SupportSQLiteDatabase, cancelled: () -> Unit) {
    val invalid = """
        SELECT 1 FROM notebook_object_modes m
        JOIN notebooks n ON n.id = m.notebookId
        WHERE n.isDiary != 0 OR typeof(m.enabled) != 'integer' OR m.enabled NOT IN (0, 1)
           OR typeof(m.revisionCounter) != 'integer' OR m.revisionCounter < 1
           OR typeof(m.revisionReplicaId) != 'text' OR length(m.revisionReplicaId) != 36
        UNION ALL
        SELECT 1 FROM notebook_objects o
        JOIN notebooks n ON n.id = o.notebookId
        WHERE n.isDiary != 0 OR typeof(o.deleted) != 'integer' OR o.deleted NOT IN (0, 1)
           OR typeof(o.id) != 'text' OR length(o.id) != 36
           OR typeof(o.name) != 'text' OR length(CAST(o.name AS BLOB)) NOT BETWEEN 1 AND 480
           OR typeof(o.revisionCounter) != 'integer' OR o.revisionCounter < 1
           OR typeof(o.revisionReplicaId) != 'text' OR length(o.revisionReplicaId) != 36
           OR (o.boardPayload IS NOT NULL AND (
               typeof(o.boardPayload) != 'text' OR length(CAST(o.boardPayload AS BLOB))
                   NOT BETWEEN 1 AND ${BoardPayloads.MAX_BYTES}))
        UNION ALL
        SELECT 1 FROM notebook_object_assignments a
        JOIN notebooks n ON n.id = a.notebookId
        LEFT JOIN notebook_objects o ON o.id = a.objectId AND o.notebookId = a.notebookId
        WHERE n.isDiary != 0 OR (a.objectId IS NOT NULL AND o.id IS NULL)
           OR typeof(a.noteSyncId) != 'text' OR length(CAST(a.noteSyncId AS BLOB)) NOT BETWEEN 1 AND 640
           OR typeof(a.revisionCounter) != 'integer' OR a.revisionCounter < 1
           OR typeof(a.revisionReplicaId) != 'text' OR length(a.revisionReplicaId) != 36
        LIMIT 1
    """
    db.query(invalid).use { require(!it.moveToFirst()) }
    db.query("SELECT revisionReplicaId FROM notebook_object_modes").use { cursor ->
        while (cursor.moveToNext()) {
            cancelled()
            require(isBoardUuid(cursor.getString(0)))
        }
    }
    db.query("SELECT id, name, revisionReplicaId FROM notebook_objects").use { cursor ->
        while (cursor.moveToNext()) {
            cancelled()
            val name = cursor.getString(1)
            require(isBoardUuid(cursor.getString(0)) && name.isNotBlank() && name.length <= 120 &&
                isBoardUuid(cursor.getString(2)))
        }
    }
    db.query("SELECT noteSyncId, revisionReplicaId FROM notebook_object_assignments").use { cursor ->
        while (cursor.moveToNext()) {
            cancelled()
            val identity = cursor.getString(0)
            require(identity.isNotBlank() && identity.length <= 160 && isBoardUuid(cursor.getString(1)))
        }
    }
    db.query("SELECT boardPayload FROM notebook_objects WHERE boardPayload IS NOT NULL").use { cursor ->
        while (cursor.moveToNext()) {
            cancelled()
            BoardPayloads.decode(cursor.getString(0))
        }
    }
}
