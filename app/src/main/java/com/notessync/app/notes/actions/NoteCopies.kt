package com.notessync.app.notes.actions

import com.notessync.app.data.drawing.replaceDrawing
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.data.local.entity.expectedDigest
import com.notessync.app.data.subtasks.replaceSubtasks
import com.notessync.app.sync.core.Hashing
import com.notessync.app.ui.calendar.CalendarOccurrence
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

// A new copy has its own attachment IDs and cannot recover the source's unfinished transfer.
internal suspend fun captureAttachmentsForCopy(db: AppDatabase, sourceId: Long): List<AttachmentEntity>? =
    withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()
        val rows = db.attachmentDao().getByNoteId(sourceId).sortedBy { it.id }
        val available = rows.all { attachment ->
            val expected = attachment.expectedDigest() ?: return@all true
            val file = File(attachment.filePath)
            file.isFile && file.length() == attachment.sizeBytes && file.inputStream().use { input ->
                Hashing.sha256Hex(input, attachment.sizeBytes) { job.ensureActive() } == expected
            }
        }
        if (available) rows else null
    }

/** Copy within the caller's transaction, after checking the fresh parent and access. */
internal suspend fun copyNoteInTransaction(db: AppDatabase, sourceId: Long, sourceSyncId: String,
    notebookId: Long?, copySyncId: String, now: Long, attachments: List<AttachmentEntity>,
    destination: CalendarOccurrence? = null): Long {
    val newId = db.noteDao().copyNote(sourceId, sourceSyncId, notebookId, copySyncId, now,
        destination?.day, destination?.minute)
    if (newId <= 0) return newId
    db.tagDao().copyNoteTags(sourceId, newId)
    attachments.forEach {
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
