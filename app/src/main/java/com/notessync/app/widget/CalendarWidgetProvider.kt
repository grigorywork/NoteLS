package com.notessync.app.widget

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.notessync.app.R
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.roundToInt

class CalendarWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val owned = installed(context, manager)
        holdBroadcast(ids.filter { it in owned }.mapNotNull { id ->
            runCatching { updateWidget(context, manager, id, restore = true) }.getOrNull()
        })
        WidgetDayBoundary.schedule(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        if (id in installed(context, manager)) holdBroadcast(listOf(updateWidget(context, manager, id)))
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val manager = AppWidgetManager.getInstance(context)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        when (intent.action) {
            ACTION_MONTH_PREV, ACTION_MONTH_NEXT -> {
                if (id !in installed(context, manager)) return
                val delta = if (intent.action == ACTION_MONTH_PREV) -1 else 1
                prefs(context).edit().putInt(keyMonth(id), (offset(context, id) + delta).coerceIn(-MAX_MONTHS, MAX_MONTHS))
                    .remove(keyDay(id)).apply()
                holdBroadcast(listOf(updateWidget(context, manager, id)))
            }
            ACTION_REFRESH -> holdBroadcast(refreshAll(context, restore = true))
            Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> {
                holdBroadcast(refreshAll(context, restore = true))
                WidgetDayBoundary.schedule(context)
            }
        }
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        prefs(context).edit().apply { ids.forEach { remove(keyMonth(it)); remove(keyDay(it)) } }.apply()
        synchronized(lock) {
            ids.forEach { id ->
                requests.remove(id)?.cancel()
                published.remove(id)
            }
        }
        WidgetDayBoundary.schedule(context)
    }

    override fun onDisabled(context: Context) { WidgetDayBoundary.schedule(context) }

    private fun holdBroadcast(jobs: List<Job>) {
        if (jobs.isEmpty()) return
        val result = goAsync() ?: return
        scope.launch {
            try { withTimeoutOrNull(7_000) { jobs.joinAll() } }
            finally { result.finish() }
        }
    }

    companion object {
        const val ACTION_MONTH_PREV = "com.notessync.app.widget.MONTH_PREV"
        const val ACTION_MONTH_NEXT = "com.notessync.app.widget.MONTH_NEXT"
        const val ACTION_REFRESH = "com.notessync.app.widget.REFRESH"
        const val EXTRA_DAY_KEY = "dayKey"
        private const val MAX_MONTHS = 1200
        private const val DB_LOAD_TIMEOUT_MS = 2_000L
        private const val EDIT_DEBOUNCE_MS = 750L

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val lock = Any()
        private val requests = mutableMapOf<Int, Job>()
        private val published = mutableMapOf<Int, Snapshot>()

        private data class Snapshot(val frame: MonthWidgetFrame, val days: Map<Long, WidgetDaySnapshot>)

        private fun prefs(context: Context) = context.getSharedPreferences("widget_calendar", Context.MODE_PRIVATE)
        private fun keyMonth(id: Int) = "month_offset_$id"
        private fun keyDay(id: Int) = "selected_day_$id"
        private fun offset(context: Context, id: Int) = prefs(context).getInt(keyMonth(id), 0).coerceIn(-MAX_MONTHS, MAX_MONTHS)
        private fun installed(context: Context, manager: AppWidgetManager) =
            manager.getAppWidgetIds(ComponentName(context, CalendarWidgetProvider::class.java))

        fun currentMonth(context: Context, id: Int): YearMonth = YearMonth.now().plusMonths(offset(context, id).toLong())

        fun selectDay(context: Context, id: Int, day: Long) {
            val manager = AppWidgetManager.getInstance(context)
            if (id !in installed(context, manager)) return
            if (CalendarWidgetViews.rows(currentMonth(context, id)).none { row -> row.any { it.date.toEpochDay() == day } }) return
            if (prefs(context).getLong(keyDay(id), Long.MIN_VALUE) == day) return
            prefs(context).edit().putLong(keyDay(id), day).apply()
            updateWidget(context, manager, id)
        }

        private fun frame(context: Context, manager: AppWidgetManager, id: Int): MonthWidgetFrame {
            val today = LocalDate.now()
            val month = YearMonth.from(today).plusMonths(offset(context, id).toLong())
            val requestedDay = prefs(context).getLong(keyDay(id), Long.MIN_VALUE)
            val settings = SettingsRepository.get(context).state.value
            val options = manager.getAppWidgetOptions(id)
            // The launcher reports the content width after its own padding.
            val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it in 1..4096 }
            val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT).takeIf { it in 240..4096 }
            val resources = context.resources
            val (contentWidth, contentHeight) = if (width != null && height != null) width to height else {
                // A launcher can bind the widget before sending its dimensions.
                val padding = AppWidgetHostView.getDefaultPaddingForWidget(
                    context, ComponentName(context, CalendarWidgetProvider::class.java), null
                )
                fun minimumSize(dimension: Int, paddingPx: Int): Int =
                    ((resources.getDimension(dimension) - paddingPx) / resources.displayMetrics.density).roundToInt()
                (width ?: minimumSize(R.dimen.widget_month_min_width, padding.left + padding.right)) to
                    (height ?: minimumSize(R.dimen.widget_month_min_height, padding.top + padding.bottom))
            }
            return MonthWidgetFrame(month, today, requestedDay, CompactWidgetPreferences.from(settings),
                settings.calendarWidgetTypography, contentHeight, resources.configuration.toString(), contentWidth,
                settings.monthWidgetStyle)
        }

        /** Deliver the complete date grid synchronously on bind or navigation. Only notes need Room. */
        fun updateWidget(context: Context, manager: AppWidgetManager, id: Int, force: Boolean = true,
            restore: Boolean = false): Job = synchronized(lock) {
            val app = context.applicationContext
            val current = frame(app, manager, id)
            if (restore || published[id]?.frame != current) {
                val dates = Snapshot(current, emptyMap())
                manager.updateAppWidget(id, CalendarWidgetViews.build(app, id, current, dates.days))
                published[id] = dates
            }
            val job = scope.launch(start = CoroutineStart.LAZY) {
                if (!force) delay(EDIT_DEBOUNCE_MS)
                val days = readDays(app, current.firstDay, current.lastDay) ?: run {
                    delay(300)
                    readDays(app, current.firstDay, current.lastDay).orEmpty()
                }
                synchronized(lock) publish@{
                    if (requests[id] != coroutineContext[Job] || id !in installed(app, manager)) return@publish
                    // A style-only redraw does not replace this load or change its requested date range.
                    val styledFrame = current.copy(style = SettingsRepository.get(app).state.value.monthWidgetStyle)
                    val snapshot = Snapshot(styledFrame, days)
                    if (published[id] == snapshot) return@publish
                    try {
                        manager.updateAppWidget(id, CalendarWidgetViews.build(app, id, styledFrame, days))
                        published[id] = snapshot
                    } catch (_: RuntimeException) {
                        Log.w("CalendarWidget", "Could not publish month entries")
                    }
                }
            }
            requests.put(id, job)?.cancel()
            job.invokeOnCompletion { synchronized(lock) { requests.remove(id, job) } }
            job.start()
            job
        }

        private suspend fun readDays(context: Context, first: Long, last: Long): Map<Long, WidgetDaySnapshot>? = try {
            withTimeoutOrNull(DB_LOAD_TIMEOUT_MS) { loadWidgetDays(AppDatabase.get(context), first, last) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

        fun refreshMonthStyle(context: Context) {
            val app = context.applicationContext
            scope.launch {
                val manager = AppWidgetManager.getInstance(app)
                installed(app, manager).forEach { id ->
                    synchronized(lock) {
                        if (id !in installed(app, manager)) return@synchronized
                        val existing = published[id]
                        if (existing == null) {
                            // A restored provider process has no cached day data yet.
                            try {
                                updateWidget(app, manager, id)
                            } catch (_: RuntimeException) {
                                Log.w("CalendarWidget", "Could not restore month style")
                            }
                            return@synchronized
                        }
                        val style = SettingsRepository.get(app).state.value.monthWidgetStyle
                        if (existing.frame.style == style) return@synchronized
                        val styledFrame = existing.frame.copy(style = style)
                        try {
                            manager.updateAppWidget(id, CalendarWidgetViews.build(app, id, styledFrame, existing.days))
                            published[id] = existing.copy(frame = styledFrame)
                        } catch (_: RuntimeException) {
                            Log.w("CalendarWidget", "Could not publish month style")
                        }
                    }
                }
            }
        }

        fun refreshAll(context: Context, force: Boolean = true, restore: Boolean = false): List<Job> {
            if (force) WeeklyWidgetUpdates.request(context)
            val app = context.applicationContext
            val manager = AppWidgetManager.getInstance(app)
            return installed(app, manager).asIterable().mapNotNull { id ->
                runCatching { updateWidget(app, manager, id, force, restore) }.getOrNull()
            }
        }
    }
}
