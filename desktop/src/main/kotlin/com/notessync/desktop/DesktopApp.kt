package com.notessync.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notessync.app.notes.board.BoardColumn
import com.notessync.app.notes.board.BoardPayload
import com.notessync.app.notes.board.ObjectBoard
import com.notessync.app.notes.board.QueueTarget
import com.notessync.app.security.PasswordProtector
import com.notessync.app.security.PasswordRecord
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.sync.protocol.NotebookDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import javax.swing.JFileChooser

private enum class Section {
    ALL, TASKS, OPEN, LATE, CALENDAR, FAVORITES, DIARY, TRASH, BOOK;

    fun label() = when (this) {
        ALL -> t("Все заметки", "All notes")
        TASKS -> t("Задачи", "Tasks")
        OPEN -> t("Невыполненные", "Open tasks")
        LATE -> t("Просроченные", "Overdue")
        CALENDAR -> t("Календарь", "Calendar")
        FAVORITES -> t("Избранное", "Favorites")
        DIARY -> t("Дневник", "Diary")
        TRASH -> t("Корзина", "Trash")
        BOOK -> t("Блокнот", "Notebook")
    }
}

private data class Credentials(val allowed: Boolean, val hash: String?, val salt: String?) {
    fun verifies(password: String): Boolean = hash?.let { value ->
        salt?.let { PasswordProtector.verify(password, PasswordRecord(value, it)) }
    } == true && allowed
}

private fun NotebookDto.credentials() = Credentials(needsPassword(), passwordHash, passwordSalt)
private fun NoteDto.credentials() = Credentials(isProtected, passwordHash, passwordSalt)

private sealed interface Overlay {
    data object Book : Overlay
    data class ObjectName(val book: String, val item: com.notessync.app.sync.protocol.NotebookObjectDto? = null) : Overlay
    data class RenameBook(val book: NotebookDto) : Overlay
    data class BookPassword(val book: NotebookDto) : Overlay
    data class Unlock(val credentials: Credentials, val onSuccess: () -> Unit) : Overlay
    data class Editor(val note: NoteDto?, val task: Boolean, val column: String? = null) : Overlay
    data class Assign(val note: NoteDto) : Overlay
    data class MoveNotebook(val note: NoteDto) : Overlay
    data class ColumnEdit(val item: BoardColumn? = null) : Overlay
    data object Templates : Overlay
    data object Analytics : Overlay
    data object Sync : Overlay
}

