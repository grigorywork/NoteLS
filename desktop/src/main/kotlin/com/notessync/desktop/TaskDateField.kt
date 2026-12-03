package com.notessync.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Event
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.UiStrings
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.ui.calendar.CalendarOccurrence
import com.notessync.app.ui.calendar.MAX_WEEKLY_COPIES
import com.notessync.app.ui.calendar.calendarSchedulingYears
import com.notessync.app.ui.calendar.calendarTimeLabel
import com.notessync.app.ui.calendar.weeklyCalendarCopies
import com.notessync.app.ui.tasks.TaskDeadlines
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle

private val deadlineYears = 1900..2100
internal const val DEFAULT_DEADLINE_TIME = "23:59"

internal fun taskEditorDate(note: NoteDto?, calendarDay: LocalDate?, today: LocalDate, zone: ZoneId): LocalDate? {
    if (note != null) return note.taskDeadline?.at?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
    return (calendarDay ?: today).takeIf { it.year in deadlineYears }
}

internal fun parseEditorTime(value: String): LocalTime? =
    value.takeIf { it.length == 5 }?.let { runCatching { LocalTime.parse(it) }.getOrNull() }

internal fun taskDeadlineAt(date: LocalDate, time: LocalTime, zone: ZoneId): Long? {
    if (date.year !in deadlineYears) return null
    return TaskDeadlines.localTimeMillis(date, time, zone)?.takeIf { TaskDeadlines.valid(it) }
}

