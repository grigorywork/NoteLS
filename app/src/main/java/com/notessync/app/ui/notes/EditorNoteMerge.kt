package com.notessync.app.ui.notes

import com.notessync.app.data.local.entity.NoteEntity

/** A conflict preserves both the committed peer row and the complete local draft/history. */
internal class EditorSaveConflict : IllegalStateException("The same document field changed in another editor")

internal fun mergeEditorNote(local: NoteEntity, previous: NoteEntity?, fresh: NoteEntity?): NoteEntity {
    if (previous == null || fresh == null) return local
    fun <T> document(before: T, submitted: T, current: T): T = when {
        submitted == before -> current
        current == before || current == submitted -> submitted
        else -> throw EditorSaveConflict()
    }
    fun <T> metadata(before: T, submitted: T, current: T): T = if (submitted == before) current else submitted
    val body = document(previous.content to previous.textFormat, local.content to local.textFormat, fresh.content to fresh.textFormat)
    val timing = com.notessync.app.ui.tasks.mergeExternalTaskTiming(local, previous, fresh)
    return timing.copy(
        title = document(previous.title, local.title, fresh.title),
        content = body.first, textFormat = body.second,
        tablesData = document(previous.tablesData, local.tablesData, fresh.tablesData),
        isFavorite = metadata(previous.isFavorite, local.isFavorite, fresh.isFavorite),
        noteColor = metadata(previous.noteColor, local.noteColor, fresh.noteColor),
        taskColor = metadata(previous.taskColor, local.taskColor, fresh.taskColor),
        taskPriority = metadata(previous.taskPriority, local.taskPriority, fresh.taskPriority),
        taskDueAt = metadata(previous.taskDueAt, local.taskDueAt, fresh.taskDueAt),
        dayKey = metadata(previous.dayKey, local.dayKey, fresh.dayKey),
        calendarMinute = metadata(previous.calendarMinute, local.calendarMinute, fresh.calendarMinute),
        isTask = metadata(previous.isTask, local.isTask, fresh.isTask),
        // The existing timing merger protects external completion while a local watch gesture is pending.
        isCompleted = if (previous.isTask && local.isTask && fresh.isTask) timing.isCompleted else metadata(previous.isCompleted, local.isCompleted, fresh.isCompleted),
        taskCompletedAt = if (previous.isTask && local.isTask && fresh.isTask) timing.taskCompletedAt else metadata(previous.taskCompletedAt, local.taskCompletedAt, fresh.taskCompletedAt),
        taskElapsedMillis = if (previous.isTask && local.isTask && fresh.isTask) timing.taskElapsedMillis else metadata(previous.taskElapsedMillis, local.taskElapsedMillis, fresh.taskElapsedMillis),
        taskTimerStartedAt = if (previous.isTask && local.isTask && fresh.isTask) timing.taskTimerStartedAt else metadata(previous.taskTimerStartedAt, local.taskTimerStartedAt, fresh.taskTimerStartedAt),
        taskCountdownMillis = if (previous.isTask && local.isTask && fresh.isTask) timing.taskCountdownMillis else metadata(previous.taskCountdownMillis, local.taskCountdownMillis, fresh.taskCountdownMillis),
        taskCountdownEndAt = if (previous.isTask && local.isTask && fresh.isTask) timing.taskCountdownEndAt else metadata(previous.taskCountdownEndAt, local.taskCountdownEndAt, fresh.taskCountdownEndAt),
        reminderAt = if (previous.isTask && local.isTask && fresh.isTask) timing.reminderAt else metadata(previous.reminderAt, local.reminderAt, fresh.reminderAt)
    )
}
