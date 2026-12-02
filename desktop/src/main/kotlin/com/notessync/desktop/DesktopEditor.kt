package com.notessync.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notessync.app.data.json.JsonDepth
import com.notessync.app.notes.drawing.DrawingState
import com.notessync.app.notes.drawing.Drawings
import com.notessync.app.notes.history.EditKind
import com.notessync.app.notes.history.EditorField
import com.notessync.app.notes.history.EditorHistory
import com.notessync.app.notes.history.EditorSelection
import com.notessync.app.notes.history.EditorSnapshot
import com.notessync.app.notes.subtasks.Subtasks
import com.notessync.app.notes.tables.NoteTables
import com.notessync.app.notes.text.FormatKind
import com.notessync.app.notes.text.TextFormatting
import com.notessync.app.settings.AppFont
import com.notessync.app.sync.protocol.AttachmentDto
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.sync.protocol.TaskDeadlineDto
import com.notessync.app.ui.tasks.TaskDeadlines
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val BODY_LIMIT = 200_000
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditorDialog(note: NoteDto?, task: Boolean, busy: Boolean, settings: DesktopSettings, dismiss: () -> Unit,
    reload: (() -> Unit)? = null, onSave: (String, String, TaskDeadlineDto?, EditorFields) -> Unit,
    export: (AttachmentDto) -> Unit) {
    val initial = remember(note) {
        val content = note?.content.orEmpty()
        val format = editableFormatting(note?.textFormat.orEmpty(), content)
        val tables = runCatching { NoteTables.decode(JsonDepth.bounded(note?.tablesData.orEmpty())) }.getOrNull()
        val drawing = runCatching { Drawings.decode(note?.drawingData.orEmpty()) }.getOrNull()
        val subtasks = runCatching { Subtasks.checked(note?.subtasks.orEmpty()) }.getOrNull()
        EditorInitial(content, format, tables, drawing, subtasks != null,
            EditorSnapshot(note?.title.orEmpty(), content.take(BODY_LIMIT), format ?: TextFormatting(),
                com.notessync.app.notes.history.EditorCursor(), tables ?: NoteTables(), subtasks.orEmpty(), drawing ?: DrawingState()))
    }
    val readOnly = note?.deleted == true || reload != null
    val readOnlyBody = readOnly || initial.content.length > BODY_LIMIT || initial.format == null
    var draft by remember(note) { mutableStateOf(initial.snapshot) }
    val history = remember(note, settings.editorHistory) { EditorHistory() }
    var titleComposition by remember(note) { mutableStateOf<TextRange?>(null) }
    var bodyComposition by remember(note) { mutableStateOf<TextRange?>(null) }
    var error by remember(note) { mutableStateOf(false) }
    val bodyFocus = remember { FocusRequester() }
    var finding by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var misses by remember { mutableStateOf(false) }
    val zone = ZoneId.systemDefault()
    val deadline = note?.taskDeadline?.at?.let { Instant.ofEpochMilli(it).atZone(zone) }
    val originalDate = deadline?.toLocalDate()?.toString().orEmpty()
    val originalTime = deadline?.toLocalTime()?.format(timeFormat) ?: "23:59"
    var date by remember(note) { mutableStateOf(originalDate) }
    var time by remember(note) { mutableStateOf(originalTime) }

    fun modify(kind: EditKind = EditKind.ATOMIC, edit: (EditorSnapshot) -> EditorSnapshot) {
        if (readOnly || busy) return
        val next = try { edit(draft) } catch (_: IllegalArgumentException) {
            error = true
            return
        } catch (_: IllegalStateException) {
            error = true
            return
        }
        if (settings.editorHistory) history.record(draft, next, kind)
        draft = next
        error = false
    }

    fun changeBody(value: TextFieldValue, atomic: Boolean = false) {
        if (readOnlyBody || value.text.length > BODY_LIMIT) return
        val selection = draft.cursor.content
        val kind = when {
            atomic -> EditKind.ATOMIC
            bodyComposition != null || value.composition != null -> EditKind.COMPOSITION
            else -> EditKind.INPUT
        }
        modify(kind) {
            val format = it.formatting.edited(it.content, value.text, selection.start, selection.end, it.cursor.pending)
            it.copy(content = value.text, formatting = format,
                cursor = it.cursor.copy(content = value.selection.editorSelection(), field = EditorField.CONTENT))
        }
        if (draft.content == value.text) bodyComposition = value.composition
    }

    fun applyFormat(kind: FormatKind, value: String?) {
        if (readOnlyBody) return
        modify {
            val start = minOf(it.cursor.content.start, it.cursor.content.end)
            val end = maxOf(it.cursor.content.start, it.cursor.content.end)
            if (start == end) it.copy(cursor = it.cursor.copy(pending = it.cursor.pending + (kind to value)))
            else it.copy(formatting = it.formatting.apply(start, end, kind, value))
        }
    }

    fun undo(redo: Boolean) {
        if (readOnly || busy || !settings.editorHistory) return
        val restored = if (redo) history.redo(draft) else history.undo(draft)
        if (restored != null) {
            draft = restored
            titleComposition = null
            bodyComposition = null
        }
    }

    val parsedDate = optionalDate(date)
    val parsedTime = time.takeIf { it.length == 5 }?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
    val candidate = if (parsedDate != null && parsedTime != null) parsedDate.atTime(parsedTime).atZone(zone).toInstant().toEpochMilli() else null
    val deadlineChanged = date != originalDate || (date.isNotBlank() && time != originalTime)
    val deadlineValid = !deadlineChanged || date.isBlank() || (candidate != null && TaskDeadlines.valid(candidate))
    val fields = EditorFields(
        formatting = draft.formatting.takeIf { !readOnlyBody && (draft.content != initial.snapshot.content ||
            it != initial.snapshot.formatting) }?.encode(),
        tables = draft.tables.takeIf { initial.tables != null && it != initial.snapshot.tables }
            ?.let { runCatching { it.encode() }.getOrNull() },
        subtasks = draft.subtasks.takeIf { initial.subtasksEditable && it != initial.snapshot.subtasks },
        drawing = draft.drawing.takeIf { initial.drawing != null && it != initial.snapshot.drawing }
            ?.let { runCatching { Drawings.encode(it) }.getOrNull() }
    )
    val content = if (readOnlyBody) initial.content else draft.content
    val encodable = (draft.tables == initial.snapshot.tables || fields.tables != null) &&
        (draft.drawing == initial.snapshot.drawing || fields.drawing != null) &&
        (fields.formatting?.length ?: 0) <= 250_000
    val changed = note == null || draft.title != note.title || content != note.content || fields != EditorFields() || deadlineChanged
    val hasContent = draft.title.isNotBlank() || content.isNotBlank() || draft.tables.blocks.isNotEmpty() ||
        draft.subtasks.isNotEmpty() || draft.drawing.present
    val saveEnabled = !readOnly && !busy && changed && hasContent && encodable && (!task || deadlineValid)
    val formatToolbar: @Composable () -> Unit = {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (settings.editorHistory) {
                TextButton(onClick = { undo(false) }, enabled = history.canUndo && !readOnly && !busy) {
                    Text(t("Отменить", "Undo"))
                }
                TextButton(onClick = { undo(true) }, enabled = history.canRedo && !readOnly && !busy) {
                    Text(t("Повторить", "Redo"))
                }
            }
            if (settings.advancedFormatting && !readOnlyBody) {
                val selection = draft.cursor.content
                val styles = draft.formatting.at(minOf(selection.start, selection.end), preferLeft = selection.start == selection.end)
                for ((kind, label) in listOf(
                    FormatKind.BOLD to t("Жирный", "Bold"), FormatKind.ITALIC to t("Курсив", "Italic"),
                    FormatKind.UNDERLINE to t("Подчеркнуть", "Underline"), FormatKind.STRIKE to t("Зачеркнуть", "Strikethrough")
                )) {
                    val active = (draft.cursor.pending[kind] ?: styles[kind]) == "1"
                    TextButton(onClick = { applyFormat(kind, if (active) "0" else "1") }, enabled = !busy) {
                        Text(label, color = if (active) MaterialTheme.colorScheme.tertiary else Color.Unspecified)
                    }
                }
                Choice(t("Размер", "Size"), listOf(14, 16, 20, 24, 32, 48).map { it to it.toString() }, enabled = !busy) {
                    applyFormat(FormatKind.SIZE, it.toString())
                }
                Choice(t("Шрифт", "Font"), AppFont.entries.map { it to it.label }, enabled = !busy) {
                    applyFormat(FormatKind.FONT, it.name)
                }
                Choice(t("Список", "List"), listOf("• " to t("Маркеры", "Bullets"),
                    "1. " to t("Нумерация", "Numbered"), "- [ ] " to t("Чек-лист", "Checklist")), enabled = !busy) { prefix ->
                    val start = minOf(selection.start, selection.end)
                    val end = maxOf(selection.start, selection.end)
                    val inserted = prefix + draft.content.substring(start, end)
                    changeBody(TextFieldValue(draft.content.replaceRange(start, end, inserted),
                        TextRange(start + inserted.length)), atomic = true)
                }
            }
            TextButton(onClick = { finding = !finding }) { Text(t("Найти", "Find")) }
        }
    }
    Form(if (task) t("Задача", "Task") else t("Заметка", "Note"), dismiss,
        confirm = if (note?.deleted == true) null else ({
            val nextDeadline = if (task && deadlineChanged) TaskDeadlineDto(candidate) else note?.taskDeadline
            onSave(draft.title, content, nextDeadline, fields)
        }), enabled = saveEnabled) {
        if (reload != null) {
            Text(t("Запись обновилась. Загрузите свежую версию перед сохранением.",
                "This item changed. Reload the latest version before saving."))
            TextButton(onClick = reload) { Text(t("Загрузить свежую версию", "Reload latest version")) }
        }
        if (error || !encodable) Text(t("Достигнут предел содержимого.", "The content limit was reached."),
            color = MaterialTheme.colorScheme.error)
        if (settings.formattingAtTop) formatToolbar()
        if (finding) {
            OutlinedTextField(query, { query = it; misses = false }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(t("Поиск по тексту", "Find in text")) }, isError = misses)
            TextButton(enabled = query.isNotEmpty(), onClick = {
                val end = draft.cursor.content.end
                val found = draft.content.indexOf(query, end, ignoreCase = true).takeIf { it >= 0 }
                    ?: draft.content.indexOf(query, ignoreCase = true)
                misses = found < 0
                if (!misses) {
                    bodyComposition = null
                    draft = draft.copy(cursor = draft.cursor.copy(content = EditorSelection(found, found + query.length)))
                    bodyFocus.requestFocus()
                }
            }) { Text(t("Найти дальше", "Find next")) }
        }
        val shortcuts = Modifier.onPreviewKeyEvent { key ->
            if (key.type != KeyEventType.KeyDown || !key.isCtrlPressed) false else when (key.key) {
                Key.Z -> if (settings.editorHistory) { undo(key.isShiftPressed); true } else false
                Key.Y -> if (settings.editorHistory) { undo(true); true } else false
                Key.F -> { finding = true; true }
                else -> false
            }
        }
        OutlinedTextField(TextFieldValue(draft.title, draft.cursor.title.textRange(), titleComposition),
            { value ->
                if (value.text.length <= 512 || value.text.length < draft.title.length || value.text == draft.title) {
                    val kind = if (titleComposition != null || value.composition != null) EditKind.COMPOSITION else EditKind.INPUT
                    modify(kind) { it.copy(title = value.text,
                        cursor = it.cursor.copy(title = value.selection.editorSelection(), field = EditorField.TITLE)) }
                    if (draft.title == value.text) titleComposition = value.composition
                }
            }, Modifier.fillMaxWidth().then(shortcuts), singleLine = true, readOnly = readOnly,
            label = { Text(t("Заголовок", "Title")) })
        if (readOnlyBody && !readOnly) Text(t("Текст доступен для просмотра.", "The text is available for viewing."))
        val formatted = remember(draft.content, draft.formatting) { styledContent(draft.content, draft.formatting) }
        OutlinedTextField(TextFieldValue(draft.content, draft.cursor.content.textRange(), bodyComposition),
            { value ->
                if (readOnlyBody && value.text == draft.content) {
                    draft = draft.copy(cursor = draft.cursor.copy(content = value.selection.editorSelection()))
                } else changeBody(value)
            }, Modifier.fillMaxWidth().heightIn(max = 240.dp).focusRequester(bodyFocus).then(shortcuts),
            minLines = 5, maxLines = 12, readOnly = readOnlyBody,
            visualTransformation = VisualTransformation { TransformedText(formatted, OffsetMapping.Identity) },
            label = { Text(t("Текст", "Text")) })
        if (!settings.formattingAtTop) formatToolbar()
        if (task) {
            DateField(date, { date = it }, readOnly = readOnly, invalid = !deadlineValid)
            if (date.isNotBlank()) OutlinedTextField(time, { if (it.length <= 5) time = it }, Modifier.fillMaxWidth(),
                singleLine = true, readOnly = readOnly, isError = parsedTime == null,
                label = { Text(t("Время срока", "Deadline time") + " · HH:mm") })
        }
        if (settings.showTables && initial.tables != null) {
            EditorTables(draft.tables, !readOnly && !busy) { edit -> modify { it.copy(tables = edit(it.tables)) } }
        }
        if (initial.subtasksEditable) EditorSubtasks(draft.subtasks, !readOnly && !busy) { change ->
            modify { it.copy(subtasks = Subtasks.checked(change(it.subtasks))) }
        }
        if (initial.drawing?.unsupported?.isEmpty() == true) EditorDrawing(draft.drawing, !readOnly && !busy) { drawing ->
            modify { it.copy(drawing = drawing) }
        }
        note?.attachments?.forEachIndexed { index, meta ->
            TextButton(onClick = { export(meta) }, enabled = !busy) {
                Text(t("Сохранить вложение", "Save attachment") + " ${index + 1} · ${meta.mimeType}")
            }
        }
    }
}

