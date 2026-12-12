package com.notessync.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.view.Gravity
import android.view.View
import android.widget.RemoteViews
import com.notessync.app.R
import com.notessync.app.i18n.UiCatalog
import com.notessync.app.settings.CalendarWidgetTypography
import com.notessync.app.settings.MonthCalendarStyle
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
    val widthDp: Int = 320,
    val style: MonthCalendarStyle = MonthCalendarStyle.TEAL
) {
    val weeks = CalendarWidgetViews.rows(month)
    val firstDay = weeks.first().first().date.toEpochDay()
    val lastDay = weeks.last().last().date.toEpochDay()
    val selected = requestedDay.takeIf { it in firstDay..lastDay } ?: CalendarMath.initialSelection(month, today).toEpochDay()
}

internal object CalendarWidgetViews {
    private data class PreviewViews(val slot: Int, val surface: Int, val text: Int)

    private val weekdayIds = intArrayOf(R.id.widget_weekday_mon, R.id.widget_weekday_tue, R.id.widget_weekday_wed,
        R.id.widget_weekday_thu, R.id.widget_weekday_fri, R.id.widget_weekday_sat, R.id.widget_weekday_sun)
    private val weekdayLabels = arrayOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")
    private val previewViews = listOf(
        PreviewViews(R.id.day_entries_slot, R.id.day_entries_surface, R.id.day_entries),
        PreviewViews(R.id.day_entries_second_slot, R.id.day_entries_second_surface, R.id.day_entries_second),
        PreviewViews(R.id.day_entries_third_slot, R.id.day_entries_third_surface, R.id.day_entries_third),
        PreviewViews(R.id.day_entries_more_slot, R.id.day_entries_more_surface, R.id.day_entries_more)
    )
    private val twoDigitDates = (10..31).map(Int::toString)

    fun rows(month: YearMonth) = CalendarMath.grid(month).chunked(7).let { weeks ->
        if (weeks.last().none { it.inMonth }) weeks.dropLast(1) else weeks
    }

