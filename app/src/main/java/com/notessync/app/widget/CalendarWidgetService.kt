package com.notessync.app.widget

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.notessync.app.R
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.settings.WidgetCompletedStyle
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.YearMonth

/** Источник ячеек сетки календаря: 42 ячейки (6 недель), понедельник первый. */
class CalendarWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        CalendarFactory(applicationContext, intent)
}

class CalendarFactory(
    private val context: Context,
    intent: Intent
) : RemoteViewsService.RemoteViewsFactory {

    private val widgetId = intent.getIntExtra(
        android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID,
        android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID
    )

    private data class Cell(val date: LocalDate, val inMonth: Boolean)

    private var cells: List<Cell> = emptyList()
    private var dayEntries: Map<Long, WidgetDaySnapshot> = emptyMap()

    override fun onCreate() {}

    override fun onDataSetChanged() {
        val month = CalendarWidgetProvider.currentMonth(context, widgetId)
        val firstOfMonth = month.atDay(1)
        // Сдвиг до понедельника: dayOfWeek.value 1..7 (пн..вс).
        val gridStart = firstOfMonth.minusDays((firstOfMonth.dayOfWeek.value - 1).toLong())
        cells = (0 until 42).map { offset ->
            val date = gridStart.plusDays(offset.toLong())
            Cell(date, YearMonth.from(date) == month)
        }
        val previousEntries = dayEntries
        dayEntries = try {
            // Лаунчер ждёт данные ограниченное время: при занятой Room базе отдаём
            // прошлый снимок вместо пустой сетки и не подвешиваем виджет.
            runBlocking {
                withTimeoutOrNull(DB_LOAD_TIMEOUT_MS) {
                    loadWidgetDays(AppDatabase.get(context), gridStart.toEpochDay(), gridStart.plusDays(41).toEpochDay())
                }
            } ?: dayEntries
        } catch (e: Exception) {
            dayEntries
        }
        // Настройки читаем при каждом обновлении данных виджета.
        val settings = SettingsRepository.get(context).state.value
        if (dayEntries != previousEntries || language != settings.uiLanguage) cachedCellLayout = null
        language = settings.uiLanguage
        coloredTasks = settings.widgetColoredTasks
        completedStyle = settings.widgetCompletedStyle
        typography = settings.calendarWidgetTypography
    }

    private var language = com.notessync.app.i18n.UiLanguage.RUSSIAN
    private var typography = com.notessync.app.settings.CalendarWidgetTypography()
    private var coloredTasks: Boolean = false
    private var completedStyle: WidgetCompletedStyle = WidgetCompletedStyle.BOTH

    private var cachedCellLayout: Pair<Pair<com.notessync.app.settings.CalendarWidgetTypography, String>, CalendarWidgetText.CellLayout>? = null
    private fun cellLayout(): CalendarWidgetText.CellLayout {
        val key = typography to context.resources.configuration.toString()
        cachedCellLayout?.takeIf { it.first == key }?.let { return it.second }
        return CalendarWidgetText.cellLayout(context, typography, dayEntries.values.map(::styledPreview)).also {
            cachedCellLayout = key to it
        }
    }

    override fun getCount(): Int = cells.size

    override fun getViewAt(position: Int): RemoteViews {
        val cell = cells[position]
        val today = LocalDate.now()
        val views = RemoteViews(context.packageName, R.layout.widget_day_cell)
        val layout = cellLayout()
        views.setInt(R.id.day_number, "setHeight", layout.numberHeight)
        views.setInt(R.id.day_entries, "setHeight", layout.previewHeight)
        views.setInt(R.id.day_entries, "setMaxLines", CalendarWidgetText.PREVIEW_LINES)
        CalendarWidgetText.set(views, R.id.day_number, cell.date.dayOfMonth.toString(), 13f, typography)

        val color = when {
            cell.date == today -> Color.parseColor("#7C4DFF") // сегодня — фиолетовый акцент
            !cell.inMonth -> Color.parseColor("#66FFFFFF")    // соседний месяц — приглушённый
            else -> Color.WHITE
        }
        views.setTextColor(R.id.day_number, color)
        views.setTextColor(R.id.day_entries, color)
        val entries = dayEntries[cell.date.toEpochDay()] ?: WidgetDaySnapshot(emptyList(), 0)
        CalendarWidgetText.set(views, R.id.day_entries, styledPreview(entries), 11f, typography)

        // Тап по любой дате (даже соседнего месяца) — быстрая заметка этого дня.
        val fillIn = Intent().putExtra(
            CalendarWidgetProvider.EXTRA_DAY_KEY, cell.date.toEpochDay()
        )
        views.setOnClickFillInIntent(R.id.day_cell_root, fillIn)
        return views
    }

    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = position.toLong()
    override fun hasStableIds(): Boolean = true
    override fun onDestroy() {}

    /** Цвет задач и выбранный стиль выполнения применяются независимо друг от друга. */
    private fun styledPreview(entries: WidgetDaySnapshot): CharSequence {
        val builder = SpannableStringBuilder()
        WidgetDayPreview.lines(entries.previews(), entries.total, language).forEachIndexed { index, line ->
            if (index > 0) builder.append("\n")
            val start = builder.length
            builder.append(line.text)
            val end = builder.length
            val foreground = when {
                line.isCompleted && completedStyle.usesGreen -> COMPLETED_GREEN
                coloredTasks -> line.colorKey?.let(::widgetTaskColor)
                else -> null
            }
            foreground?.let { color ->
                builder.setSpan(
                    ForegroundColorSpan(color),
                    start,
                    end,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            if (line.isCompleted && completedStyle.usesStrike) {
                builder.setSpan(
                    StrikethroughSpan(),
                    start,
                    end,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        return builder
    }

    companion object {
        private const val COMPLETED_GREEN = 0xFF81C784.toInt()
        private const val DB_LOAD_TIMEOUT_MS = 2_000L

        private val TASK_COLORS = mapOf(
            "violet" to "#DCC2FF",
            "blue" to "#B9D9FF",
            "mint" to "#A9E6D2",
            "yellow" to "#FFE082",
            "orange" to "#FFC29E",
            "pink" to "#FFC1D9"
        )

        fun widgetTaskColor(key: String): Int =
            Color.parseColor(TASK_COLORS[key] ?: TASK_COLORS.getValue("violet"))
    }
}
