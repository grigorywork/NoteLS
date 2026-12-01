package com.notessync.app.ui.board

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.UiStrings
import com.notessync.app.i18n.uiText
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private const val DAY_MILLIS = 86_400_000L
private val factYears = 1900..2100

internal fun boardFactDateText(epochDay: Long): String =
    LocalDate.ofEpochDay(epochDay).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(UiStrings.locale))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BoardFactDatePicker(value: Long?, dismiss: () -> Unit, select: (Long) -> Unit) {
    val initial = value?.let(LocalDate::ofEpochDay)?.takeIf { it.year in factYears }
    val configuration = LocalConfiguration.current
    if (configuration.screenWidthDp < 360) {
        CompactBoardFactDate(initial, dismiss, select)
        return
    }

    val locale = UiStrings.locale
    val localized = remember(configuration, locale) { Configuration(configuration).apply { setLocale(locale) } }
    val context = LocalContext.current
    val localizedContext = remember(context, localized) { context.createConfigurationContext(localized) }
    CompositionLocalProvider(LocalConfiguration provides localized) {
        val picker = rememberDatePickerState(initialSelectedDateMillis = initial?.toEpochDay()?.times(DAY_MILLIS),
            yearRange = factYears)
        DatePickerDialog(
            onDismissRequest = dismiss,
            confirmButton = {
                TextButton(enabled = picker.selectedDateMillis != null, onClick = {
                    picker.selectedDateMillis?.let { select(it / DAY_MILLIS) }
                }) { Text(uiText("Выбрать")) }
            },
            dismissButton = { TextButton(onClick = dismiss) { Text(uiText("Отмена")) } }
        ) {
            CompositionLocalProvider(LocalConfiguration provides localized, LocalContext provides localizedContext) {
                DatePicker(picker)
            }
        }
    }
}

@Composable
private fun CompactBoardFactDate(initial: LocalDate?, dismiss: () -> Unit, select: (Long) -> Unit) {
    var day by remember { mutableStateOf(initial?.dayOfMonth?.toString().orEmpty()) }
    var month by remember { mutableStateOf(initial?.monthValue?.toString().orEmpty()) }
    var year by remember { mutableStateOf(initial?.year?.toString().orEmpty()) }
    val candidate = remember(day, month, year) { parseBoardFactDate(day, month, year) }
    val invalid = day.isNotEmpty() && month.isNotEmpty() && year.length == 4 && candidate == null
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(uiText("Дата")) },
        text = {
            LazyColumn(Modifier.heightIn(max = 280.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FactDatePart(day, 2, uiText("Число"), Modifier.weight(1f)) { day = it }
                        FactDatePart(month, 2, uiText("Месяц"), Modifier.weight(1f)) { month = it }
                    }
                }
                item { FactDatePart(year, 4, uiText("Год"), Modifier.fillMaxWidth()) { year = it } }
                if (invalid) item { Text(uiText("Введите корректную дату")) }
            }
        },
        confirmButton = {
            TextButton(enabled = candidate != null, onClick = { candidate?.let(select) }) { Text(uiText("Выбрать")) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(uiText("Отмена")) } }
    )
}

@Composable
private fun FactDatePart(value: String, limit: Int, label: String, modifier: Modifier, change: (String) -> Unit) {
    OutlinedTextField(
        value, onValueChange = { if (it.length <= limit && it.all(Char::isDigit)) change(it) },
        modifier = modifier, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
    )
}

internal fun parseBoardFactDate(day: String, month: String, year: String): Long? {
    val yearNumber = year.toIntOrNull()?.takeIf { it in factYears } ?: return null
    val monthNumber = month.toIntOrNull() ?: return null
    val dayNumber = day.toIntOrNull() ?: return null
    return runCatching { LocalDate.of(yearNumber, monthNumber, dayNumber).toEpochDay() }.getOrNull()
}
