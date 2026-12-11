package com.notessync.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.automirrored.filled.FormatAlignRight
import androidx.compose.material.icons.automirrored.filled.FormatIndentIncrease
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FormatAlignCenter
import androidx.compose.material.icons.filled.FormatAlignJustify
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatColorText
import androidx.compose.material.icons.filled.FontDownload
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ShortText
import androidx.compose.material.icons.filled.StrikethroughS
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notessync.app.ai.TransformLimits
import com.notessync.appearance.NoteBackgroundPreset
import com.notessync.app.audio.AudioCaptureMessage
import com.notessync.app.audio.AudioCapturePhase
import com.notessync.app.data.json.JsonDepth
import com.notessync.app.notes.drawing.DrawingState
import com.notessync.app.notes.drawing.Drawings
import com.notessync.app.notes.history.EditKind
import com.notessync.app.notes.history.EditorField
import com.notessync.app.notes.history.EditorHistory
import com.notessync.app.notes.history.EditorSelection
import com.notessync.app.notes.history.EditorSnapshot
import com.notessync.app.notes.photos.PhotoDisplaySize
import com.notessync.app.notes.subtasks.Subtasks
import com.notessync.app.notes.tables.NoteTables
import com.notessync.app.notes.text.FormatKind
import com.notessync.app.notes.text.TextFormatting
import com.notessync.app.settings.AppFont
import com.notessync.app.ui.editor.DocumentWindow
import com.notessync.app.ui.editor.documentBoundary
import com.notessync.app.ui.editor.documentWindow
import com.notessync.app.sync.protocol.AttachmentDto
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.sync.protocol.TaskDeadlineDto
import com.notessync.app.sync.protocol.attachmentDisplayName
import com.notessync.app.ui.tasks.TaskDeadlines
import com.notessync.app.ui.notes.md.ListAlphabet
import com.notessync.app.ui.notes.md.MarkdownEdit
import com.notessync.app.ui.notes.md.ParagraphEdit
import com.notessync.app.ui.notes.text.FormattedTextTransformation
import com.notessync.app.ui.notes.text.formattedPreview
import com.notessync.app.ui.tasks.DEFAULT_TASK_COLOR
import com.notessync.app.ui.tasks.TaskPriority
import com.notessync.app.ui.tasks.taskColorOptionOrNull
import com.notessync.app.ui.tasks.taskColorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import com.notessync.app.i18n.UiStrings
import androidx.compose.material.icons.filled.CalendarMonth
import com.notessync.app.ui.calendar.CalendarOccurrence
import com.notessync.app.ui.calendar.calendarSchedulingYears
import com.notessync.app.ui.calendar.calendarTimeLabel

