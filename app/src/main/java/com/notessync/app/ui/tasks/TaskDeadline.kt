package com.notessync.app.ui.tasks

import com.notessync.app.i18n.uiText
import java.time.ZoneId

enum class TaskDueFilter(private val text: String) {
    ALL("Любой срок"), OVERDUE("Просроченные"), TODAY("Срок сегодня"), UPCOMING("Предстоящие"), NONE("Без срока");
    val label get() = uiText(text)
}
data class TaskFilters(val due: TaskDueFilter = TaskDueFilter.ALL, val priority: Int? = null,
    val notebookId: Long? = null, val tagId: Long? = null,
    // Этап 80: «Запущенные» — у задачи идёт секундомер или обратный отсчёт.
    val running: Boolean = false) {
    fun normalized() = copy(priority = priority?.takeIf { it in 0..3 }, notebookId = notebookId?.takeIf { it >= 0 }, tagId = tagId?.takeIf { it > 0 })
}
/** Recheck cached rows at a clock boundary while the new SQL result is in flight. */
internal fun <T : com.notessync.app.data.local.model.NoteListEntry> filterCachedTasks(notes: List<T>, filter: TaskDueFilter,
    running: Boolean, now: Long, zone: ZoneId): List<T> {
    val dated = if (filter == TaskDueFilter.ALL) notes else {
        val ranges = if (filter == TaskDueFilter.TODAY) TaskDeadlines.dayRanges(now, zone) else emptyList()
        notes.filter { note ->
            val at = note.taskDueAt
            when (filter) {
                TaskDueFilter.ALL -> true
                TaskDueFilter.NONE -> at == null
                TaskDueFilter.OVERDUE -> at != null && at < now
                TaskDueFilter.UPCOMING -> at != null && at >= now
                TaskDueFilter.TODAY -> at != null && ranges.any { (from, until) -> at >= from && at < until }
            }
        }
    }
    if (!running) return dated
    // Этап 80: пауза не считается запуском, поэтому смотрим только на идущий отсчёт.
    return dated.filter { it.taskTimerStartedAt != null || (it.taskCountdownEndAt ?: 0L) > now }
}
