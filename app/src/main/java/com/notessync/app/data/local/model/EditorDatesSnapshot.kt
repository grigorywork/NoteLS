package com.notessync.app.data.local.model

import androidx.room.Embedded
import com.notessync.app.security.ProtectionState

/** Committed timestamps and access flags; no document text or credentials. */
data class EditorDatesSnapshot(
    @Embedded val access: NoteAccess,
    val createdAt: Long,
    val updatedAt: Long,
    val dayKey: Long?,
    val calendarMinute: Int?,
    val notebookDeleted: Boolean,
    val notebookMissing: Boolean
) {
    fun allowed(id: Long, syncId: String, session: ProtectionState): Boolean =
        access.allowed(id, syncId, session) && !notebookDeleted && !notebookMissing

    internal fun isPublicNote(syncId: String): Boolean = access.syncId == syncId &&
        !access.isDeleted && !access.isPurged && !access.isProtected &&
        !access.notebookProtected && !access.notebookDiary && !notebookDeleted && !notebookMissing
}