private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
private enum class CalendarAction { MOVE, COPY, WEEKLY }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditorScreen(note: NoteDto?, task: Boolean, busy: Boolean, settings: DesktopSettings, dismiss: () -> Unit,
    messages: SnackbarHostState, calendarDay: LocalDate? = null, initialText: String = "",
    allowCalendarScheduling: Boolean = true, reload: (() -> Unit)? = null,
    onSave: (String, String, TaskDeadlineDto?, Long?, EditorFields, List<CalendarOccurrence>, Boolean) -> Unit,
    export: (AttachmentDto) -> Unit, selectAttachments: () -> List<Path>, dataDirectory: Path,
    openMedia: (AttachmentDto) -> Path, boardProbe: BoardGeometry? = null, boardTask: Boolean = false) {
    val initial = remember(note, initialText) {
        val content = note?.content ?: initialText
        val format = editableFormatting(note?.textFormat.orEmpty(), content)
        val tables = runCatching { NoteTables.decode(JsonDepth.bounded(note?.tablesData.orEmpty())) }.getOrNull()
        val drawing = runCatching { Drawings.decode(note?.drawingData.orEmpty()) }.getOrNull()
        val subtasks = runCatching { Subtasks.checked(note?.subtasks.orEmpty()) }.getOrNull()
        EditorInitial(content, format, tables, drawing, subtasks != null,
            EditorSnapshot(note?.title.orEmpty(), content, format ?: TextFormatting(),
                com.notessync.app.notes.history.EditorCursor(), tables ?: NoteTables(), subtasks.orEmpty(), drawing ?: DrawingState()))
    }
    val readOnly = note?.deleted == true || reload != null
    val largeBody = initial.content.length > DESKTOP_EDITOR_BODY_LIMIT
    val readOnlyBody = readOnly || largeBody || initial.format == null
    var draft by remember(note) { mutableStateOf(initial.snapshot) }
    var pageStart by remember(note) { mutableStateOf(0) }
    val page = remember(largeBody, draft.content, pageStart) {
        if (largeBody) documentWindow(draft.content, pageStart) { true } else null
    }
    val pageFormatting = remember(page, draft.formatting) {
        page?.let { draft.formatting.forWindow(it) } ?: draft.formatting
    }
    fun turnPage(start: Int) {
        pageStart = documentBoundary(draft.content, start)
        draft = draft.copy(cursor = draft.cursor.copy(content = EditorSelection(pageStart, pageStart)))
    }

    val history = remember(note, settings.editorHistory) { EditorHistory() }
    var expanded by remember(note?.syncId) { mutableStateOf(false) }
    val compact = boardTask && !expanded
    var titleComposition by remember(note) { mutableStateOf<TextRange?>(null) }
    var bodyComposition by remember(note) { mutableStateOf<TextRange?>(null) }
    var error by remember(note) { mutableStateOf(false) }
    val bodyFocus = remember { FocusRequester() }
    val titleFocus = remember { FocusRequester() }
    var finding by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var misses by remember { mutableStateOf(false) }
    var fullPreview by remember(note) { mutableStateOf(false) }
    val preview = fullPreview && !compact
    var tableMenu by remember(note) { mutableStateOf(false) }
    var createTable by remember(note) { mutableStateOf(false) }
    var transform by remember(note) { mutableStateOf<TransformSelection?>(null) }
    var mediaPreview by remember(note) { mutableStateOf<MediaPreviewRequest?>(null) }
    var discard by remember(note) { mutableStateOf(false) }
    val zone = ZoneId.systemDefault()
    val originalDayKey = if (note == null) calendarDay?.toEpochDay() else note.dayKey
    var scheduledDayKey by remember(note, calendarDay) { mutableStateOf(originalDayKey) }
    var calendarMenu by remember(note) { mutableStateOf(false) }
    var calendarAction by remember(note) { mutableStateOf<CalendarAction?>(null) }
    val scheduledDay = remember(scheduledDayKey) {
        scheduledDayKey?.let { runCatching { LocalDate.ofEpochDay(it) }.getOrNull() }
    }
    val deadline = note?.taskDeadline?.at?.let { Instant.ofEpochMilli(it).atZone(zone) }
    val originalDate = deadline?.toLocalDate()
    val originalTime = deadline?.toLocalTime()?.format(timeFormat) ?: DEFAULT_DEADLINE_TIME
    var date by remember(note, task, calendarDay) {
        mutableStateOf(if (task) taskEditorDate(note, calendarDay, LocalDate.now(zone), zone) else originalDate)
    }
    var time by remember(note) { mutableStateOf(originalTime) }
    var pendingMedia by remember(note) { mutableStateOf(emptyList<Path>()) }
    var attachmentError by remember(note) { mutableStateOf<String?>(null) }
    var removedMedia by remember(note) { mutableStateOf(emptySet<String>()) }
    var photoSizes by remember(note) { mutableStateOf(emptyMap<String, PhotoDisplaySize>()) }
    var newPhotoSizes by remember(note) { mutableStateOf(emptyMap<Path, PhotoDisplaySize>()) }
    var recorded by remember(note) { mutableStateOf(emptySet<Path>()) }
    val liveEditor = remember(note) { AtomicBoolean(true) }
    val canRecord by rememberUpdatedState(!readOnly && !busy && settings.audioRecording)
    val recorder = remember(note, dataDirectory) { desktopRecorder(dataDirectory) { path ->
        withContext(Dispatchers.Main) {
            if (!liveEditor.get() || !canRecord || pendingMedia.size >= MAX_PENDING_ATTACHMENTS) false
            else {
                pendingMedia = pendingMedia + path
                recorded = recorded + path
                true
            }
        }
    } }
    val audio by recorder.state.collectAsState()
    val editMedia = !readOnly && !busy && !audio.busy
    val visibleMedia = remember(note, removedMedia) { note?.attachments.orEmpty().filterNot { it.syncId in removedMedia } }
    DisposableEffect(recorder) {
        onDispose {
            liveEditor.set(false)
            recorder.cancel().invokeOnCompletion { recorder.close() }
            recorded.forEach { runCatching { Files.deleteIfExists(it) } }
        }
    }
    val originalTaskColor = note?.taskColor ?: DEFAULT_TASK_COLOR
    val originalNoteColor = note?.noteColor.orEmpty()
    var taskColor by remember(note) { mutableStateOf(originalTaskColor) }
    var noteColor by remember(note) { mutableStateOf(originalNoteColor) }
    var tags by remember(note) { mutableStateOf(note?.tagNames.orEmpty()) }
    var newTag by remember(note) { mutableStateOf("") }
    val originalPriority = note?.taskPriority ?: 0
    var priority by remember(note) { mutableStateOf(originalPriority) }
    val taskDraft = remember(note, task) { note ?: NoteDto("", "", "", false, false, 0, 0, isTask = task) }
    var timing by remember(note, task) { mutableStateOf(taskDraft) }
    var countdown by remember(note, task) { mutableStateOf("00:25:00") }
    val reminder = note?.reminderAt?.let { Instant.ofEpochMilli(it).atZone(zone) }
    val initialReminderDate = reminder?.toLocalDate()
    val initialReminderTime = reminder?.toLocalTime()?.format(timeFormat) ?: "09:00"
    var reminderOpen by remember(note) { mutableStateOf(reminder != null) }
    var reminderDate by remember(note) { mutableStateOf(initialReminderDate) }
    var reminderTime by remember(note) { mutableStateOf(initialReminderTime) }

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

    fun changeBody(value: TextFieldValue) {
        if (readOnlyBody || value.text.length > DESKTOP_EDITOR_BODY_LIMIT) return
        val selection = draft.cursor.content
        val kind = if (bodyComposition != null || value.composition != null) EditKind.COMPOSITION else EditKind.INPUT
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

    fun applyParagraph(kind: FormatKind, value: String) {
        val range = ParagraphEdit.bounds(TextFieldValue(draft.content, draft.cursor.content.textRange()))
        if (range.isEmpty()) applyFormat(kind, value)
        else modify { it.copy(formatting = it.formatting.apply(range.first, range.last + 1, kind, value)) }
    }

    fun editLines(change: (TextFieldValue) -> TextFieldValue) {
        modify { current ->
            val next = change(TextFieldValue(current.content, current.cursor.content.textRange()))
            if (next.text.length > DESKTOP_EDITOR_BODY_LIMIT) return@modify current
            current.copy(content = next.text, formatting = current.formatting.editedLines(current.content, next.text),
                cursor = current.cursor.copy(content = next.selection.editorSelection(), field = EditorField.CONTENT, pending = emptyMap()))
        }
        bodyComposition = null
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

    val parsedTime = parseEditorTime(time)
    val candidate = date?.let { day -> parsedTime?.let { taskDeadlineAt(day, it, zone) } }
    val deadlineChanged = date != originalDate || (date != null && time != originalTime)
    val deadlineValid = !deadlineChanged || date == null || candidate != null
    val chosenReminderDate = reminderDate
    val reminderChanged = chosenReminderDate != initialReminderDate || (chosenReminderDate != null && reminderTime != initialReminderTime)
    val timeToRemind = parseEditorTime(reminderTime)
    val alarm = if (reminderChanged && chosenReminderDate != null && timeToRemind != null)
        TaskDeadlines.localTimeMillis(chosenReminderDate, timeToRemind, zone) else null
    val validReminder = !reminderChanged || chosenReminderDate == null || (alarm != null && alarm > System.currentTimeMillis())
    val fields = EditorFields(
        formatting = draft.formatting.takeIf { !readOnlyBody && (draft.content != initial.snapshot.content ||
            it != initial.snapshot.formatting) }?.encode(),
        tables = draft.tables.takeIf { initial.tables != null && it != initial.snapshot.tables }
            ?.let { runCatching { it.encode() }.getOrNull() },
        subtasks = draft.subtasks.takeIf { initial.subtasksEditable && it != initial.snapshot.subtasks },
        drawing = draft.drawing.takeIf { initial.drawing != null && it != initial.snapshot.drawing }
            ?.let { runCatching { Drawings.encode(it) }.getOrNull() },
        attachments = AttachmentEdits(pendingMedia, removedMedia, photoSizes, newPhotoSizes),
        taskColor = taskColor.takeIf { task && it != originalTaskColor },
        noteColor = noteColor.takeIf { it != originalNoteColor },
        tags = tags.takeIf { it != note?.tagNames.orEmpty() },
        priority = priority.takeIf { task && it != originalPriority },
        clocks = EditorClocks.of(timing).takeIf { task && it != EditorClocks.of(taskDraft) },
        reminder = if (reminderChanged) TaskDeadlineDto(alarm) else null
    )
    val content = if (readOnlyBody) initial.content else draft.content
    val encodable = (draft.tables == initial.snapshot.tables || fields.tables != null) &&
        (draft.drawing == initial.snapshot.drawing || fields.drawing != null) &&
        (fields.formatting?.length ?: 0) <= 250_000
    val changed = note == null || draft.title != note.title || content != note.content || fields != EditorFields() ||
        deadlineChanged || scheduledDayKey != originalDayKey
    val hasContent = note != null || draft.title.isNotBlank() || content.isNotBlank() || draft.tables.blocks.isNotEmpty() ||
        draft.subtasks.isNotEmpty() || draft.drawing.present || pendingMedia.isNotEmpty() || fields.clocks != null
    val canCommit = !readOnly && !busy && !audio.busy && hasContent && encodable && validReminder && (!task || deadlineValid)
    val saveEnabled = changed && canCommit
    fun saveEntry(copies: List<CalendarOccurrence> = emptyList(), keepOpen: Boolean = copies.isNotEmpty()) {
        val nextDeadline = if (task && deadlineChanged) TaskDeadlineDto(candidate) else note?.taskDeadline
        onSave(draft.title, content, nextDeadline, scheduledDayKey, fields, copies, keepOpen)
    }
    val save = { saveEntry() }
    fun back() {
        if (busy || audio.busy) return
        if (saveEnabled) save()
        else if (changed && hasContent && !readOnly) discard = true
        else dismiss()
    }
    val formatToolbar: @Composable () -> Unit = {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (settings.advancedFormatting && !readOnlyBody && !preview) {
                val selection = draft.cursor.content
                val styles = draft.formatting.at(minOf(selection.start, selection.end), preferLeft = selection.start == selection.end)
                for ((kind, icon, label) in listOf(
                    Triple(FormatKind.BOLD, Icons.Default.FormatBold, t("Жирный", "Bold")),
                    Triple(FormatKind.ITALIC, Icons.Default.FormatItalic, t("Курсив", "Italic")),
                    Triple(FormatKind.UNDERLINE, Icons.Default.FormatUnderlined, t("Подчеркнуть", "Underline")),
                    Triple(FormatKind.STRIKE, Icons.Default.StrikethroughS, t("Зачеркнуть", "Strikethrough"))
                )) {
                    val active = (draft.cursor.pending[kind] ?: styles[kind]) == "1"
                    EditorTool(icon, label, enabled = !busy, active = active) { applyFormat(kind, if (active) "0" else "1") }
                }
                Choice(t("Размер", "Size"), listOf(14, 16, 20, 24, 32, 48).map { it to it.toString() },
                    enabled = !busy, icon = Icons.Default.FormatSize) {
                    applyFormat(FormatKind.SIZE, it.toString())
                }
                Choice(t("Шрифт", "Font"), AppFont.entries.map { it to it.label }, enabled = !busy, icon = Icons.Default.FontDownload) {
                    applyFormat(FormatKind.FONT, it.name)
                }
                Choice(t("Выравнивание", "Alignment"), listOf(
                    "START" to t("Слева", "Left"), "CENTER" to t("По центру", "Center"),
                    "END" to t("Справа", "Right"), "JUSTIFY" to t("По ширине", "Justified")),
                    enabled = !busy, icon = when (styles[FormatKind.ALIGN]) {
                        "CENTER" -> Icons.Default.FormatAlignCenter
                        "END" -> Icons.AutoMirrored.Filled.FormatAlignRight
                        "JUSTIFY" -> Icons.Default.FormatAlignJustify
                        else -> Icons.AutoMirrored.Filled.FormatAlignLeft
                    }) {
                    applyParagraph(FormatKind.ALIGN, it)
                }
                Choice(t("Отступ", "Indent"), (0..4).map { it to it.toString() },
                    enabled = !busy, icon = Icons.AutoMirrored.Filled.FormatIndentIncrease) {
                    applyParagraph(FormatKind.INDENT, it.toString())
                }
                Choice(t("Цвет текста", "Text color"), formatColors(), enabled = !busy, icon = Icons.Default.FormatColorText) {
                    applyFormat(FormatKind.COLOR, it)
                }
                Choice(t("Выделение", "Highlight"), highlights(), enabled = !busy, icon = Icons.Default.BorderColor) {
                    applyFormat(FormatKind.HIGHLIGHT, it)
                }
                Choice(t("Заголовок", "Heading"), (1..3).map { it to "H$it" }, enabled = !busy, icon = Icons.Default.ShortText) { level ->
                    editLines { MarkdownEdit.toggleLinePrefix(it, "#".repeat(level) + " ") }
                }
                Choice(t("Список", "List"), listOf(
                    MarkdownEdit.ListKind.BULLET to t("Маркеры", "Bullets"),
                    MarkdownEdit.ListKind.NUMBER to t("Нумерация", "Numbered"),
                    MarkdownEdit.ListKind.LETTER to t("Буквы", "Letters"),
                    MarkdownEdit.ListKind.CHECKLIST to t("Чек-лист", "Checklist")
                ), enabled = !busy, icon = Icons.AutoMirrored.Filled.FormatListBulleted) { kind ->
                    editLines { MarkdownEdit.toggleListKind(it, kind, if (russian) ListAlphabet.CYRILLIC else ListAlphabet.LATIN) }
                }
            }
            EditorTool(if (preview) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                if (preview) t("Вернуться к тексту", "Back to text") else t("Чтение", "Reading view")) {
                fullPreview = !preview
                if (fullPreview) finding = false
            }
            if (!preview) EditorTool(Icons.Default.Search, t("Найти в тексте", "Find in text"), active = finding) { finding = !finding }
            if (settings.showTables && initial.tables != null) Box {
                val editable = !readOnly && !busy && !preview
                EditorTool(Icons.Default.TableChart, t("Таблица", "Table"), active = draft.tables.blocks.isNotEmpty(),
                    enabled = editable) { tableMenu = true }
                DesktopDropdownMenu(tableMenu && editable, { tableMenu = false }) {
                    DropdownMenuItem(text = { Text(t("Добавить таблицу", "Add table")) },
                        enabled = draft.tables.blocks.size < NoteTables.MAX_TABLES, onClick = {
                            tableMenu = false
                            createTable = true
                        })
                }
            }
            if (settings.transformEnabled && !readOnlyBody && !preview) {
                val selection = draft.cursor.content
                val selected = selection.start != selection.end
                val start = if (selected) minOf(selection.start, selection.end) else 0
                val end = if (selected) maxOf(selection.start, selection.end) else draft.content.length
                EditorTool(Icons.Default.AutoFixHigh, t("Преобразовать текст", "Transform text"),
                    enabled = !busy && end - start in 1..TransformLimits.INPUT) {
                    transform = TransformSelection(draft.content, start, end)
                }
            }
        }
    }
    val calendarDateLabel = scheduledDay?.takeIf { allowCalendarScheduling }?.let {
        val dateLabel = it.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(UiStrings.locale))
        val timeLabel = calendarTimeLabel(note?.calendarTime?.minute)
        if (timeLabel == null) dateLabel else "$dateLabel · $timeLabel"
    }
    val background = MaterialTheme.colorScheme.background
    val dark = LocalDesktopDark.current
    val defaultBackground = if (boardTask) desktopOverlayColor(background) else background
    EditorPage(if (task) t("Задача", "Task") else t("Заметка", "Note"), calendarDateLabel, ::back, save, messages,
        background = desktopNoteBackground(noteColor, defaultBackground, dark, task),
        matchNoteHeader = NoteBackgroundPreset.forKey(noteColor) != null,
        canSave = saveEnabled, canGoBack = !busy && !audio.busy, showSave = note?.deleted != true,
        compact = compact, resize = if (boardTask) ({ expanded = !expanded }) else null, boardProbe = boardProbe,
        historyActions = {
            if (settings.editorHistory) {
                EditorTool(Icons.AutoMirrored.Filled.Undo, t("Отменить", "Undo"), history.canUndo && !readOnly && !busy) { undo(false) }
                EditorTool(Icons.AutoMirrored.Filled.Redo, t("Повторить", "Redo"), history.canRedo && !readOnly && !busy) { undo(true) }
            }
            if (!task) EditorColorMenu(noteColor, enabled = !readOnly && !busy, onNoteColor = { noteColor = it })
            if (allowCalendarScheduling) Box {
                EditorTool(Icons.Default.CalendarMonth, t("Дата в календаре", "Calendar date"),
                    enabled = !readOnly && !busy && !audio.busy, active = scheduledDayKey != null) {
                    calendarMenu = true
                }
                DesktopDropdownMenu(calendarMenu && !readOnly && !busy, { calendarMenu = false }) {
                    DropdownMenuItem(text = {
                        Text(if (scheduledDayKey == null) t("Назначить дату", "Set date")
                        else t("Перенести на другой день", "Move to another day"))
                    }, onClick = { calendarMenu = false; calendarAction = CalendarAction.MOVE })
                    DropdownMenuItem(text = { Text(t("Дублировать на день", "Duplicate to a day")) },
                        enabled = canCommit, onClick = { calendarMenu = false; calendarAction = CalendarAction.COPY })
                    DropdownMenuItem(text = { Text(t("Еженедельный повтор", "Repeat weekly")) },
                        enabled = canCommit, onClick = { calendarMenu = false; calendarAction = CalendarAction.WEEKLY })
                }
            }
        }) {
        DisposableEffect(boardProbe, note?.syncId) {
            onDispose {
                boardProbe?.editorId = null
                boardProbe?.editorTitle = null
                boardProbe?.editorPanel = Rect.Zero
                boardProbe?.editorResize = Rect.Zero
                boardProbe?.editorToday = Rect.Zero
                boardProbe?.editorClearDeadline = Rect.Zero
                boardProbe?.editorDeadlineTime = Rect.Zero
                boardProbe?.editorDeadlineTimeValue = null
                boardProbe?.editorDeadlineTimeFocused = false
            }
        }
        SideEffect {
            boardProbe?.editorTitle = draft.title
            boardProbe?.editorDeadlineTimeValue = time.takeIf { task && date != null }
        }
        LaunchedEffect(note) { titleFocus.requestFocus() }
        if (reload != null) {
            Text(t("Запись обновилась. Загрузите свежую версию перед сохранением.",
                "This item changed. Reload the latest version before saving."))
            TextButton(onClick = reload) { Text(t("Загрузить свежую версию", "Reload latest version")) }
        }
        if (error || !encodable) Text(t("Достигнут предел содержимого.", "The content limit was reached."),
            color = MaterialTheme.colorScheme.error)
        if (!compact && settings.formattingAtTop) formatToolbar()
        if (!compact && reload == null) {
            visibleMedia.filter { inlinePhoto(it.mimeType) }.forEach { meta ->
                key(meta.syncId, meta.sha256) {
                    val original = PhotoDisplaySize(meta.displayWidthDp ?: PhotoDisplaySize.DEFAULT_WIDTH,
                        meta.displayHeightDp ?: PhotoDisplaySize.DEFAULT_HEIGHT).bounded()
                    DesktopInlinePhoto(photoSizes[meta.syncId] ?: original, { openMedia(meta) },
                        onResize = if (editMedia) ({ size ->
                            photoSizes = if (size == original) photoSizes - meta.syncId else photoSizes + (meta.syncId to size)
                        }) else null,
                        onRemove = if (editMedia) ({
                            photoSizes = photoSizes - meta.syncId
                            removedMedia = removedMedia + meta.syncId
                        }) else null,
                        onExport = if (!busy) ({ export(meta) }) else null)
                }
            }
            pendingMedia.filter { inlinePhoto(it.attachmentMime()) }.forEach { path ->
                key(path) {
                    DesktopInlinePhoto(newPhotoSizes[path] ?: PhotoDisplaySize(), { path },
                        onResize = if (editMedia) ({ size ->
                            newPhotoSizes = if (size == PhotoDisplaySize()) newPhotoSizes - path else newPhotoSizes + (path to size)
                        }) else null,
                        onRemove = if (editMedia) ({
                            newPhotoSizes = newPhotoSizes - path
                            pendingMedia = pendingMedia - path
                        }) else null)
                }
            }
        }
        if (!compact && finding) {
            OutlinedTextField(query, { query = it; misses = false }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(t("Поиск по тексту", "Find in text")) }, isError = misses)
            TextButton(enabled = query.isNotEmpty(), onClick = {
                val end = draft.cursor.content.end
                val found = draft.content.indexOf(query, end, ignoreCase = true).takeIf { it >= 0 }
                    ?: draft.content.indexOf(query, ignoreCase = true)
                misses = found < 0
                if (!misses) {
                    val matchEnd = found + query.length
                    if (page != null && (found < page.start || matchEnd > page.end)) {
                        pageStart = documentBoundary(draft.content, found - 64)
                    }
                    bodyComposition = null
                    draft = draft.copy(cursor = draft.cursor.copy(content = EditorSelection(found, matchEnd)))
                    bodyFocus.requestFocus()
                }
            }) { Text(t("Найти дальше", "Find next")) }
        }
        val shortcuts = Modifier.onPreviewKeyEvent { key ->
            if (key.type != KeyEventType.KeyDown || !key.isCtrlPressed) false else when (key.key) {
                Key.Z -> if (settings.editorHistory) { undo(key.isShiftPressed); true } else false
                Key.Y -> if (settings.editorHistory) { undo(true); true } else false
                Key.F -> if (preview) false else {
                    if (compact) {
                        fullPreview = false
                        expanded = true
                    }
                    finding = true
                    true
                }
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
            }, Modifier.fillMaxWidth().focusRequester(titleFocus).then(shortcuts).then(if (boardProbe == null) Modifier else
                Modifier.onGloballyPositioned {
                    boardProbe.editorId = note?.syncId
                    boardProbe.editorField = it.boundsInRoot()
                }),
            singleLine = true, readOnly = readOnly,
            label = { Text(t("Заголовок", "Title")) })
        if (readOnlyBody && !readOnly) Text(t("Текст доступен для просмотра.", "The text is available for viewing."))
        val fullBody = TextFieldValue(draft.content, draft.cursor.content.textRange(), bodyComposition)
        val visibleBody = page?.local(fullBody) ?: fullBody
        if (preview) {
            val rendered = remember(visibleBody.text, pageFormatting, settings.hideCheckedItems) {
                formattedPreview(visibleBody.text, pageFormatting, hideCompleted = settings.hideCheckedItems)
            }
            SelectionContainer {
                Text(rendered, Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState()))
            }
        } else {
            val formatting = remember(pageFormatting) { FormattedTextTransformation(pageFormatting) }
            OutlinedTextField(visibleBody,
                { value ->
                    if (readOnlyBody && value.text == visibleBody.text) {
                        val start = page?.start ?: 0
                        val selection = EditorSelection(start + value.selection.start, start + value.selection.end)
                        draft = draft.copy(cursor = draft.cursor.copy(content = selection))
                    } else changeBody(value)
                }, Modifier.fillMaxWidth().heightIn(max = if (compact) 168.dp else 240.dp).focusRequester(bodyFocus).then(shortcuts),
                minLines = if (compact) 3 else 5, maxLines = if (compact) 6 else 12,
                readOnly = readOnlyBody, visualTransformation = formatting,
                label = { Text(t("Текст", "Text")) })
        }
        if (!compact && page != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(enabled = page.start > 0, onClick = { turnPage(0) }) {
                Text(t("В начало текста", "Start of text"))
            }
            TextButton(enabled = page.start > 0, onClick = {
                turnPage(documentWindow(draft.content, page.start, backwards = true) { true }.start)
            }) { Text(t("Предыдущий фрагмент", "Previous section")) }
            TextButton(enabled = page.end < draft.content.length, onClick = { turnPage(page.end) }) {
                Text(t("Следующий фрагмент", "Next section"))
            }
            TextButton(enabled = page.end < draft.content.length, onClick = {
                turnPage(documentWindow(draft.content, draft.content.length, backwards = true) { true }.start)
            }) { Text(t("В конец текста", "End of text")) }
        }
        if (!compact && !settings.formattingAtTop) formatToolbar()
        if (!compact && settings.showTables && initial.tables != null) {
            EditorTables(draft.tables, !readOnly && !busy && !preview, createTable, { createTable = false }) { edit ->
                modify { it.copy(tables = edit(it.tables)) }
            }
        }
        if (!compact) {
            visibleMedia.filter { documentAttachment(it.mimeType) }.forEach { meta ->
                DocumentAttachmentRow(attachmentDisplayName(meta.displayName) ?: t("Файл", "File"), busy,
                    onExport = if (reload == null) ({ export(meta) }) else null,
                    onRemove = if (!readOnly) ({ removedMedia = removedMedia + meta.syncId }) else null)
            }
            pendingMedia.filter { documentAttachment(it.attachmentMime()) }.forEach { path ->
                DocumentAttachmentRow(attachmentDisplayName(path.fileName.toString()) ?: t("Файл", "File"), busy,
                    onRemove = { pendingMedia = pendingMedia - path })
            }
            if (!readOnly) {
                TextButton(onClick = {
                    val selected = selectAttachments()
                    if (selected.isNotEmpty()) {
                        val selection = (pendingMedia + selected).distinct()
                        attachmentError = if (selection.size > MAX_PENDING_ATTACHMENTS) {
                            t("За один раз можно прикрепить до $MAX_PENDING_ATTACHMENTS файлов.",
                                "Attach up to $MAX_PENDING_ATTACHMENTS files at once.")
                        } else try {
                            selected.forEach { it.checkAttachmentSource() }
                            pendingMedia = selection
                            null
                        } catch (_: AttachmentTooLargeException) {
                            t("Размер файла должен быть меньше 100 МБ.", "Files must be smaller than 100 MB.")
                        } catch (_: Exception) {
                            t("Не удалось прочитать выбранный файл.", "The selected file could not be read.")
                        }
                    }
                }, enabled = !busy && !audio.busy && pendingMedia.size < MAX_PENDING_ATTACHMENTS) {
                    Icon(fileAttachmentIcon, null, Modifier.size(20.dp))
                    Text(t("Прикрепить файл", "Attach file"), Modifier.padding(start = 4.dp))
                }
                attachmentError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
        if (task) {
            TaskDateField(date, enabled = !readOnly && !busy, settings = settings, zone = zone,
                reportTodayBounds = boardProbe?.let { probe -> { bounds -> probe.editorToday = bounds } },
                reportClearBounds = boardProbe?.let { probe -> { bounds -> probe.editorClearDeadline = bounds } }) { selected ->
                date = selected
                if (selected != null && parseEditorTime(time) == null) time = DEFAULT_DEADLINE_TIME
            }
            if (date != null) OutlinedTextField(time, { if (it.length <= 5) time = it },
                Modifier.fillMaxWidth().then(if (boardProbe == null) Modifier else Modifier
                    .onFocusChanged { boardProbe.editorDeadlineTimeFocused = it.hasFocus }
                    .onGloballyPositioned { boardProbe.editorDeadlineTime = it.boundsInRoot() }),
                singleLine = true, readOnly = readOnly || busy, isError = !deadlineValid,
                supportingText = if (!deadlineValid && parsedTime != null) ({
                    Text(t("Выберите другое время для этой даты.", "Choose a different time for this date."))
                }) else null,
                label = { Text(t("Время срока", "Deadline time") + " · HH:mm") })
        }
        if (!compact && task) {
            if (settings.showTaskPriorities) {
                Choice(TaskPriority.from(priority).label, TaskPriority.entries.map { it.value to it.label },
                    enabled = !readOnly && !busy) { priority = it }
            }
            if (!readOnly && note?.isCompleted != true) {
                val set = { command: ClockCommand, duration: Long -> timing = timing.changeClock(command, System.currentTimeMillis(), duration) }
                TaskClockStatus(timing, active = true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    val watch = timing.taskTimerStartedAt != null
                    TextButton(onClick = { set(ClockCommand.TOGGLE_STOPWATCH, 0) }, enabled = !busy) {
                        Text(if (watch) t("Пауза секундомера", "Pause stopwatch") else t("Запустить секундомер", "Start stopwatch"))
                    }
                    if (watch || timing.taskElapsedMillis > 0) TextButton(onClick = { set(ClockCommand.RESET_STOPWATCH, 0) },
                        enabled = !busy) { Text(t("Сбросить секундомер", "Reset stopwatch")) }
                }
                val duration = countdownDuration(countdown)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(countdown, { if (it.length <= 8) countdown = it }, Modifier.weight(1f),
                        label = { Text("HH:MM:SS") }, singleLine = true, enabled = !busy)
                    TextButton(onClick = { duration?.let { set(ClockCommand.START_COUNTDOWN, it) } },
                        enabled = duration != null && !busy) { Text(t("Обратный отсчёт", "Countdown")) }
                }
                if (timing.taskCountdownMillis > 0 || timing.taskCountdownEndAt != null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        TextButton(onClick = { set(ClockCommand.TOGGLE_COUNTDOWN, 0) }, enabled = !busy) {
                            Text(if (timing.taskCountdownEndAt != null) t("Пауза отсчёта", "Pause countdown")
                                else t("Продолжить отсчёт", "Resume countdown"))
                        }
                        TextButton(onClick = { set(ClockCommand.CLEAR_COUNTDOWN, 0) }, enabled = !busy) {
                            Text(t("Сбросить отсчёт", "Clear countdown"))
                        }
                    }
                }
            }
        }
        if ((!compact || !validReminder) && (reminderOpen || !readOnly && note?.isCompleted != true)) {
            TextButton(onClick = { reminderOpen = !reminderOpen }) { Text(t("Напоминание", "Reminder")) }
            if (reminderOpen) {
                val reminderReadOnly = readOnly || note?.isCompleted == true
                val reminderDateLabel = t("Дата напоминания", "Reminder date")
                CalendarDateField(reminderDate, !reminderReadOnly && !busy, settings, zone, 1..9999,
                    reminderDateLabel, t("Убрать напоминание", "Clear reminder"),
                    selectedLabel = { "$reminderDateLabel · $it" }) { reminderDate = it }
                if (reminderDate != null) OutlinedTextField(reminderTime, { if (it.length <= 5) reminderTime = it },
                    Modifier.fillMaxWidth(), singleLine = true, readOnly = reminderReadOnly || busy, isError = timeToRemind == null,
                    label = { Text(t("Время напоминания", "Reminder time") + " · HH:mm") })
                if (!validReminder) Text(t("Выберите дату и время в будущем.", "Choose a future date and time."),
                    color = MaterialTheme.colorScheme.error)
            }
        }
        if (compact) return@EditorPage
        if (task) EditorColorMenu(noteColor, enabled = !readOnly && !busy, onNoteColor = { noteColor = it },
            taskColor = taskColor, onTaskColor = { taskColor = it })
        if (!readOnly || tags.isNotEmpty()) {
            Text(t("Теги", "Tags"), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                tags.forEach { name ->
                    if (readOnly) Text("#$name")
                    else TextButton(onClick = { tags = tags - name }, enabled = !busy) { Text("#$name ×") }
                }
            }
            if (!readOnly) {
                val name = newTag.trim()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(newTag, { if (it.length <= 128) newTag = it }, Modifier.weight(1f),
                        label = { Text(t("Новый тег", "New tag")) }, enabled = !busy, singleLine = true)
                    TextButton(onClick = { tags = tags + name; newTag = "" },
                        enabled = !busy && name.isNotEmpty() && tags.none { it.equals(name, ignoreCase = true) }) {
                        Text(t("Добавить", "Add"))
                    }
                }
            }
        }
        if (initial.subtasksEditable) EditorSubtasks(draft.subtasks, !readOnly && !busy) { change ->
            modify { it.copy(subtasks = Subtasks.checked(change(it.subtasks))) }
        }
        if (initial.drawing?.unsupported?.isEmpty() == true) EditorDrawing(draft.drawing, !readOnly && !busy) { drawing ->
            modify { it.copy(drawing = drawing) }
        }
        val otherMedia = visibleMedia.filter { !documentAttachment(it.mimeType) && (reload != null || !inlinePhoto(it.mimeType)) }
        val otherPendingMedia = pendingMedia.filter {
            val mime = it.attachmentMime()
            !documentAttachment(mime) && (reload != null || !inlinePhoto(mime))
        }
        if (otherMedia.isNotEmpty() || otherPendingMedia.isNotEmpty()) {
            Text(t("Вложения", "Attachments"), style = MaterialTheme.typography.titleSmall)
        }
        otherMedia.forEachIndexed { index, meta ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { export(meta) }, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Text(attachmentDisplayName(meta.displayName)
                        ?: (t("Сохранить вложение", "Save attachment") + " ${index + 1} · ${meta.mimeType}"))
                }
                if (previewableMedia(meta.mimeType, meta.sizeBytes) && reload == null) {
                    TextButton(onClick = { mediaPreview = MediaPreviewRequest(meta.mimeType) { openMedia(meta) } }, enabled = !busy) {
                        Text(t("Открыть", "Open"))
                    }
                }
                if (!readOnly) TextButton(onClick = { removedMedia = removedMedia + meta.syncId }, enabled = !busy) {
                    Text(t("Удалить", "Remove"))
                }
            }
        }
        otherPendingMedia.forEach { path ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val name = if (path in recorded) t("Аудиозапись", "Recording")
                    else attachmentDisplayName(path.fileName.toString()) ?: t("Файл", "File")
                Text(name,
                    Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val mime = path.attachmentMime()
                val size = remember(path) { runCatching { Files.size(path) }.getOrNull() }
                if (size != null && previewableMedia(mime, size)) {
                    TextButton(onClick = { mediaPreview = MediaPreviewRequest(mime) { path } }, enabled = !busy) {
                        Text(t("Открыть", "Open"))
                    }
                }
                TextButton(onClick = {
                    if (path in recorded) {
                        runCatching { Files.deleteIfExists(path) }
                        recorded = recorded - path
                    }
                    pendingMedia = pendingMedia - path
                }, enabled = !busy && !audio.busy) {
                    Text(t("Удалить", "Remove"))
                }
            }
        }
        if (!readOnly) {
            if (settings.audioRecording || audio.busy) FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                when (audio.phase) {
                    AudioCapturePhase.IDLE -> TextButton(onClick = recorder::start,
                        enabled = canRecord && pendingMedia.size < MAX_PENDING_ATTACHMENTS) {
                        Text(t("Записать аудио", "Record audio"))
                    }
                    AudioCapturePhase.PREPARING, AudioCapturePhase.SAVING ->
                        Text(t("Подготовка аудио…", "Preparing audio…"))
                    AudioCapturePhase.RECORDING -> TextButton(onClick = { recorder.finish() }) {
                        Text(t("Остановить запись", "Stop recording"))
                    }
                }
                if (audio.busy) TextButton(onClick = { recorder.cancel() }) { Text(t("Отменить запись", "Cancel recording")) }
                when (audio.message) {
                    AudioCaptureMessage.PERMISSION, AudioCaptureMessage.RECORD_FAILED ->
                        Text(t("Микрофон недоступен. Проверьте устройство ввода.", "Check the system microphone."),
                            color = MaterialTheme.colorScheme.error)
                    AudioCaptureMessage.SAVE_FAILED, AudioCaptureMessage.LOW_STORAGE ->
                        Text(t("Не удалось сохранить аудио.", "Audio could not be saved."), color = MaterialTheme.colorScheme.error)
                    AudioCaptureMessage.LIMIT_SAVED, AudioCaptureMessage.INTERRUPTED_SAVED ->
                        Text(t("Запись добавлена во вложения.", "Recording added to the attachments."))
                    null -> Unit
                }
            }
        }
    }
    val action = calendarAction
    if (action != null && allowCalendarScheduling && !readOnly && !busy) {
        val close = { calendarAction = null }
        if (action == CalendarAction.WEEKLY) WeeklyCalendarCopies(scheduledDay, note?.calendarTime?.minute, settings, zone, close) {
            close()
            if (canCommit) saveEntry(it)
        } else CalendarDateDialog(scheduledDay, settings, zone, calendarSchedulingYears, onDismiss = close) {
            close()
            val selectedDay = it.toEpochDay()
            if (action == CalendarAction.MOVE) {
                if (scheduledDayKey != selectedDay) {
                    scheduledDayKey = selectedDay
                    if (canCommit) saveEntry(keepOpen = true)
                }
            } else if (canCommit) saveEntry(listOf(CalendarOccurrence(selectedDay)))
        }
    }
    if (discard) Form(t("Закрыть без сохранения?", "Close without saving?"), { discard = false },
        confirm = dismiss, confirmLabel = t("Закрыть", "Close")) {
        Text(t("Проверьте выделенные поля, чтобы сохранить правки.", "Check the highlighted fields to save your edits."))
    }
    mediaPreview?.let { request -> DesktopMediaPreview(request) { mediaPreview = null } }
    transform?.let { source ->
        val valid = { !readOnlyBody && !busy && draft.content == source.body }
        DesktopTransformDialog(source, settings, dataDirectory, valid = valid,
            dismiss = { transform = null }, accept = { result ->
                if (!valid()) false else {
                    val next = source.body.replaceRange(source.start, source.end, result)
                    if (next.length > DESKTOP_EDITOR_BODY_LIMIT) false else {
                        modify { current ->
                            val format = current.formatting.edited(current.content, next, source.start, source.end)
                            current.copy(content = next, formatting = format, cursor = current.cursor.copy(
                                content = EditorSelection(source.start, source.start + result.length),
                                field = EditorField.CONTENT, pending = emptyMap()))
                        }
                        bodyComposition = null
                        draft.content == next
                    }
                }
            })
    }
}

