package com.notessync.app.ui.tasks

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Event
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.notessync.app.data.local.model.NoteListEntry
import com.notessync.app.i18n.uiText
import com.notessync.app.ui.common.formatDateTime
import com.notessync.app.ui.notes.*
import kotlinx.coroutines.delay
import java.time.*

@Composable
internal fun TaskDeadlinePicker(value: Long?, enabled: Boolean, onChange: (Long?) -> Unit) =
    TaskDeadlinePickerContent(value, enabled, onChoose = { onChange(it); true })

@Composable
internal fun TaskDeadlineDialog(value: Long?, enabled: Boolean, onChange: (Long?) -> Unit, onDismiss: () -> Unit) =
    TaskDeadlinePickerContent(value, enabled, onChoose = { onChange(it); true }, showTrigger = false, onDismiss = onDismiss)

@Composable
internal fun CountdownDeadlineDialog(value: Long?, onDismiss: () -> Unit, enabled: Boolean = true,
    timeTitle: String = "Время срока", maxEndAt: Long? = null, onStart: (Long) -> Boolean) =
    TaskDeadlinePickerContent(value, enabled = enabled, onChoose = { it?.let(onStart) == true },
        showTrigger = false, onDismiss = onDismiss, forCountdown = true, timeTitle = timeTitle, maxEndAt = maxEndAt)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TaskDeadlinePickerContent(value: Long?, enabled: Boolean, onChoose: (Long?) -> Boolean,
    showTrigger: Boolean = true, onDismiss: () -> Unit = {}, forCountdown: Boolean = false,
    timeTitle: String = "Время срока", maxEndAt: Long? = null) {
    var step by rememberSaveable { mutableIntStateOf(if (showTrigger) 0 else 1) }
    var day by rememberSaveable { mutableLongStateOf(LocalDate.now().toEpochDay()) }
    val zone = ZoneId.systemDefault()
    fun close() { step = 0; onDismiss() }
    if (showTrigger) AssistChip(onClick = { step = 1 }, enabled = enabled,
        label = { Text(value?.let { uiText("Срок: %1\$s", formatDateTime(it)) } ?: uiText("Срок задачи")) },
        leadingIcon = { Icon(Icons.Default.Event, null) })
    if (step == 1) {
        val today = LocalDate.now(zone)
        val saved = value?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val initial = if (forCountdown) maxOf(saved ?: today, today) else saved ?: today
        val bounded = initial.coerceIn(LocalDate.of(1900, 1, 1), LocalDate.of(2100, 12, 31))
        val lastDay = maxEndAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val selectable = remember(forCountdown, today, lastDay) {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                    if (!forCountdown) return true
                    val date = Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate()
                    return date >= today && (lastDay == null || date <= lastDay)
                }
                override fun isSelectableYear(year: Int) = !forCountdown ||
                    (year >= today.year && (lastDay == null || year <= lastDay.year))
            }
        }
        val picker = rememberDatePickerState(initialSelectedDateMillis = bounded.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            yearRange = 1900..2100, selectableDates = selectable)
        val selected = picker.selectedDateMillis?.takeIf(selectable::isSelectableDate)
        DatePickerDialog(onDismissRequest = { close() }, confirmButton = {
            TextButton(enabled = selected != null, onClick = {
                selected?.let {
                    day = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()
                    step = 2
                }
            }) { Text(uiText("Далее")) }
        }, dismissButton = {
            Row { if (value != null && !forCountdown) TextButton(onClick = { if (onChoose(null)) close() }) { Text(uiText("Убрать срок")) }
                TextButton(onClick = { close() }) { Text(uiText("Отмена")) } }
        }) { DatePicker(picker) }
    }
    if (step == 2) {
        val saved = value?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime() }
        val time = saved?.toLocalTime() ?: LocalTime.of(23, 59)
        val picker = rememberTimePickerState(initialHour = time.hour, initialMinute = time.minute, is24Hour = true)
        val date = LocalDate.ofEpochDay(day)
        val selected = LocalTime.of(picker.hour, picker.minute)
        val at = if (saved?.withSecond(0)?.withNano(0) == date.atTime(selected)) value
            else TaskDeadlines.localTimeMillis(date, selected, zone)?.takeIf { TaskDeadlines.valid(it) }
        val now = System.currentTimeMillis()
        val exceededLimit = maxEndAt?.takeIf { at != null && at > it }
        val deadline = at?.takeIf { (!forCountdown || it > now) && exceededLimit == null }
        val dayEnd = if (forCountdown) TaskDeadlines.endOfDay(date, zone)?.takeIf {
            it > now && TaskDeadlines.valid(it) && (maxEndAt == null || it <= maxEndAt)
        } else null
        var rejected by remember(day, selected) { mutableStateOf(false) }
        fun choose(target: Long) {
            if (onChoose(target)) close() else rejected = true
        }
        AlertDialog(onDismissRequest = { close() }, title = { Text(uiText(timeTitle)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!forCountdown) Text(uiText("Срок не включает напоминание или таймер."), style = MaterialTheme.typography.bodySmall)
                ScrollTimePicker(picker)
                if (forCountdown) TextButton(enabled = enabled && dayEnd != null, onClick = { dayEnd?.let(::choose) }) {
                    Text(uiText("До конца выбранного дня"))
                }
                if (at == null) Text(uiText("Выберите другое время для этой даты."), color = MaterialTheme.colorScheme.error)
                else if (exceededLimit != null) Text(uiText("Окончание не позднее %1\$s.", formatDateTime(exceededLimit)),
                    color = MaterialTheme.colorScheme.error)
                else if (rejected || (forCountdown && deadline == null)) Text(uiText("Выберите будущий срок."), color = MaterialTheme.colorScheme.error)
            } }, confirmButton = { TextButton(onClick = {
                deadline?.let(::choose)
            }, enabled = enabled && deadline != null) { Text(uiText(if (forCountdown) "Запустить" else "Готово")) } },
            dismissButton = { TextButton(onClick = { close() }) { Text(uiText("Отмена")) } })
    }
}

