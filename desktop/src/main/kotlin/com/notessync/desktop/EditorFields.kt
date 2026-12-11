package com.notessync.desktop

import com.notessync.app.data.json.JsonDepth
import com.notessync.app.notes.drawing.Drawings
import com.notessync.app.notes.subtasks.Subtask
import com.notessync.app.notes.subtasks.Subtasks
import com.notessync.app.notes.tables.NoteTables
import com.notessync.app.notes.text.FormatKind
import com.notessync.app.notes.text.TextFormatting
import com.notessync.app.ui.tasks.taskColorOptionOrNull
import com.notessync.app.ui.tasks.TaskPriority
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.sync.protocol.TaskDeadlineDto
import com.notessync.appearance.NoteBackgroundPreset
import kotlinx.serialization.json.Json

internal const val DESKTOP_EDITOR_BODY_LIMIT = 200_000

internal data class EditorFields(
    val formatting: String? = null,
    val tables: String? = null,
    val subtasks: List<Subtask>? = null,
    val drawing: String? = null,
    val attachments: AttachmentEdits = AttachmentEdits(),
    val taskColor: String? = null,
    val noteColor: String? = null,
    val tags: List<String>? = null,
    val priority: Int? = null,
    val clocks: EditorClocks? = null,
    val reminder: TaskDeadlineDto? = null
) {
    fun requireValid(body: String, isTask: Boolean) {
        formatting?.let { require(editableFormatting(it, body) != null) }
        tables?.let { require(NoteTables.decode(JsonDepth.bounded(it)) != null) }
        subtasks?.let { Subtasks.checked(it) }
        drawing?.let { require(Drawings.decode(it).unsupported.isEmpty()) }
        require(attachments.added.size <= MAX_PENDING_ATTACHMENTS)
        taskColor?.let { require(isTask && (it.isEmpty() || taskColorOptionOrNull(it) != null)) }
        noteColor?.let {
            require(it.isEmpty() || NoteBackgroundPreset.forKey(it) != null ||
                (!isTask && taskColorOptionOrNull(it) != null))
        }
        tags?.let { require(it.all(String::isNotBlank)) }
        priority?.let { value -> require(TaskPriority.entries.any { it.value == value }) }
        reminder?.at?.let { require(it > System.currentTimeMillis()) }
    }

    fun applyTiming(note: NoteDto): NoteDto {
        val timed = clocks?.apply(note) ?: note
        if (reminder == null) return timed
        require(reminder.at == null || !timed.isTask || !timed.isCompleted)
        return timed.copy(reminderAt = reminder.at)
    }
}

internal fun editableFormatting(raw: String, text: String): TextFormatting? {
    if (raw.isBlank()) return TextFormatting()
    if (raw.length > 250_000) return null
    return runCatching {
        val parsed = Json.decodeFromString<TextFormatting>(JsonDepth.bounded(raw))
        require(parsed.version == 1 && parsed.marks.size <= TextFormatting.MAX_MARKS)
        require(parsed.marks.all { mark ->
            mark.start >= 0 && mark.start < mark.end && mark.end <= text.length &&
                FormatKind.valueOf(mark.kind).valid(mark.value)
        })
        TextFormatting.decodePreview(raw, text)
    }.getOrNull()
}
