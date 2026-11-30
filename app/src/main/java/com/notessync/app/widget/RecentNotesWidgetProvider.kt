package com.notessync.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import androidx.room.InvalidationTracker
import com.notessync.app.R
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.i18n.UiCatalog
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class RecentNotesWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val language = SettingsRepository.get(context).state.value.uiLanguage
        ids.forEach { id -> manager.updateAppWidget(id, recentNotesWidgetViews(context, id, language)) }
        RecentNotesWidgetUpdates.startIfPresent(context)
    }

    override fun onDisabled(context: Context) {
        RecentNotesWidgetUpdates.stop()
    }
}

@Suppress("DEPRECATION") // The RemoteViews service also supplies collections on Android 8–11.
internal fun recentNotesWidgetViews(context: Context, widgetId: Int, language: UiLanguage,
    listAvailable: Boolean = true): RemoteViews =
    RemoteViews(context.packageName, R.layout.widget_recent_notes).apply {
        if (listAvailable) {
            val adapter = Intent(context, RecentNotesWidgetService::class.java)
                .setData(Uri.parse("notels://widgets/notes/$widgetId"))
            setViewVisibility(R.id.recent_notes_list, View.VISIBLE)
            setRemoteAdapter(R.id.recent_notes_list, adapter)
            setEmptyView(R.id.recent_notes_list, R.id.recent_notes_empty)
            val open = PendingIntent.getActivity(
                context, widgetId, WidgetNoteLinks.collectionTemplate(context, widgetId), PendingIntent.FLAG_MUTABLE
            )
            setPendingIntentTemplate(R.id.recent_notes_list, open)
        } else {
            setViewVisibility(R.id.recent_notes_list, View.GONE)
            setViewVisibility(R.id.recent_notes_empty, View.VISIBLE)
        }
        setTextViewText(R.id.recent_notes_empty, UiCatalog.translate(language, "Пока нет записей"))
        val create = PendingIntent.getActivity(
            context, widgetId, WidgetNoteLinks.createIntent(context), PendingIntent.FLAG_IMMUTABLE
        )
        setOnClickPendingIntent(R.id.recent_notes_add, create)
        setContentDescription(R.id.recent_notes_add, UiCatalog.translate(language, "Новая заметка"))
    }

/** Revalidates collection data only on database and language changes while a widget exists. */
internal object RecentNotesWidgetUpdates {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var observer: Job? = null

    @Synchronized
    @Suppress("DEPRECATION")
    fun startIfPresent(context: Context) {
        val app = context.applicationContext
        val manager = AppWidgetManager.getInstance(app)
        val component = ComponentName(app, RecentNotesWidgetProvider::class.java)
        if (manager.getAppWidgetIds(component).isEmpty()) {
            stop()
            return
        }
        if (observer?.isActive == true) return
        observer = scope.launch {
            val settings = SettingsRepository.get(app)
            val language = settings.state.map { it.uiLanguage }.distinctUntilChanged()
            var displayedLanguage: UiLanguage? = null
            try {
                combine(databaseChanges(AppDatabase.get(app)), language) { _, value -> value }
                    .collect { updatedLanguage ->
                        val ids = manager.getAppWidgetIds(component)
                        if (updatedLanguage != displayedLanguage) {
                            ids.forEach { id -> manager.updateAppWidget(id, recentNotesWidgetViews(app, id, updatedLanguage)) }
                            displayedLanguage = updatedLanguage
                        }
                        if (ids.isNotEmpty()) manager.notifyAppWidgetViewDataChanged(ids, R.id.recent_notes_list)
                    }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Clear any launcher-side row snapshot if the observer stops unexpectedly.
                manager.getAppWidgetIds(component).forEach { id ->
                    runCatching {
                        manager.updateAppWidget(id,
                            recentNotesWidgetViews(app, id, settings.state.value.uiLanguage, listAvailable = false))
                    }
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        observer?.cancel()
        observer = null
    }

    private fun databaseChanges(db: AppDatabase) = callbackFlow {
        val changes = object : InvalidationTracker.Observer("notes", "notebooks") {
            override fun onInvalidated(tables: Set<String>) { trySend(Unit) }
        }
        db.invalidationTracker.addObserver(changes)
        trySend(Unit)
        awaitClose { db.invalidationTracker.removeObserver(changes) }
    }.conflate()
}
