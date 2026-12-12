package com.notessync.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.view.View
import android.widget.RemoteViews
import com.notessync.app.R
import com.notessync.app.i18n.UiCatalog
import com.notessync.app.settings.CalendarWidgetTypography
import com.notessync.app.ui.calendar.CalendarMath
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import kotlin.math.roundToInt

internal data class MonthWidgetFrame(
    val month: YearMonth,
    val today: LocalDate,
    private val requestedDay: Long,
    val preferences: CompactWidgetPreferences,
    val typography: CalendarWidgetTypography,
    val heightDp: Int,
    val configuration: String = "",
    val widthDp: Int = 320
) {
    val weeks = CalendarWidgetViews.rows(month)
    val firstDay = weeks.first().first().date.toEpochDay()
    val lastDay = weeks.last().last().date.toEpochDay()
    val selected = requestedDay.takeIf { it in firstDay..lastDay } ?: CalendarMath.initialSelection(month, today).toEpochDay()
}

internal object CalendarWidgetViews {
    private val weekdayIds = intArrayOf(R.id.widget_weekday_mon, R.id.widget_weekday_tue, R.id.widget_weekday_wed,
        R.id.widget_weekday_thu, R.id.widget_weekday_fri, R.id.widget_weekday_sat, R.id.widget_weekday_sun)
    private val weekdayLabels = arrayOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")
    private val previewIds = intArrayOf(R.id.day_entries, R.id.day_entries_second, R.id.day_entries_third, R.id.day_entries_more)
    private val twoDigitDates = (10..31).map(Int::toString)

    fun rows(month: YearMonth) = CalendarMath.grid(month).chunked(7).let { weeks ->
        if (weeks.last().none { it.inMonth }) weeks.dropLast(1) else weeks
    }

