package com.notessync.desktop

import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notessync.app.notes.board.BoardColumn
import com.notessync.app.notes.board.BoardPayload
import com.notessync.app.notes.board.QueueTarget
import com.notessync.app.notes.diary.DiaryPrivacy
import com.notessync.app.i18n.UiStrings
import com.notessync.app.security.PasswordProtector
import com.notessync.app.security.PasswordRecord
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.sync.protocol.NotebookDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.swing.JFileChooser

private enum class Section {
    ALL, TASKS, OPEN, LATE, RUNNING, COMPLETED, CALENDAR, FAVORITES, DIARY, TRASH, BOOK;

    fun label() = when (this) {
        ALL -> t("Все заметки", "All notes")
        TASKS -> t("Задачи", "Tasks")
        OPEN -> t("Невыполненные", "Open tasks")
        LATE -> t("Просроченные", "Overdue")
        RUNNING -> t("Запущенные задачи", "Running tasks")
        COMPLETED -> t("Выполненные", "Completed")
        CALENDAR -> t("Календарь", "Calendar")
        FAVORITES -> t("Избранное", "Favorites")
        DIARY -> t("Дневник", "Diary")
        TRASH -> t("Корзина", "Trash")
        BOOK -> t("Блокнот", "Notebook")
    }
}

private data class Credentials(val allowed: Boolean, val hash: String?, val salt: String?) {
    fun verifies(password: String): Boolean = allowed && DiaryPrivacy.validCredentials(hash, salt) &&
        PasswordProtector.verify(password, PasswordRecord(requireNotNull(hash), requireNotNull(salt)))
}

private data class BoardScrollAnchor(val oldOrder: List<String>, val savedOrder: List<String>, val index: Int, val offset: Int)

private fun NotebookDto.credentials() = Credentials(needsPassword(), passwordHash, passwordSalt)
private fun NoteDto.credentials() = Credentials(isProtected, passwordHash, passwordSalt)

private data class Access(val books: Map<String, Credentials>, val notes: Map<String, Credentials>) {
    fun book(record: NotebookDto) = !record.needsPassword() || books[record.syncId] == record.credentials()

    fun parent(library: Library, note: NoteDto): Boolean {
        val owner = library.notebooks[note.notebookSyncId]
        if (note.notebookSyncId != null && (owner == null || !book(owner) || (owner.deleted && owner.needsPassword()))) return false
        return note.diary != true || owner?.isDiary == true
    }

    fun note(library: Library, id: String): Boolean {
        val fresh = library.notes[id] ?: return false
        return fresh.purged != true && parent(library, fresh) &&
            (!fresh.isProtected || notes[fresh.syncId] == fresh.credentials())
    }
}