@Composable
internal fun TaskDueLabel(note: NoteDto) {
    val deadline = note.taskDeadline?.at ?: return
    if (!note.isTask || note.deleted) return
    val locale = UiStrings.locale
    val zone = ZoneId.systemDefault()
    val value = remember(deadline, locale, zone) {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            .withLocale(locale).withZone(zone).format(Instant.ofEpochMilli(deadline))
    }
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Event, null, Modifier.size(16.dp), tint = color)
        Text(t("Срок: $value", "Due: $value"), color = color, style = MaterialTheme.typography.labelSmall,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun TaskDateField(date: LocalDate?, enabled: Boolean, settings: DesktopSettings, zone: ZoneId,
    reportTodayBounds: ((Rect) -> Unit)? = null, reportClearBounds: ((Rect) -> Unit)? = null,
    change: (LocalDate?) -> Unit) {
    CalendarDateField(date, enabled, settings, zone, deadlineYears, t("Назначить срок", "Set due date"),
        t("Убрать срок", "Clear due date"), selectedLabel = { t("Срок $it", "Due $it") },
        reportTodayBounds = reportTodayBounds, reportClearBounds = reportClearBounds, change = change)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CalendarDateField(date: LocalDate?, enabled: Boolean, settings: DesktopSettings, zone: ZoneId,
    years: IntRange, emptyLabel: String, clearLabel: String, selectedLabel: (String) -> String = { it },
    reportTodayBounds: ((Rect) -> Unit)? = null, reportClearBounds: ((Rect) -> Unit)? = null,
    change: (LocalDate?) -> Unit) {
    var pickerOpen by remember { mutableStateOf(false) }
    val locale = UiStrings.locale
    val formatted = remember(date, locale) { date?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        AssistChip(onClick = { pickerOpen = true }, enabled = enabled, modifier = Modifier.align(Alignment.CenterVertically),
            label = { Text(formatted?.let(selectedLabel) ?: emptyLabel) },
            leadingIcon = { Icon(Icons.Default.Event, null, Modifier.size(18.dp)) })
        if (enabled) {
            val todayButton = Modifier.align(Alignment.CenterVertically).then(if (reportTodayBounds == null) Modifier else
                Modifier.onGloballyPositioned { reportTodayBounds(it.boundsInRoot()) })
            TextButton(onClick = { LocalDate.now(zone).takeIf { it.year in years }?.let(change) }, modifier = todayButton) {
                Text(t("Сегодня", "Today"))
            }
            if (date != null) {
                val clearButton = Modifier.align(Alignment.CenterVertically).then(if (reportClearBounds == null) Modifier else
                    Modifier.onGloballyPositioned { reportClearBounds(it.boundsInRoot()) })
                TextButton(onClick = { change(null) }, modifier = clearButton) { Text(clearLabel) }
            }
        }
    }
    if (pickerOpen && enabled) CalendarDateDialog(date, settings, zone, years,
        onDismiss = { pickerOpen = false }) { selected ->
        change(selected)
        pickerOpen = false
    }
}

@Composable
internal fun CalendarDateDialog(date: LocalDate?, settings: DesktopSettings, zone: ZoneId, years: IntRange,
    onDismiss: () -> Unit, onSelect: (LocalDate) -> Unit) {
    val today = LocalDate.now(zone)
    val initial = (date?.takeIf { it.year in years } ?: today)
        .coerceIn(LocalDate.of(years.first, 1, 1), LocalDate.of(years.last, 12, 31))
    var month by remember(initial) { mutableStateOf(YearMonth.from(initial)) }
    var entering by remember(initial) { mutableStateOf(false) }
    var typed by remember(initial) { mutableStateOf(initial.toString()) }
    val parsed = runCatching { LocalDate.parse(typed.trim()) }.getOrNull()?.takeIf { it.year in years }
    Form(t("Выбрать дату", "Choose a date"), dismiss = onDismiss,
        confirm = if (entering) ({ parsed?.let(onSelect); Unit }) else null,
        enabled = parsed != null, confirmLabel = t("Выбрать", "Select")) {
        if (entering) {
            OutlinedTextField(typed, { if (it.length <= 10) typed = it }, Modifier.fillMaxWidth(),
                label = { Text(t("Дата · ГГГГ-ММ-ДД", "Date · YYYY-MM-DD")) }, singleLine = true,
                isError = typed.isNotBlank() && parsed == null)
        } else {
            CalendarView(month, initial, settings, emptyMap(), selectMonth = { month = it },
                selectDate = onSelect, years = years)
            TextButton(onClick = { entering = true }) { Text(t("Ввести дату", "Enter a date")) }
        }
    }
}

@Composable
internal fun WeeklyCalendarCopies(date: LocalDate?, minute: Int?, settings: DesktopSettings, zone: ZoneId,
    onDismiss: () -> Unit, onApply: (List<CalendarOccurrence>) -> Unit) {
    val initial = date?.takeIf { it.year in calendarSchedulingYears } ?: LocalDate.now(zone)
    var first by remember(initial) { mutableStateOf(initial) }
    var last by remember(initial) {
        mutableStateOf(minOf(initial.plusWeeks(3), LocalDate.of(calendarSchedulingYears.last, 12, 31)))
    }
    var timeText by remember { mutableStateOf(calendarTimeLabel(minute) ?: "09:00") }
    var choosingFirst by remember { mutableStateOf<Boolean?>(null) }
    val time = parseEditorTime(timeText)
    val copies = time?.let { weeklyCalendarCopies(first, last, it) }
    val selection = choosingFirst
    if (selection == null) {
        val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(UiStrings.locale)
        Form(t("Еженедельный повтор", "Repeat weekly"), onDismiss,
            confirm = { copies?.let(onApply) }, enabled = copies != null,
            confirmLabel = t("Создать копии", "Create copies")) {
            TextButton(onClick = { choosingFirst = true }) {
                val label = first.format(format)
                Text(t("Первый день · $label", "First day · $label"))
            }
            TextButton(onClick = { choosingFirst = false }) {
                val label = last.format(format)
                Text(t("Последний день · $label", "Last day · $label"))
            }
            OutlinedTextField(timeText, { if (it.length <= 5) timeText = it }, Modifier.fillMaxWidth(),
                label = { Text(t("Время · ЧЧ:ММ", "Time · HH:MM")) }, singleLine = true, isError = time == null)
            when {
                last < first -> Text(t("Последний день должен быть не раньше первого.", "The last day must be on or after the first day."))
                time != null && copies == null -> Text(t("Можно создать до $MAX_WEEKLY_COPIES копий за раз.",
                    "Create up to $MAX_WEEKLY_COPIES copies at a time."))
                copies != null -> {
                    val weekday = first.dayOfWeek.getDisplayName(TextStyle.FULL_STANDALONE, UiStrings.locale)
                    val count = copies.size
                    Text(t("$weekday · копий: $count", "$weekday · copies: $count"))
                }
            }
        }
    } else CalendarDateDialog(if (selection) first else last, settings, zone, calendarSchedulingYears,
        onDismiss = { choosingFirst = null }) {
        if (selection) first = it else last = it
        choosingFirst = null
    }
}
