package com.notessync.desktop

import com.notessync.app.data.json.JsonDepth
import com.notessync.app.notes.drawing.Drawings
import com.notessync.app.notes.subtasks.Subtask
import com.notessync.app.notes.subtasks.Subtasks
import com.notessync.app.notes.tables.NoteTables
import com.notessync.app.notes.text.FormatKind
import com.notessync.app.notes.text.TextFormatting
import com.notessync.app.ui.tasks.taskColorOptionOrNull
import kotlinx.serialization.json.Json

internal data class EditorFields(
    val formatting: String? = null,
    val tables: String? = null,
    val subtasks: List<Subtask>? = null,
    val drawing: String? = null,
    val attachments: AttachmentEdits = AttachmentEdits(),
    val color: String? = null,
    val tags: List<String>? = null
) {
    fun requireValid(body: String) {
        formatting?.let { require(editableFormatting(it, body) != null) }
        tables?.let { require(NoteTables.decode(JsonDepth.bounded(it)) != null) }
        subtasks?.let { Subtasks.checked(it) }
        drawing?.let { require(Drawings.decode(it).unsupported.isEmpty()) }
        require(attachments.added.size <= MAX_PENDING_ATTACHMENTS)
        color?.let { require(it.isEmpty() || taskColorOptionOrNull(it) != null) }
        tags?.let { require(it.all(String::isNotBlank)) }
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
