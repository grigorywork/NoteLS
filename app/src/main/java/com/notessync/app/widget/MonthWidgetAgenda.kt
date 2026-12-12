package com.notessync.app.widget

import android.content.Context
import android.text.format.DateFormat
import android.view.View
import android.widget.RemoteViews
import com.notessync.app.R
import com.notessync.app.i18n.UiCatalog
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

internal data class MonthWidgetAgenda(
    val title: String,
    val headingHeight: Int,
    val rows: List<Row>,
    val height: Int
) {
    data class Row(val preview: WidgetPreviewLine, val time: String?, val height: Int)

    fun render(views: RemoteViews, frame: MonthWidgetFrame, contrastBackground: Int) {
        val palette = frame.style.palette
        val type = frame.typography
        views.setViewVisibility(R.id.widget_month_agenda, View.VISIBLE)
        views.setInt(R.id.widget_month_agenda, "setBackgroundResource", R.drawable.widget_month_agenda_divider)
        CalendarWidgetText.set(views, R.id.widget_month_agenda_title, title, 12f, type)
        views.setTextColor(R.id.widget_month_agenda_title, palette.accent)
        views.setInt(R.id.widget_month_agenda_title, "setBackgroundResource", contrastBackground)
        views.setViewPadding(R.id.widget_month_agenda_title, 0, 0, 0, 0)
        views.setInt(R.id.widget_month_agenda_title, "setHeight", headingHeight)
        views.setInt(R.id.widget_month_agenda_title, "setMaxLines", 1)
        slots.forEachIndexed { index, slot ->
            val row = rows.getOrNull(index)
            views.setViewVisibility(slot.container, if (row == null) View.GONE else View.VISIBLE)
            if (row != null) {
                views.setInt(slot.surface, "setColorFilter", if (index % 2 == 0) palette.event else palette.alternateEvent)
                views.setTextColor(slot.title, palette.onEvent)
                CalendarWidgetText.set(views, slot.title, styleMonthPreview(row.preview, frame), 11f, type)
                views.setInt(slot.title, "setHeight", row.height)
                views.setInt(slot.title, "setMaxLines", 1)
                views.setViewVisibility(slot.time, if (row.time == null) View.GONE else View.VISIBLE)
                if (row.time != null) {
                    views.setTextColor(slot.time, palette.muted)
                    CalendarWidgetText.set(views, slot.time, row.time, 11f, type)
                    views.setInt(slot.time, "setHeight", row.height)
                    views.setInt(slot.time, "setMaxLines", 1)
                }
            }
        }
    }

    companion object {
        private data class Slot(val container: Int, val title: Int, val time: Int, val surface: Int)

        private val slots = listOf(
            Slot(R.id.widget_month_agenda_first_slot, R.id.widget_month_agenda_first,
                R.id.widget_month_agenda_first_time, R.id.widget_month_agenda_first_surface),
            Slot(R.id.widget_month_agenda_second_slot, R.id.widget_month_agenda_second,
                R.id.widget_month_agenda_second_time, R.id.widget_month_agenda_second_surface),
            Slot(R.id.widget_month_agenda_third_slot, R.id.widget_month_agenda_third,
                R.id.widget_month_agenda_third_time, R.id.widget_month_agenda_third_surface)
        )

        fun fitting(context: Context, frame: MonthWidgetFrame, day: WidgetDaySnapshot?,
            availableHeight: Int): MonthWidgetAgenda? {
            val entries = day?.entries.orEmpty().take(slots.size)
            val total = day?.total ?: entries.size.toLong()
            val resources = context.resources
            val density = resources.displayMetrics.density
            val type = frame.typography
            val locale = frame.preferences.language.locale
            val gap = resources.getDimensionPixelSize(R.dimen.widget_month_agenda_gap)
            val dotHeight = resources.getDimensionPixelSize(R.dimen.widget_month_agenda_dots_height)
            val dateHeight = CalendarWidgetText.lineHeight(context, type, "28", 13f, bold = true)
            val minimumRowHeight = maxOf((24 * density).roundToInt(), dateHeight + dotHeight)
            val budget = minOf(availableHeight - frame.weeks.size * minimumRowHeight, availableHeight * 2 / 5)
            val selected = LocalDate.ofEpochDay(frame.selected)
            val title = selected.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", locale))
                .replaceFirstChar { it.uppercase(locale) }
            val headingHeight = CalendarWidgetText.lineHeight(context, type, title, 12f, bold = true) +
                (3 * density).roundToInt()
            val timeFormat = DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a", locale)
            val previews = WidgetDayPreview.lines(entries.map {
                WidgetDayEntry(it.title, it.isTask, it.isCompleted, it.taskColor)
            }, language = frame.preferences.language)
            val rowPadding = (3 * density).roundToInt()
            val rows = entries.zip(previews).map { (entry, preview) ->
                val time = entry.calendarMinute?.takeIf { it in 0 until 24 * 60 }
                    ?.let { LocalTime.of(it / 60, it % 60).format(timeFormat) }
                val lineHeight = maxOf(CalendarWidgetText.lineHeight(context, type, preview.text, 11f),
                    CalendarWidgetText.lineHeight(context, type, time ?: "00:00", 11f))
                Row(preview, time, lineHeight + rowPadding)
            }.ifEmpty {
                val empty = UiCatalog.translate(frame.preferences.language, "Пока нет записей")
                listOf(Row(WidgetPreviewLine(empty, null), null,
                    CalendarWidgetText.lineHeight(context, type, empty, 11f) + rowPadding))
            }
            var available = budget - gap - headingHeight
            val shown = rows.takeWhile { row ->
                available -= row.height
                available >= 0
            }
            if (shown.isEmpty()) return null
            val hidden = (total - shown.size).coerceAtLeast(0)
            val display = if (hidden > 0 && shown.size > 1) {
                shown.dropLast(1) + shown.last().copy(
                    preview = WidgetPreviewLine("+${hidden + 1}", null), time = null)
            } else shown
            val heading = if (shown.size == 1 && hidden > 0) "$title · +$hidden" else title
            return MonthWidgetAgenda(heading, headingHeight, display, gap + headingHeight + display.sumOf { it.height })
        }
    }
}
