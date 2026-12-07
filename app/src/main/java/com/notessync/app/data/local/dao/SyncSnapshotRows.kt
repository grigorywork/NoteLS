package com.notessync.app.data.local.dao

import androidx.room.Embedded
import com.notessync.app.data.local.entity.NoteEntity

/** Read projections only: no schema or persisted fields are added. */
data class SyncNoteRow(@Embedded val note: NoteEntity, val linkedNotebookSyncId: String?,
    val linkedNotebookDiary: Boolean = false, val linkedDrawingData: String = "")
data class SyncTagRow(val noteId: Long, val name: String)
data class SyncNoteState(val id: Long, val updatedAt: Long, val isPurged: Boolean)
data class SyncNotePageKey(val id: Long, val updatedAt: Long, val notebookId: Long?,
    val linkedNotebookSyncId: String?, val linkedNotebookDiary: Boolean, val textBytes: Long)
