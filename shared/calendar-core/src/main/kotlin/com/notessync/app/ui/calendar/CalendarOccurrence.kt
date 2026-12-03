package com.notessync.app.ui.calendar

import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

val calendarSchedulingYears = 1900..2100
const val MAX_WEEKLY_COPIES = 53

fun calendarTimeLabel(minute: Int?): String? = minute?.takeIf { it in 0 until 24 * 60 }?.let {
    LocalTime.of(it / 60, it % 60).toString()
}

/** Calendar entries use civil days and optional local wall-clock times. */
data class CalendarOccurrence(val day: Long, val minute: Int? = null) {
    init {
        require(day in firstCalendarDay..lastCalendarDay)
        require(minute == null || minute in 0 until 24 * 60)
    }

    companion object {
        private val firstCalendarDay = LocalDate.of(calendarSchedulingYears.first, 1, 1).toEpochDay()
        private val lastCalendarDay = LocalDate.of(calendarSchedulingYears.last, 12, 31).toEpochDay()
    }
}

fun weeklyCalendarCopies(first: LocalDate, last: LocalDate, time: LocalTime): List<CalendarOccurrence>? {
    if (first.year !in calendarSchedulingYears || last.year !in calendarSchedulingYears || last < first) return null
    val count = ChronoUnit.WEEKS.between(first, last) + 1
    if (count > MAX_WEEKLY_COPIES) return null
    val minute = time.hour * 60 + time.minute
    return List(count.toInt()) { index -> CalendarOccurrence(first.plusWeeks(index.toLong()).toEpochDay(), minute) }
}
