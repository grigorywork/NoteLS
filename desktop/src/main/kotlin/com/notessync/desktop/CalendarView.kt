package com.notessync.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.UiStrings
import com.notessync.app.ui.calendar.CalendarMath
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle

@Composable
internal fun CalendarView(month: YearMonth, selected: LocalDate, settings: DesktopSettings, counts: Map<Long, Int>,
    selectMonth: (YearMonth) -> Unit, selectDate: (LocalDate) -> Unit, years: IntRange = 1..9999) {
    val locale = UiStrings.locale
    val font = remember(settings.calendarFont, settings.font) { desktopFont(settings.calendarFont ?: settings.font) }
    val size = when (settings.calendarTextSize) {
        CalendarTextSize.NORMAL -> 1f
        CalendarTextSize.LARGE -> 1.15f
        CalendarTextSize.EXTRA_LARGE -> 1.3f
    }
    val typography = MaterialTheme.typography
    val titleStyle = typography.titleMedium.copy(fontFamily = font, fontSize = typography.titleMedium.fontSize * size)
    val labelStyle = typography.labelMedium.copy(fontFamily = font, fontSize = typography.labelMedium.fontSize * size)
    val bodyStyle = typography.bodyMedium.copy(fontFamily = font, fontSize = typography.bodyMedium.fontSize * size)
    val title = remember(month, locale) { month.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale)) }
    val cells = remember(month) { CalendarMath.grid(month) }
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { selectMonth(month.minusMonths(1)) }, enabled = month.minusMonths(1).year in years) {
                Text("‹", Modifier.menuDescription(t("Предыдущий месяц", "Previous month")))
            }
            Text(title, Modifier.weight(1f), textAlign = TextAlign.Center, style = titleStyle)
            TextButton(onClick = { selectDate(LocalDate.now()) }, enabled = LocalDate.now().year in years) { Text(t("Сегодня", "Today")) }
            TextButton(onClick = { selectMonth(month.plusMonths(1)) }, enabled = month.plusMonths(1).year in years) {
                Text("›", Modifier.menuDescription(t("Следующий месяц", "Next month")))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            DayOfWeek.entries.forEach {
                Text(it.getDisplayName(TextStyle.SHORT, locale), Modifier.weight(1f), textAlign = TextAlign.Center,
                    style = labelStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                week.forEach { cell ->
                    val count = counts[cell.date.toEpochDay()] ?: 0
                    Surface(onClick = { selectDate(cell.date) }, modifier = Modifier.weight(1f),
                        enabled = cell.date.year in years,
                        color = if (selected == cell.date) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                        contentColor = when {
                            selected == cell.date -> MaterialTheme.colorScheme.onPrimaryContainer
                            cell.inMonth -> MaterialTheme.colorScheme.onSurface
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }, shape = MaterialTheme.shapes.small) {
                        Text(if (count > 0) "${cell.date.dayOfMonth} · $count" else "${cell.date.dayOfMonth}",
                            Modifier.padding(vertical = 5.dp).menuDescription(cell.date.toString()), textAlign = TextAlign.Center,
                            style = bodyStyle)
                    }
                }
            }
        }
    }
}