    fun build(context: Context, id: Int, frame: MonthWidgetFrame, days: Map<Long, WidgetDaySnapshot>): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_month_calendar)
        val language = frame.preferences.language
        val locale = language.locale
        val typography = frame.typography
        val style = frame.style
        val palette = style.palette
        val contrastBackground = if (frame.preferences.alpha <= .60f) contrastPlate(style) else 0
        val resources = context.resources
        val density = resources.displayMetrics.density
        val padding = resources.getDimensionPixelSize(R.dimen.widget_month_padding)
        val gridWidth = (frame.widthDp * density).roundToInt() - 2 * padding
        val gridInset = if (style == MonthCalendarStyle.TEAL) density.roundToInt() else 0
        val columnWidth = (gridWidth - 2 * gridInset) / 7
        val compactHeader = frame.widthDp <= 240
        val monthName = frame.month.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)
            .replaceFirstChar { it.uppercase(locale) }
        val titlePadding = resources.getDimensionPixelSize(R.dimen.widget_month_title_padding)
        val titleWidth = gridWidth - 4 * resources.getDimensionPixelSize(R.dimen.widget_month_action_width) - titlePadding
        val titleWithYear = "$monthName ${frame.month.year}"
        val title: CharSequence = when {
            compactHeader -> frame.month.month.getDisplayName(TextStyle.SHORT_STANDALONE, locale)
                .replaceFirstChar { it.uppercase(locale) }
            frame.month.year != frame.today.year ||
                CalendarWidgetText.fittingSp(context, typography, listOf(titleWithYear), 16f, titleWidth, bold = true) == 16f ->
                SpannableStringBuilder(titleWithYear).apply {
                    val start = monthName.length + 1
                    setSpan(RelativeSizeSpan(.65f), start, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    setSpan(ForegroundColorSpan(palette.muted), start, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            else -> monthName
        }
        val titleSp = if (compactHeader) {
            CalendarWidgetText.fittingSp(context, typography, listOf(title.toString()), 16f, titleWidth, bold = true)
        } else 16f
        CalendarWidgetText.set(views, R.id.widget_month_title, title, titleSp, typography)
        views.setTextColor(R.id.widget_month_title, palette.ink)
        views.setInt(R.id.widget_month_title, "setBackgroundResource", contrastBackground)
        val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        views.setViewPadding(R.id.widget_month_title, if (rtl) 0 else titlePadding, 0,
            if (rtl) titlePadding else 0, 0)
        views.setContentDescription(R.id.widget_month_title, "$monthName, ${frame.month.year}")
        val labels = weekdayLabels.map { UiCatalog.translate(language, it) }
        val weekdaySp = if (compactHeader) CalendarWidgetText.fittingSp(context, typography, labels, 12f, columnWidth) else 12f
        weekdayIds.forEachIndexed { index, viewId ->
            CalendarWidgetText.set(views, viewId, labels[index], weekdaySp, typography)
            views.setTextColor(viewId, if (index >= 5) palette.accent else palette.muted)
            views.setInt(viewId, "setBackgroundResource", contrastBackground)
            views.setViewPadding(viewId, 0, 0, 0, 0)
        }
        val backgroundAlpha = (frame.preferences.alpha * 255).roundToInt()
        views.setImageViewResource(R.id.widget_bg, when (style) {
            MonthCalendarStyle.TEAL -> R.drawable.widget_month_background
            MonthCalendarStyle.GLASS -> R.drawable.widget_month_glass_panel
            MonthCalendarStyle.LINEN -> R.drawable.widget_month_linen_panel
            MonthCalendarStyle.WEEKS -> R.drawable.widget_month_weeks_panel
            MonthCalendarStyle.AGENDA -> R.drawable.widget_month_agenda_panel
        })
        views.setInt(R.id.widget_bg, "setImageAlpha", backgroundAlpha)
        views.setInt(R.id.widget_month_add_surface, "setColorFilter", palette.accent)
        views.setTextColor(R.id.widget_add, palette.onAccent)
        val controlBackground = when {
            contrastBackground != 0 -> contrastBackground
            style == MonthCalendarStyle.GLASS -> R.drawable.widget_month_glass_control
            else -> 0
        }
        for (control in listOf(R.id.widget_prev, R.id.widget_next, R.id.widget_menu_button)) {
            views.setTextColor(control, palette.ink)
            views.setInt(control, "setBackgroundResource", controlBackground)
            views.setViewPadding(control, 0, 0, 0, 0)
        }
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
        val agendaStyle = style == MonthCalendarStyle.AGENDA
        val previews = if (agendaStyle) emptyMap() else days.mapValues { (_, day) ->
            WidgetDayPreview.lines(day.previews(), day.total, language)
        }
        val titleHeight = CalendarWidgetText.lineHeight(context, typography, title, titleSp, bold = true)
            .coerceAtLeast((48 * density).roundToInt())
        val weekdaysHeight = labels.maxOf { CalendarWidgetText.lineHeight(context, typography, it, weekdaySp) }
            .coerceAtLeast((28 * density).roundToInt())
        val availableHeight = (frame.heightDp * density).roundToInt() - padding - titleHeight - weekdaysHeight
        val agenda = if (agendaStyle) MonthWidgetAgenda.fitting(context, frame, days[frame.selected], availableHeight) else null
        if (agenda != null) agenda.render(views, frame, contrastBackground)
        else views.setViewVisibility(R.id.widget_month_agenda, View.GONE)
        val weekGap = if (style == MonthCalendarStyle.WEEKS) resources.getDimensionPixelSize(R.dimen.widget_month_week_gap) else 0
        val rowHeight = (availableHeight - (agenda?.height ?: 0) - 2 * gridInset) / weeks.size - 2 * weekGap
        val numberWidth = columnWidth - 2 * resources.getDimensionPixelSize(R.dimen.widget_month_cell_padding) -
            2 * resources.getDimensionPixelSize(R.dimen.widget_month_date_padding)
        val numberSp = CalendarWidgetText.fittingSp(context, typography, twoDigitDates, 13f,
            numberWidth, bold = true, heightPx = rowHeight)
        val metrics = CalendarWidgetText.cellLayout(context, typography, numberSp,
            previews.values.asSequence().flatten().map(WidgetPreviewLine::text))
        val visibleLines = ((rowHeight - metrics.numberHeight - density.roundToInt()) / metrics.previewHeight)
            .coerceIn(0, previewViews.size)
        val showDots = agendaStyle && metrics.numberHeight +
            resources.getDimensionPixelSize(R.dimen.widget_month_agenda_dots_height) <= rowHeight
        val dateDescription = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)
        views.setInt(R.id.calendar_grid, "setBackgroundResource",
            if (gridInset > 0) R.drawable.widget_month_teal_grid else 0)
        views.setViewPadding(R.id.calendar_grid, gridInset, gridInset, gridInset, gridInset)
        views.removeAllViews(R.id.calendar_grid)
        weeks.forEachIndexed { weekIndex, week ->
            val row = RemoteViews(context.packageName, R.layout.widget_month_row)
            val stripe = weekSurface(style, weekIndex, week.any { it.date == frame.today })
            if (stripe != 0) row.setInt(R.id.widget_month_row, "setBackgroundResource", stripe)
            if (weekGap > 0) row.setViewPadding(R.id.widget_month_row, 0, weekGap, 0, weekGap)
            week.forEachIndexed { column, cell ->
                val day = cell.date.toEpochDay()
                val dayViews = RemoteViews(context.packageName, R.layout.widget_day_cell)
                val isToday = cell.date == frame.today
                val isSelected = day == frame.selected
                val hasBadge = isToday || (agendaStyle && isSelected)
                val leadingDate = style == MonthCalendarStyle.GLASS || style == MonthCalendarStyle.LINEN
                if (leadingDate) dayViews.setInt(R.id.day_date_strip, "setGravity", Gravity.START)
                val surface = when {
                    isToday && style == MonthCalendarStyle.GLASS -> withAlpha(palette.accent, 22)
                    isToday && (style == MonthCalendarStyle.TEAL || style == MonthCalendarStyle.LINEN) ->
                        withAlpha(palette.todayCell, backgroundAlpha)
                    column >= 5 && (style == MonthCalendarStyle.TEAL || style == MonthCalendarStyle.LINEN) ->
                        withAlpha(palette.weekend, backgroundAlpha)
                    else -> Color.TRANSPARENT
                }
                if (surface != Color.TRANSPARENT) dayViews.setInt(R.id.day_cell_root, "setBackgroundColor", surface)
                if (column > 0 && style == MonthCalendarStyle.TEAL) {
                    dayViews.setViewVisibility(R.id.day_divider, View.VISIBLE)
                    dayViews.setInt(R.id.day_divider, "setBackgroundColor", palette.divider)
                }
                CalendarWidgetText.set(dayViews, R.id.day_number, cell.date.dayOfMonth.toString(), numberSp, typography)
                dayViews.setInt(R.id.day_number, "setHeight", metrics.numberHeight)
                dayViews.setInt(R.id.day_number, "setMaxLines", 1)
                val numberColor = when {
                    hasBadge && style == MonthCalendarStyle.GLASS -> palette.accent
                    hasBadge -> palette.onAccent
                    isSelected -> palette.accent
                    cell.inMonth -> palette.ink
                    else -> palette.outside
                }
                dayViews.setTextColor(R.id.day_number, numberColor)
                if (hasBadge || contrastBackground != 0) {
                    val outlined = hasBadge && style == MonthCalendarStyle.GLASS && contrastBackground == 0
                    val badgeColor = if (hasBadge && (style != MonthCalendarStyle.GLASS || outlined)) palette.accent else palette.panel
                    dayViews.setImageViewResource(R.id.day_highlight, if (outlined)
                        R.drawable.widget_month_glass_today else R.drawable.widget_month_today)
                    dayViews.setInt(R.id.day_highlight, "setColorFilter", badgeColor)
                    dayViews.setViewVisibility(R.id.day_highlight, View.VISIBLE)
                }
                val lines = previews[day].orEmpty()
                val dayTotal = days[day]?.total ?: 0L
                if (showDots && dayTotal > 0) {
                    dayViews.setViewVisibility(R.id.day_agenda_dots, View.VISIBLE)
                    dayViews.setTextViewText(R.id.day_agenda_dots, agendaDots(dayTotal))
                }
                val listed = if (agendaStyle) 0 else minOf(dayTotal, WidgetDayPreview.MAX_ENTRIES.toLong()).toInt()
                val showOverflow = !agendaStyle && visibleLines > 1 && dayTotal > minOf(visibleLines, listed)
                val shown = lines.take(minOf(listed, if (showOverflow) visibleLines - 1 else visibleLines))
                val display = if (showOverflow) shown + WidgetPreviewLine("+${dayTotal - shown.size}", null) else shown
                display.forEachIndexed { index, line ->
                    val preview = previewViews[index]
                    val overflow = showOverflow && index == display.lastIndex
                    dayViews.setViewVisibility(preview.slot, View.VISIBLE)
                    dayViews.setViewVisibility(preview.surface, if (overflow) View.GONE else View.VISIBLE)
                    if (!overflow) {
                        dayViews.setInt(preview.surface, "setColorFilter",
                            if (line.colorKey == null) palette.event else palette.alternateEvent)
                    }
                    dayViews.setTextColor(preview.text, if (overflow) palette.muted else palette.onEvent)
                    // setHeight switches TextView's maximum from lines to pixels.
                    dayViews.setInt(preview.text, "setHeight", metrics.previewHeight)
                    dayViews.setInt(preview.text, "setMaxLines", 1)
                    CalendarWidgetText.set(dayViews, preview.text, styleMonthPreview(line, frame), 11f, typography)
                }
                dayViews.setContentDescription(R.id.day_cell_root,
                    (listOf(cell.date.format(dateDescription)) +
                        (if (agendaStyle) dayAgendaDescription(days[day], frame) else display.map { it.text })).joinToString(". "))
                dayViews.setOnClickPendingIntent(R.id.day_cell_root, openDay(context, id, day, quick = false))
                row.addView(R.id.widget_month_row, dayViews)
            }
            views.addView(R.id.calendar_grid, row)
        }
        return views
    }

    private fun weekSurface(style: MonthCalendarStyle, index: Int, current: Boolean): Int = when (style) {
        MonthCalendarStyle.TEAL -> if (index > 0) R.drawable.widget_month_teal_divider else 0
        MonthCalendarStyle.GLASS -> R.drawable.widget_month_glass_divider
        MonthCalendarStyle.LINEN -> R.drawable.widget_month_linen_divider
        MonthCalendarStyle.WEEKS -> if (current) R.drawable.widget_month_current_week_strip else R.drawable.widget_month_week_strip
        MonthCalendarStyle.AGENDA -> if (index > 0) R.drawable.widget_month_agenda_divider else 0
    }

    private fun contrastPlate(style: MonthCalendarStyle): Int = when (style) {
        MonthCalendarStyle.TEAL -> R.drawable.widget_month_teal_contrast
        MonthCalendarStyle.GLASS -> R.drawable.widget_month_glass_contrast
        MonthCalendarStyle.LINEN -> R.drawable.widget_month_linen_contrast
        MonthCalendarStyle.WEEKS -> R.drawable.widget_month_weeks_contrast
        MonthCalendarStyle.AGENDA -> R.drawable.widget_month_agenda_contrast
    }

    private fun withAlpha(color: Int, alpha: Int) = (alpha shl 24) or (color and 0x00FFFFFF)

    private fun agendaDots(count: Long) = SpannableStringBuilder().apply {
        for (color in listOf(0xFFADCAC1.toInt(), 0xFFE2BCDB.toInt(), 0xFFB4C9F3.toInt()).take(count.coerceAtMost(3).toInt())) {
            if (isNotEmpty()) append(' ')
            val start = length
            append('●')
            setSpan(ForegroundColorSpan(color), start, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun dayAgendaDescription(day: WidgetDaySnapshot?, frame: MonthWidgetFrame): List<String> =
        day?.let { WidgetDayPreview.lines(it.previews(), it.total, frame.preferences.language).map(WidgetPreviewLine::text) }
            .orEmpty()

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

internal fun styleMonthPreview(line: WidgetPreviewLine, frame: MonthWidgetFrame): CharSequence =
    SpannableStringBuilder(line.text).apply {
        val preferences = frame.preferences
        val foreground = when {
            line.isCompleted && preferences.completed.usesGreen -> frame.style.palette.completed
            preferences.coloredTasks -> line.colorKey?.let { key ->
                val color = widgetTaskColor(key)
                // Pastel task colors belong on dark themes. Keep the same hue legible on linen.
                if (frame.style == MonthCalendarStyle.LINEN) {
                    Color.rgb(Color.red(color) * 2 / 5, Color.green(color) * 2 / 5, Color.blue(color) * 2 / 5)
                } else color
            }
            else -> null
        }
        foreground?.let { setSpan(ForegroundColorSpan(it), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE) }
        if (line.isCompleted && preferences.completed.usesStrike) {
            setSpan(StrikethroughSpan(), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