private data class EditorInitial(val content: String, val format: TextFormatting?, val tables: NoteTables?,
    val drawing: DrawingState?, val subtasksEditable: Boolean, val snapshot: EditorSnapshot)

private fun TextRange.editorSelection() = EditorSelection(start, end)
private fun EditorSelection.textRange() = TextRange(start, end)

private fun styledContent(text: String, formatting: TextFormatting): AnnotatedString = buildAnnotatedString {
    append(text)
    for (run in formatting.runs()) {
        if (run.start < text.length) addStyle(editorSpan(run.values), run.start, minOf(run.end, text.length))
    }
}

internal fun editorSpan(values: Map<FormatKind, String>): SpanStyle {
    val decorations = buildList {
        if (values[FormatKind.UNDERLINE] == "1") add(TextDecoration.Underline)
        if (values[FormatKind.STRIKE] == "1") add(TextDecoration.LineThrough)
    }
    return SpanStyle(
        color = values[FormatKind.COLOR]?.toLongOrNull(16)?.let { Color(it) } ?: Color.Unspecified,
        background = values[FormatKind.HIGHLIGHT]?.toLongOrNull(16)?.let { Color(it) } ?: Color.Unspecified,
        fontWeight = if (values[FormatKind.BOLD] == "1") FontWeight.Bold else null,
        fontStyle = if (values[FormatKind.ITALIC] == "1") FontStyle.Italic else null,
        textDecoration = decorations.takeIf { it.isNotEmpty() }?.let(TextDecoration::combine),
        fontSize = values[FormatKind.SIZE]?.toIntOrNull()?.sp ?: TextUnit.Unspecified,
        fontFamily = values[FormatKind.FONT]?.let { desktopFont(AppFont.valueOf(it)) }
    )
}