@Composable
internal fun NoteLS(store: DesktopStore, library: Library, minimized: Boolean, startBook: String?) {
    val commands = remember(store) { WorkspaceCommands(store) }
    val scope = rememberCoroutineScope()
    var section by remember { mutableStateOf(if (startBook == null) Section.ALL else Section.BOOK) }
    var selectedBook by remember { mutableStateOf(startBook) }
    var selectedObject by remember { mutableStateOf<String?>(null) }
    var showBoard by remember { mutableStateOf(false) }
    var allTasks by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var month by remember { mutableStateOf(YearMonth.now()) }
    var day by remember { mutableStateOf(LocalDate.now()) }
    var clock by remember { mutableStateOf(System.currentTimeMillis()) }
    var overlay by remember { mutableStateOf<Overlay?>(null) }
    var undo by remember { mutableStateOf<MoveUndo?>(null) }
    var message by remember { mutableStateOf("") }
    var writing by remember { mutableStateOf(false) }
    var unlockedBooks by remember { mutableStateOf(emptyMap<String, Credentials>()) }
    var unlockedNotes by remember { mutableStateOf(emptyMap<String, Credentials>()) }

    fun perform(after: () -> Unit = {}, action: () -> Unit) {
        if (writing) return
        writing = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
                after()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                message = t("Данные изменились или действие недоступно. Проверьте выбранную запись.",
                    "The data changed or the action is unavailable. Check the selected item.")
            } finally {
                writing = false
            }
        }
    }

    fun unlocked(book: NotebookDto) = !book.needsPassword() || unlockedBooks[book.syncId] == book.credentials()
    fun canRead(note: NoteDto): Boolean {
        val parent = library.notebooks[note.notebookSyncId]
        if (note.notebookSyncId != null && (parent == null || !unlocked(parent) || (parent.deleted && parent.needsPassword()))) return false
        if (note.diary == true && parent?.isDiary != true) return false
        return !note.isProtected || unlockedNotes[note.syncId] == note.credentials()
    }

    fun lockAll() {
        unlockedBooks = emptyMap()
        unlockedNotes = emptyMap()
        overlay = null
        undo = null
        search = ""
        message = ""
    }

    LaunchedEffect(minimized) {
        if (minimized) lockAll()
    }
    LaunchedEffect(section, minimized, library.notes) {
        if (section != Section.LATE || minimized) return@LaunchedEffect
        while (true) {
            val now = System.currentTimeMillis()
            clock = now
            val next = library.notes.values.asSequence().filter { it.isTask && !it.isCompleted && !it.deleted }
                .mapNotNull { it.taskDeadline?.at }.filter { it > now }.minOrNull() ?: break
            delay(next - now)
        }
    }

    fun chooseSection(next: Section) {
        lockAll()
        section = next
        selectedBook = null
        selectedObject = null
        showBoard = false
        allTasks = false
        if (next == Section.CALENDAR) { month = YearMonth.now(); day = LocalDate.now() }
    }

    fun openBook(book: NotebookDto) {
        chooseSection(if (book.isDiary == true) Section.DIARY else Section.BOOK)
        selectedBook = book.syncId
        if (book.needsPassword()) overlay = Overlay.Unlock(book.credentials()) {
            if (store.current.notebooks[book.syncId]?.credentials() == book.credentials()) {
                unlockedBooks = mapOf(book.syncId to book.credentials())
            }
        }
    }

    fun openNote(note: NoteDto) {
        if (canRead(note)) overlay = Overlay.Editor(note, note.isTask)
        else if (note.notebookSyncId?.let { library.notebooks[it]?.let(::unlocked) } != false && note.isProtected) {
            overlay = Overlay.Unlock(note.credentials()) {
                if (store.current.notes[note.syncId]?.credentials() == note.credentials()) {
                    unlockedNotes = mapOf(note.syncId to note.credentials())
                    overlay = Overlay.Editor(note, note.isTask)
                }
            }
        }
    }

    val book = library.notebooks[selectedBook]?.takeUnless(NotebookDto::deleted)
    val inBook = section == Section.BOOK || section == Section.DIARY
    val hasAccess = !inBook || book?.let(::unlocked) == true
    val noteParent = book?.syncId?.takeIf { inBook }
    val project = noteParent?.let(library::project)
    val objects = project?.objects.orEmpty().filterNot { it.deleted }.sortedBy { it.name.lowercase() }
    val objectItem = objects.firstOrNull { it.id == selectedObject }
    val objectId = objectItem?.id
    val objectMode = project?.mode?.enabled == true
    val objectIndex = objectMode && objectId == null && !allTasks
    val canAdd = hasAccess && section != Section.TRASH && section != Section.FAVORITES && !objectIndex
    val scoped = inBook && noteParent != null
    val payload = remember(library, noteParent, objectId, hasAccess, showBoard) {
        if (hasAccess && showBoard && noteParent != null) library.decodedBoard(noteParent, objectId) else null
    }
    val board = (payload as? BoardPayload.Editable)?.board
    val matching = remember(library, section, book, selectedObject, objectId, unlockedBooks, unlockedNotes, search, clock, allTasks) {
        val query = search.trim()
        library.notes.values.asSequence().filter { it.purged != true }.filter { note ->
            val owner = library.notebooks[note.notebookSyncId]
            if (note.diary == true || owner?.isDiary == true) {
                if (section != Section.DIARY || owner?.syncId != selectedBook) return@filter false
            }
            if ((owner?.deleted == true) && owner.needsPassword()) return@filter false
            when (section) {
                Section.TRASH -> note.deleted
                Section.BOOK, Section.DIARY -> !note.deleted && note.notebookSyncId == selectedBook &&
                    (objectId == null || library.objectFor(note) == objectId) &&
                    (!allTasks || note.isTask)
                Section.ALL -> !note.deleted
                Section.TASKS -> !note.deleted && note.isTask
                Section.OPEN -> !note.deleted && note.isTask && !note.isCompleted
                Section.LATE -> !note.deleted && note.isTask && !note.isCompleted &&
                    note.taskDeadline?.at?.let { it <= clock } == true
                Section.CALENDAR -> !note.deleted && note.dayKey != null
                Section.FAVORITES -> !note.deleted && note.favorite
            }
        }.filter { note ->
            val notebook = library.notebooks[note.notebookSyncId]
            val visibleParent = note.notebookSyncId == null || (notebook != null && unlocked(notebook))
            visibleParent && (query.isBlank() || (canRead(note) &&
                (note.title.contains(query, true) || note.content.contains(query, true))))
        }.sortedWith(compareByDescending<NoteDto> { it.pinned == true }.thenByDescending { it.updatedAt }).toList()
    }

    fun move(note: NoteDto, column: String?, position: QueueTarget? = null) {
        val parent = noteParent ?: return
        if (!canRead(note)) return
        var token: MoveUndo? = null
        perform(after = { undo = token }) { token = commands.move(parent, objectId, note.syncId, column, position) }
    }

    Row(Modifier.fillMaxSize().onPreviewKeyEvent { key ->
        if (key.type == KeyEventType.KeyDown && key.isCtrlPressed && key.key == Key.N &&
            canAdd && overlay == null && !writing) {
            overlay = Overlay.Editor(null, objectId != null || allTasks || section in listOf(Section.TASKS, Section.OPEN, Section.LATE))
            true
        } else false
    }) {
        Sidebar(library, section, selectedBook, ::chooseSection, ::openBook,
            addBook = { overlay = Overlay.Book },
            sync = { overlay = Overlay.Sync },
            toggleTheme = { perform { store.edit { it.copy(dark = !it.dark) } } },
            lock = ::lockAll)
        Column(Modifier.fillMaxHeight().weight(1f).padding(horizontal = 24.dp, vertical = 18.dp)) {
            if (scoped && (objectId != null || allTasks)) TextButton(onClick = {
                selectedObject = null; showBoard = false; allTasks = false; search = ""; undo = null
            }) { Text("‹ " + t("Все объекты", "All objects")) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    if (objectItem != null) Text(book?.name.orEmpty(), style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(objectItem?.name ?: book?.name ?: section.label(),
                        style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (hasAccess && scoped && book?.isDiary != true) {
                    if (objectIndex) Button(onClick = { overlay = Overlay.ObjectName(requireNotNull(noteParent)) }) {
                        Text(t("+ Объект", "+ Object"))
                    }
                    if (objectId != null && objectItem != null) {
                        TextButton(onClick = { overlay = Overlay.ObjectName(requireNotNull(noteParent), objectItem) }) {
                            Text(t("Переименовать", "Rename"))
                        }
                    }
                    if (!objectIndex && !allTasks) TextButton(onClick = { showBoard = !showBoard; search = ""; undo = null }) {
                        Text(if (showBoard) t("Список", "List") else t("Доска", "Board"))
                    }
                    if (book != null && objectId == null && !allTasks) MenuButton(t("Меню блокнота", "Notebook menu"), listOf(
                        t("Переименовать", "Rename") to { overlay = Overlay.RenameBook(book) },
                        (if (book.needsPassword()) t("Сменить пароль", "Change password")
                        else t("Установить пароль", "Set password")) to { overlay = Overlay.BookPassword(book) },
                        (if (objectMode) t("Выключить режим объектов", "Disable object mode") else t("Включить режим объектов", "Enable object mode")) to {
                            perform(after = { showBoard = false; undo = null }) { commands.setObjectMode(requireNotNull(noteParent), !objectMode) }
                        }
                    ))
                }
                if (canAdd && !showBoard) {
                    if (!allTasks && objectId == null && section !in listOf(Section.TASKS, Section.OPEN, Section.LATE)) {
                        OutlinedButton(onClick = { overlay = Overlay.Editor(null, false) }) { Text(t("+ Заметка", "+ Note")) }
                    }
                    Button(onClick = { overlay = Overlay.Editor(null, true) }) { Text(t("+ Задача", "+ Task")) }
                }
            }
            Spacer(Modifier.height(16.dp))
            if (message.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(message, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { message = "" }) { Text(t("Закрыть", "Dismiss")) }
                }
            }
            if (inBook && !hasAccess) {
                if (section == Section.DIARY && book == null) {
                    val diaries = library.notebooks.values.filter { !it.deleted && it.isDiary == true }
                    if (diaries.isEmpty()) EmptyState(t("Дневник появится после синхронизации с телефоном.",
                        "Your diary appears here after syncing with your phone."))
                    diaries.forEach { Button(onClick = { openBook(it) }) { Text(t("Открыть дневник", "Open diary")) } }
                } else if (book != null) Button(onClick = { openBook(book) }) { Text(t("Разблокировать", "Unlock")) }
                else EmptyState(t("Выберите блокнот.", "Select a notebook."))
            } else if (objectIndex) {
                OutlinedButton(onClick = { allTasks = true; search = "" }) { Text(t("Все задачи блокнота", "All notebook tasks")) }
                SearchField(search, { search = it }, t("Поиск объектов", "Find objects"))
                val counts = remember(library, noteParent, unlockedNotes) {
                    library.notes.values.asSequence().filter { it.notebookSyncId == noteParent &&
                        it.isTask && !it.deleted && it.purged != true && canRead(it) }
                        .mapNotNull(library::objectFor).groupingBy { it }.eachCount()
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(objects.filter { it.name.contains(search.trim(), true) }, key = { it.id }) { entry ->
                        Surface(modifier = Modifier.fillMaxWidth().clickable {
                            selectedObject = entry.id; allTasks = false; search = ""; showBoard = true
                        }, shape = MaterialTheme.shapes.medium, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(entry.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                Text(counts[entry.id]?.toString() ?: "0", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(16.dp))
                                Text("›")
                            }
                        }
                    }
                }
            } else if (showBoard && noteParent != null) {
                if (board == null) EmptyState(t("Для этой доски нужна более новая версия NoteLS.", "This board needs a newer NoteLS version."))
                else {
                    val taskList = matching.filter { it.isTask && canRead(it) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { overlay = Overlay.ColumnEdit() }) { Text(t("+ Колонка", "+ Column")) }
                        Button(onClick = { overlay = Overlay.Editor(null, true) }) { Text(t("+ Задача", "+ Task")) }
                        if (undo != null) TextButton(onClick = {
                            val token = requireNotNull(undo)
                            perform(after = { undo = null }) { commands.undo(token) }
                        }) { Text(t("Отменить перенос", "Undo move")) }
                        Spacer(Modifier.weight(1f))
                        MenuButton(t("Меню доски", "Board menu"), listOf(
                            t("Шаблоны", "Templates") to { overlay = Overlay.Templates },
                            t("Аналитика", "Analytics") to { overlay = Overlay.Analytics }
                        ))
                    }
                    Spacer(Modifier.height(8.dp))
                    BoardView(board, taskList, ::openNote, ::move,
                        onNew = { overlay = Overlay.Editor(null, task = true, column = it) },
                        onColumn = { overlay = Overlay.ColumnEdit(it) },
                        orderColumn = { column, offset -> perform { commands.orderColumn(noteParent, objectId, column, offset) } },
                        onDone = { note -> perform { commands.toggleDone(note) } })
                }
            } else {
                val calendar = section == Section.CALENDAR
                if (calendar) CalendarView(month, day,
                    matching.asSequence().filter(::canRead).mapNotNull(NoteDto::dayKey).groupingBy { it }.eachCount(),
                    selectMonth = { month = it; day = com.notessync.app.ui.calendar.CalendarMath.initialSelection(it, LocalDate.now()) },
                    selectDate = { day = it; month = YearMonth.from(it) })
                SearchField(search, { search = it }, t("Поиск заметок и задач", "Find notes and tasks"))
                val visible = if (calendar) matching.filter { it.dayKey == day.toEpochDay() } else matching
                if (visible.isEmpty()) EmptyState(t("Здесь пока пусто.", "Nothing here yet."))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(visible, key = NoteDto::syncId) { note ->
                        val readable = canRead(note)
                        val canAssign = readable && !note.deleted && note.isTask &&
                            note.notebookSyncId?.let { library.project(it).mode?.enabled } == true
                        NoteRow(note, readable, onOpen = { openNote(note) },
                            onDone = { perform { commands.toggleDone(note) } },
                            actions = if (readable) buildList {
                                if (canAssign) add(t("Объект…", "Assign object…") to { overlay = Overlay.Assign(note) })
                                if (note.deleted) add(t("Восстановить", "Restore") to { perform { commands.setDeleted(note, false) } })
                                else {
                                    if (note.diary != true && library.notebooks[note.notebookSyncId]?.isDiary != true) {
                                        add(t("Переместить в блокнот…", "Move to notebook…") to { overlay = Overlay.MoveNotebook(note) })
                                    }
                                    add((if (note.pinned == true) t("Открепить", "Unpin") else t("Закрепить", "Pin")) to {
                                        perform { commands.pin(note) }
                                    })
                                    add((if (note.favorite) t("Убрать из избранного", "Remove favorite") else t("В избранное", "Favorite")) to {
                                        perform { commands.favorite(note) }
                                    })
                                    add(t("В корзину", "Move to trash") to { perform { commands.setDeleted(note, true) } })
                                }
                            } else emptyList())
                    }
                }
            }
        }
    }

    fun dismiss() { overlay = null }
    when (val dialog = overlay) {
        Overlay.Book -> NameDialog(t("Новый блокнот", "New notebook"), "", ::dismiss) { name ->
            var id: String? = null
            perform(after = { store.current.notebooks[id]?.let(::openBook) }) { id = commands.createNotebook(name) }
        }
        is Overlay.ObjectName -> if (hasAccess && noteParent == dialog.book) {
            NameDialog(if (dialog.item == null) t("Новый объект", "New object") else t("Название объекта", "Object name"),
                dialog.item?.name.orEmpty(), ::dismiss) { name ->
                var id: String? = null
                perform(after = {
                    dismiss()
                    id?.let { selectedObject = it; allTasks = false; showBoard = true; search = "" }
                }) {
                    if (dialog.item == null) id = commands.createObject(dialog.book, name)
                    else commands.renameObject(dialog.book, dialog.item, name)
                }
            }
        }
        is Overlay.RenameBook -> if (hasAccess && book == dialog.book) {
            NameDialog(t("Название блокнота", "Notebook name"), dialog.book.name, ::dismiss) { name ->
                perform(after = ::dismiss) { commands.renameNotebook(dialog.book, name) }
            }
        }
        is Overlay.BookPassword -> if (hasAccess && book == dialog.book) {
            PasswordDialog(writing, ::dismiss) { password ->
                perform(after = ::lockAll) { commands.setNotebookPassword(dialog.book, PasswordProtector.create(password)) }
            }
        }
        is Overlay.Unlock -> UnlockDialog({ dialog.credentials.verifies(it) }, ::dismiss) {
            dismiss()
            dialog.onSuccess()
        }
        is Overlay.Editor -> if ((dialog.note == null && hasAccess) || (dialog.note != null && canRead(dialog.note))) {
            EditorDialog(dialog.note, dialog.task, writing, ::dismiss, onSave = { title, content, deadline ->
                perform(after = ::dismiss) {
                    commands.saveNote(dialog.note, noteParent, objectId, dialog.task, title, content, deadline, dialog.column,
                        dayKey = day.toEpochDay().takeIf { section == Section.CALENDAR })
                }
            }, export = { meta ->
                val picker = JFileChooser()
                picker.selectedFile = java.io.File("NoteLS-${meta.syncId.take(8)}" + attachmentSuffix(meta.mimeType))
                if (picker.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                    val destination = picker.selectedFile.toPath()
                    if (!java.nio.file.Files.exists(destination) || javax.swing.JOptionPane.showConfirmDialog(null,
                            t("Заменить существующий файл?", "Replace the existing file?"),
                            "NoteLS", javax.swing.JOptionPane.YES_NO_OPTION) == javax.swing.JOptionPane.YES_OPTION) {
                        perform { DesktopSyncSource(store).exportAttachment(requireNotNull(dialog.note), meta, destination) }
                    }
                }
            })
        }
        is Overlay.Assign -> if (canRead(dialog.note)) {
            val entries = library.project(requireNotNull(dialog.note.notebookSyncId)).objects.filterNot { it.deleted }
            ObjectChooser(entries, ::dismiss) { id -> perform(after = ::dismiss) { commands.assign(dialog.note, id) } }
        }
        is Overlay.MoveNotebook -> if (canRead(dialog.note)) {
            Form(t("Переместить в блокнот", "Move to notebook"), ::dismiss) {
                val books = library.notebooks.values.filter { !it.deleted && it.isDiary != true && unlocked(it) }.sortedBy { it.name.lowercase() }
                (listOf(null to t("Без блокнота", "No notebook")) + books.map { it.syncId to it.name }).forEach { (target, name) ->
                    TextButton(onClick = { perform(after = ::dismiss) { commands.moveToNotebook(dialog.note, target) } },
                        enabled = target != dialog.note.notebookSyncId) { Text(name) }
                }
            }
        }
        is Overlay.ColumnEdit -> if (board != null && noteParent != null && hasAccess) {
            ColumnDialog(dialog.item, ::dismiss) { name, role -> perform(after = ::dismiss) {
                if (dialog.item == null) commands.addColumn(noteParent, objectId, name, role)
                else commands.editColumn(noteParent, objectId, dialog.item, name, role)
            } }
        }
        Overlay.Templates -> if (board != null && noteParent != null && hasAccess) {
            TemplatesDialog(board, library.availableTemplates(), writing, ::dismiss,
                save = { previous, name, columns -> perform { commands.saveTemplate(previous, name, columns) } },
                apply = { template, plan, destinations ->
                    perform(after = ::dismiss) { commands.applyTemplate(noteParent, objectId, template, plan, destinations) }
                })
        }
        Overlay.Analytics -> if (board != null && noteParent != null && hasAccess) {
            AnalyticsDialog(board, matching.filter { it.isTask && canRead(it) },
                fact = { note, column -> library.fact(noteParent, objectId, board, note, column) },
                busy = writing, dismiss = ::dismiss,
                save = { note, column, prior, date, recipient, comment, saved ->
                    perform(after = saved) { commands.saveFact(noteParent, objectId, note, column, prior, date, recipient, comment) }
                })
        }
        Overlay.Sync -> SyncDialog(store, ::dismiss)
        null -> Unit
    }
}

