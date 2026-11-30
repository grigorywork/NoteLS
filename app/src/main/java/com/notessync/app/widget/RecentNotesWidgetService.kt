package com.notessync.app.widget

import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.notessync.app.R
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.model.RecentWidgetNote
import com.notessync.app.i18n.UiCatalog
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.notes.text.notePreviewText
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.ui.notes.md.MarkdownLite
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class RecentNotesWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = RecentNotesFactory(applicationContext)
}

internal class RecentNotesFactory(private val context: Context) : RemoteViewsService.RemoteViewsFactory {
    private var rows = emptyList<RecentWidgetNote>()
    private var language = UiLanguage.RUSSIAN

    override fun onCreate() = Unit

    override fun onDataSetChanged() {
        // A failed refresh must not keep previews which may have just become protected.
        rows = runCatching {
            runBlocking { withTimeout(2_000) { AppDatabase.get(context).noteDao().getRecentWidgetNotes() } }
        }.getOrDefault(emptyList())
        language = SettingsRepository.get(context).state.value.uiLanguage
    }

    override fun onDestroy() { rows = emptyList() }
    override fun getCount(): Int = rows.size
    override fun getViewAt(position: Int): RemoteViews? = rows.getOrNull(position)?.let { recentNoteRow(context, it, language) }
    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = rows.getOrNull(position)?.id ?: -1
    override fun hasStableIds(): Boolean = true
}

internal fun recentNoteRow(context: Context, note: RecentWidgetNote, language: UiLanguage): RemoteViews =
    RemoteViews(context.packageName, R.layout.widget_recent_note).apply {
        val title = notePreviewText(note.title.trim(), 120).ifBlank { UiCatalog.translate(language, "Без названия") }
        val preview = notePreviewText(MarkdownLite.parse(note.preview).text.trim(), 240)
        setTextViewText(R.id.recent_note_title, title)
        setTextViewText(R.id.recent_note_preview, preview)
        setViewVisibility(R.id.recent_note_preview, if (preview.isEmpty()) View.GONE else View.VISIBLE)
        setOnClickFillInIntent(R.id.recent_note_card, WidgetNoteLinks.fillIn(note.id, note.syncId))
    }
