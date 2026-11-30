package com.notessync.app.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.notessync.app.MainActivity
import com.notessync.app.data.local.AppDatabase

data class WidgetNoteRequest(val noteId: Long, val syncId: String, val sequence: Long)

object WidgetNoteLinks {
    private const val ACTION_OPEN = "com.notessync.app.widget.OPEN_NOTE"
    private const val ACTION_CREATE = "com.notessync.app.widget.CREATE_NOTE"
    private const val NOTE_ID = "widgetNoteId"
    private const val SYNC_ID = "widgetNoteSyncId"
    private val createUri = Uri.parse("notels://widgets/new-note")

    private fun activity(context: Context, action: String) = Intent(context, MainActivity::class.java)
        .setAction(action)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun intent(context: Context, widgetId: Int, id: Long, syncId: String) = activity(context, ACTION_OPEN)
        .setData(Uri.parse("notels://compact/$widgetId/note/$id/${Uri.encode(syncId)}"))
        .putExtras(fillIn(id, syncId))

    internal fun collectionTemplate(context: Context, widgetId: Int) = activity(context, ACTION_OPEN)
        .setData(Uri.parse("notels://widgets/notes/$widgetId"))

    internal fun fillIn(id: Long, syncId: String) = Intent().putExtra(NOTE_ID, id).putExtra(SYNC_ID, syncId)

    internal fun createIntent(context: Context) = activity(context, ACTION_CREATE).setData(createUri)

    internal fun createsNote(intent: Intent): Boolean = intent.action == ACTION_CREATE && intent.data == createUri

    fun read(intent: Intent, sequence: Long): WidgetNoteRequest? {
        if (intent.action != ACTION_OPEN) return null
        val id = intent.getLongExtra(NOTE_ID, -1)
        val syncId = intent.getStringExtra(SYNC_ID) ?: return null
        return if (id > 0 && syncId.length in 1..160 && syncId.isNotBlank()) WidgetNoteRequest(id, syncId, sequence) else null
    }
    suspend fun canOpen(context: Context, request: WidgetNoteRequest): Boolean {
        val snapshot = AppDatabase.get(context).noteDao().getEditorDates(request.noteId) ?: return false
        val access = snapshot.access
        return access.syncId == request.syncId && !access.isDeleted && !access.isPurged && !access.isProtected &&
            !access.notebookProtected && !snapshot.notebookDeleted && !snapshot.notebookMissing
    }
}