@Composable
private fun Sidebar(library: Library, section: Section, selectedBook: String?, choose: (Section) -> Unit,
    open: (NotebookDto) -> Unit, addBook: () -> Unit, sync: () -> Unit, toggleTheme: () -> Unit, lock: () -> Unit) {
    Surface(Modifier.width(225.dp).fillMaxHeight(), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.fillMaxSize().padding(12.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("NoteLS", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                MenuButton(t("Разделы", "Sections"), listOf(
                    Section.FAVORITES.label() to { choose(Section.FAVORITES) },
                    Section.DIARY.label() to { choose(Section.DIARY) },
                    Section.TRASH.label() to { choose(Section.TRASH) },
                    (if (library.dark) t("Светлая тема", "Light theme") else t("Тёмная тема", "Dark theme")) to toggleTheme,
                    t("Заблокировать записи", "Lock protected items") to lock
                ))
            }
            Spacer(Modifier.height(12.dp))
            listOf(Section.ALL, Section.TASKS, Section.OPEN, Section.LATE, Section.CALENDAR).forEach {
                SidebarItem(it.label(), section == it) { choose(it) }
            }
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            Row(Modifier.fillMaxWidth().padding(start = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(t("Блокноты", "Notebooks"), Modifier.weight(1f), color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = addBook) { Text(t("+ Блокнот", "+ New")) }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(library.notebooks.values.filter { !it.deleted && it.isDiary != true }
                    .sortedBy { it.name.lowercase() }, key = NotebookDto::syncId) { book ->
                    SidebarItem((if (book.needsPassword()) "▣  " else "") + book.name,
                        selectedBook == book.syncId && section == Section.BOOK) { open(book) }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            OutlinedButton(onClick = sync, modifier = Modifier.fillMaxWidth()) { Text(t("Обмен с телефоном", "Sync with phone")) }
        }
    }
}

@Composable
private fun SidebarItem(label: String, selected: Boolean, click: () -> Unit) {
    Surface(onClick = click, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth(),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface) {
        Text(label, Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun MenuButton(label: String, entries: List<Pair<String, () -> Unit>>) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }) { Text("⋮", style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.menuDescription(label)) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            entries.forEach { (text, click) ->
                DropdownMenuItem(text = { Text(text) }, onClick = { expanded = false; click() })
            }
        }
    }
}

@Composable
internal fun SearchField(value: String, change: (String) -> Unit, label: String) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth().padding(bottom = 12.dp),
        label = { Text(label) }, singleLine = true)
}

@Composable
internal fun EmptyState(message: String) {
    Text(message, Modifier.padding(vertical = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun attachmentSuffix(mime: String) = when (mime) {
    "image/png" -> ".png"
    "image/jpeg" -> ".jpg"
    "image/webp" -> ".webp"
    "audio/mp4" -> ".m4a"
    "application/pdf" -> ".pdf"
    else -> ".bin"
}
