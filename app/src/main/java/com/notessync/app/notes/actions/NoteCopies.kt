package com.notessync.app.notes.actions

import com.notessync.app.data.drawing.replaceDrawing
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.subtasks.replaceSubtasks
import com.notessync.app.ui.calendar.CalendarOccurrence
import java.util.UUID

/** Copy within the caller's transaction, after checking the fresh parent and access. */
internal suspend fun copyNoteInTransaction(db: AppDatabase, sourceId: Long, sourceSyncId: String,
    notebookId: Long?, copySyncId: String, now: Long, destination: CalendarOccurrence? = null): Long {
    val newId = db.noteDao().copyNote(sourceId, sourceSyncId, notebookId, copySyncId, now,
        destination?.day, destination?.minute)
    if (newId <= 0) return newId
    db.tagDao().copyNoteTags(sourceId, newId)
    db.attachmentDao().getByNoteId(sourceId).forEach {
        db.attachmentDao().upsert(it.copy(id = 0, noteId = newId, syncId = UUID.randomUUID().toString()))
    }
    val subtasks = db.subtaskDao().get(sourceId).map {
        it.item().copy(elapsedMillis = 0, startedAt = null, countdownMillis = 0,
            countdownEndAt = null, countdownFinishedAt = null)
    }
    if (subtasks.isNotEmpty()) replaceSubtasks(db, newId, subtasks)
    db.drawingDao().get(sourceId)?.let { replaceDrawing(db, newId, it.data) }
    return newId
}