private sealed interface Overlay {
    data object Book : Overlay
    data object Diary : Overlay
    data class ObjectName(val book: String, val item: com.notessync.app.sync.protocol.NotebookObjectDto? = null) : Overlay
    data class RenameBook(val book: NotebookDto) : Overlay
    data class BookPassword(val book: NotebookDto) : Overlay
    data class NotePassword(val note: NoteDto, val remove: Boolean = false) : Overlay
    data class Countdown(val note: NoteDto) : Overlay
    data class Unlock(val credentials: Credentials, val onSuccess: () -> Unit) : Overlay
    data class Editor(val note: NoteDto?, val task: Boolean, val column: String? = null, val day: LocalDate? = null,
        val initialText: String = "") : Overlay
    data class Assign(val note: NoteDto) : Overlay
    data class MoveNotebook(val note: NoteDto) : Overlay
    data class Purge(val note: NoteDto) : Overlay
    data class ColumnEdit(val item: BoardColumn? = null) : Overlay
    data class ColumnDelete(val book: String, val objectId: String?, val column: BoardColumn) : Overlay
    data object Templates : Overlay
    data object Analytics : Overlay
    data class Sync(val fromSettings: Boolean = false) : Overlay
    data object Settings : Overlay
    data class Backup(val path: Path, val restore: Boolean, val error: Boolean = false) : Overlay
    data class BackupComplete(val restored: Boolean, val autoConfigurationFailed: Boolean = false) : Overlay
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NoteLS(store: DesktopStore, library: Library, minimized: Boolean, startBook: String?,
    startObject: String? = null, startDrawer: Boolean = false, startSettings: Boolean = false,
    boardGeometry: BoardGeometry? = null, settingsGeometry: SettingsMouseGeometry? = null,
    automatic: DesktopAutomaticSync? = null, automaticBackupFailed: Boolean) {
    val commands = remember(store) { WorkspaceCommands(store) }
    val scope = rememberCoroutineScope()
    var section by remember { mutableStateOf(if (startBook == null) Section.ALL else Section.BOOK) }
    var selectedBook by remember { mutableStateOf(startBook) }
    var selectedObject by remember { mutableStateOf(startObject) }
    var showBoard by remember { mutableStateOf(startObject != null) }
    var allTasks by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var month by remember { mutableStateOf(YearMonth.now()) }
    var day by remember { mutableStateOf(LocalDate.now()) }
    var clock by remember { mutableStateOf(System.currentTimeMillis()) }
    var overlay by remember { mutableStateOf<Overlay?>(if (startSettings) Overlay.Settings else null) }
    var undo by remember { mutableStateOf<MoveUndo?>(null) }
    var message by remember { mutableStateOf("") }
    var writing by remember { mutableStateOf(false) }
    val generation = remember { AtomicLong() }
    var unlockedBooks by remember { mutableStateOf(emptyMap<String, Credentials>()) }
    var unlockedNotes by remember { mutableStateOf(emptyMap<String, Credentials>()) }
    val drawer = rememberDrawerState(if (startDrawer) DrawerValue.Open else DrawerValue.Closed)
    val settings = library.settings

    val access = Access(unlockedBooks, unlockedNotes)

    fun perform(after: () -> Unit = {}, forBook: String? = null, forNote: String? = null,
        onFailure: (() -> Unit)? = null, exclusiveSync: Boolean = false, action: () -> Unit) {
        if (writing) return
        val token = generation.get()
        val lease = if (exclusiveSync) store.syncGate.pauseAutomatic() else null
        writing = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val edit = {
                        synchronized(store) {
                            check(generation.get() == token)
                            val fresh = store.current
                            if (forBook != null) check(fresh.notebooks[forBook]?.let { !it.deleted && access.book(it) } == true)
                            if (forNote != null) check(access.note(fresh, forNote))
                            action()
                        }
                    }
                    if (exclusiveSync) store.syncGate.transfer(automatic = false) { edit() } else edit()
                }
                if (generation.get() == token) after()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (generation.get() == token) {
                    if (onFailure != null) onFailure()
                    else message = t("Данные изменились или действие недоступно. Проверьте выбранную запись.",
                        "The data changed or the action is unavailable. Check the selected item.")
                }
            } finally {
                writing = false
                lease?.close()
            }
        }.invokeOnCompletion { lease?.close() }
    }

    fun unlocked(book: NotebookDto) = access.book(book)
    fun canRead(note: NoteDto) = access.note(library, note.syncId)

    fun resetBoardActions() {
        generation.incrementAndGet()
        undo = null
    }

    fun lockAll() {
        unlockedBooks = emptyMap()
        unlockedNotes = emptyMap()
        overlay = null
        resetBoardActions()
        search = ""
        message = ""
    }

    LaunchedEffect(minimized) {
        if (minimized) {
            lockAll()
            drawer.snapTo(DrawerValue.Closed)
        }
    }
    LaunchedEffect(section, minimized, library.notes) {
        if (section !in setOf(Section.LATE, Section.RUNNING) || minimized) return@LaunchedEffect
        while (true) {
            val now = System.currentTimeMillis()
            clock = now
            val next = library.notes.values.asSequence().filter { it.isTask && !it.isCompleted && !it.deleted }
                .mapNotNull { note ->
                    if (section == Section.LATE) note.taskDeadline?.at?.takeIf { it < Long.MAX_VALUE }?.plus(1)
                    else note.taskCountdownEndAt
                }
                .filter { it > now }.minOrNull() ?: break
            delay(next - now)
        }
    }

    fun clockAction(note: NoteDto, command: ClockCommand) {
        perform(forNote = note.syncId) { commands.updateClock(note, command) }
    }

    fun clockActions(note: NoteDto) = buildList<Pair<String, () -> Unit>> {
        if (!note.isTask || note.isCompleted || note.deleted) return@buildList
        val running = note.taskTimerStartedAt != null
        add((if (running) t("Приостановить секундомер", "Pause stopwatch") else t("Запустить секундомер", "Start stopwatch")) to {
            clockAction(note, ClockCommand.TOGGLE_STOPWATCH)
        })
        if (running || note.taskElapsedMillis > 0) add(t("Сбросить секундомер", "Reset stopwatch") to {
            clockAction(note, ClockCommand.RESET_STOPWATCH)
        })
        add(t("Задать обратный отсчёт…", "Set countdown…") to { overlay = Overlay.Countdown(note) })
        val endAt = note.taskCountdownEndAt
        if (endAt != null || note.taskCountdownMillis > 0) {
            if (endAt == null || endAt > System.currentTimeMillis()) {
                add((if (endAt == null) t("Продолжить отсчёт", "Resume countdown") else t("Приостановить отсчёт", "Pause countdown")) to {
                    clockAction(note, ClockCommand.TOGGLE_COUNTDOWN)
                })
            }
            add(t("Сбросить отсчёт", "Clear countdown") to { clockAction(note, ClockCommand.CLEAR_COUNTDOWN) })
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
        val token = generation.get()
        if (book.needsPassword()) overlay = Overlay.Unlock(book.credentials()) {
            if (generation.get() == token && store.current.notebooks[book.syncId]?.let { !it.deleted && it.credentials() == book.credentials() } == true) {
                unlockedBooks = mapOf(book.syncId to book.credentials())
            }
        }
    }

    fun openNote(note: NoteDto) {
        val active = store.current
        val fresh = active.notes[note.syncId] ?: return
        if (fresh.purged == true || !access.parent(active, fresh)) return
        if (access.note(active, fresh.syncId)) overlay = Overlay.Editor(fresh, fresh.isTask)
        else if (fresh.isProtected) {
            val token = generation.get()
            overlay = Overlay.Unlock(fresh.credentials()) {
                val latest = store.current
                val version = latest.notes[fresh.syncId]
                if (generation.get() == token && version != null && version.purged != true &&
                    version.credentials() == fresh.credentials() && access.parent(latest, version)) {
                    unlockedNotes = mapOf(fresh.syncId to fresh.credentials())
                    overlay = Overlay.Editor(version, version.isTask)
                }
            }
        }
    }

    val book = library.notebooks[selectedBook]?.takeUnless(NotebookDto::deleted)
    val inBook = section == Section.BOOK || section == Section.DIARY
    val hasAccess = !inBook || book?.let(::unlocked) == true
    val noteParent = book?.syncId?.takeIf { inBook }
    val project = noteParent?.let(library::project)
    val objectMode = project?.mode?.enabled == true
    val assignedObjects = if (objectMode && hasAccess) remember(project) { project?.assignedObjectsByNote().orEmpty() }
    else emptyMap()
    val objects = if (objectMode && hasAccess) project?.objects.orEmpty().filterNot { it.deleted }.sortedBy { it.name.lowercase() }
    else emptyList()
    val objectItem = objects.firstOrNull { it.id == selectedObject }
    val objectId = objectItem?.id
    val objectIndex = objectMode && objectId == null && !allTasks
    val canAdd = hasAccess && section !in setOf(Section.TRASH, Section.FAVORITES, Section.COMPLETED) && !objectIndex
    val scoped = inBook && noteParent != null
    val payload = remember(library, noteParent, objectId, hasAccess, showBoard) {
        if (hasAccess && showBoard && noteParent != null) library.decodedBoard(noteParent, objectId) else null
    }
    val board = (payload as? BoardPayload.Editable)?.board
    val boardScroll = remember(noteParent, objectId) { LazyListState() }
    var scrollAfterColumnMove by remember(boardScroll) { mutableStateOf<BoardScrollAnchor?>(null) }
    scrollAfterColumnMove?.let { anchor ->
        val order = board?.visibleColumns()?.map(BoardColumn::id)
        if (order != anchor.oldOrder) SideEffect {
            // A reordered first column should not pull the viewport along with its stable key.
            if (order == anchor.savedOrder) boardScroll.requestScrollToItem(anchor.index, anchor.offset)
            scrollAfterColumnMove = null
        }
    }
    val listClock = if (section == Section.LATE || section == Section.RUNNING) clock else 0L
    val eligible = if (!hasAccess || objectIndex) emptyList() else remember(library.notes, library.notebooks, project,
        section, selectedBook, objectId, access, listClock, allTasks, showBoard, settings.archiveCompleted) {
        library.notes.values.asSequence().filter { it.purged != true }.filter { note ->
            val owner = library.notebooks[note.notebookSyncId]
            if (note.diary == true || owner?.isDiary == true) {
                if (section != Section.DIARY || owner?.syncId != selectedBook) return@filter false
            }
            if ((owner?.deleted == true) && owner.needsPassword()) return@filter false
            when (section) {
                Section.TRASH -> note.deleted
                Section.BOOK, Section.DIARY -> !note.deleted && note.notebookSyncId == selectedBook &&
                    (objectId == null || assignedObjects[note.syncId] == objectId) &&
                    (!allTasks || note.isTask)
                Section.ALL -> !note.deleted
                Section.TASKS -> !note.deleted && note.isTask
                Section.OPEN -> !note.deleted && note.isTask && !note.isCompleted
                Section.LATE -> !note.deleted && note.isTask && !note.isCompleted &&
                    note.taskDeadline?.at?.let { it < listClock } == true
                Section.RUNNING -> !note.deleted && note.isTask && !note.isCompleted && canRead(note) &&
                    (note.taskTimerStartedAt != null || (note.taskCountdownEndAt ?: 0) > listClock)
                Section.COMPLETED -> !note.deleted && note.isTask && note.isCompleted
                Section.CALENDAR -> !note.deleted && note.dayKey != null
                Section.FAVORITES -> !note.deleted && note.favorite
            }
        }.filter { note ->
            if (settings.archiveCompleted && !showBoard && section != Section.COMPLETED &&
                section != Section.TRASH && note.isTask && note.isCompleted) return@filter false
            val notebook = library.notebooks[note.notebookSyncId]
            note.notebookSyncId == null || (notebook != null && unlocked(notebook))
        }.sortedWith(compareByDescending<NoteDto> { it.pinned == true }.thenByDescending { it.updatedAt }).toList()
    }
    val query = search.trim()
    val searchMatches = if (query.isEmpty() || eligible.isEmpty()) eligible else {
        val result = remember(query, eligible, access, library.notebooks) { mutableStateOf<List<NoteDto>?>(null) }
        LaunchedEffect(result) {
            result.value = withContext(Dispatchers.Default) {
                val context = currentCoroutineContext()
                val ignoreCase = query.any { it != ' ' && it !in '0'..'9' }
                eligible.filter { note ->
                    context.ensureActive()
                    canRead(note) && (note.title.contains(query, ignoreCase) || note.content.contains(query, ignoreCase) ||
                        note.tagNames.any { it.contains(query, ignoreCase) })
                }
            }
        }
        result.value
    }
    val matching = searchMatches.orEmpty()

    fun move(note: NoteDto, column: String?, position: QueueTarget? = null) {
        val parent = noteParent ?: return
        if (!canRead(note)) return
        var token: MoveUndo? = null
        perform(after = { undo = token }, forBook = parent, forNote = note.syncId) {
            token = commands.move(parent, objectId, note.syncId, column, position)
        }
    }

    val newTaskOnly = allTasks || objectId != null || section in listOf(Section.TASKS, Section.OPEN, Section.LATE, Section.RUNNING)
    val sync: () -> Unit = { lockAll(); overlay = Overlay.Sync() }
    val toggleBoard: (Boolean) -> Unit = { open ->
        showBoard = open
        search = ""
        resetBoardActions()
    }
    fun closeDrawer() { scope.launch { drawer.close() } }
    fun backToObjects() {
        selectedObject = null
        allTasks = false
        toggleBoard(false)
    }

    val settingsPage = when (val screen = overlay) {
        Overlay.Settings, is Overlay.Backup, is Overlay.BackupComplete -> true
        is Overlay.Sync -> screen.fromSettings
        else -> false
    }
    val editor = overlay as? Overlay.Editor
    val editorPage = editor?.let { it.note?.let(::canRead) ?: hasAccess } == true
    val boardTaskEditor = editorPage && editor?.task == true && board != null
    fun newEntry(task: Boolean, column: String? = null, initialText: String = "") {
        overlay = Overlay.Editor(null, task, column, day.takeIf { section == Section.CALENDAR }, initialText)
    }
    val clipboard = LocalClipboardManager.current
    fun noteFromClipboard() {
        val text = runCatching { clipboard.getText()?.text }.getOrNull()
        when {
            text.isNullOrBlank() -> message = t("В буфере обмена нет текста.", "The clipboard has no text.")
            text.length > DESKTOP_EDITOR_BODY_LIMIT ->
                message = t("Текст из буфера слишком длинный.", "The clipboard text is too long.")
            else -> newEntry(task = false, initialText = text)
        }
    }
    if (!settingsPage && (!editorPage || boardTaskEditor)) ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = false,
        modifier = Modifier.fillMaxSize().then(if (boardTaskEditor) Modifier
            .focusProperties { canFocus = false }.clearAndSetSemantics {} else Modifier).onPreviewKeyEvent { key ->
            if (key.type != KeyEventType.KeyDown) false
            else if (key.key == Key.Escape && drawer.isOpen) {
                closeDrawer()
                true
            } else if (key.isCtrlPressed && key.key == Key.N && !drawer.isOpen &&
                canAdd && overlay == null && !writing) {
                newEntry(newTaskOnly)
                true
            } else false
        },
        drawerContent = {
            Sidebar(library, section, selectedBook,
                choose = { closeDrawer(); chooseSection(it) },
                open = { closeDrawer(); openBook(it) },
                addBook = { closeDrawer(); overlay = Overlay.Book },
                settings = { closeDrawer(); overlay = Overlay.Settings })
        }
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(objectItem?.name ?: book?.name ?: if (section == Section.ALL) t("Заметки", "Notes") else section.label(),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    },
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawer.open() } }) {
                            Icon(Icons.Default.Menu, t("Меню", "Menu"))
                        }
                    },
                    actions = {
                        IconButton(onClick = sync) { Icon(Icons.Default.Refresh, t("Синхронизация", "Sync")) }
                        if (scoped && book != null && book.isDiary != true && hasAccess && !objectMode) {
                            IconButton(onClick = { toggleBoard(!showBoard) }) {
                                Icon(Icons.Default.List, if (showBoard) t("Список", "List") else t("Доска", "Board"))
                            }
                        }
                        MenuButton(t("Действия", "Actions"), buildList {
                            if (book != null && hasAccess && book.isDiary != true && scoped) {
                                if (objectItem != null) {
                                    add(t("Переименовать объект", "Rename object") to {
                                        overlay = Overlay.ObjectName(book.syncId, objectItem)
                                    })
                                } else {
                                    add(t("Переименовать блокнот", "Rename notebook") to { overlay = Overlay.RenameBook(book) })
                                    add((if (book.needsPassword()) t("Сменить пароль", "Change password")
                                        else t("Установить пароль", "Set password")) to { overlay = Overlay.BookPassword(book) })
                                    add((if (objectMode) t("Выключить режим объектов", "Disable object mode")
                                        else t("Включить режим объектов", "Enable object mode")) to {
                                        perform(after = { backToObjects() }, forBook = book.syncId) {
                                            commands.setObjectMode(book.syncId, !objectMode)
                                        }
                                    })
                                }
                            }
                            if (canAdd && !newTaskOnly && !showBoard && overlay == null && !writing) {
                                add(t("Новая заметка из буфера", "New note from clipboard") to ::noteFromClipboard)
                            }
                            add(t("Заблокировать записи", "Lock protected items") to ::lockAll)
                            add(t("Настройки", "Settings") to { overlay = Overlay.Settings })
                        })
                    }
                )
            },
            floatingActionButton = {
                if (canAdd && !showBoard) {
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (!newTaskOnly) {
                            SmallFloatingActionButton(onClick = { newEntry(true) },
                                containerColor = MaterialTheme.colorScheme.secondaryContainer) {
                                Icon(Icons.Default.Check, t("Новая задача", "New task"))
                            }
                            FloatingActionButton(onClick = { newEntry(false) }) {
                                Icon(Icons.Default.Add, t("Новая заметка", "New note"))
                            }
                        } else {
                            FloatingActionButton(onClick = { newEntry(true) }) {
                                Icon(Icons.Default.Add, t("Новая задача", "New task"))
                            }
                        }
                    }
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 8.dp)) {
                if (scoped && hasAccess && (objectId != null || allTasks)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = ::backToObjects) { Text(t("Объекты", "Objects")) }
                        if (objectId != null) {
                            WorkspaceTab(t("Список", "List"), !showBoard) { toggleBoard(false) }
                            WorkspaceTab(t("Доска", "Board"), showBoard) { toggleBoard(true) }
                        }
                    }
                }
                if (message.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(message, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { message = "" }) { Text(t("Закрыть", "Dismiss")) }
                    }
                }
                if (inBook && !hasAccess) {
                    if (section == Section.DIARY && book == null) {
                        val diaries = library.notebooks.values.filter { !it.deleted && it.isDiary == true }
                        if (diaries.isEmpty()) Button(onClick = { overlay = Overlay.Diary }) {
                            Text(t("Создать дневник", "Create diary"))
                        }
                        diaries.forEach { Button(onClick = { openBook(it) }) { Text(t("Открыть дневник", "Open diary")) } }
                    } else if (book != null) Button(onClick = { openBook(book) }) { Text(t("Разблокировать", "Unlock")) }
                    else EmptyState(t("Выберите блокнот.", "Select a notebook."))
                } else if (objectIndex) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(t("Объекты", "Objects"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { overlay = Overlay.ObjectName(requireNotNull(noteParent)) }) {
                            Icon(Icons.Default.Add, null)
                            Text(t("Объект", "Object"), Modifier.padding(start = 4.dp))
                        }
                    }
                    TextButton(onClick = { allTasks = true; search = "" }) { Text(t("Все задачи блокнота", "All notebook tasks")) }
                    if (objects.size > 12) SearchField(search, { search = it }, t("Поиск объектов", "Find objects"))
                    val counts = remember(library, noteParent, unlockedNotes, unlockedBooks) {
                        library.notes.values.asSequence().filter { it.notebookSyncId == noteParent &&
                            it.isTask && !it.deleted && it.purged != true && canRead(it) }
                            .mapNotNull { assignedObjects[it.syncId] }.groupingBy { it }.eachCount()
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(objects.filter { it.name.contains(search.trim(), true) }, key = { it.id }) { entry ->
                            Surface(modifier = Modifier.fillMaxWidth().clickable {
                                selectedObject = entry.id; allTasks = false; search = ""; showBoard = true; resetBoardActions()
                            }, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                                Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Icon(Icons.Default.List, null, tint = MaterialTheme.colorScheme.primary)
                                    Text(entry.name, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(counts[entry.id]?.toString() ?: "0", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Icon(Icons.Default.KeyboardArrowRight, null)
                                }
                            }
                        }
                    }
                } else if (showBoard && noteParent != null) {
                    if (board == null) EmptyState(t("Для этой доски нужна более новая версия NoteLS.", "This board needs a newer NoteLS version."))
                    else {
                        val taskList = matching.filter { it.isTask && canRead(it) }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val token = undo?.takeIf { it.book == noteParent && it.objectId == objectId && access.note(library, it.note) }
                            if (token != null) TextButton(onClick = {
                                perform(after = { undo = null }, forBook = noteParent, forNote = token.note) { commands.undo(token) }
                            }) { Text(t("Отменить перенос", "Undo move")) }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { overlay = Overlay.ColumnEdit() }) {
                                Icon(Icons.Default.Add, null)
                                Text(t("Колонка", "Column"), Modifier.padding(start = 4.dp))
                            }
                            MenuButton(t("Действия с доской", "Board actions"), listOf(
                                t("Шаблоны", "Templates") to { overlay = Overlay.Templates },
                                t("Аналитика", "Analytics") to { overlay = Overlay.Analytics }
                            ))
                        }
                        Spacer(Modifier.height(8.dp))
                        BoardView(board, taskList, ::openNote, ::move,
                            onNew = { newEntry(true, it) },
                            onColumn = { overlay = Overlay.ColumnEdit(it) },
                            orderColumn = { column, destination ->
                                val oldOrder = board.visibleColumns().map(BoardColumn::id)
                                val index = boardScroll.firstVisibleItemIndex
                                val offset = boardScroll.firstVisibleItemScrollOffset
                                var savedOrder = oldOrder
                                perform(after = {
                                    if (savedOrder != oldOrder) {
                                        scrollAfterColumnMove = BoardScrollAnchor(oldOrder, savedOrder, index, offset)
                                    }
                                }, forBook = noteParent) {
                                    savedOrder = commands.orderColumn(noteParent, objectId, column, destination)
                                }
                            },
                            onDeleteColumn = { overlay = Overlay.ColumnDelete(noteParent, objectId, it) },
                            onDone = { note -> perform(forNote = note.syncId) { commands.toggleDone(note) } },
                            enabled = !writing && !minimized && overlay == null, animate = settings.animations,
                            geometry = boardGeometry ?: remember { BoardGeometry() }, active = !minimized,
                            horizontal = boardScroll,
                            showPriority = settings.showTaskPriorities,
                            extraActions = { note ->
                                buildList {
                                    add(t("Дублировать", "Duplicate") to {
                                        perform(forBook = noteParent, forNote = note.syncId) {
                                            commands.duplicateBoardCard(noteParent, objectId, note)
                                        }
                                    })
                                    if (objectMode) add(t("Переместить в объект…", "Move to object…") to {
                                        overlay = Overlay.Assign(note)
                                    })
                                    addAll(clockActions(note))
                                }
                            })
                    }
                } else {
                    val calendar = section == Section.CALENDAR
                    val notesGrid = rememberLazyGridState()
                    val counts = if (calendar) remember(matching, access) {
                        matching.asSequence().filter(::canRead).mapNotNull(NoteDto::dayKey).groupingBy { it }.eachCount()
                    } else emptyMap()
                    if (calendar) CalendarView(month, day, settings, counts,
                        selectMonth = { month = it; day = com.notessync.app.ui.calendar.CalendarMath.initialSelection(it, LocalDate.now()) },
                        selectDate = { day = it; month = YearMonth.from(it) })
                    SearchField(search, { search = it }, t("Поиск", "Search"), trailing = if (calendar) null else ({
                        NotesLayoutMenu(settings.layout, enabled = !writing) { layout ->
                            val revealFirstDay = layout == NotesLayout.BY_DAY && !notesGrid.canScrollBackward
                            perform(after = {
                                if (revealFirstDay) notesGrid.requestScrollToItem(0)
                            }) { store.edit { it.copy(preferences = it.settings.copy(layout = layout)) } }
                        }
                    }))
                    val visible = if (calendar) remember(matching, access, day) {
                        matching.filter { it.dayKey == day.toEpochDay() }
                            .sortedBy { if (canRead(it)) it.calendarTime?.minute ?: -1 else -1 }
                    } else matching
                    if (searchMatches == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else if (visible.isEmpty()) EmptyState(t("Здесь пока пусто.", "Nothing here yet."))
                    val layout = if (calendar) NotesLayout.LIST else settings.layout
                    val locale = UiStrings.locale
                    val zone = ZoneId.systemDefault()
                    val timestamps = remember(locale, zone) { DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", locale).withZone(zone) }
                    val times = remember(locale, zone) { DateTimeFormatter.ofPattern("HH:mm", locale).withZone(zone) }
                    val noteCard: @Composable (NoteDto, Modifier, Boolean) -> Unit = { note, placement, timeOnly ->
                        val readable = canRead(note)
                        val canAssign = readable && !note.deleted && note.isTask &&
                            note.notebookSyncId?.let { library.project(it).mode?.enabled } == true
                        NoteRow(note, readable, active = !minimized, showPriority = settings.showTaskPriorities, onOpen = { openNote(note) },
                            onDone = { perform(forNote = note.syncId) { commands.toggleDone(note) } },
                            actions = if (readable) ({
                            buildList {
                                if (canAssign) add(t("Объект…", "Assign object…") to { overlay = Overlay.Assign(note) })
                                if (note.deleted) {
                                    add(t("Восстановить", "Restore") to { perform(forNote = note.syncId) { commands.setDeleted(note, false) } })
                                    add(t("Удалить навсегда…", "Delete permanently…") to { overlay = Overlay.Purge(note) })
                                }
                                else {
                                    addAll(clockActions(note))
                                    add((if (note.isProtected) t("Сменить пароль…", "Change password…") else t("Установить пароль…", "Set password…")) to {
                                        overlay = Overlay.NotePassword(note)
                                    })
                                    if (note.isProtected) add(t("Снять пароль…", "Remove password…") to {
                                        overlay = Overlay.NotePassword(note, remove = true)
                                    })
                                    if (note.diary != true && library.notebooks[note.notebookSyncId]?.isDiary != true) {
                                        add(t("Переместить в блокнот…", "Move to notebook…") to { overlay = Overlay.MoveNotebook(note) })
                                    }
                                    add((if (note.pinned == true) t("Открепить", "Unpin") else t("Закрепить", "Pin")) to {
                                        perform(forNote = note.syncId) { commands.pin(note) }
                                    })
                                    add((if (note.favorite) t("Убрать из избранного", "Remove favorite") else t("В избранное", "Favorite")) to {
                                        perform(forNote = note.syncId) { commands.favorite(note) }
                                    })
                                    add(t("В корзину", "Move to trash") to { perform(forNote = note.syncId) { commands.setDeleted(note, true) } })
                                }
                            } }) else null, modifier = placement, showCalendarTime = calendar,
                            compact = layout == NotesLayout.COMPACT, timestampFormatter = if (timeOnly) times else timestamps,
                            loadPhoto = { meta ->
                                val latest = store.current
                                check(access.note(latest, note.syncId))
                                DesktopSyncSource(store).verifiedAttachment(latest.notes.getValue(note.syncId), meta)
                            })
                    }
                    val contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = if (canAdd) 88.dp else 12.dp)
                    val cells = if (layout == NotesLayout.GRID) GridCells.Adaptive(300.dp) else GridCells.Fixed(1)
                    val spacing = if (layout == NotesLayout.COMPACT) 4.dp else 12.dp
                    val card: @Composable (NoteDto, Modifier) -> Unit = { note, placement ->
                        noteCard(note, placement, layout == NotesLayout.BY_DAY && note.pinned != true)
                    }
                    LazyVerticalGrid(cells, state = notesGrid, contentPadding = contentPadding,
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(spacing)) {
                        fun rows(notes: List<NoteDto>) {
                            gridItems(notes, key = { "note-${it.syncId}" }, contentType = NoteDto::isTask) {
                                val placement = if (settings.animations) Modifier.animateItem(
                                    fadeInSpec = tween(160), placementSpec = tween(180), fadeOutSpec = null) else Modifier
                                card(it, placement)
                            }
                        }
                        if (layout == NotesLayout.BY_DAY) {
                            val (readable, locked) = visible.partition(::canRead)
                            rows(locked)
                            val (pinned, unpinned) = readable.partition { it.pinned == true }
                            if (pinned.isNotEmpty()) {
                                item("day-pinned", span = { GridItemSpan(maxLineSpan) }) {
                                    NoteDayHeading(t("Закреплённые", "Pinned"))
                                }
                                rows(pinned)
                            }
                            val today = LocalDate.now(zone)
                            val days = unpinned.groupBy { Instant.ofEpochMilli(it.updatedAt).atZone(zone).toLocalDate() }
                                .toSortedMap(reverseOrder())
                            days.forEach { (date, notes) ->
                                item("day-$date", span = { GridItemSpan(maxLineSpan) }) {
                                    NoteDayHeading(noteDayLabel(date, today))
                                }
                                rows(notes)
                            }
                        } else rows(visible)
                    }
                }
            }
        }
    }

    fun dismiss() { overlay = null }
    if (settingsPage) SettingsScreen(settings, writing, ::dismiss, openSync = {
        lockAll()
        overlay = Overlay.Sync(fromSettings = true)
    }, backup = { restore ->
        chooseBackup(restore, store.directory)?.let { overlay = Overlay.Backup(it, restore) }
    }, probe = settingsGeometry, dataDirectory = store.directory, automaticBackupFailed = automaticBackupFailed) { change ->
        perform { store.edit { it.copy(preferences = change(it.settings)) } }
    }
    when (val dialog = overlay) {
        Overlay.Book -> NameDialog(t("Новый блокнот", "New notebook"), "", ::dismiss) { name ->
            var id: String? = null
            perform(after = { store.current.notebooks[id]?.let(::openBook) }) { id = commands.createNotebook(name) }
        }
        Overlay.Diary -> PasswordDialog(writing, ::dismiss, t("Пароль дневника", "Diary password")) { password ->
            var id: String? = null
            perform(after = {
                val diary = store.current.notebooks[id]
                if (diary != null) {
                    chooseSection(Section.DIARY)
                    selectedBook = diary.syncId
                    unlockedBooks = mapOf(diary.syncId to diary.credentials())
                }
            }) { id = commands.createDiary(PasswordProtector.create(password)) }
        }
        is Overlay.ObjectName -> if (hasAccess && noteParent == dialog.book) {
            NameDialog(if (dialog.item == null) t("Новый объект", "New object") else t("Название объекта", "Object name"),
                dialog.item?.name.orEmpty(), ::dismiss) { name ->
                var id: String? = null
                perform(after = {
                    dismiss()
                    id?.let { selectedObject = it; allTasks = false; showBoard = true; search = ""; resetBoardActions() }
                }, forBook = dialog.book) {
                    if (dialog.item == null) id = commands.createObject(dialog.book, name)
                    else commands.renameObject(dialog.book, dialog.item, name)
                }
            }
        }
        is Overlay.RenameBook -> if (hasAccess && book == dialog.book) {
            NameDialog(t("Название блокнота", "Notebook name"), dialog.book.name, ::dismiss) { name ->
                perform(after = ::dismiss, forBook = dialog.book.syncId) { commands.renameNotebook(dialog.book, name) }
            }
        }
        is Overlay.BookPassword -> if (hasAccess && book == dialog.book) {
            PasswordDialog(writing, ::dismiss) { password ->
                perform(after = ::lockAll, forBook = dialog.book.syncId) {
                    commands.setNotebookPassword(dialog.book, PasswordProtector.create(password))
                }
            }
        }
        is Overlay.NotePassword -> if (canRead(dialog.note) && library.notes[dialog.note.syncId] == dialog.note) {
            val label = if (dialog.note.isTask) t("Пароль задачи", "Task password") else t("Пароль заметки", "Note password")
            fun updatePassword(password: String?) {
                perform(after = ::lockAll, forNote = dialog.note.syncId) {
                    commands.notePassword(dialog.note, password?.let(PasswordProtector::create))
                }
            }
            if (dialog.remove) {
                Form(t("Снять пароль?", "Remove password?"), ::dismiss,
                    confirm = { updatePassword(null) }, enabled = !writing, confirmLabel = t("Снять пароль", "Remove password")) {
                    Text(t("Изменение передастся при следующем обмене.", "The change syncs during the next exchange."))
                }
            } else PasswordDialog(writing, ::dismiss, label, ::updatePassword)
        }
        is Overlay.Countdown -> if (canRead(dialog.note) && library.notes[dialog.note.syncId] == dialog.note) {
            CountdownDialog(writing, ::dismiss) { duration ->
                perform(after = ::dismiss, forNote = dialog.note.syncId) {
                    commands.updateClock(dialog.note, ClockCommand.START_COUNTDOWN, duration)
                }
            }
        }
        is Overlay.Unlock -> UnlockDialog({ dialog.credentials.verifies(it) }, ::dismiss) {
            dismiss()
            dialog.onSuccess()
        }
        is Overlay.Editor -> if ((dialog.note == null && hasAccess) || (dialog.note != null && canRead(dialog.note))) {
            val current = dialog.note?.let { library.notes[it.syncId] }
            val changed = current != dialog.note
            val editorMessages = remember { SnackbarHostState() }
            val editorScope = rememberCoroutineScope()
            EditorScreen(dialog.note, dialog.task, writing, settings, ::dismiss, calendarDay = dialog.day,
                messages = editorMessages, initialText = dialog.initialText,
                allowCalendarScheduling = dialog.note?.diary != true &&
                    library.notebooks[dialog.note?.notebookSyncId ?: noteParent]?.isDiary != true,
                reload = if (changed && current != null) { { overlay = Overlay.Editor(current, current.isTask) } } else null,
                onSave = { title, content, deadline, dayKey, fields, calendarCopies, keepOpen ->
                    var saved: String? = null
                    var attachmentTooLarge = false
                    perform(after = {
                        if (keepOpen) {
                            saved?.let { store.current.notes[it]?.let(::openNote) }
                            val count = calendarCopies.size
                            if (count > 0) editorScope.launch {
                                editorMessages.currentSnackbarData?.dismiss()
                                val status = if (count == 1) t("Копия создана", "Copy created")
                                    else t("Создано копий: $count", "Copies created: $count")
                                editorMessages.showSnackbar(status)
                            }
                        } else dismiss()
                    }, forBook = noteParent, forNote = dialog.note?.syncId, onFailure = {
                        editorScope.launch {
                            editorMessages.showSnackbar(if (attachmentTooLarge)
                                t("Размер файла должен быть меньше 100 МБ.", "Files must be smaller than 100 MB.")
                            else t("Не удалось сохранить запись.", "The item could not be saved."))
                        }
                    }) {
                        try {
                            saved = commands.saveNote(dialog.note, noteParent, objectId, dialog.task, title, content, deadline, dialog.column,
                                dayKey = dayKey, fields = fields, calendarCopies = calendarCopies)
                        } catch (failure: AttachmentTooLargeException) {
                            attachmentTooLarge = true
                            throw failure
                        }
                    }
                }, export = { meta ->
                val picker = JFileChooser()
                val name = safeDesktopAttachmentName(meta.displayName) ?: "NoteLS-${meta.syncId.take(8)}" + attachmentSuffix(meta.mimeType)
                picker.selectedFile = java.io.File(name)
                if (picker.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                    val destination = picker.selectedFile.toPath()
                    if (!java.nio.file.Files.exists(destination) || javax.swing.JOptionPane.showConfirmDialog(null,
                            t("Заменить существующий файл?", "Replace the existing file?"),
                            "NoteLS", javax.swing.JOptionPane.YES_NO_OPTION) == javax.swing.JOptionPane.YES_OPTION) {
                        perform(forNote = dialog.note?.syncId, onFailure = {
                            editorScope.launch { editorMessages.showSnackbar(t("Не удалось сохранить копию файла.", "The file copy could not be saved.")) }
                        }) {
                            DesktopSyncSource(store).exportAttachment(requireNotNull(dialog.note), meta, destination)
                        }
                    }
                }
            }, selectAttachments = {
                val picker = JFileChooser()
                picker.isMultiSelectionEnabled = true
                picker.dialogTitle = t("Прикрепить файл", "Attach file")
                if (picker.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) picker.selectedFiles.map { it.toPath() }
                else emptyList()
            }, dataDirectory = store.directory, openMedia = { meta ->
                synchronized(store) {
                    val note = requireNotNull(dialog.note)
                    check(access.note(store.current, note.syncId))
                    DesktopSyncSource(store).verifiedAttachment(note, meta)
                }
            }, boardProbe = boardGeometry, boardTask = boardTaskEditor)
        }
        is Overlay.Assign -> if (canRead(dialog.note)) {
            val entries = library.project(requireNotNull(dialog.note.notebookSyncId)).objects.filterNot { it.deleted }
            ObjectChooser(entries, ::dismiss) { id ->
                perform(after = ::dismiss, forNote = dialog.note.syncId) { commands.assign(dialog.note, id) }
            }
        }
        is Overlay.MoveNotebook -> if (canRead(dialog.note)) {
            Form(t("Переместить в блокнот", "Move to notebook"), ::dismiss) {
                val books = library.notebooks.values.filter { !it.deleted && it.isDiary != true && unlocked(it) }.sortedBy { it.name.lowercase() }
                (listOf(null to t("Без блокнота", "No notebook")) + books.map { it.syncId to it.name }).forEach { (target, name) ->
                    TextButton(onClick = {
                        perform(after = ::dismiss, forBook = target, forNote = dialog.note.syncId) {
                            commands.moveToNotebook(dialog.note, target)
                        }
                    },
                        enabled = target != dialog.note.notebookSyncId) { Text(name) }
                }
            }
        }
        is Overlay.Purge -> if (canRead(dialog.note)) {
            Form(t("Удалить запись?", "Delete item?"), ::dismiss,
                confirm = { perform(after = ::dismiss, forNote = dialog.note.syncId) { commands.purge(dialog.note) } },
                enabled = !writing, confirmLabel = t("Удалить навсегда", "Delete permanently")) {
                Text(t("Запись и её вложения будут удалены. Удаление передастся при следующем обмене.",
                    "The item and its attachments will be deleted. Deletion syncs during the next exchange."))
            }
        }
        is Overlay.ColumnEdit -> if (board != null && noteParent != null && hasAccess) {
            ColumnDialog(dialog.item, ::dismiss) { name, role -> perform(after = ::dismiss, forBook = noteParent) {
                if (dialog.item == null) commands.addColumn(noteParent, objectId, name, role)
                else commands.editColumn(noteParent, objectId, dialog.item, name, role)
            } }
        }
        is Overlay.ColumnDelete -> if (board != null && noteParent == dialog.book && objectId == dialog.objectId && hasAccess) {
            var destinationId by remember(dialog) { mutableStateOf<String?>(null) }
            val destinations = listOf(null to unplaced()) + board.visibleColumns()
                .filterNot { it.id == dialog.column.id }.map { it.id to it.name }
            val selected = destinations.firstOrNull { it.first == destinationId }
            Form(t("Удалить колонку?", "Delete column?"), dismiss = { if (!writing) dismiss() },
                confirm = {
                    val target = destinationId
                    perform(after = { undo = null; dismiss() }, forBook = dialog.book) {
                        commands.deleteColumn(dialog.book, dialog.objectId, dialog.column, target)
                    }
                },
                enabled = !writing && selected != null && board.columns[dialog.column.id] == dialog.column,
                confirmLabel = t("Удалить колонку", "Delete column")) {
                Text(dialog.column.name, style = MaterialTheme.typography.titleSmall)
                if (destinations.size > 1 || selected == null) {
                    Text(t("Куда перенести задачи", "Move tasks to"))
                    Choice(selected?.second ?: t("Выберите колонку", "Choose a column"), destinations, enabled = !writing) {
                        destinationId = it
                    }
                } else {
                    Text(t("Задачи останутся в разделе «Без колонки».", "Tasks will be kept in the Unplaced section."))
                }
            }
        }
        Overlay.Templates -> if (board != null && noteParent != null && hasAccess) {
            TemplatesDialog(board, library.availableTemplates(), writing, ::dismiss,
                save = { previous, name, columns, saved ->
                    perform(after = saved, forBook = noteParent) { commands.saveTemplate(previous, name, columns) }
                },
                apply = { template, plan, destinations ->
                    perform(after = ::dismiss, forBook = noteParent) { commands.applyTemplate(noteParent, objectId, template, plan, destinations) }
                })
        }
        Overlay.Analytics -> if (board != null && noteParent != null && hasAccess) {
            val analysisCards = if (search.isBlank()) matching.filter { it.isTask && canRead(it) } else {
                library.notes.values.filter { note ->
                    note.isTask && !note.deleted && note.notebookSyncId == noteParent &&
                        (objectId == null || assignedObjects[note.syncId] == objectId) && canRead(note)
                }
            }
            AnalyticsDialog(board, analysisCards, settings = settings,
                facts = library.factsFor(noteParent, objectId, board),
                busy = writing, dismiss = ::dismiss,
                save = { note, column, prior, date, recipient, comment, saved ->
                    perform(after = saved, forBook = noteParent, forNote = note) {
                        commands.saveFact(noteParent, objectId, note, column, prior, date, recipient, comment)
                    }
                })
        }
        is Overlay.Sync -> SyncDialog(store, automatic, settings.autoSync, setAutoEnabled = { enabled ->
            perform { store.edit { it.copy(preferences = it.settings.copy(autoSync = enabled)) } }
        }) { if (dialog.fromSettings) overlay = Overlay.Settings else dismiss() }
        Overlay.Settings -> Unit
        is Overlay.Backup -> BackupDialog(dialog.path, dialog.restore, writing, dialog.error,
            dismiss = { overlay = Overlay.Settings }) { password, automaticBackups ->
            val archiveSaved = AtomicBoolean()
            perform(after = {
                if (dialog.restore) chooseSection(Section.ALL)
                overlay = Overlay.BackupComplete(dialog.restore)
            }, onFailure = {
                overlay = if (automaticBackups && archiveSaved.get()) {
                    Overlay.BackupComplete(restored = false, autoConfigurationFailed = true)
                } else {
                    dialog.copy(error = true)
                }
            }, exclusiveSync = true) {
                val chars = password.toCharArray()
                try {
                    val manager = DesktopBackup(store)
                    if (dialog.restore) manager.restore(dialog.path, chars)
                    else manager.save(dialog.path, chars, useForAutomatic = automaticBackups) { archiveSaved.set(true) }
                } finally {
                    chars.fill('\u0000')
                }
            }
        }
        is Overlay.BackupComplete -> {
            val label = if (dialog.restored) t("Копия восстановлена", "Backup restored") else t("Копия сохранена", "Backup saved")
            Form(label, { overlay = Overlay.Settings }) {
                if (dialog.restored) Text(t("Автообмен выключен.", "Automatic sync is off."))
                if (dialog.autoConfigurationFailed) Text(t("Ошибка настройки автоматических копий.",
                    "An error occurred while updating automatic backup settings."))
            }
        }
        null -> Unit
    }
}