@Composable
private fun DocumentAttachmentRow(name: String, busy: Boolean, onExport: (() -> Unit)? = null, onRemove: (() -> Unit)?) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(fileAttachmentIcon, null, Modifier.size(20.dp))
            Text(name, Modifier.weight(1f).padding(vertical = 12.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (onExport != null) TextButton(onClick = onExport, enabled = !busy) {
                Text(t("Сохранить копию", "Save copy"))
            }
            if (onRemove != null) TextButton(onClick = onRemove, enabled = !busy) {
                Text(t("Удалить", "Remove"))
            }
        }
    }
}

private val fileAttachmentIcon = ImageVector.Builder("Attachment", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.Black)) {
    moveTo(16.5f, 6f)
    verticalLineTo(17.5f)
    curveTo(16.5f, 19.71f, 14.71f, 21.5f, 12.5f, 21.5f)
    curveTo(10.29f, 21.5f, 8.5f, 19.71f, 8.5f, 17.5f)
    verticalLineTo(5.5f)
    curveTo(8.5f, 4.12f, 9.62f, 3f, 11f, 3f)
    curveTo(12.38f, 3f, 13.5f, 4.12f, 13.5f, 5.5f)
    verticalLineTo(16f)
    curveTo(13.5f, 16.55f, 13.05f, 17f, 12.5f, 17f)
    curveTo(11.95f, 17f, 11.5f, 16.55f, 11.5f, 16f)
    verticalLineTo(6f)
    horizontalLineTo(10f)
    verticalLineTo(16f)
    curveTo(10f, 17.38f, 11.12f, 18.5f, 12.5f, 18.5f)
    curveTo(13.88f, 18.5f, 15f, 17.38f, 15f, 16f)
    verticalLineTo(5.5f)
    curveTo(15f, 3.29f, 13.21f, 1.5f, 11f, 1.5f)
    curveTo(8.79f, 1.5f, 7f, 3.29f, 7f, 5.5f)
    verticalLineTo(17.5f)
    curveTo(7f, 20.54f, 9.46f, 23f, 12.5f, 23f)
    curveTo(15.54f, 23f, 18f, 20.54f, 18f, 17.5f)
    verticalLineTo(6f)
    close()
}.build()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorPage(title: String, subtitle: String?, back: () -> Unit, save: () -> Unit,
    messages: SnackbarHostState, background: Color, matchNoteHeader: Boolean, canSave: Boolean,
    canGoBack: Boolean, showSave: Boolean, compact: Boolean, resize: (() -> Unit)?, boardProbe: BoardGeometry?,
    historyActions: @Composable () -> Unit, content: @Composable () -> Unit) {
    val keys = Modifier.onPreviewKeyEvent { key ->
        if (key.type != KeyEventType.KeyDown) false
        else if (key.key == Key.Escape && canGoBack) {
            back()
            true
        } else if (key.isCtrlPressed && key.key == Key.S && canSave) {
            save()
            true
        } else false
    }
    val panel = if (compact) Modifier.padding(16.dp).sizeIn(maxWidth = 620.dp, maxHeight = 500.dp)
        .fillMaxSize().shadow(16.dp, MaterialTheme.shapes.large) else Modifier.fillMaxSize()
    val probePanel = if (boardProbe == null) Modifier else Modifier.onGloballyPositioned {
        boardProbe.editorPanel = it.boundsInRoot()
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (compact) {
            Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = .32f)).pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            })
        }
        Scaffold(panel.then(probePanel).then(keys), containerColor = background, snackbarHost = { SnackbarHost(messages) }, topBar = {
            TopAppBar(colors = if (matchNoteHeader) TopAppBarDefaults.topAppBarColors(containerColor = background)
                else TopAppBarDefaults.topAppBarColors(), title = {
                Column {
                    Text(title)
                    if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }, navigationIcon = {
                IconButton(onClick = back, enabled = canGoBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, t("Назад", "Back"), Modifier.size(20.dp))
                }
            }, actions = {
                if (!compact) historyActions()
                if (resize != null) {
                    val probeResize = if (boardProbe == null) Modifier else Modifier.onGloballyPositioned {
                        boardProbe.editorResize = it.boundsInRoot()
                    }
                    TextButton(onClick = resize, modifier = probeResize, enabled = canGoBack) {
                        Text(if (compact) t("Развернуть", "Expand") else t("Свернуть", "Collapse"))
                    }
                }
                if (showSave) EditorTool(Icons.Default.Check, t("Сохранить", "Save"), enabled = canSave, action = save)
            })
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
        }
    }
}

