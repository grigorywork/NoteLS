package com.notessync.app.data.local.model

/** Display fields for the calendar. Month rows carry no body or formatting. */
data class CalendarNoteEntry(
    val id: Long,
    val syncId: String,
    val dayKey: Long,
    val title: String,
    val isTask: Boolean,
    val isCompleted: Boolean,
    val taskColor: String,
    val calendarMinute: Int?,
    val content: String = "",
    val textFormat: String = ""
)
