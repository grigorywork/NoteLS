package com.notessync.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews
import com.notessync.app.R

class CalendarButtonWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, calendarButtonViews(context))
    }
}

internal fun calendarButtonViews(context: Context): RemoteViews =
    RemoteViews(context.packageName, R.layout.widget_calendar_button).apply {
        val open = PendingIntent.getActivity(
            context, 0, CalendarOpenLinks.intent(context), PendingIntent.FLAG_IMMUTABLE
        )
        setOnClickPendingIntent(R.id.calendar_button, open)
    }
