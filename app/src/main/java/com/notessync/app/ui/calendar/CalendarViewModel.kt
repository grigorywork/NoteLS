package com.notessync.app.ui.calendar

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.model.CalendarNoteEntry
import com.notessync.app.ui.tasks.TaskCompletion
import com.notessync.app.widget.CalendarWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth

data class CalendarState(
    val month: YearMonth,
    val selectedDate: LocalDate,
    val cells: List<CalendarCell>,
    val notesByDay: Map<Long, List<CalendarNoteEntry>> = emptyMap(),
    val selectedNotes: List<CalendarNoteEntry> = emptyList()
)

private class VisibleMonth(val month: YearMonth) {
    val cells = CalendarMath.grid(month)
    val firstDay = cells.first().date.toEpochDay()
    val lastDay = cells.last().date.toEpochDay()
}
private class CalendarSelection(val visibleMonth: VisibleMonth, val date: LocalDate) {
    val dayKey = date.toEpochDay()
}
private data class CalendarMonthResult(val request: VisibleMonth, val notesByDay: Map<Long, List<CalendarNoteEntry>>)
private data class DayPreviewRequest(val selection: CalendarSelection, val visibility: Any)
private data class DayPreviewResult(val request: DayPreviewRequest, val notes: List<CalendarNoteEntry>)

@OptIn(ExperimentalCoroutinesApi::class)
class CalendarViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.get(application)
    private val noteDao = db.noteDao()
    private val actions = com.notessync.app.notes.actions.NoteActions(application, db)
    private val initialDate = LocalDate.now()
    private val initialMonth = VisibleMonth(YearMonth.from(initialDate))
    private val selection = MutableStateFlow(CalendarSelection(initialMonth, initialDate))
    private val dayPreviewVisibility = MutableStateFlow<Any?>(null)

    private val monthNotes: StateFlow<CalendarMonthResult?> = selection.map { it.visibleMonth }
        .distinctUntilChanged().flatMapLatest { request ->
            noteDao.observeCalendarMonth(request.firstDay, request.lastDay).distinctUntilChanged().map { notes ->
                CalendarMonthResult(request, withContext(Dispatchers.Default) { notes.groupBy { it.dayKey } })
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val dayPreview = combine(selection, dayPreviewVisibility) { selected, visibility ->
        visibility?.takeIf { selected.dayKey in selected.visibleMonth.firstDay..selected.visibleMonth.lastDay }
            ?.let { DayPreviewRequest(selected, it) }
    }.distinctUntilChanged().flatMapLatest { request ->
        flow<DayPreviewResult?> {
            emit(null)
            if (request != null) {
                val day = request.selection.dayKey
                emitAll(noteDao.observeForDayRange(day, day).map { notes ->
                    val display = withContext(Dispatchers.Default) {
                        notes.sortedBy { it.calendarMinute ?: -1 }.map { note ->
                            CalendarNoteEntry(note.id, note.syncId, day, note.title, note.isTask, note.isCompleted,
                                note.taskColor, note.calendarMinute, note.content, note.textFormat)
                        }
                    }
                    DayPreviewResult(request, display)
                })
            }
        }
    }

    val state: StateFlow<CalendarState> = combine(
        selection, monthNotes, dayPreviewVisibility, dayPreview
    ) { selected, monthResult, visibility, preview ->
        val month = selected.visibleMonth
        val grouped = monthResult?.takeIf { it.request === month }?.notesByDay.orEmpty()
        val dayEntries = grouped[selected.dayKey].orEmpty()
        val rich = preview?.takeIf { it.request.selection === selected && it.request.visibility === visibility }?.notes
        // A newer month emission can remove a newly protected note while the day query is reloading.
        val displayed = if (rich == null) dayEntries else {
            val visibleIdentities = dayEntries.associate { it.id to it.syncId }
            rich.filter { visibleIdentities[it.id] == it.syncId }
        }
        CalendarState(
            month = month.month,
            selectedDate = selected.date,
            cells = month.cells,
            notesByDay = grouped,
            selectedNotes = displayed
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        CalendarState(initialMonth.month, initialDate, initialMonth.cells)
    )

    fun previousMonth() = showMonth(selection.value.visibleMonth.month.minusMonths(1))
    fun nextMonth() = showMonth(selection.value.visibleMonth.month.plusMonths(1))

    fun showToday() = selectAgendaDate(LocalDate.now())

    fun selectDate(date: LocalDate) = select(selection.value.visibleMonth.month, date)

    fun selectAgendaDate(date: LocalDate) = select(YearMonth.from(date), date)

    private fun showMonth(month: YearMonth) = select(month, CalendarMath.initialSelection(month, LocalDate.now()))

    private fun select(month: YearMonth, date: LocalDate) {
        selection.update { current ->
            val visible = current.visibleMonth.takeIf { it.month == month } ?: VisibleMonth(month)
            if (current.visibleMonth === visible && current.date == date) current else CalendarSelection(visible, date)
        }
    }

    internal fun showDayBodyPreview(visible: Boolean) {
        dayPreviewVisibility.update { current -> if (visible) current ?: Any() else null }
    }

    fun toggleCompleted(note: NoteEntity) = toggleCompleted(note.id, note.syncId, note.isTask, note.isCompleted)

    internal fun toggleCompleted(note: CalendarNoteEntry) = toggleCompleted(note.id, note.syncId, note.isTask, note.isCompleted)

    private fun toggleCompleted(id: Long, syncId: String, isTask: Boolean, isCompleted: Boolean) {
        if (!isTask) return
        viewModelScope.launch {
            val changed = db.withTransaction {
                val fresh = noteDao.getById(id) ?: return@withTransaction false
                if (fresh.syncId != syncId || !fresh.isTask || fresh.isDeleted || fresh.isPurged ||
                    fresh.isCompleted != isCompleted || !actions.canAccess(fresh)) return@withTransaction false
                if (fresh.reminderAt != null || fresh.taskCountdownEndAt != null)
                    com.notessync.app.reminders.AlarmReconciler.requireRecovery(getApplication())
                noteDao.update(TaskCompletion.toggle(fresh))
                true
            }
            if (changed) {
                runCatching { com.notessync.app.reminders.AlarmReconciler.refreshNotes(getApplication(), db, setOf(id)) }
                CalendarWidgetProvider.refreshAll(getApplication())
            }
        }
    }
}
