package com.notessync.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.time.Instant
import java.time.ZoneId

/** One inexact non-wakeup local-day boundary, only while a month/week widget is installed. */
internal object WidgetDayBoundary {
    const val ACTION = "com.notessync.app.widget.DAY_BOUNDARY"
    private var owner = java.lang.ref.WeakReference<Context>(null)
    private var scheduledAt: Long? = null
    internal fun next(now: Long, zone: ZoneId): Long = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        .plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    private fun intent(context: Context) = Intent(context, WidgetDayBoundaryReceiver::class.java)
        .setAction(ACTION).setData(Uri.parse("notels://widget/day-boundary"))

    @Synchronized fun schedule(context: Context): Boolean {
        val app = context.applicationContext
        if (owner.get() !== app) { owner = java.lang.ref.WeakReference(app); scheduledAt = null }
        val widgets = AppWidgetManager.getInstance(app)
        val installed = widgets.getAppWidgetIds(ComponentName(app, CalendarWidgetProvider::class.java)).isNotEmpty() ||
            widgets.getAppWidgetIds(ComponentName(app, WeeklyWidgetProvider::class.java)).isNotEmpty()
        val manager = app.getSystemService(AlarmManager::class.java)
        if (!installed) {
            PendingIntent.getBroadcast(app, 0, intent(app), PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let {
                manager.cancel(it); it.cancel()
            }
            scheduledAt = null
            return true
        }
        val at = next(System.currentTimeMillis(), ZoneId.systemDefault())
        if (scheduledAt == at) return true
        val pending = PendingIntent.getBroadcast(app, 0, intent(app), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return try {
            manager.set(AlarmManager.RTC, at, pending)
            scheduledAt = at
            true
        } catch (_: Exception) {
            // A real host/clock/foreground event retries. Never spin or claim the alarm was accepted.
            scheduledAt = null
            false
        }
    }
}
