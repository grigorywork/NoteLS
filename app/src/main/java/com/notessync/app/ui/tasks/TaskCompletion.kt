package com.notessync.app.ui.tasks

import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.model.TaskMetadataSnapshot
import com.notessync.app.data.local.model.nextChangeTimestamp

/** Единый переход состояния задачи для списка, доски, календаря и окна виджета. */
object TaskCompletion {

    fun toggle(note: NoteEntity, now: Long = System.currentTimeMillis()): NoteEntity {
        if (!note.isTask) return note
        val next = toggle(TaskMetadataSnapshot(note.id, note.syncId, note.isTask, note.isCompleted,
            note.taskElapsedMillis, note.taskTimerStartedAt, note.taskCountdownMillis,
            note.taskCountdownEndAt, note.taskCompletedAt, note.reminderAt, note.taskDueAt), now)
        return note.copy(isCompleted = next.isCompleted, taskCompletedAt = next.taskCompletedAt,
            taskElapsedMillis = next.taskElapsedMillis, taskTimerStartedAt = next.taskTimerStartedAt,
            taskCountdownMillis = next.taskCountdownMillis, taskCountdownEndAt = next.taskCountdownEndAt,
            reminderAt = next.reminderAt, updatedAt = nextChangeTimestamp(note.updatedAt, now), dirty = true)
    }

    internal fun toggle(current: TaskMetadataSnapshot, now: Long): TaskMetadataSnapshot {
        if (!current.isTask) return current
        if (current.isCompleted) return current.copy(isCompleted = false, taskCompletedAt = null)
        val timer = TaskTimer.pause(current.taskElapsedMillis, current.taskTimerStartedAt, now)
        return current.copy(isCompleted = true, taskCompletedAt = now, reminderAt = null,
            taskElapsedMillis = timer.elapsedMillis, taskTimerStartedAt = null,
            taskCountdownMillis = TaskTimer.countdownRemaining(current.taskCountdownMillis, current.taskCountdownEndAt, now),
            taskCountdownEndAt = null)
    }
}