@Composable
private fun WorkspaceTab(label: String, selected: Boolean, activate: () -> Unit) {
    if (selected) FilledTonalButton(onClick = activate, shape = MaterialTheme.shapes.small) { Text(label) }
    else OutlinedButton(onClick = activate, shape = MaterialTheme.shapes.small) { Text(label) }
}

private fun chooseBackup(restore: Boolean, library: Path): Path? {
    val picker = JFileChooser()
    picker.fileFilter = javax.swing.filechooser.FileNameExtensionFilter(t("Копия NoteLS", "NoteLS backup"),
        DesktopBackup.SUFFIX.removePrefix("."))
    picker.isAcceptAllFileFilterUsed = false
    if (restore) {
        val automatic = library.resolve(DesktopBackup.AUTOMATIC_DIR)
        if (Files.isDirectory(automatic)) picker.currentDirectory = automatic.toFile()
        return if (picker.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) picker.selectedFile.toPath() else null
    }
    picker.selectedFile = java.io.File("NoteLS-${LocalDate.now()}${DesktopBackup.SUFFIX}")
    if (picker.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return null
    val selected = picker.selectedFile.toPath()
    val target = if (selected.fileName.toString().endsWith(DesktopBackup.SUFFIX, ignoreCase = true)) selected
        else selected.resolveSibling(selected.fileName.toString() + DesktopBackup.SUFFIX)
    if (Files.exists(target) && javax.swing.JOptionPane.showConfirmDialog(null,
            t("Заменить существующий файл?", "Replace the existing file?"),
            "NoteLS", javax.swing.JOptionPane.YES_NO_OPTION) != javax.swing.JOptionPane.YES_OPTION) return null
    return target
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sidebar(library: Library, section: Section, selectedBook: String?, choose: (Section) -> Unit,
    open: (NotebookDto) -> Unit, addBook: () -> Unit, settings: () -> Unit) {
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    ModalDrawerSheet(Modifier.width(360.dp),
        drawerContainerColor = desktopOverlayColor(MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(t("Заметки", "Notes"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            MenuButton(t("Разделы", "Sections"), listOf(
                Section.FAVORITES.label() to { choose(Section.FAVORITES) },
                Section.RUNNING.label() to { choose(Section.RUNNING) },
                Section.COMPLETED.label() to { choose(Section.COMPLETED) },
                Section.DIARY.label() to { choose(Section.DIARY) },
                Section.TRASH.label() to { choose(Section.TRASH) },
                t("Настройки", "Settings") to settings
            ))
        }
        val sections = listOf(Section.ALL to Icons.Default.Edit, Section.TASKS to Icons.Default.Check,
            Section.OPEN to Icons.Default.List, Section.LATE to Icons.Default.Warning, Section.CALENDAR to Icons.Default.DateRange)
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(sections) { (item, icon) ->
                NavigationDrawerItem(label = { Text(item.label()) }, icon = { Icon(icon, null) },
                    selected = item == section, onClick = { choose(item) },
                    modifier = Modifier.padding(horizontal = 12.dp).height(48.dp))
            }
            item {
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(t("Блокноты", "Notebooks"), Modifier.weight(1f), color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.titleSmall)
                    IconButton(onClick = { searchOpen = !searchOpen; if (!searchOpen) query = "" }) {
                        Icon(if (searchOpen) Icons.Default.Close else Icons.Default.Search, t("Поиск блокнотов", "Find notebooks"))
                    }
                    IconButton(onClick = addBook) { Icon(Icons.Default.Add, t("Новый блокнот", "New notebook")) }
                }
                if (searchOpen) SearchField(query, { query = it }, t("Поиск блокнотов", "Find notebooks"))
            }
            items(library.notebooks.values.filter { !it.deleted && it.isDiary != true && it.name.contains(query.trim(), true) }
                .sortedBy { it.name.lowercase() }, key = NotebookDto::syncId) { book ->
                NavigationDrawerItem(label = { Text(book.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    icon = { Icon(if (book.needsPassword()) Icons.Default.Lock else Icons.Default.List, null) },
                    selected = selectedBook == book.syncId && section == Section.BOOK, onClick = { open(book) },
                    modifier = Modifier.padding(horizontal = 12.dp).height(48.dp))
            }
        }
    }
}

@Composable
internal fun MenuButton(label: String, entries: List<Pair<String, () -> Unit>>) {
    MenuButton(label) { entries }
}

@Composable
internal fun MenuButton(label: String, entries: () -> List<Pair<String, () -> Unit>>) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) { Icon(Icons.Default.MoreVert, label) }
        DesktopDropdownMenu(expanded, { expanded = false }) {
            entries().forEach { (text, click) ->
                DropdownMenuItem(text = { Text(text) }, onClick = { expanded = false; click() })
            }
        }
    }
}

@Composable
internal fun SearchField(value: String, change: (String) -> Unit, label: String, trailing: (@Composable () -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    TextField(value, change, Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 12.dp),
        placeholder = { Text(label) }, leadingIcon = { Icon(Icons.Default.Search, label, tint = colors.primary) },
        trailingIcon = if (value.isEmpty() && trailing == null) null else ({
            Row(verticalAlignment = Alignment.CenterVertically) {
                trailing?.invoke()
                if (value.isNotEmpty()) IconButton(onClick = { change("") }) {
                    Icon(Icons.Default.Close, t("Очистить", "Clear"))
                }
            }
        }),
        shape = CircleShape, singleLine = true, colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.surfaceContainerHigh, unfocusedContainerColor = colors.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
        ))
}

