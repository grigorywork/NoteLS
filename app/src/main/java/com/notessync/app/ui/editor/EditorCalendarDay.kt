package com.notessync.app.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.notessync.app.i18n.UiStrings
import com.notessync.app.i18n.uiText
import com.notessync.app.ui.calendar.CalendarOccurrence
import com.notessync.app.ui.calendar.MAX_WEEKLY_COPIES
import com.notessync.app.ui.calendar.calendarSchedulingYears
import com.notessync.app.ui.calendar.calendarTimeLabel
import com.notessync.app.ui.calendar.weeklyCalendarCopies
import com.notessync.app.ui.tasks.ScrollTimePicker
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle

internal enum class CalendarDayAction { MOVE, COPY, WEEKLY }

private fun calendarDate(day: Long?): LocalDate? =
    day?.let { runCatching { LocalDate.ofEpochDay(it) }.getOrNull() }

internal fun calendarDayLabel(day: Long): String? = calendarDate(day)
    ?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(UiStrings.locale))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorCalendarDay(currentDay: Long?, action: CalendarDayAction, onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    val initial = calendarDate(currentDay) ?: LocalDate.now()
    val label = when {
        action == CalendarDayAction.COPY -> "Дублировать"
        currentDay == null -> "Назначить дату"
        else -> "Перенести"
    }
    PickCalendarDate(initial, uiText(label), onDismiss) { onPick(it.toEpochDay()) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickCalendarDate(initial: LocalDate, confirmLabel: String, onDismiss: () -> Unit, onPick: (LocalDate) -> Unit) {
    val bounded = initial.coerceIn(LocalDate.of(calendarSchedulingYears.first, 1, 1),
        LocalDate.of(calendarSchedulingYears.last, 12, 31))
    val picker = rememberDatePickerState(
        initialSelectedDateMillis = bounded.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        yearRange = calendarSchedulingYears
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(enabled = picker.selectedDateMillis != null, onClick = {
                picker.selectedDateMillis?.let { selected ->
                    onPick(Instant.ofEpochMilli(selected).atZone(ZoneOffset.UTC).toLocalDate())
                }
            }) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText("Отмена")) } }
    ) {
        DatePicker(picker)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorWeeklyCopies(currentDay: Long?, currentMinute: Int?, onDismiss: () -> Unit,
    onApply: (List<CalendarOccurrence>) -> Unit) {
    val initial = calendarDate(currentDay)?.takeIf { it.year in calendarSchedulingYears } ?: LocalDate.now()
    var first by remember(initial) { mutableStateOf(initial) }
    var last by remember(initial) { mutableStateOf(minOf(initial.plusWeeks(3), LocalDate.of(calendarSchedulingYears.last, 12, 31))) }
    var timeText by rememberSaveable { mutableStateOf(calendarTimeLabel(currentMinute) ?: "09:00") }
    var choosingTime by rememberSaveable { mutableStateOf(false) }
    var choosing by remember { mutableStateOf<RepeatDate?>(null) }
    val time = timeText.takeIf { it.length == 5 }?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
    val copies = time?.let { weeklyCalendarCopies(first, last, it) }
    val field = choosing
    if (choosingTime) {
        val initialTime = time ?: LocalTime.of(9, 0)
        val picker = rememberTimePickerState(initialTime.hour, initialTime.minute, is24Hour = true)
        AlertDialog(onDismissRequest = { choosingTime = false }, title = { Text(uiText("Время")) },
            text = { ScrollTimePicker(picker) }, confirmButton = {
                TextButton(onClick = {
                    timeText = checkNotNull(calendarTimeLabel(picker.hour * 60 + picker.minute))
                    choosingTime = false
                }) { Text(uiText("Готово")) }
            }, dismissButton = { TextButton(onClick = { choosingTime = false }) { Text(uiText("Отмена")) } })
    } else if (field == null) AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(uiText("Еженедельный повтор")) },
        text = {
            Column {
                TextButton(onClick = { choosing = RepeatDate.FIRST }) {
                    Text(uiText("Первый день · %1\$s", calendarDayLabel(first.toEpochDay())))
                }
                TextButton(onClick = { choosing = RepeatDate.LAST }) {
                    Text(uiText("Последний день · %1\$s", calendarDayLabel(last.toEpochDay())))
                }
                OutlinedTextField(timeText, { if (it.length <= 5) timeText = it }, Modifier.fillMaxWidth(),
                    label = { Text(uiText("Время · ЧЧ:ММ")) }, singleLine = true, isError = time == null,
                    trailingIcon = {
                        IconButton(onClick = { choosingTime = true }) { Icon(Icons.Default.Schedule, uiText("Выбрать время")) }
                    })
                when {
                    last < first -> Text(uiText("Последний день должен быть не раньше первого."))
                    time != null && copies == null -> Text(uiText("Можно создать до %1\$s копий за раз.", MAX_WEEKLY_COPIES))
                    copies != null -> Text(uiText("%1\$s · копий: %2\$s",
                        first.dayOfWeek.getDisplayName(TextStyle.FULL_STANDALONE, UiStrings.locale), copies.size))
                }
            }
        },
        confirmButton = {
            TextButton(enabled = copies != null, onClick = { copies?.let(onApply) }) {
                Text(uiText("Создать копии"))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText("Отмена")) } }
    ) else PickCalendarDate(if (field == RepeatDate.FIRST) first else last, uiText("Выбрать"),
        onDismiss = { choosing = null }) { day ->
        if (field == RepeatDate.FIRST) first = day else last = day
        choosing = null
    }
}

private enum class RepeatDate { FIRST, LAST }
