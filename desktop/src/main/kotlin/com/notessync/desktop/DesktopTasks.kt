package com.notessync.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.ui.tasks.TaskTimer
import kotlinx.coroutines.delay

internal fun NoteDto.pauseClocks(at: Long): NoteDto = copy(
    taskElapsedMillis = TaskTimer.elapsedAt(taskElapsedMillis, taskTimerStartedAt, at),
    taskTimerStartedAt = null,
    taskCountdownMillis = TaskTimer.countdownRemaining(taskCountdownMillis, taskCountdownEndAt, at),
    taskCountdownEndAt = null,
    subtasks = subtasks?.map { it.paused(at) }
)

internal enum class ClockCommand {
    TOGGLE_STOPWATCH, RESET_STOPWATCH, START_COUNTDOWN, TOGGLE_COUNTDOWN, CLEAR_COUNTDOWN
}

internal data class EditorClocks(val elapsed: Long, val started: Long?, val countdown: Long, val endAt: Long?) {
    fun apply(note: NoteDto): NoteDto {
        require(note.isTask && !note.isCompleted && !note.deleted && elapsed >= 0 && countdown >= 0 &&
            (started == null || started > 0) && (endAt == null || endAt > 0))
        return note.copy(taskElapsedMillis = elapsed, taskTimerStartedAt = started,
            taskCountdownMillis = countdown, taskCountdownEndAt = endAt)
    }

    companion object {
        fun of(note: NoteDto) = EditorClocks(note.taskElapsedMillis, note.taskTimerStartedAt,
            note.taskCountdownMillis, note.taskCountdownEndAt)
    }
}

internal fun NoteDto.changeClock(command: ClockCommand, now: Long, duration: Long = 0): NoteDto {
    check(isTask && !deleted && !isCompleted)
    return when (command) {
        ClockCommand.TOGGLE_STOPWATCH, ClockCommand.RESET_STOPWATCH -> {
            val timer = if (command == ClockCommand.TOGGLE_STOPWATCH) {
                TaskTimer.toggle(taskElapsedMillis, taskTimerStartedAt, now)
            } else TaskTimer.reset()
            copy(taskElapsedMillis = timer.elapsedMillis, taskTimerStartedAt = timer.startedAt)
        }
        ClockCommand.START_COUNTDOWN -> {
            require(duration in 1_000..MAX_COUNTDOWN_MILLIS)
            copy(taskCountdownMillis = duration, taskCountdownEndAt = TaskTimer.countdownStart(duration, now))
        }
        ClockCommand.TOGGLE_COUNTDOWN -> {
            val endAt = taskCountdownEndAt
            if (endAt == null) copy(taskCountdownEndAt = TaskTimer.countdownStart(taskCountdownMillis, now))
            else copy(taskCountdownMillis = TaskTimer.countdownRemaining(taskCountdownMillis, endAt, now),
                taskCountdownEndAt = null)
        }
        ClockCommand.CLEAR_COUNTDOWN -> copy(taskCountdownMillis = 0, taskCountdownEndAt = null)
    }
}

private const val MAX_COUNTDOWN_MILLIS = 99L * 3_600_000 + 59 * 60_000 + 59 * 1000

internal fun countdownDuration(text: String): Long? {
    val parts = text.trim().split(':')
    if (parts.size !in 2..3 || parts.any { it.length !in 1..2 || it.any { digit -> digit !in '0'..'9' } }) return null
    val seconds = parts.last().toInt()
    val minutes = parts[parts.lastIndex - 1].toInt()
    val hours = if (parts.size == 3) parts.first().toInt() else 0
    if (minutes > 59 || seconds > 59) return null
    return ((hours * 3600L + minutes * 60 + seconds) * 1000).takeIf { it > 0 }
}

@Composable
internal fun CountdownDialog(busy: Boolean, dismiss: () -> Unit, start: (Long) -> Unit) {
    var text by remember { mutableStateOf("00:25:00") }
    val duration = countdownDuration(text)
    Form(t("Обратный отсчёт", "Countdown"), dismiss,
        confirm = { duration?.let(start) }, enabled = duration != null && !busy,
        confirmLabel = t("Запустить", "Start")) {
        OutlinedTextField(text, { if (it.length <= 8) text = it }, singleLine = true,
            enabled = !busy, isError = duration == null, label = { Text("HH:MM:SS") })
    }
}

@Composable
internal fun TaskClockStatus(note: NoteDto, active: Boolean, modifier: Modifier = Modifier) {
    val hasStopwatch = note.taskTimerStartedAt != null || note.taskElapsedMillis > 0
    val hasCountdown = note.taskCountdownEndAt != null || note.taskCountdownMillis > 0
    if (!note.isTask || note.deleted || !hasStopwatch && !hasCountdown) return
    val endAt = note.taskCountdownEndAt
    var now by remember(note.taskTimerStartedAt, endAt) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(note.taskTimerStartedAt, endAt, active) {
        if (!active) return@LaunchedEffect
        while (true) {
            now = System.currentTimeMillis()
            if (note.taskTimerStartedAt == null && (endAt == null || endAt <= now)) break
            delay(1000L - now.mod(1000L))
        }
    }
    val parts = buildList {
        if (hasStopwatch) {
            val elapsed = TaskTimer.elapsedAt(note.taskElapsedMillis, note.taskTimerStartedAt, now)
            add(t("Секундомер", "Stopwatch") + " " + TaskTimer.format(elapsed))
        }
        if (hasCountdown) {
            val remaining = TaskTimer.countdownRemaining(note.taskCountdownMillis, endAt, now)
            add(if (endAt != null && remaining == 0L) t("Время вышло", "Time is up")
                else t("Таймер", "Timer") + " " + TaskTimer.format(remaining))
        }
    }
    Text(parts.joinToString(" · "), modifier, style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}
