package com.notessync.desktop

import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.ui.tasks.TaskTimer

internal fun NoteDto.pauseClocks(at: Long): NoteDto = copy(
    taskElapsedMillis = TaskTimer.elapsedAt(taskElapsedMillis, taskTimerStartedAt, at),
    taskTimerStartedAt = null,
    taskCountdownMillis = TaskTimer.countdownRemaining(taskCountdownMillis, taskCountdownEndAt, at),
    taskCountdownEndAt = null,
    subtasks = subtasks?.map { it.paused(at) }
)
