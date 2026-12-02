package com.notessync.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Event
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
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
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.UiStrings
import com.notessync.app.sync.protocol.NoteDto
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val deadlineYears = 1900..2100

internal fun taskEditorDate(note: NoteDto?, calendarDay: LocalDate?, today: LocalDate, zone: ZoneId): LocalDate? {
    if (note != null) return note.taskDeadline?.at?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
    return (calendarDay ?: today).takeIf { it.year in deadlineYears }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskDateField(date: LocalDate?, enabled: Boolean, settings: DesktopSettings, zone: ZoneId,
    reportTodayBounds: ((Rect) -> Unit)? = null, change: (LocalDate?) -> Unit) {
    var pickerOpen by remember { mutableStateOf(false) }
    val locale = UiStrings.locale
    val formatted = remember(date, locale) { date?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        AssistChip(onClick = { pickerOpen = true }, enabled = enabled, modifier = Modifier.align(Alignment.CenterVertically),
            label = { Text(formatted?.let { t("Срок $it", "Due $it") } ?: t("Назначить срок", "Set due date")) },
            leadingIcon = { Icon(Icons.Default.Event, null, Modifier.size(18.dp)) })
        if (enabled) {
            val todayButton = Modifier.align(Alignment.CenterVertically).then(if (reportTodayBounds == null) Modifier else
                Modifier.onGloballyPositioned { reportTodayBounds(it.boundsInRoot()) })
            TextButton(onClick = { change(LocalDate.now(zone)) }, modifier = todayButton) { Text(t("Сегодня", "Today")) }
            if (date != null) TextButton(onClick = { change(null) }, modifier = Modifier.align(Alignment.CenterVertically)) {
                Text(t("Убрать срок", "Clear due date"))
            }
        }
    }
    if (pickerOpen && enabled) {
        val today = LocalDate.now(zone)
        val initial = (date ?: today).coerceIn(LocalDate.of(deadlineYears.first, 1, 1), LocalDate.of(deadlineYears.last, 12, 31))
        var month by remember(initial) { mutableStateOf(YearMonth.from(initial)) }
        Form(t("Выбрать дату", "Choose a date"), dismiss = { pickerOpen = false }) {
            CalendarView(month, initial, settings, emptyMap(), selectMonth = { month = it }, selectDate = {
                change(it)
                pickerOpen = false
            }, years = deadlineYears)
        }
    }
}
