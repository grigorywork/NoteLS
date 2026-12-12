package com.notessync.app.ui.notes

import com.notessync.app.notes.drawing.*

import com.notessync.app.data.local.model.nextChangeTimestamp

import com.notessync.app.i18n.uiText
import com.notessync.app.audio.*
import com.notessync.app.notes.actions.NoteActions
import com.notessync.app.notes.NotebookTarget
import kotlinx.coroutines.flow.combine
import com.notessync.app.notes.text.*
import com.notessync.app.notes.tables.*
import com.notessync.app.notes.photos.PhotoDisplaySize
import androidx.room.withTransaction
import com.notessync.app.notes.history.*
import com.notessync.app.settings.SettingsRepository
import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.notessync.app.data.backup.BackupManager
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.notes.SharedNoteDraft
import com.notessync.app.ui.notes.md.MarkdownEdit
import com.notessync.app.ui.tasks.DEFAULT_TASK_COLOR
import com.notessync.app.ui.tasks.TaskTimer
import com.notessync.app.ui.tasks.taskColorOptionOrNull
import com.notessync.app.ui.tasks.toOrdinaryNote
import com.notessync.appearance.NoteBackgroundPreset
import com.notessync.app.widget.CalendarWidgetProvider
import com.notessync.app.reminders.ReminderScheduler
import com.notessync.app.security.PasswordProtector
import com.notessync.app.security.PasswordRecord
import com.notessync.app.security.ProtectionSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import com.notessync.app.ui.tasks.withTaskMetadata
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class NoteEditorViewModel @JvmOverloads constructor(
    application: Application,
    private val savedState: SavedStateHandle,
    audioDependencies: EditorAudioDependencies? = null
) : AndroidViewModel(application) {

    private val app = application
    private val automaticPause = com.notessync.app.sync.auto.AutomaticSyncRuntime.existing(app)?.pauseManual()
    private val db = AppDatabase.get(application)
    private val noteDao = db.noteDao()
    private val tagDao = db.tagDao()
    private val attachmentDao = db.attachmentDao()
    /** id заметки; -1 — новая, создаётся при первом сохранении. */
    var currentNoteId: Long = savedState.get<Long>("noteId") ?: -1L
        private set
    private val expectedNoteSyncId = savedState.get<String>("expectedNoteSyncId").orEmpty()
    private val widgetNoteSyncId = savedState.get<String>("widgetNoteSyncId").orEmpty()
    private val navigationNotebook = savedState.get<Long>("notebookId")?.takeIf { it > 0 }?.let {
        NotebookTarget(it, savedState.get<String>("notebookSyncId").orEmpty())
    }

    private var createdHere: Boolean = savedState["createdHere"] ?: false
    private var deleted = false
    var isReady by mutableStateOf(false)
        private set
    private val loaded get() = isReady
    var isClosing by mutableStateOf(false)
        private set
    private var lastSavedNote: NoteEntity? = null
    private var committedDates by mutableStateOf<com.notessync.app.data.local.model.EditorDatesSnapshot?>(null)
    internal val editorDates get() = committedDates?.takeIf {
        isReady && !accessDenied && !deleted && it.allowed(currentNoteId, syncId, ProtectionSession.state.value)
    }
    private var lastSavedSubtasks: List<com.notessync.app.notes.subtasks.Subtask> = emptyList()
    private var lastSavedDrawing = DrawingState()
    private var lastSavedDrawingRaw = ""
    val drawing get() = document.drawing
    val hasDrawing get() = drawing.present
    val editorIdentity get() = syncId
    private var drawingDraftParent by mutableStateOf<NotebookEntity?>(null)
    internal fun editorReadable(session: com.notessync.app.security.ProtectionState): Boolean =
        !isClosing && editorAccessible(session)
    // Closing disables edits; it does not revoke visibility of the accepted closing UI.
    internal fun editorVisible(session: com.notessync.app.security.ProtectionState): Boolean = editorAccessible(session)
    private fun editorAccessible(session: com.notessync.app.security.ProtectionState): Boolean =
        loaded && !accessDenied && !deleted && if (exists)
            committedDates?.let { it.allowed(currentNoteId, syncId, session) &&
                (widgetNoteSyncId.isEmpty() || it.isPublicNote(widgetNoteSyncId)) } == true
        else notebookId == null || notebookTarget?.allows(drawingDraftParent, session) == true
    val subtasks get() = document.subtasks
    val hasSubtasks get() = subtasks.isNotEmpty()

    private val document = EditorDocument(SettingsRepository.get(application).state.value.editorHistory,
        canEdit = { editorReadable(ProtectionSession.state.value) }, report = { message = it })
    var formatting: TextFormatting
        get() = document.formatting
        private set(value) { document.formatting = value }
    var tables: NoteTables?
        get() = document.tables
        private set(value) { document.tables = value }
    var titleField: TextFieldValue
        get() = document.titleField
        private set(value) { document.titleField = value }
    var contentField: TextFieldValue
        get() = document.contentField
        private set(value) { document.contentField = value }
    var historyEnabled: Boolean
        get() = document.historyEnabled
        private set(value) { document.historyEnabled = value }
    private var unsupportedTables: String
        get() = document.unsupportedTables
        set(value) { document.unsupportedTables = value }
    val title: String get() = document.title
    val hasTables: Boolean get() = document.hasTables
    val canUndo: Boolean get() = document.canUndo
    val canRedo: Boolean get() = document.canRedo
    val editorField: EditorField get() = document.editorField
    val historyRestoreVersion: Long get() = document.historyRestoreVersion
    var taskPriority by androidx.compose.runtime.mutableIntStateOf(0)
        private set
    private val saveMutex = Mutex()
    private val media = EditorMedia(app, db, savedState, viewModelScope, saveMutex,
        parent = object : EditorMediaParent {
            override val currentNoteId get() = this@NoteEditorViewModel.currentNoteId
            override val syncId get() = this@NoteEditorViewModel.syncId
            override val loaded get() = this@NoteEditorViewModel.loaded
            override val isReady get() = this@NoteEditorViewModel.isReady
            override val accessDenied get() = this@NoteEditorViewModel.accessDenied
            override val deleted get() = this@NoteEditorViewModel.deleted
            override val isClosing get() = this@NoteEditorViewModel.isClosing
            override val exists get() = this@NoteEditorViewModel.exists
            override suspend fun accessibleParent() = noteDao.getTransformAccess(currentNoteId)?.takeIf {
                it.syncId == syncId && it.allowed(ProtectionSession.state.value)
            }
            override fun metadataChanged(beforeVersion: Long, version: Long) = adoptMetadataVersion(beforeVersion, version)
            override suspend fun persistParent() { persistNow(force = true) }
            override suspend fun saveParent() { saveNow(force = true) }
            override fun report(message: EditorMessage) { this@NoteEditorViewModel.message = message }
        }, audioDependencies)
    val isPhotoBusy: Boolean get() = media.isPhotoBusy
    val isFileImportBusy: Boolean get() = media.isFileImportBusy
    val audioPlayback: AudioPlayback get() = media.audioPlayback
    val audioCapture: AudioCapture get() = media.audioCapture
    private val timing = EditorTaskTiming(app, viewModelScope, task = { isTask }, completed = { isCompleted },
        removed = { deleted || accessDenied }, parentId = { currentNoteId },
        persist = { saveNow(force = true) }, report = { message = it }, parentSyncId = { syncId },
        acceptsNew = { editorReadable(ProtectionSession.state.value) })
    var taskElapsedMillis: Long
        get() = timing.taskElapsedMillis
        set(value) { timing.taskElapsedMillis = value }
    var taskTimerStartedAt: Long?
        get() = timing.taskTimerStartedAt
        set(value) { timing.taskTimerStartedAt = value }
    var taskCountdownMillis: Long
        get() = timing.taskCountdownMillis
        set(value) { timing.taskCountdownMillis = value }
    var taskCountdownEndAt: Long?
        get() = timing.taskCountdownEndAt
        set(value) { timing.taskCountdownEndAt = value }
    var reminderAt: Long?
        get() = timing.reminderAt
        set(value) { timing.reminderAt = value }
    var isFavorite by mutableStateOf(false)
    var isTask by mutableStateOf(savedState.get<Boolean>("isTask") ?: false)
    var isCompleted by mutableStateOf(false)
    var noteColor by mutableStateOf("")
        private set
    var taskColor by mutableStateOf(DEFAULT_TASK_COLOR)
    var taskCompletedAt by mutableStateOf<Long?>(null)
    var isProtected by mutableStateOf(false)
    var taskDueAt by mutableStateOf<Long?>(null)
        private set
    var message by mutableStateOf<EditorMessage?>(null)
        private set
    var previewMode by mutableStateOf(false)
    var accessDenied by mutableStateOf(false)
        private set
    var notebookName by mutableStateOf<String?>(null)
    var noteTags by mutableStateOf<List<String>>(emptyList())

    var isDiaryEntry by mutableStateOf(false)
        private set
    private val accessLoaded = MutableStateFlow(false)
    private var notebookId by mutableStateOf<Long?>(null)
    private var notebookTarget by mutableStateOf<NotebookTarget?>(null)
    private val draftParentTarget = MutableStateFlow<NotebookTarget?>(null)
    private fun updateNotebookTarget(book: NotebookEntity?) {
        notebookTarget = book?.let { NotebookTarget(it.id, it.syncId) }
        draftParentTarget.value = notebookTarget.takeUnless { exists }
    }
    private var notebookChoiceDirty = false
    private var notebookChoiceVersion = 0L
    // Новая запись из календаря сразу закрепляется за выбранным днём.
    private var dayKey by mutableStateOf(
        savedState.get<Long>("editorCalendarDay") ?: savedState.get<Long>("dayKey")?.takeIf { it != -1L }
    )
    internal val canScheduleCalendar: Boolean get() =
        !isDiaryEntry && editorReadable(ProtectionSession.state.value)
    internal val canCopyToCalendar: Boolean get() = canScheduleCalendar &&
        (exists || title.isNotBlank() || contentField.text.isNotBlank() || hasTables || hasSubtasks || hasDrawing)
    internal val calendarDay: Long? get() = if (!canScheduleCalendar) null else if (exists) editorDates?.dayKey else dayKey
    internal val calendarMinute: Int? get() = editorDates?.calendarMinute.takeIf { canScheduleCalendar }
    private var passwordHash: String? = null
    private var passwordSalt: String? = null
    private var createdAt: Long = 0L
    private var syncId: String = UUID.randomUUID().toString()

    private val _noteIdFlow = MutableStateFlow(currentNoteId)
    val attachments: StateFlow<List<AttachmentEntity>> = _noteIdFlow
        .flatMapLatest { id -> if (id <= 0) flowOf(emptyList()) else attachmentDao.observeByNoteId(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val notebooks: StateFlow<List<NotebookEntity>> = db.notebookDao().observeAll().map { books -> books.filterNot { it.isDiary } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val noteIdentity get() = com.notessync.app.data.local.model.NoteIdentity(currentNoteId, syncId)
    val exists: Boolean
        get() = currentNoteId != -1L

    init {
        viewModelScope.launch {
            try {
                combine(_noteIdFlow, draftParentTarget) { id, target -> target.takeIf { id <= 0 } }.flatMapLatest { target ->
                    if (target == null) flowOf<Pair<NotebookTarget?, NotebookEntity?>>(null to null)
                    else db.notebookDao().observeById(target.id).map { target to it }
                }.collect { (target, book) ->
                    if (!exists && notebookTarget == target) drawingDraftParent = book
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { drawingDraftParent = null }
        }
        viewModelScope.launch {
            val accessFlow = _noteIdFlow.flatMapLatest { id -> if (id > 0) noteDao.observeAccess(id) else flowOf(null) }
            combine(accessFlow, ProtectionSession.state, accessLoaded) { access, session, ready -> Triple(access, session, ready) }
                .collect { (access, session, ready) ->
                    if (ready && (isDiaryEntry || access?.notebookDiary == true)) {
                        isDiaryEntry = true
                        if (access?.allowed(currentNoteId, syncId, session) != true) {
                            // Never save cleared presentation state; the committed document stays intact.
                            accessDenied = true
                            audioCapture.cancel(); audioPlayback.stop()
                            titleField = TextFieldValue(""); contentField = TextFieldValue("")
                            formatting = TextFormatting(); tables = null; unsupportedTables = ""
                            document.subtasks = emptyList(); lastSavedSubtasks = emptyList()
                            document.drawing = DrawingState(); lastSavedDrawing = DrawingState(); lastSavedDrawingRaw = ""
                            noteTags = emptyList(); notebookName = null; document.clearHistory()
                        }
                    }
                }
        }
        viewModelScope.launch {
            combine(audioCapture.state, audioPlayback.state, _noteIdFlow) { capture, playback, id -> (capture.busy || playback.active) to id }
                .distinctUntilChanged().flatMapLatest { (active, id) ->
                    if (!active || id < 0) flowOf(true)
                    else combine(noteDao.observeAccess(id), ProtectionSession.state) { access, session ->
                        access?.allowed(id, syncId, session) == true
                    }
                }.collect { allowed ->
                    if (!allowed) { audioCapture.cancel(); audioPlayback.stop() }
                }
        }
        viewModelScope.launch {
            SettingsRepository.get(app).state.map { it.editorHistory }.distinctUntilChanged().collect {
                historyEnabled = it
                if (!it) { document.clearHistory() }
            }
        }
        viewModelScope.launch {
            com.notessync.app.sync.core.SyncWorkGate.transfer(automatic = false) load@{
            if (currentNoteId != -1L) {
                if (widgetNoteSyncId.isNotEmpty() && noteDao.getEditorDates(currentNoteId)?.isPublicNote(widgetNoteSyncId) != true) {
                    accessDenied = true
                    isReady = true
                    return@load
                }
                val storedNote = noteDao.getById(currentNoteId)
                if (storedNote == null && widgetNoteSyncId.isNotEmpty()) {
                    accessDenied = true
                    isReady = true
                    return@load
                }
                storedNote?.let { note ->
                    if ((expectedNoteSyncId.isNotEmpty() && expectedNoteSyncId != note.syncId) ||
                        (widgetNoteSyncId.isNotEmpty() && widgetNoteSyncId != note.syncId)) {
                        accessDenied = true
                        isReady = true
                        return@load
                    }
                    val notebook = note.notebookId?.let { db.notebookDao().getById(it) }
                    if (expectedNoteSyncId.isNotEmpty() &&
                        navigationNotebook?.allows(notebook, ProtectionSession.state.value) != true) {
                        accessDenied = true
                        isReady = true
                        return@load
                    }
                    lastSavedNote = note
                    isDiaryEntry = notebook?.isDiary == true
                    val notebookLocked = notebook?.let {
                        (it.isDiary && !com.notessync.app.notes.diary.DiaryPrivacy.valid(it)) || (it.isProtected && !ProtectionSession.isUnlocked(it))
                    } == true
                    val noteLocked = note.isProtected && !ProtectionSession.isUnlocked(note)
                    if (note.isDeleted || notebookLocked || noteLocked) {
                        accessDenied = true
                        return@load
                    }
                    titleField = TextFieldValue(note.title, TextRange(note.title.length))
                    contentField = TextFieldValue(note.content, TextRange(note.content.length))
                    formatting = withContext(Dispatchers.Default) { TextFormatting.decode(note.textFormat, note.content.length) }
                    tables = withContext(Dispatchers.Default) { NoteTables.decode(note.tablesData) }
                    unsupportedTables = if (tables == null) note.tablesData else ""
                    document.subtasks = com.notessync.app.notes.subtasks.Subtasks.checked(db.subtaskDao().get(note.id).map { it.item() })
                    lastSavedSubtasks = document.subtasks
                    var loadedDrawingAccess: com.notessync.app.data.local.model.EditorDatesSnapshot? = null
                    val drawingRaw = db.withTransaction {
                        val access = noteDao.getEditorDates(note.id) ?: return@withTransaction null
                        if (!access.allowed(note.id, note.syncId, ProtectionSession.state.value)) return@withTransaction null
                        if (widgetNoteSyncId.isNotEmpty() && !access.isPublicNote(widgetNoteSyncId)) return@withTransaction null
                        if (access.access.notebookDiary && access.access.notebookId?.let {
                            db.notebookDao().getById(it)?.let(com.notessync.app.notes.diary.DiaryPrivacy::valid)
                        } != true) return@withTransaction null
                        loadedDrawingAccess = access
                        db.drawingDao().get(note.id)?.data.orEmpty()
                    } ?: run { accessDenied = true; return@load }
                    val loadedDrawing = withContext(Dispatchers.Default) { Drawings.decode(drawingRaw) }
                    if (note.isProtected && !ProtectionSession.isUnlocked(note)) { accessDenied = true; return@load }
                    lastSavedDrawingRaw = drawingRaw
                    document.drawing = loadedDrawing
                    committedDates = loadedDrawingAccess
                    lastSavedDrawing = document.drawing
                    taskPriority = note.taskPriority
                    isFavorite = note.isFavorite
                    isTask = note.isTask
                    isCompleted = note.isCompleted
                    noteColor = note.noteColor
                    taskColor = note.taskColor
                    taskElapsedMillis = note.taskElapsedMillis
                    taskTimerStartedAt = note.taskTimerStartedAt
                    taskCountdownMillis = note.taskCountdownMillis
                    taskCountdownEndAt = note.taskCountdownEndAt
                    taskCompletedAt = note.taskCompletedAt
                    isProtected = note.isProtected
                    passwordHash = note.passwordHash
                    passwordSalt = note.passwordSalt
                    taskDueAt = note.taskDueAt
                    reminderAt = note.reminderAt
                    notebookId = note.notebookId
                    updateNotebookTarget(notebook)
                    dayKey = note.dayKey
                    notebookName = notebook?.name
                    createdAt = note.createdAt
                    syncId = note.syncId
                    noteTags = tagDao.getTagNamesForNote(note.id)
                }
            }
            if (currentNoteId == -1L) {
                val target = navigationNotebook
                if (target != null) {
                    val book = db.notebookDao().getById(target.id)
                    if (!target.allows(book, ProtectionSession.state.value)) {
                        accessDenied = true
                        return@load
                    }
                    notebookId = book!!.id; notebookName = book.name; updateNotebookTarget(book)
                    drawingDraftParent = book
                    notebookChoiceDirty = true
                }
            }
            isReady = true
            accessLoaded.value = true
            startAutosave()
            startTaskMetadataObserver()
            startSubtaskObserver()
            startDrawingObserver()
            startDatesObserver()
            }
        }
    }

    private fun adoptTaskTiming(expected: NoteEntity, value: NoteEntity) {
        if (taskElapsedMillis == expected.taskElapsedMillis && taskTimerStartedAt == expected.taskTimerStartedAt) {
            taskElapsedMillis = value.taskElapsedMillis; taskTimerStartedAt = value.taskTimerStartedAt
        }
        if (taskCountdownMillis == expected.taskCountdownMillis && taskCountdownEndAt == expected.taskCountdownEndAt) {
            taskCountdownMillis = value.taskCountdownMillis; taskCountdownEndAt = value.taskCountdownEndAt
        }
        if (isCompleted == expected.isCompleted && taskCompletedAt == expected.taskCompletedAt) {
            isCompleted = value.isCompleted; taskCompletedAt = value.taskCompletedAt
        }
        if (reminderAt == expected.reminderAt) reminderAt = value.reminderAt
    }

    // Call only inside the observer's existing transaction and saveMutex: authorization
    // must use the same fresh snapshot as its subsequent payload read.
    private suspend fun canReadObservedNote(id: Long): Boolean {
        val access = noteDao.getAccess(id) ?: return false
        if (!access.allowed(id, syncId, ProtectionSession.state.value)) return false
        val book = access.notebookId?.let { db.notebookDao().getById(it) }
        return !((access.notebookId != null && book == null) || book?.isDeleted == true ||
            (book?.isDiary == true && !com.notessync.app.notes.diary.DiaryPrivacy.valid(book)))
    }

    private fun startTaskMetadataObserver() { viewModelScope.launch {
        try {
            combine(_noteIdFlow, snapshotFlow { isTask }) { id, task -> if (task) id else -1L }
                .distinctUntilChanged().flatMapLatest { id -> if (id > 0) noteDao.observeTaskMetadata(id) else kotlinx.coroutines.flow.flowOf(null) }
                .distinctUntilChanged().collectLatest { signal ->
                    if (signal == null) return@collectLatest
                    protection.awaitIdle()
                    saveMutex.withLock {
                        if (!isReady || isClosing || deleted || accessDenied || !isTask) return@withLock
                        val id = currentNoteId
                        val fresh = db.withTransaction {
                            if (!canReadObservedNote(id)) return@withTransaction null
                            noteDao.getTaskMetadata(id)?.takeIf { it.id == id && it.syncId == syncId && it.isTask }
                        } ?: return@withLock
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        if (!isReady || isClosing || deleted || accessDenied || !isTask) return@withLock
                        val previous = lastSavedNote?.takeIf { it.id == id && it.syncId == syncId && it.isTask } ?: return@withLock
                        val local = previous.copy(isTask = isTask, isCompleted = isCompleted, taskCompletedAt = taskCompletedAt,
                            taskElapsedMillis = taskElapsedMillis, taskTimerStartedAt = taskTimerStartedAt,
                            taskCountdownMillis = taskCountdownMillis, taskCountdownEndAt = taskCountdownEndAt, reminderAt = reminderAt)
                        val committed = previous.withTaskMetadata(fresh)
                        val merged = com.notessync.app.ui.tasks.mergeExternalTaskTiming(local, previous, committed)
                        // Cache only what Room committed; a local accepted control can still be waiting to save.
                        lastSavedNote = committed
                        adoptTaskTiming(local, merged)
                        if (taskDueAt == previous.taskDueAt) taskDueAt = committed.taskDueAt
                    }
                }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { /* A failed read cannot overwrite the document. Save/reopen still uses fresh guards. */ }
    } }

    private fun startSubtaskObserver() { viewModelScope.launch {
        try {
            _noteIdFlow.flatMapLatest { id ->
                if (id > 0) db.subtaskDao().observe(id) else kotlinx.coroutines.flow.flowOf(emptyList())
            }.distinctUntilChanged().collectLatest {
                protection.awaitIdle()
                saveMutex.withLock {
                    if (!isReady || isClosing || deleted || accessDenied || currentNoteId <= 0) return@withLock
                    val committed = db.withTransaction {
                        if (!canReadObservedNote(currentNoteId)) return@withTransaction null
                        com.notessync.app.notes.subtasks.Subtasks.checked(db.subtaskDao().get(currentNoteId).map { row -> row.item() })
                    } ?: return@withLock
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if (isClosing || accessDenied || deleted) return@withLock
                    document.subtasks = com.notessync.app.notes.subtasks.Subtasks.merge(subtasks, lastSavedSubtasks, committed)
                    lastSavedSubtasks = committed
                }
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { /* Save/reopen rechecks access and identity; never publish stale data. */ }
    } }

    private fun startDatesObserver() { viewModelScope.launch {
        try {
            val dates = _noteIdFlow.flatMapLatest { id -> if (id > 0) noteDao.observeEditorDates(id) else flowOf(null) }
            combine(dates, ProtectionSession.state) { row, _ -> row }.collectLatest {
                saveMutex.withLock {
                    if (!isReady || accessDenied || deleted || currentNoteId <= 0) {
                        committedDates = null
                        return@withLock
                    }
                    // Invalidations and unlock events may queue during a save; use fresh transaction state.
                    val fresh = db.withTransaction {
                        val row = noteDao.getEditorDates(currentNoteId) ?: return@withTransaction null
                        // Retain only identity-bound scalar flags, never protected document data.
                        // Evaluate session grants at use so an accepted unlock has no observer gap.
                        if (row.access.id != currentNoteId || row.access.syncId != syncId) return@withTransaction null
                        if (row.access.notebookDiary && row.access.notebookId?.let {
                                db.notebookDao().getById(it)?.let(com.notessync.app.notes.diary.DiaryPrivacy::valid)
                            } != true) return@withTransaction null
                        row
                    }
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    committedDates = fresh?.takeIf {
                        !accessDenied && !deleted && it.access.id == currentNoteId && it.access.syncId == syncId
                    }
                }
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { committedDates = null }
    } }

    private fun startDrawingObserver() { viewModelScope.launch {
        try {
            val rows = _noteIdFlow.flatMapLatest { id -> if (id > 0) db.drawingDao().observe(id) else flowOf(null) }
            combine(rows, ProtectionSession.state) { row, _ -> row }.collectLatest {
                protection.awaitIdle()
                saveMutex.withLock {
                    if (!isReady || isClosing || deleted || accessDenied || currentNoteId <= 0) return@withLock
                    val raw = db.withTransaction {
                        if (!canReadObservedNote(currentNoteId)) return@withTransaction null
                        db.drawingDao().get(currentNoteId)?.data.orEmpty()
                    } ?: return@withLock
                    val committed = withContext(Dispatchers.Default) { Drawings.decode(raw) }
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if (isClosing || accessDenied || deleted) return@withLock
                    document.drawing = Drawings.merge(drawing, lastSavedDrawing, committed)
                    lastSavedDrawing = committed; lastSavedDrawingRaw = raw
                }
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { /* Preserve the draft; save rechecks identity/access and the fresh child. */ }
    } }

    private fun startAutosave() {
        viewModelScope.launch {
            snapshotFlow {
                AutosaveKey(
                    title, contentField.text, formatting, tables, subtasks, drawing, taskPriority, isFavorite, reminderAt, taskDueAt,
                    isTask, isCompleted, taskColor, noteColor, taskElapsedMillis, taskTimerStartedAt,
                    taskCountdownMillis, taskCountdownEndAt, taskCompletedAt, isProtected
                )
            }
                .drop(1)
                .debounce(500)
                .collect {
                    try { saveNow() }
                    catch (error: Exception) {
                        if (error is CancellationException) throw error
                        message = if (error is EditorSaveConflict) EditorMessage.SAVE_CONFLICT else EditorMessage.SAVE_FAILED
                    }
                }
        }
    }

    private data class AutosaveKey(
        val title: String,
        val content: String,
        val formatting: TextFormatting,
        val tables: NoteTables?,
        val subtasks: List<com.notessync.app.notes.subtasks.Subtask>,
        val drawing: DrawingState,
        val taskPriority: Int,
        val favorite: Boolean,
        val reminderAt: Long?,
        val taskDueAt: Long?,
        val isTask: Boolean,
        val isCompleted: Boolean,
        val taskColor: String,
        val noteColor: String,
        val taskElapsedMillis: Long,
        val taskTimerStartedAt: Long?,
        val taskCountdownMillis: Long,
        val taskCountdownEndAt: Long?,
        val taskCompletedAt: Long?,
        val isProtected: Boolean
    )

    internal fun acceptSharedNote(draft: SharedNoteDraft) {
        check(!exists && !isTask && navigationNotebook == null && title.isEmpty() && contentField.text.isEmpty())
        val initialTitle = if (draft.files.isEmpty() || draft.content.isNotBlank()) draft.title else ""
        titleField = TextFieldValue(initialTitle, TextRange(initialTitle.length))
        contentField = TextFieldValue(draft.content, TextRange(draft.content.length))
        if (draft.files.isNotEmpty()) {
            media.attachFiles(draft.files, awaitReady = { accessLoaded.first { it } }) { fileName ->
                if (title.isBlank() && contentField.text.isBlank()) {
                    val sharedTitle = draft.title.ifBlank { fileName }
                    titleField = TextFieldValue(sharedTitle, TextRange(sharedTitle.length))
                    true
                } else false
            }
            if (draft.content.isBlank()) return
        }
        viewModelScope.launch {
            accessLoaded.first { it }
            try {
                if (!saveNow()) message = EditorMessage.SAVE_FAILED
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                message = EditorMessage.SAVE_FAILED
            }
        }
    }

    suspend fun saveNow(force: Boolean = false): Boolean {
        protection.awaitIdle()
        return saveDocument(force)
    }
    private suspend fun saveDocument(force: Boolean): Boolean = saveMutex.withLock {
        if (!loaded || accessDenied || deleted) return@withLock false
        // An insert and its returned ID/cache update must finish together even if the caller exits.
        withContext(NonCancellable) { persistNow(force) }
    }

    private data class TransformCommit(val source: com.notessync.app.ai.EditorTransformSource, val result: String)
    private data class DeadlineCountdown(val expectedDeadline: Long?, val target: Long, val remaining: Long,
        val stillCurrent: () -> Boolean)

    private suspend fun persistNow(force: Boolean, transform: TransformCommit? = null, moveToDay: Long? = null,
        deadlineCountdown: DeadlineCountdown? = null): Boolean {
        if (deleted) return false
        if (!force && !exists && title.isBlank() && contentField.text.isBlank() && !hasTables && !hasSubtasks && !hasDrawing) return true

        val now = System.currentTimeMillis()
        val previous = lastSavedNote
        val submittedTitle = title
        val submittedBody = contentField.text
        val submittedFormatting = formatting
        val submittedVersion = document.changeVersion
        val submittedSubtasks = subtasks
        val submittedDrawing = drawing
        var committedDrawing = lastSavedDrawing
        var committedDrawingRaw = lastSavedDrawingRaw
        var committedSubtasks = lastSavedSubtasks
        var subtaskAlarmChanged = false
        val tablesSnapshot = tables
        val unknownSnapshot = unsupportedTables
        var baseNote = NoteEntity(
            id = if (exists) currentNoteId else 0,
            syncId = syncId,
            title = if (previous != null && submittedTitle == previous.title) previous.title else submittedTitle.trim(),
            content = submittedBody,
            textFormat = withContext(Dispatchers.Default) {
                if (previous != null && submittedBody == previous.content &&
                    submittedFormatting == TextFormatting.decode(previous.textFormat, previous.content.length)) previous.textFormat
                else submittedFormatting.encode()
            },
            taskPriority = taskPriority,
            notebookId = notebookId,
            isFavorite = isFavorite,
            isDeleted = false,
            createdAt = if (createdAt > 0) createdAt else now,
            reminderAt = reminderAt,
            taskDueAt = taskDueAt,
            dayKey = dayKey,
            calendarMinute = previous?.calendarMinute,
            isTask = isTask,
            isCompleted = isCompleted,
            taskColor = taskColor,
            noteColor = noteColor,
            taskElapsedMillis = taskElapsedMillis,
            taskTimerStartedAt = taskTimerStartedAt,
            taskCountdownMillis = taskCountdownMillis,
            taskCountdownEndAt = taskCountdownEndAt,
            taskCompletedAt = taskCompletedAt,
            isProtected = isProtected,
            passwordHash = passwordHash,
            passwordSalt = passwordSalt,
            updatedAt = now,
            dirty = true
        )
        val chosenTarget = notebookTarget
        val choiceDirty = notebookChoiceDirty
        val choiceVersion = notebookChoiceVersion
        val encodedTables = withContext(Dispatchers.Default) {
            if (previous != null && tablesSnapshot == NoteTables.decode(previous.tablesData) &&
                (tablesSnapshot != null || unknownSnapshot == previous.tablesData)) previous.tablesData
            else tablesSnapshot?.encode() ?: unknownSnapshot
        }
        var committedFormat = submittedFormatting
        var committedTables = tablesSnapshot
        var committedUnknownTables = unknownSnapshot
        var transformedFormat: TextFormatting? = null
        var accepted = false
        var acceptedNotebook: NotebookEntity? = null
        var committedNote: NoteEntity? = null
        var committedAccess: com.notessync.app.data.local.model.EditorDatesSnapshot? = null
        var insertedParent = false
        val columnId = savedState.get<String>("boardColumnId").orEmpty()
        val objectId = savedState.get<String>("boardObjectId")?.takeIf { it.isNotBlank() }
        val draftNotebookSyncId = savedState.get<String>("notebookSyncId")
        val boardReplica = if (!exists && (columnId.isNotEmpty() || objectId != null)) {
            withContext(Dispatchers.IO) { com.notessync.app.sync.auto.SyncIdentity.id(app) }
        } else null
        val didWrite = db.withTransaction {
            val fresh = if (exists) noteDao.getById(currentNoteId) else null
            if (exists && (fresh == null || fresh.isDeleted || fresh.isPurged || fresh.syncId != syncId)) { deleted = true; return@withTransaction false }
            if (fresh != null && !NoteActions(app, db).canAccess(fresh)) { accessDenied = true; return@withTransaction false }
            if (deadlineCountdown != null) {
                if (!deadlineCountdown.stillCurrent()) return@withTransaction false
                if (fresh != null && (!fresh.isTask || fresh.isCompleted ||
                        (fresh.taskDueAt != deadlineCountdown.expectedDeadline && fresh.taskDueAt != deadlineCountdown.target))) {
                    return@withTransaction false
                }
            }
            val freshBook = fresh?.notebookId?.let { db.notebookDao().getById(it) }
            val privateParent = freshBook?.takeIf { it.isDiary }
            // An external move/deletion wins over stale editor metadata, unless the user chose a destination.
            // A diary cannot be moved out through a stale ordinary-editor choice.
            val useFreshParent = fresh != null && (!choiceDirty || privateParent != null)
            val targetId = if (useFreshParent) fresh?.notebookId else baseNote.notebookId
            val targetBook = if (useFreshParent) freshBook else targetId?.let { db.notebookDao().getById(it) }
            if (moveToDay != null && targetBook?.isDiary == true) return@withTransaction false
            val targetIdentity = if (useFreshParent) targetBook?.let { NotebookTarget(it.id, it.syncId) } else chosenTarget
            if (targetId != null && (targetIdentity == null || !targetIdentity.allows(targetBook,
                    ProtectionSession.state.value, allowDiary = privateParent?.id == targetId))) {
                accessDenied = true
                return@withTransaction false
            }
            if (transform != null) {
                val source = transform.source
                val current = noteDao.getTransformAccess(currentNoteId)
                if (current != source.access || !source.access.allowed(ProtectionSession.state.value) ||
                    contentField.text !== source.body || formatting != source.formatting || document.changeVersion != submittedVersion ||
                    isClosing || !SettingsRepository.get(app).state.value.aiEnabled) return@withTransaction false
                val replacement = source.body.replaceRange(source.start, source.end, transform.result)
                transformedFormat = withContext(Dispatchers.Default) {
                    source.formatting.edited(source.body, replacement, source.start, source.end)
                }
                baseNote = baseNote.copy(content = replacement, textFormat = withContext(Dispatchers.Default) { transformedFormat!!.encode() })
            }
            val local = baseNote.copy(tablesData = encodedTables, isPinned = fresh?.isPinned ?: false,
                notebookId = targetId)
            val merged = mergeEditorNote(local, previous, fresh).let {
                when {
                    deadlineCountdown != null -> {
                        if (!it.isTask || it.isCompleted) return@withTransaction false
                        it.copy(taskDueAt = deadlineCountdown.target, taskCountdownMillis = deadlineCountdown.remaining,
                            taskCountdownEndAt = deadlineCountdown.target)
                    }
                    moveToDay != null -> it.copy(dayKey = moveToDay)
                    else -> it
                }
            }
            accepted = true; acceptedNotebook = targetBook
            val note = if (fresh == null) merged else merged.copy(createdAt = fresh.createdAt, isProtected = fresh.isProtected,
                passwordHash = fresh.passwordHash, passwordSalt = fresh.passwordSalt, updatedAt = nextChangeTimestamp(fresh.updatedAt, now))
            val freshSubtasks = if (exists) db.subtaskDao().get(currentNoteId).map { it.item() } else emptyList()
            val mergedSubtasks = com.notessync.app.notes.subtasks.Subtasks.merge(submittedSubtasks, lastSavedSubtasks, freshSubtasks)
                .let { rows -> if (note.isTask && note.isCompleted) rows.map { it.paused(now) } else rows }
            val subtaskChanges = mergedSubtasks != freshSubtasks
            val freshDrawingRaw = if (exists) db.drawingDao().get(currentNoteId)?.data.orEmpty() else ""
            val freshDrawing = if (freshDrawingRaw == lastSavedDrawingRaw) lastSavedDrawing else
                withContext(Dispatchers.Default) { Drawings.decode(freshDrawingRaw) }
            committedDrawing = Drawings.merge(submittedDrawing, lastSavedDrawing, freshDrawing)
            committedDrawingRaw = if (committedDrawing == freshDrawing) freshDrawingRaw else
                withContext(Dispatchers.Default) { Drawings.encode(committedDrawing) }
            val drawingChanges = committedDrawingRaw != freshDrawingRaw
            subtaskAlarmChanged = freshSubtasks.map { it.copy(text = "", elapsedMillis = 0, startedAt = null) } !=
                mergedSubtasks.map { it.copy(text = "", elapsedMillis = 0, startedAt = null) } ||
                (freshSubtasks.isNotEmpty() && note.isTask && note.isCompleted && fresh?.isCompleted != true)
            committedSubtasks = mergedSubtasks
            committedAccess = fresh?.let { noteDao.getEditorDates(it.id) }
            committedFormat = withContext(Dispatchers.Default) { TextFormatting.decode(note.textFormat, note.content.length) }
            committedTables = withContext(Dispatchers.Default) { NoteTables.decode(note.tablesData) }
            committedUnknownTables = if (committedTables == null) note.tablesData else ""
            if (!subtaskChanges && !drawingChanges && fresh != null && note.copy(updatedAt = fresh.updatedAt, dirty = fresh.dirty) == fresh) {
                committedNote = fresh
                return@withTransaction false
            }
            if (subtaskAlarmChanged) com.notessync.app.reminders.AlarmReconciler.requireRecovery(app)
            if ((fresh?.reminderAt != note.reminderAt || fresh?.taskCountdownEndAt != note.taskCountdownEndAt ||
                    fresh?.isTask != note.isTask || fresh?.isCompleted != note.isCompleted) &&
                (fresh?.reminderAt != null || fresh?.taskCountdownEndAt != null || note.reminderAt != null || note.taskCountdownEndAt != null)) {
                com.notessync.app.reminders.AlarmReconciler.requireRecovery(app)
            }
            if (deadlineCountdown?.stillCurrent() == false) {
                accepted = false
                return@withTransaction false
            }
            val writtenId = if (exists) {
                noteDao.update(note)
                currentNoteId
            } else noteDao.upsert(note).also { insertedParent = true }
            com.notessync.app.data.subtasks.replaceSubtasks(db, writtenId, committedSubtasks)
            com.notessync.app.data.drawing.replaceDrawing(db, writtenId, committedDrawingRaw)
            if (boardReplica != null && targetBook != null && targetBook.syncId == draftNotebookSyncId &&
                !targetBook.isDiary && targetIdentity?.allows(targetBook, ProtectionSession.state.value) == true) {
                com.notessync.app.data.board.placeNewBoardEntry(db, targetBook.id, note.syncId, columnId, boardReplica, objectId)
            }
            committedNote = note.copy(id = writtenId)
            committedAccess = noteDao.getEditorDates(writtenId)
            true
        }
        // Publish identity/SavedState/cache only after parent AND child transaction commits.
        // A child capacity/SQL/commit failure must leave a new editor retryable with its draft intact.
        if (accepted) committedNote?.let { committed ->
            if (insertedParent) {
                currentNoteId = committed.id
                createdHere = true
                savedState["noteId"] = committed.id
                savedState["createdHere"] = true
            }
            createdAt = committed.createdAt
            val adoptTitle = title == submittedTitle
            val adoptBody = contentField.text === submittedBody && formatting == submittedFormatting && document.changeVersion == submittedVersion
            val adoptTables = tables == tablesSnapshot && unsupportedTables == unknownSnapshot
            if (transform != null && adoptBody) {
                document.commitReplacement(transform.source.body, transform.source.start, transform.source.end,
                    transform.result, requireNotNull(transformedFormat))
            }
            document.adoptExternal(if (adoptTitle && committed.title != baseNote.title) committed.title else null,
                if (adoptBody) committed.content to committedFormat else null,
                if (adoptTables) committedTables to committedUnknownTables else null)
            // If new input arrived while Room was suspended, the next save must compare it with its
            // submitted baseline, rather than treating an adopted peer value as the local starting point.
            lastSavedNote = committed.copy(title = if (adoptTitle) committed.title else baseNote.title,
                content = if (adoptBody) committed.content else submittedBody,
                textFormat = if (adoptBody) committed.textFormat else withContext(Dispatchers.Default) { submittedFormatting.encode() },
                tablesData = if (adoptTables) committed.tablesData else encodedTables)
            committedDates = committedAccess
        }
        if (accepted) {
            document.subtasks = com.notessync.app.notes.subtasks.Subtasks.merge(subtasks, submittedSubtasks, committedSubtasks)
            lastSavedSubtasks = committedSubtasks
            // A newer completed stroke can arrive while Room is suspended. Keep it for the next save.
            lastSavedDrawing = committedDrawing; lastSavedDrawingRaw = committedDrawingRaw
            try { document.drawing = Drawings.merge(drawing, submittedDrawing, committedDrawing) }
            catch (_: DrawingException) { message = EditorMessage.DRAWING_CHANGED }
        }
        if (accepted) lastSavedNote?.let { isProtected = it.isProtected; passwordHash = it.passwordHash; passwordSalt = it.passwordSalt }
        // A notification command may have changed timing while this editor was open.
        // Do not clobber a newer UI gesture that arrived while the transaction was saving.
        if (accepted) committedNote?.let {
            adoptTaskTiming(baseNote, it)
            if (isFavorite == baseNote.isFavorite) isFavorite = it.isFavorite
            if (noteColor == baseNote.noteColor) noteColor = it.noteColor
            if (taskColor == baseNote.taskColor) taskColor = it.taskColor
            if (taskPriority == baseNote.taskPriority) taskPriority = it.taskPriority
            if (taskDueAt == baseNote.taskDueAt) taskDueAt = it.taskDueAt
            if (dayKey == baseNote.dayKey) dayKey = it.dayKey
            if (isTask == baseNote.isTask) isTask = it.isTask
        }
        if (accepted && notebookChoiceVersion == choiceVersion) {
            notebookId = acceptedNotebook?.id; notebookName = acceptedNotebook?.name
            updateNotebookTarget(acceptedNotebook)
            notebookChoiceDirty = false
            if (acceptedNotebook?.isDiary == true) isDiaryEntry = true
        }
        if (!didWrite) return accepted
        // Observers must not see the new ID before the insert transaction commits.
        _noteIdFlow.value = currentNoteId
        if (dayKey != null) CalendarWidgetProvider.refreshAll(app, force)
        if (subtaskAlarmChanged) runCatching { com.notessync.app.data.subtasks.SubtaskAlarms.reconcile(app, db) }
        BackupManager.noteChanged()
        return true
    }

    /**
     * Аудит 2026-11-11: сброс отложенного автосохранения при выходе. Раньше быстрый
     * ввод и мгновенный выход (в пределах 500 мс debounce) терял хвост правки,
     * потому что экран закрывался раньше срабатывания автосохранения.
     */
    suspend fun flushOnExit(): Boolean {
        isClosing = true
        return try {
            protection.awaitIdle()
            // Freeze edits while the final write is pending, so exit cannot drop a late edit.
            if (exists || title.isNotBlank() || contentField.text.isNotBlank() || hasTables || hasSubtasks || hasDrawing) saveNow(force = true)
            timing.awaitIdle()
            tags.awaitIdle()
            discardIfEmptyOnExit()
            BackupManager.requestAutoBackup(app, afterNote = true)
            true
        } catch (error: Exception) {
            isClosing = false
            if (error is CancellationException) throw error
            message = if (error is EditorSaveConflict) EditorMessage.SAVE_CONFLICT else EditorMessage.SAVE_FAILED
            false
        }
    }

    fun addSubtask() = document.addSubtask()
    fun addDrawing() { if (editorReadable(ProtectionSession.state.value)) document.addDrawing() }
    fun appendStroke(stroke: InkStroke) { if (editorReadable(ProtectionSession.state.value)) document.appendStroke(stroke) }
    fun resizeDrawing(height: Int) { if (editorReadable(ProtectionSession.state.value)) document.resizeDrawing(height) }
    fun resizeDrawingWidth(width: Int) { if (editorReadable(ProtectionSession.state.value)) document.resizeDrawingWidth(width) }
    fun clearDrawing() { if (editorReadable(ProtectionSession.state.value)) document.clearDrawing() }
    fun removeDrawing() { if (editorReadable(ProtectionSession.state.value)) document.removeDrawing() }
    fun editSubtask(id: String, text: String) = document.editSubtask(id, text)
    fun removeSubtask(id: String) = document.removeSubtask(id)
    fun toggleSubtask(id: String) = document.toggleSubtask(id, System.currentTimeMillis())
    fun toggleSubtaskStopwatch(id: String) = document.changeSubtaskClock(id) { row ->
        if (isTask && isCompleted) return@changeSubtaskClock row
        val now = System.currentTimeMillis()
        if (row.startedAt == null) row.copy(startedAt = now) else row.copy(
            elapsedMillis = com.notessync.app.tasks.running.RunningClockTime.elapsed(row.elapsedMillis, row.startedAt, now), startedAt = null)
    }
    fun startSubtaskCountdown(id: String, millis: Long): Boolean {
        if (millis !in 1..com.notessync.app.tasks.running.RunningClockTime.MAX_NATIVE_MILLIS) return false
        val now = System.currentTimeMillis()
        val target = if (now > Long.MAX_VALUE - millis) Long.MAX_VALUE else now + millis
        return setSubtaskCountdown(id, millis, target)
    }
    fun startSubtaskCountdownUntil(id: String, target: Long): Boolean {
        val remaining = com.notessync.app.tasks.running.RunningClockTime.remaining(target, System.currentTimeMillis())
        if (remaining !in 1..com.notessync.app.tasks.running.RunningClockTime.MAX_NATIVE_MILLIS) return false
        return setSubtaskCountdown(id, remaining, target)
    }
    private fun setSubtaskCountdown(id: String, duration: Long, target: Long): Boolean {
        if (isTask && isCompleted) return false
        return document.changeSubtaskClock(id) {
            it.copy(countdownMillis = duration, countdownFinishedAt = null, countdownEndAt = target)
        }
    }
    fun pauseSubtaskCountdown(id: String) = document.changeSubtaskClock(id) { row ->
        row.copy(countdownMillis = row.countdownEndAt?.let { com.notessync.app.tasks.running.RunningClockTime.remaining(it, System.currentTimeMillis()) } ?: row.countdownMillis,
            countdownEndAt = null)
    }
    fun resumeSubtaskCountdown(id: String) { subtasks.find { it.id == id }?.let { startSubtaskCountdown(id, it.countdownMillis) } }
    fun clearSubtaskCountdown(id: String) = document.changeSubtaskClock(id) { it.copy(countdownMillis = 0, countdownEndAt = null, countdownFinishedAt = null) }

    // ---------- Форматирование (Этап 3) ----------

    // Text and table commands share one bounded history owned by the document.
    fun onEditorFocus(field: EditorField) = document.onEditorFocus(field)
    fun onTitleChange(next: TextFieldValue) = document.onTitleChange(next)
    fun prepareClipboardEdit() = document.prepareClipboardEdit()
    fun onContentChange(newValue: TextFieldValue) = document.onContentChange(newValue)
    fun undo() = document.undo()
    fun redo() = document.redo()
    fun formatSelection(kind: FormatKind, value: String?) = document.formatSelection(kind, value)
    fun selectAllContent() = document.selectAllContent()
    fun toggleBold() = document.toggleBold()
    fun toggleItalic() = document.toggleItalic()
    fun toggleTextStyle(kind: FormatKind) = document.toggleTextStyle(kind)
    fun toggleHeading(level: Int = 1) = document.toggleHeading(level)
    fun toggleList(kind: MarkdownEdit.ListKind = MarkdownEdit.ListKind.BULLET) = document.toggleList(kind)
    fun toggleLocalizedList(kind: MarkdownEdit.ListKind) = document.toggleList(kind,
        if (com.notessync.app.i18n.UiStrings.language == com.notessync.app.i18n.UiLanguage.RUSSIAN)
            com.notessync.app.ui.notes.md.ListAlphabet.CYRILLIC else com.notessync.app.ui.notes.md.ListAlphabet.LATIN)
    fun toggleChecklist() = document.toggleChecklist()
    fun formatParagraph(kind: FormatKind, value: String) = document.formatParagraph(kind, value)
    fun changeIndent(delta: Int) = document.changeIndent(delta)
    fun toggleCheckboxAtLine(lineIndex: Int) = document.toggleCheckboxAtLine(lineIndex)
    fun addTable(rows: Int, columns: Int) = document.addTable(rows, columns)
    fun removeTable(id: String) = document.removeTable(id)
    fun focusTableCell(ref: TableCellRef) = document.focusTableCell(ref)
    fun editTableCell(ref: TableCellRef, value: String) = document.editTableCell(ref, value)
    fun onTableCellChange(ref: TableCellRef, before: TextFieldValue, next: TextFieldValue) = document.onTableCellChange(ref, before, next)
    fun formatTableCells(ref: TableCellRef, scope: com.notessync.app.notes.tables.TableFormatScope, kind: FormatKind, value: String?) =
        document.formatTableCells(ref, scope, kind, value)
    fun clearTableStyles(ref: TableCellRef, scope: com.notessync.app.notes.tables.TableFormatScope) = document.clearTableStyles(ref, scope)
    fun resizeTableColumn(id: String, column: Int, width: Int) = document.resizeTableColumn(id, column, width)
    fun resizeTableRow(id: String, row: Int, height: Int) = document.resizeTableRow(id, row, height)
    fun insertVoiceText(raw: String, structure: com.notessync.app.settings.VoiceStructure) {
        if (!editorReadable(ProtectionSession.state.value) || previewMode) return
        document.insertVoiceText(raw, structure)
    }
    val activeFormatting: Map<FormatKind, String?> get() = document.activeFormatting
    val focusedTableCell: TableCellRef? get() = document.focusedTableCell
    val focusedTableSelection: EditorSelection? get() = document.focusedTableSelection

    suspend fun captureTransformSource(): com.notessync.app.ai.EditorTransformSource {
        // A local save publishes its DB revision and cache while holding this same mutex.
        // Reading before that publication can falsely report STALE for our own editor write.
        protection.awaitIdle()
        return saveMutex.withLock {
            if (!loaded || isClosing || accessDenied || deleted) throw com.notessync.app.ai.TransformException(com.notessync.app.ai.TransformProblem.ACCESS)
            val preview = contentField.text
            val selection = contentField.selection
            val length = if (selection.collapsed) preview.length else selection.max - selection.min
            if (length > com.notessync.app.ai.TransformLimits.INPUT) throw com.notessync.app.ai.TransformException(com.notessync.app.ai.TransformProblem.TOO_LARGE)
            com.notessync.app.ai.TransformLimits.input(if (selection.collapsed) preview else preview.substring(selection.min, selection.max))
            val settings = SettingsRepository.get(app).state.value
            if (!settings.aiEnabled) throw com.notessync.app.ai.TransformException(com.notessync.app.ai.TransformProblem.DISABLED)
            if (exists) {
                val access = noteDao.getTransformAccess(currentNoteId)
                if (access == null || access.syncId != syncId || !access.allowed(ProtectionSession.state.value)) throw com.notessync.app.ai.TransformException(com.notessync.app.ai.TransformProblem.ACCESS)
                if (lastSavedNote?.updatedAt != access.updatedAt) throw com.notessync.app.ai.TransformException(com.notessync.app.ai.TransformProblem.STALE)
            }
            withContext(NonCancellable) { persistNow(force = true) }
            val access = noteDao.getTransformAccess(currentNoteId)
                ?: throw com.notessync.app.ai.TransformException(com.notessync.app.ai.TransformProblem.ACCESS)
            if (!access.allowed(ProtectionSession.state.value) || access.syncId != syncId) throw com.notessync.app.ai.TransformException(com.notessync.app.ai.TransformProblem.ACCESS)
            if (lastSavedNote?.updatedAt != access.updatedAt || lastSavedNote?.content != contentField.text) throw com.notessync.app.ai.TransformException(com.notessync.app.ai.TransformProblem.STALE)
            val body = contentField.text
            var start = if (contentField.selection.collapsed) 0 else contentField.selection.min.coerceIn(0, body.length)
            var end = if (contentField.selection.collapsed) body.length else contentField.selection.max.coerceIn(start, body.length)
            if (start > 0 && start < body.length && body[start].isLowSurrogate() && body[start - 1].isHighSurrogate()) start--
            if (end > 0 && end < body.length && body[end - 1].isHighSurrogate() && body[end].isLowSurrogate()) end++
            com.notessync.app.ai.TransformLimits.input(body.substring(start, end))
            com.notessync.app.ai.EditorTransformSource(access, body, formatting, start, end)
        }
    }
    suspend fun transformSourceCurrent(source: com.notessync.app.ai.EditorTransformSource): Boolean {
        if (!loaded || isClosing || accessDenied || deleted || !SettingsRepository.get(app).state.value.aiEnabled ||
            currentNoteId != source.access.id || syncId != source.access.syncId || contentField.text !== source.body || formatting != source.formatting) return false
        val current = noteDao.getTransformAccess(currentNoteId) ?: return false
        return current == source.access && current.allowed(ProtectionSession.state.value)
    }
    fun observeTransformAccess(id: Long) = noteDao.observeTransformAccess(id)
    suspend fun applyTransform(source: com.notessync.app.ai.EditorTransformSource, result: String): Boolean {
        com.notessync.app.ai.TransformLimits.output(result)
        // Keep this fast check outside the write transaction: a peer is allowed to commit here.
        if (!transformSourceCurrent(source)) return false
        protection.awaitIdle()
        return try {
            saveMutex.withLock {
                if (!loaded || isClosing || accessDenied || deleted) return@withLock false
                // The same source/access check is repeated inside the actual parent/child transaction,
                // before any text/history change. SQL failure leaves the complete local draft intact.
                withContext(NonCancellable) { persistNow(force = true, transform = TransformCommit(source, result)) }
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            message = if (error is EditorSaveConflict) EditorMessage.SAVE_CONFLICT else EditorMessage.SAVE_FAILED
            false
        }
    }

    fun chooseTaskDeadline(at: Long?) {
        if (!isReady || isClosing || accessDenied || !isTask || !com.notessync.app.ui.tasks.TaskDeadlines.valid(at) || taskDueAt == at) return
        taskDueAt = at
        viewModelScope.launch {
            try { saveNow(force = true) }
            catch (error: Exception) {
                if (error is CancellationException) throw error
                message = if (error is EditorSaveConflict) EditorMessage.SAVE_CONFLICT else EditorMessage.SAVE_FAILED
            }
        }
    }

    internal suspend fun moveToCalendarDay(target: Long): Boolean {
        protection.awaitIdle()
        return saveMutex.withLock {
            if (!canScheduleCalendar) return@withLock false
            if (!exists && title.isBlank() && contentField.text.isBlank() && !hasTables && !hasSubtasks && !hasDrawing) {
                dayKey = target
                savedState["editorCalendarDay"] = target
                return@withLock true
            }
            withContext(NonCancellable) {
                try {
                    persistNow(force = true, moveToDay = target)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    message = if (error is EditorSaveConflict) EditorMessage.SAVE_CONFLICT else EditorMessage.SAVE_FAILED
                    false
                }
            }
        }
    }

    internal suspend fun copyToCalendar(targets: List<com.notessync.app.ui.calendar.CalendarOccurrence>): Boolean {
        if (!canCopyToCalendar) return false
        return try {
            val copied = saveNow(force = true) && exists &&
                NoteActions(app, db).copyToCalendar(currentNoteId, syncId, targets) { canScheduleCalendar }
            if (!copied && canScheduleCalendar) message = EditorMessage.SAVE_FAILED
            copied
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            message = if (error is EditorSaveConflict) EditorMessage.SAVE_CONFLICT else EditorMessage.SAVE_FAILED
            false
        }
    }

    fun choosePriority(value: Int) {
        if (!isTask) return
        val next = com.notessync.app.ui.tasks.TaskPriority.from(value).value
        if (next == taskPriority) return
        taskPriority = next; viewModelScope.launch { saveNow(force = true) }
    }

    /** Тап по строке предпросмотра: переключить чек-бокс, если он там есть. */
    // ---------- Организация (Этап 2) ----------

    fun toggleFavorite() { if (editorReadable(ProtectionSession.state.value)) isFavorite = !isFavorite }

    fun toggleTask() {
        if (isClosing || protection.busy) return
        if (!isTask) isTask = true
        else if (exists) protection.convertToNote() else applyTaskConversion(null)
    }
    private fun applyTaskConversion(note: NoteEntity?) {
        isTask = false; taskPriority = 0; taskDueAt = null; isCompleted = false; taskCompletedAt = null
        taskElapsedMillis = 0L; taskTimerStartedAt = null; taskCountdownMillis = 0L; taskCountdownEndAt = null
        isProtected = false; passwordHash = null; passwordSalt = null
        if (note != null) {
            val previous = lastSavedNote
            val converted = previous?.toOrdinaryNote(note.updatedAt)
            // A metadata command must not rebase an unchanged stale editor onto a newer peer body.
            lastSavedNote = if (converted == note) note else previous?.toOrdinaryNote(previous.updatedAt) ?: note
        }
    }

    fun toggleCompleted() {
        if (!isTask) return
        isCompleted = !isCompleted
        taskCompletedAt = if (isCompleted) System.currentTimeMillis() else null
        if (isCompleted) {
            val timer = TaskTimer.pause(
                taskElapsedMillis,
                taskTimerStartedAt,
                System.currentTimeMillis()
            )
            taskElapsedMillis = timer.elapsedMillis
            taskTimerStartedAt = null
            // Этап 30: остаток таймера фиксируем, будильник снимаем.
            taskCountdownMillis = TaskTimer.countdownRemaining(
                taskCountdownMillis, taskCountdownEndAt, System.currentTimeMillis()
            )
            taskCountdownEndAt = null
            reminderAt = null
            cancelCountdownAlarm()
            timing.clearReminder()
        }
    }

    fun chooseTaskColor(color: String) {
        if (!isTask || previewMode || protection.busy || !editorReadable(ProtectionSession.state.value)) return
        if (color.isEmpty() || taskColorOptionOrNull(color) != null) taskColor = color
    }

    fun chooseNoteBackground(color: String) {
        if (previewMode || protection.busy || !editorReadable(ProtectionSession.state.value)) return
        if (color.isEmpty() || NoteBackgroundPreset.forKey(color) != null || (!isTask && taskColorOptionOrNull(color) != null)) {
            noteColor = color
        }
    }

    fun toggleTaskTimer() = timing.toggleTaskTimer()
    fun resetTaskTimer() = timing.resetTaskTimer()
    fun countdownRemainingAt(now: Long = System.currentTimeMillis()) = timing.countdownRemainingAt(now)
    fun countdownRunning() = timing.countdownRunning()
    fun countdownFinishedNow(now: Long = System.currentTimeMillis()) = timing.countdownFinishedNow(now)
    fun startCountdownUntil(target: Long) = timing.startCountdownUntil(target)

    fun startCountdownForTaskDeadline(): Boolean {
        val target = taskDueAt ?: return false
        return startDeadlineCountdown(target, expectedDeadline = lastSavedNote?.taskDueAt)
    }

    fun setDeadlineAndStartCountdown(target: Long): Boolean {
        if (!com.notessync.app.ui.tasks.TaskDeadlines.valid(target)) return false
        return startDeadlineCountdown(target, expectedDeadline = lastSavedNote?.taskDueAt)
    }

    private fun startDeadlineCountdown(target: Long, expectedDeadline: Long?): Boolean {
        val displayedDeadline = taskDueAt
        return timing.startDeadlineCountdown(target) { remaining, current ->
            protection.awaitIdle()
            saveMutex.withLock {
                val stillCurrent = { current() && taskDueAt == displayedDeadline && editorAccessible(ProtectionSession.state.value) }
                val saved = stillCurrent() && persistNow(force = true,
                    deadlineCountdown = DeadlineCountdown(expectedDeadline, target, remaining, stillCurrent))
                if (!saved && current() && !isClosing && editorAccessible(ProtectionSession.state.value)) {
                    message = EditorMessage.SAVE_CONFLICT
                }
                saved
            }
        }
    }
    fun startCountdown(durationMillis: Long) = timing.startCountdown(durationMillis)
    fun pauseCountdown() = timing.pauseCountdown()
    fun resumeCountdown() = timing.resumeCountdown()
    fun cancelCountdown() = timing.cancelCountdown()
    fun setReminder(at: Long) = timing.setReminder(at)
    fun reportReminderNotificationsDisabled() = timing.reportReminderNotificationsDisabled()
    fun clearReminder() = timing.clearReminder()
    private fun cancelCountdownAlarm() = timing.cancelCountdownAlarm()
    private val protection = EditorTaskProtection(app, db, viewModelScope, saveMutex,
        object : EditorProtectionParent {
            override val editable get() = editorAccessible(ProtectionSession.state.value)
            override val task get() = isTask
            override val isProtected: Boolean get() = this@NoteEditorViewModel.isProtected
            override val noteId get() = currentNoteId
            override val syncId get() = this@NoteEditorViewModel.syncId
            override suspend fun flush() = saveDocument(force = true)
            override fun denied() { accessDenied = true }
            override fun changed(record: PasswordRecord?, beforeVersion: Long, timestamp: Long) {
                this@NoteEditorViewModel.isProtected = record != null; passwordHash = record?.hash; passwordSalt = record?.salt
                lastSavedNote = lastSavedNote?.let { saved -> saved.copy(isProtected = isProtected, passwordHash = passwordHash,
                    passwordSalt = passwordSalt, updatedAt = if (saved.updatedAt == beforeVersion) timestamp else saved.updatedAt, dirty = true) }
            }
            override fun converted(note: NoteEntity) = applyTaskConversion(note)
            override fun failed() { message = EditorMessage.SAVE_FAILED }
        })
    val taskProtectionBusy get() = protection.busy
    fun protectTask(password: String) { if (!isClosing) protection.protect(password) }
    fun removeTaskProtection(password: String, onResult: (Boolean) -> Unit) {
        if (isClosing) onResult(false) else protection.remove(password, onResult)
    }
    fun cancelTaskProtection() = protection.cancel()
    fun lockTask() {
        protection.cancel()
        document.clearHistory()
        ProtectionSession.lockTask(syncId)
    }

    fun clearMessage() {
        message = null
    }

    fun assignNotebook(notebook: NotebookEntity?) {
        if (isDiaryEntry || (notebook != null && !NotebookTarget(notebook.id, notebook.syncId)
                .allows(notebook, ProtectionSession.state.value)) || !loaded || accessDenied || isClosing) return
        notebookId = notebook?.id
        notebookName = notebook?.name
        updateNotebookTarget(notebook)
        drawingDraftParent = notebook
        notebookChoiceDirty = true
        notebookChoiceVersion++
        viewModelScope.launch {
            try { saveNow() }
            catch (error: Exception) {
                if (error is CancellationException) throw error
                message = if (error is EditorSaveConflict) EditorMessage.SAVE_CONFLICT else EditorMessage.SAVE_FAILED
            }
        }
    }

    private val tags = EditorTags(db, viewModelScope, saveMutex, object : EditorTagsParent {
        override val editable get() = editorReadable(ProtectionSession.state.value)
        override val noteId get() = currentNoteId
        override val syncId get() = this@NoteEditorViewModel.syncId
        override suspend fun flush() = saveNow(force = true)
        override fun changed(names: List<String>, beforeVersion: Long, version: Long) {
            noteTags = names; adoptMetadataVersion(beforeVersion, version)
        }
        override fun failed() { message = EditorMessage.SAVE_FAILED }
    })
    fun addTag(name: String) = tags.change(name, add = true)
    fun removeTag(name: String) = tags.change(name, add = false)

    // ---------- Вложения (Этап 3) ----------

    fun startAudioRecording() { if (editorReadable(ProtectionSession.state.value)) media.startAudioRecording() }
    fun attach(uri: Uri) { if (editorReadable(ProtectionSession.state.value)) media.attach(uri) }
    fun attachFile(uri: Uri) { if (editorReadable(ProtectionSession.state.value)) media.attachFiles(listOf(uri)) }
    fun cancelFileImport() = media.cancelFileImport()
    suspend fun openFile(attachment: AttachmentEntity): Intent? =
        if (editorReadable(ProtectionSession.state.value)) media.openFile(attachment) else null
    suspend fun saveFileCopy(attachmentId: String, uri: Uri): Boolean =
        editorReadable(ProtectionSession.state.value) && media.saveFileCopy(attachmentId, uri)
    suspend fun prepareCameraCapture(): Uri? = if (editorReadable(ProtectionSession.state.value)) media.prepareCameraCapture() else null
    fun finishCameraCapture(success: Boolean) = media.finishCameraCapture(success)
    suspend fun savePhotoSize(photo: AttachmentEntity, requested: PhotoDisplaySize): Boolean = media.savePhotoSize(photo, requested)
    fun removeAttachment(attachment: AttachmentEntity) = media.removeAttachment(attachment)

    private fun adoptMetadataVersion(beforeVersion: Long, version: Long) {
        val saved = lastSavedNote ?: return
        // Only this exact saved document may adopt its own relation revision; a peer edit stays stale.
        if (saved.updatedAt == beforeVersion && version != beforeVersion) {
            lastSavedNote = saved.copy(updatedAt = version, dirty = true)
        }
    }
    private suspend fun accessibleParent(): NoteEntity? {
        val current = noteDao.getById(currentNoteId) ?: return null
        return current.takeIf { it.syncId == syncId && !it.isDeleted && !it.isPurged && NoteActions(app, db).canAccess(it) }
    }
    // ---------- Напоминания (Этап 3) ----------

    // ---------- Удаление / выход ----------

    suspend fun discardIfEmptyOnExit() = saveMutex.withLock {
        if (loaded && createdHere && !deleted && !accessDenied && title.isBlank() && contentField.text.isBlank() && !hasTables && !hasSubtasks && !hasDrawing && reminderAt == null && taskDueAt == null && exists) {
            withContext(NonCancellable) {
                db.withTransaction {
                    val fresh = accessibleParent() ?: return@withTransaction
                    if (fresh.title.isBlank() && fresh.content.isBlank() && fresh.tablesData.isBlank() && fresh.reminderAt == null && fresh.taskDueAt == null &&
                        fresh.taskElapsedMillis <= 0 && fresh.taskTimerStartedAt == null && fresh.taskCountdownMillis <= 0 && fresh.taskCountdownEndAt == null &&
                        attachmentDao.countByNoteId(currentNoteId) == 0 && db.subtaskDao().get(currentNoteId).isEmpty() && db.drawingDao().get(currentNoteId) == null) {
                        noteDao.softDelete(currentNoteId); deleted = true
                    }
                }
            }
        }
        document.clearHistory()
    }

    suspend fun deleteNow(): Long = saveMutex.withLock {
        withContext(NonCancellable) {
            val current = if (exists) accessibleParent() else null
            val deletedId = if (current == null) -1L else {
                // The general list must never act on Journal rows; this explicitly authorized
                // editor supplies the fresh private parent, rechecked inside NoteActions' transaction.
                val diaryId = current.notebookId?.let { db.notebookDao().getById(it) }?.takeIf { it.isDiary }?.id
                val changed = NoteActions(app, db).apply(setOf(currentNoteId), NoteActions.Action.TRASH, mapOf(currentNoteId to syncId), diaryId)
                if (changed > 0) currentNoteId else -1L
            }
            if (deletedId > 0 && dayKey != null) CalendarWidgetProvider.refreshAll(app)
            deleted = true
            document.clearHistory()
            deletedId
        }
    }

    override fun onCleared() {
        com.notessync.app.sync.core.SyncWorkGate.releaseAfter(automaticPause) { saveMutex.withLock { } }
        media.close()
        document.releaseHistory()
        super.onCleared()
    }
}