@Composable
private fun EditorColorMenu(noteColor: String, enabled: Boolean, onNoteColor: (String) -> Unit,
    taskColor: String? = null, onTaskColor: (String) -> Unit = {}) {
    var expanded by remember { mutableStateOf(false) }
    var backgroundOptions by remember { mutableStateOf(false) }
    val dark = LocalDesktopDark.current
    val base = MaterialTheme.colorScheme.surfaceVariant
    val default = "" to t("По умолчанию", "Default")
    val accentOptions = taskColorOptions.map { it.key to it.label }
    val task = taskColor != null
    Box {
        if (task) {
            val currentAccent = taskColorOptionOrNull(taskColor)?.label ?: default.second
            OutlinedButton(onClick = { backgroundOptions = false; expanded = true }, enabled = enabled) {
                Text(t("Цвет карточки", "Card color") + " · $currentAccent ▾")
            }
        } else {
            EditorTool(Icons.Default.Palette, t("Фон заметки", "Note background"), enabled, active = noteColor.isNotEmpty()) {
                expanded = true
            }
        }
        DesktopDropdownMenu(expanded && enabled, { expanded = false }) {
            if (task && !backgroundOptions) {
                DropdownMenuItem(text = { Text(t("Цвет фона", "Background color")) }, leadingIcon = {
                    Icon(Icons.Default.Palette, null, Modifier.size(22.dp))
                }, onClick = { backgroundOptions = true })
                for ((key, label) in listOf(default) + accentOptions) {
                    EditorColorOption(label, taskColorOptionOrNull(key)?.accent ?: base, key == taskColor) {
                        expanded = false
                        onTaskColor(key)
                    }
                }
            } else {
                if (task) DropdownMenuItem(text = { Text(t("Цвет карточки", "Card color")) }, leadingIcon = {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(22.dp))
                }, onClick = { backgroundOptions = false })
                val named = NoteBackgroundPreset.entries.map { it.key to t(it.labelRu, it.labelEn) }
                val selected = if (task) NoteBackgroundPreset.forKey(noteColor)?.key.orEmpty() else noteColor
                val options = listOf(default) + named + (if (task) emptyList() else accentOptions)
                for ((key, label) in options) {
                    EditorColorOption(label, desktopNoteBackground(key, base, dark, task), key == selected) {
                        expanded = false
                        onNoteColor(key)
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorColorOption(label: String, swatch: Color, selected: Boolean, select: () -> Unit) {
    val shape = MaterialTheme.shapes.small
    val outline = MaterialTheme.colorScheme.outlineVariant
    DropdownMenuItem(text = { Text(label) }, leadingIcon = {
        Box(Modifier.size(24.dp).background(swatch, shape).border(1.dp, outline, shape))
    }, trailingIcon = {
        if (selected) Icon(Icons.Default.Check, null, Modifier.size(18.dp))
    }, modifier = Modifier.semantics { this.selected = selected }, onClick = select)
}

private fun TextFormatting.forWindow(window: DocumentWindow): TextFormatting = copy(
    marks = marks.mapNotNull { mark ->
        val start = maxOf(mark.start, window.start)
        val end = minOf(mark.end, window.end)
        if (start < end) mark.copy(start = start - window.start, end = end - window.start) else null
    }
)

private data class EditorInitial(val content: String, val format: TextFormatting?, val tables: NoteTables?,
    val drawing: DrawingState?, val subtasksEditable: Boolean, val snapshot: EditorSnapshot)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorTool(icon: ImageVector, label: String, enabled: Boolean = true, active: Boolean = false,
    action: () -> Unit) {
    TooltipBox(positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } }, state = rememberTooltipState(), focusable = false) {
        IconButton(onClick = action, enabled = enabled, modifier = Modifier.semantics { selected = active }) {
            Icon(icon, label, Modifier.size(20.dp),
                tint = if (enabled && active) MaterialTheme.colorScheme.tertiary else androidx.compose.material3.LocalContentColor.current)
        }
    }
}

private fun TextRange.editorSelection() = EditorSelection(start, end)
private fun EditorSelection.textRange() = TextRange(start, end)

internal fun formatColors() = listOf(
    null to t("Авто", "Automatic"), "FF111111" to t("Чёрный", "Black"), "FFFFFFFF" to t("Белый", "White"),
    "FFB3261E" to t("Красный", "Red"), "FF005BC1" to t("Синий", "Blue"),
    "FF006E1C" to t("Зелёный", "Green"), "FF6750A4" to t("Фиолетовый", "Violet")
)

internal fun highlights() = listOf(
    null to t("Без выделения", "None"), "FFFFE082" to t("Жёлтый", "Yellow"),
    "FFA9E6D2" to t("Мятный", "Mint"), "FFB9D9FF" to t("Синий", "Blue"),
    "FFFFC1D9" to t("Розовый", "Pink")
)