@Composable
private fun NotesLayoutMenu(layout: NotesLayout, enabled: Boolean, select: (NotesLayout) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled) {
            Icon(Icons.Default.List, t("Вид заметок", "Notes layout"))
        }
        DesktopDropdownMenu(expanded, { expanded = false }) {
            NotesLayout.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.label()) },
                    trailingIcon = if (option == layout) ({ Icon(Icons.Default.Check, t("Выбрано", "Selected")) }) else null,
                    onClick = {
                        expanded = false
                        if (option != layout) select(option)
                    }
                )
            }
        }
    }
}

private fun noteDayLabel(day: LocalDate, today: LocalDate): String {
    val pattern = if (day.year == today.year) "d MMMM" else "d MMMM uuuu"
    val date = day.format(DateTimeFormatter.ofPattern(pattern, UiStrings.locale))
    return when (day) {
        today -> "${t("Сегодня", "Today")} · $date"
        today.minusDays(1) -> "${t("Вчера", "Yesterday")} · $date"
        else -> date
    }
}

@Composable
private fun NoteDayHeading(title: String) {
    Text(title, Modifier.padding(start = 4.dp, top = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
internal fun EmptyState(message: String) {
    Text(message, Modifier.padding(vertical = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun attachmentSuffix(mime: String) = when (mime) {
    "image/png" -> ".png"
    "image/jpeg" -> ".jpg"
    "image/webp" -> ".webp"
    "image/gif" -> ".gif"
    "image/bmp" -> ".bmp"
    "image/heic" -> ".heic"
    "image/heif" -> ".heif"
    "audio/mp4" -> ".m4a"
    "audio/wav", "audio/x-wav", "audio/wave" -> ".wav"
    "audio/mpeg" -> ".mp3"
    "audio/aac" -> ".aac"
    "audio/ogg" -> ".ogg"
    "audio/flac" -> ".flac"
    "audio/amr" -> ".amr"
    "application/pdf" -> ".pdf"
    else -> ".bin"
}
