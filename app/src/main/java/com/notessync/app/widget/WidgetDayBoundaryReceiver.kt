package com.notessync.app.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.withTimeout

/** Explicit private PI can cold-start a finite update; no service, polling or wakeup alarm. */
class WidgetDayBoundaryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != WidgetDayBoundary.ACTION) return
        val pending = goAsync() ?: return
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try { withTimeout(8_000) {
                val month = CalendarWidgetProvider.refreshAll(app)
                val finished = CompletableDeferred<Unit>()
                WeeklyWidgetUpdates.request(app) { finished.complete(Unit) }
                finished.await()
                month.joinAll()
            } } catch (_: Exception) {
                // Ordinary host/data/foreground events remain available after an interrupted render.
            } finally {
                try { WidgetDayBoundary.schedule(app) } finally { pending.finish() }
            }
        }
    }
}
