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
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.graphics.Typeface
import android.widget.RemoteViews
import com.notessync.app.R
import com.notessync.app.i18n.UiCatalog
import com.notessync.app.notes.text.notePreviewText
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

internal data class WeeklyWidgetPreferences(
    val common: CompactWidgetPreferences,
    val typography: com.notessync.app.settings.CalendarWidgetTypography
) {
    companion object {
        fun from(state: com.notessync.app.settings.SettingsState) = WeeklyWidgetPreferences(
            CompactWidgetPreferences.from(state), state.calendarWidgetTypography)
    }
}

internal object WeeklyWidgetViews {
    val rows = intArrayOf(R.id.week_day_0, R.id.week_day_1, R.id.week_day_2, R.id.week_day_3,
        R.id.week_day_4, R.id.week_day_5, R.id.week_day_6)
    fun build(context: Context, id: Int, selection: WeekSelection, days: Map<Long, WidgetDaySnapshot>,
        preferences: CompactWidgetPreferences, today: LocalDate = LocalDate.now(), failed: Boolean = false,
        typography: com.notessync.app.settings.CalendarWidgetTypography = com.notessync.app.settings.CalendarWidgetTypography(),
        viewportHeightDp: Int? = null): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_week)
        val options = runCatching { AppWidgetManager.getInstance(context).getAppWidgetOptions(id) }.getOrNull()
        val heightDp = (viewportHeightDp ?: options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 400) ?: 400)
            .takeIf { it in 400..4096 } ?: 400
        val density = context.resources.displayMetrics.density
        // Options describe widget content (host padding excluded). XML dimensions round separately.
        val rowHeight = (((heightDp * density).toInt() - 2 * (8 * density).roundToInt() -
            (48 * density).roundToInt()) / 7).coerceAtLeast(1)
        fun text(key: String) = UiCatalog.translate(preferences.language, key)
        views.setInt(R.id.week_bg, "setImageAlpha", (preferences.alpha * 255).roundToInt())
        val first = selection.first; val last = first.plusDays(6)
        val full = DateTimeFormatter.ofPattern("dd.MM.yyyy", preferences.language.locale)
        val range = "${first.format(full)} – ${last.format(full)}"
        val caption = if (failed) text("Не удалось обновить записи. Откройте NoteLS.") else
            if (first.month == last.month && first.year == last.year) "${first.dayOfMonth}–${last.dayOfMonth}\n${first.format(DateTimeFormatter.ofPattern("MMM yyyy", preferences.language.locale))}"
            else "${first.format(DateTimeFormatter.ofPattern("dd.MM.yy", preferences.language.locale))}\n–${last.format(DateTimeFormatter.ofPattern("dd.MM.yy", preferences.language.locale))}"
        // Four 48dp actions share this row even at the 272dp minimum width. A single
        // ellipsized caption fits the fixed accessible target; the full range is spoken below.
        CalendarWidgetText.set(views, R.id.week_title, caption.replace('\n', ' '), 14f, typography)
        views.setContentDescription(R.id.week_title, text("Текущая неделя") + ". " + range + if (failed) ". $caption" else "")
        listOf(R.id.week_prev to WeeklyWidgetProvider.PREVIOUS, R.id.week_next to WeeklyWidgetProvider.NEXT,
            R.id.week_title to WeeklyWidgetProvider.CURRENT).forEach { (viewId, action) ->
            val intent = Intent(context, WeeklyWidgetProvider::class.java).setAction(action)
                .setData(Uri.parse("notels://week/$id/$action")).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            views.setOnClickPendingIntent(viewId, PendingIntent.getBroadcast(context, id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        }
        if (failed) {
            val home = Intent(context, com.notessync.app.MainActivity::class.java)
                .setData(Uri.parse("notels://week/$id/home"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            views.setOnClickPendingIntent(R.id.week_title, activity(context, id, home))
        }
        views.setContentDescription(R.id.week_prev, text("Предыдущая неделя"))
        views.setContentDescription(R.id.week_next, text("Следующая неделя"))
        views.setContentDescription(R.id.week_add, text("Быстрая задача"))
        views.setOnClickPendingIntent(R.id.week_add, dayIntent(context, id, "add", selection.selected, quick = true))
        views.setContentDescription(R.id.week_menu, text("Настройки виджета"))
        val menu = Intent(context, WidgetSettingsActivity::class.java).setData(Uri.parse("notels://week/$id/settings"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        views.setOnClickPendingIntent(R.id.week_menu, activity(context, id, menu))
        rows.forEachIndexed { index, viewId ->
            if (failed) {
                views.setTextViewText(viewId, ""); views.setContentDescription(viewId, "")
                views.setOnClickPendingIntent(viewId, null)
            } else {
                val date = first.plusDays(index.toLong())
                val dateText = (if (date.toEpochDay() == selection.selected) "› " else "") +
                    date.format(DateTimeFormatter.ofPattern("EEE, dd.MM", preferences.language.locale))
                val builder = SpannableStringBuilder(dateText)
                val dateBold = StyleSpan(Typeface.BOLD)
                val dateColor = ForegroundColorSpan(if (date == today) 0xFFDCC2FF.toInt() else Color.WHITE)
                builder.setSpan(dateBold, 0, builder.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                builder.setSpan(dateColor, 0, builder.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                builder.append("\n")
                val snapshot = days[date.toEpochDay()] ?: WidgetDaySnapshot(emptyList(), 0)
                val lines = WidgetDayPreview.lines(snapshot.previews(), snapshot.total, preferences.language)
                if (lines.isEmpty()) builder.append(text("Пока нет записей"))
                lines.forEachIndexed { lineIndex, line ->
                    if (lineIndex > 0) builder.append(" · ")
                    val start = builder.length
                    builder.append(notePreviewText(line.text, 80))
                    val end = builder.length
                    val color = when {
                        line.isCompleted && preferences.completed.usesGreen -> 0xFF81C784.toInt()
                        preferences.coloredTasks -> line.colorKey?.let(CalendarFactory::widgetTaskColor)
                        else -> null
                    }
                    color?.let { builder.setSpan(ForegroundColorSpan(it), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE) }
                    if (line.isCompleted && preferences.completed.usesStrike) builder.setSpan(StrikethroughSpan(), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                val twoLines = CalendarWidgetText.twoLineRowFits(context, typography, builder, rowHeight)
                if (!twoLines) {
                    val shortDate = (if (date.toEpochDay() == selection.selected) "› " else "") +
                        date.format(DateTimeFormatter.ofPattern("EEE d", preferences.language.locale))
                    builder.removeSpan(dateBold); builder.removeSpan(dateColor)
                    builder.replace(0, dateText.length, shortDate)
                    builder.replace(shortDate.length, shortDate.length + 1, " · ")
                    builder.setSpan(dateBold, 0, shortDate.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    builder.setSpan(dateColor, 0, shortDate.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                views.setInt(viewId, "setMaxLines", if (twoLines) 2 else 1)
                CalendarWidgetText.set(views, viewId, builder, 14f, typography)
                views.setContentDescription(viewId, date.format(full) + ". " + builder)
                views.setOnClickPendingIntent(viewId, dayIntent(context, id, "row/$index", date.toEpochDay(), quick = false))
            }
        }
        return views
    }
    private fun dayIntent(context: Context, id: Int, slot: String, day: Long, quick: Boolean): PendingIntent {
        val intent = QuickNoteActivity.intent(context, day, startWithTime = quick)
            .putExtra(WeeklyWidgetProvider.EXTRA_WEEK_WIDGET_ID, id).setData(Uri.parse("notels://week/$id/$slot"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return activity(context, id, intent)
    }
    private fun activity(context: Context, id: Int, intent: Intent) = PendingIntent.getActivity(context, id, intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}