@Composable
internal fun TaskDeadlineLabel(at: Long?, now: Long, completed: Boolean, color: Color = LocalContentColor.current) {
    if (at == null) return
    val overdue = !completed && at < now
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val tint = if (overdue) MaterialTheme.colorScheme.error else color
        Icon(Icons.Default.Event, null, tint = tint, modifier = Modifier.size(18.dp))
        Text(uiText(if (overdue) "Просрочено: %1\$s" else "Срок: %1\$s", formatDateTime(at)), color = tint,
            style = MaterialTheme.typography.bodySmall, maxLines = 2)
    }
}

/** One foreground deadline/countdown boundary wake-up; no periodic/background job. */
@Composable
internal fun TaskDeadlineClock(
    viewModel: NotesViewModel,
    filter: NoteFilter,
    notes: List<NoteListEntry>,
    boardDeadline: Long? = null
) {
    val now by viewModel.taskClock.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    LifecycleStartEffect(viewModel, context) {
        viewModel.refreshTaskClock()
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) { viewModel.refreshTaskClock() }
        }
        val events = android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_DATE_CHANGED); addAction(android.content.Intent.ACTION_TIME_CHANGED); addAction(android.content.Intent.ACTION_TIMEZONE_CHANGED)
        }
        // Only protected system clock broadcasts; also delivered on Android versions before33.
        androidx.core.content.ContextCompat.registerReceiver(context, receiver, events, androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
        onStopOrDispose { context.unregisterReceiver(receiver); viewModel.markListHidden() }
    }
    val deadline = if (filter.isUnfinished()) viewModel.nextTaskDue.collectAsStateWithLifecycle().value else remember(notes, now) {
        notes.asSequence().filter { it.isTask && !it.isCompleted }.mapNotNull { it.taskDueAt }.filter { it >= now }.minOrNull()
    }
    // Countdown completion does not write to Room. Refresh the running filter even
    // when notifications are unavailable and the task has no separate due date.
    val countdown = remember(notes, now) {
        notes.asSequence().filter { it.isTask && !it.isCompleted }
            .mapNotNull { it.taskCountdownEndAt }.filter { it >= now }.minOrNull()
    }
    val nearest = listOfNotNull(deadline, countdown, boardDeadline).minOrNull()
    LaunchedEffect(lifecycle, filter, now, nearest) {
        if (!filter.isUnfinished() && nearest == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val current = viewModel.taskTimeSource()
            val target = TaskDeadlines.nextRefresh(current, nearest, ZoneId.systemDefault(), capturedAt = now)
            delay((target - current).coerceAtLeast(1))
            viewModel.refreshTaskClock()
        }
    }
}