    fun build(context: Context, id: Int, frame: MonthWidgetFrame, days: Map<Long, WidgetDaySnapshot>): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_month_calendar)
        val language = frame.preferences.language
        val locale = language.locale
        val typography = frame.typography
        val resources = context.resources
        val density = resources.displayMetrics.density
        val padding = resources.getDimensionPixelSize(R.dimen.widget_month_padding)
        val gridWidth = (frame.widthDp * density).roundToInt() - 2 * padding
        val columnWidth = gridWidth / 7
        val compactHeader = frame.widthDp <= 240
        val monthName = frame.month.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)
            .replaceFirstChar { it.uppercase(locale) }
        val title = when {
            compactHeader -> frame.month.month.getDisplayName(TextStyle.SHORT_STANDALONE, locale)
                .replaceFirstChar { it.uppercase(locale) }
            frame.month.year == frame.today.year -> monthName
            else -> "$monthName ${frame.month.year}"
        }
        val titleSp = if (compactHeader) {
            val titleWidth = gridWidth - 4 * resources.getDimensionPixelSize(R.dimen.widget_month_action_width) -
                resources.getDimensionPixelSize(R.dimen.widget_month_title_padding)
            CalendarWidgetText.fittingSp(context, typography, listOf(title), 16f, titleWidth, bold = true)
        } else 16f
        CalendarWidgetText.set(views, R.id.widget_month_title, title, titleSp, typography)
        views.setContentDescription(R.id.widget_month_title, "$monthName, ${frame.month.year}")
        val labels = weekdayLabels.map { UiCatalog.translate(language, it) }
        val weekdaySp = if (compactHeader) CalendarWidgetText.fittingSp(context, typography, labels, 12f, columnWidth) else 12f
        weekdayIds.forEachIndexed { index, viewId ->
            CalendarWidgetText.set(views, viewId, labels[index], weekdaySp, typography)
        }
        views.setInt(R.id.widget_bg, "setImageAlpha", (frame.preferences.alpha * 255).roundToInt())
        views.setContentDescription(R.id.widget_prev, UiCatalog.translate(language, "Предыдущий месяц"))
        views.setContentDescription(R.id.widget_next, UiCatalog.translate(language, "Следующий месяц"))
        views.setContentDescription(R.id.widget_menu_button, UiCatalog.translate(language, "Настройки виджета"))
        views.setContentDescription(R.id.widget_add, UiCatalog.translate(language, "Быстрая задача"))
        views.setOnClickPendingIntent(R.id.widget_prev, navigation(context, id, CalendarWidgetProvider.ACTION_MONTH_PREV))
        views.setOnClickPendingIntent(R.id.widget_next, navigation(context, id, CalendarWidgetProvider.ACTION_MONTH_NEXT))
        val menu = Intent(context, WidgetSettingsActivity::class.java)
            .setData(Uri.parse("notels://widget/$id/settings")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        views.setOnClickPendingIntent(R.id.widget_menu_button, activity(context, id, menu))
        views.setOnClickPendingIntent(R.id.widget_add, openDay(context, id, frame.selected, quick = true))

        val weeks = frame.weeks
        val previews = days.mapValues { (_, day) -> WidgetDayPreview.lines(day.previews(), day.total, language) }
        val titleHeight = CalendarWidgetText.lineHeight(context, typography, title, titleSp, bold = true)
            .coerceAtLeast((48 * density).roundToInt())
        val weekdaysHeight = labels.maxOf { CalendarWidgetText.lineHeight(context, typography, it, weekdaySp) }
            .coerceAtLeast((28 * density).roundToInt())
        val gridHeight = (frame.heightDp * density).roundToInt() - padding - titleHeight - weekdaysHeight
        val rowHeight = gridHeight / weeks.size
        val numberWidth = columnWidth - 2 * resources.getDimensionPixelSize(R.dimen.widget_month_cell_padding)
        val numberSp = CalendarWidgetText.fittingSp(context, typography, twoDigitDates, 13f,
            numberWidth, bold = true, heightPx = rowHeight)
        val metrics = CalendarWidgetText.cellLayout(context, typography, numberSp,
            previews.values.asSequence().flatten().map(WidgetPreviewLine::text))
        val visibleLines = ((rowHeight - metrics.numberHeight - density.roundToInt()) / metrics.previewHeight)
            .coerceIn(0, previewIds.size)
        val dateDescription = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)
        views.removeAllViews(R.id.calendar_grid)
        weeks.forEach { week ->
            val row = RemoteViews(context.packageName, R.layout.widget_month_row)
            week.forEach { cell ->
                val day = cell.date.toEpochDay()
                val dayViews = RemoteViews(context.packageName, R.layout.widget_day_cell)
                CalendarWidgetText.set(dayViews, R.id.day_number, cell.date.dayOfMonth.toString(), numberSp, typography)
                dayViews.setInt(R.id.day_number, "setHeight", metrics.numberHeight)
                dayViews.setInt(R.id.day_number, "setMaxLines", 1)
                val numberColor = when {
                    cell.date == frame.today -> 0xFF082F3A.toInt()
                    day == frame.selected -> 0xFFA8F0F7.toInt()
                    cell.inMonth -> Color.WHITE
                    else -> 0xBFFFFFFF.toInt()
                }
                dayViews.setTextColor(R.id.day_number, numberColor)
                if (cell.date == frame.today) dayViews.setViewVisibility(R.id.day_highlight, View.VISIBLE)
                val lines = previews[day].orEmpty()
                val dayTotal = days[day]?.total ?: 0L
                val listed = minOf(dayTotal, WidgetDayPreview.MAX_ENTRIES.toLong()).toInt()
                val showOverflow = visibleLines > 1 && dayTotal > minOf(visibleLines, listed)
                val shown = lines.take(minOf(listed, if (showOverflow) visibleLines - 1 else visibleLines))
                val display = if (showOverflow) shown + WidgetPreviewLine("+${dayTotal - shown.size}", null) else shown
                display.forEachIndexed { index, line ->
                    val previewId = previewIds[index]
                    dayViews.setViewVisibility(previewId, View.VISIBLE)
                    // setHeight switches TextView's maximum from lines to pixels.
                    dayViews.setInt(previewId, "setHeight", metrics.previewHeight)
                    dayViews.setInt(previewId, "setMaxLines", 1)
                    CalendarWidgetText.set(dayViews, previewId, styledPreview(line, frame.preferences), 11f, typography)
                }
                dayViews.setContentDescription(R.id.day_cell_root,
                    (listOf(cell.date.format(dateDescription)) + display.map { it.text }).joinToString(". "))
                dayViews.setOnClickPendingIntent(R.id.day_cell_root, openDay(context, id, day, quick = false))
                row.addView(R.id.widget_month_row, dayViews)
            }
            views.addView(R.id.calendar_grid, row)
        }
        return views
    }

    private fun styledPreview(line: WidgetPreviewLine, preferences: CompactWidgetPreferences): CharSequence =
        SpannableStringBuilder(line.text).apply {
            setSpan(BackgroundColorSpan(if (line.colorKey == null) 0xAD295A61.toInt() else 0xCD354E79.toInt()),
                0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            val foreground = when {
                line.isCompleted && preferences.completed.usesGreen -> 0xFF81C784.toInt()
                preferences.coloredTasks -> line.colorKey?.let(::widgetTaskColor)
                else -> null
            }
            foreground?.let { setSpan(ForegroundColorSpan(it), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE) }
            if (line.isCompleted && preferences.completed.usesStrike) {
                setSpan(StrikethroughSpan(), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }

    private fun navigation(context: Context, id: Int, action: String) = PendingIntent.getBroadcast(context, id,
        Intent(context, CalendarWidgetProvider::class.java).setAction(action)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun openDay(context: Context, id: Int, day: Long, quick: Boolean): PendingIntent {
        val slot = if (quick) "quick-add" else "day/$day"
        val intent = QuickNoteActivity.widgetIntent(context, day, startWithTime = quick)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .setData(Uri.parse("notels://widget/$id/$slot")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return activity(context, id, intent)
    }

    private fun activity(context: Context, id: Int, intent: Intent) = PendingIntent.getActivity(context, id,
        intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}
