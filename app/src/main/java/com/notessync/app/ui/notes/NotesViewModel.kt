package com.notessync.app.ui.notes

import com.notessync.app.data.local.model.nextChangeTimestamp

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.room.withTransaction
import com.notessync.app.notes.actions.NoteActions
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.model.*
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.entity.TagEntity
import com.notessync.app.reminders.ReminderScheduler
import com.notessync.app.security.PasswordProtector
import com.notessync.app.security.PasswordRecord
import com.notessync.app.security.ProtectionSession
import com.notessync.app.security.ProtectionState
import com.notessync.app.ui.board.BoardCountdown
import com.notessync.app.ui.tasks.TaskCompletion
import com.notessync.app.ui.tasks.TaskTimer
import com.notessync.app.widget.CalendarWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.distinctUntilChanged
import com.notessync.app.ui.tasks.*
import com.notessync.app.settings.NotesLayout
import com.notessync.app.settings.SettingsRepository
import java.time.ZoneId
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

enum class NoteSort { BY_DATE, BY_NAME, BY_DUE }

sealed interface NoteFilter {
    data object Trash : NoteFilter
    data object All : NoteFilter
    data object Tasks : NoteFilter
    data object Completed : NoteFilter
    data object Unfinished : NoteFilter
    data object Overdue : NoteFilter
    data object Favorites : NoteFilter
    data class Notebook(val id: Long, val name: String) : NoteFilter
    data class Tag(val name: String) : NoteFilter
}

internal data class NotesQueryKey(
    val search: String,
    val filter: NoteFilter,
    val sort: NoteSort,
    val protection: ProtectionState,
    val tasks: TaskFilters = TaskFilters(),
    val clock: Long = 0,
    val zone: String = ZoneId.systemDefault().id,
    val session: Long = 0,
    val archiveCompleted: Boolean = false,
    val compact: Boolean = false
)
internal data class NotesResult(val key: NotesQueryKey, val notes: List<NoteCardEntry>)
internal data class LockedTasksScope(val filter: NoteFilter, val archiveCompleted: Boolean,
    val session: Long, val protection: ProtectionState)
internal data class LockedTasksResult(val scope: LockedTasksScope, val targets: List<TaskUnlockTarget>)
internal fun NoteFilter.isUnfinished() = this == NoteFilter.Unfinished || this == NoteFilter.Overdue

@OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.FlowPreview::class)
class NotesViewModel @JvmOverloads constructor(
    application: Application,
    internal val taskTimeSource: () -> Long = System::currentTimeMillis
) : AndroidViewModel(application) {

    private val db = AppDatabase.get(application)
    private val noteDao = db.noteDao()
    private val notebookDao = db.notebookDao()
    private val tagDao = db.tagDao()
    private val settings = SettingsRepository.get(application).state
    private val cardSettings = settings.map { it.archiveCompletedTasks to (it.notesLayout == NotesLayout.COMPACT) }.distinctUntilChanged()
    private val archiveSetting = cardSettings.map { it.first }.distinctUntilChanged()
    val biometrics = com.notessync.app.security.biometrics.NotebookBiometricController(viewModelScope, db,
        com.notessync.app.security.biometrics.AndroidNotebookBiometricVault.get(application))

    internal val taskPasswords = com.notessync.app.security.TaskPasswordController(viewModelScope, db)
    internal val listProtection = com.notessync.app.security.ListTaskProtection(application, db, viewModelScope)
    fun cancelAuthentication() { biometrics.cancel(); taskPasswords.cancel(); listProtection.cancel() }

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _filter = MutableStateFlow<NoteFilter>(NoteFilter.All)
    val filter: StateFlow<NoteFilter> = _filter.asStateFlow()

    private val _sort = MutableStateFlow(NoteSort.BY_DATE)
    val sort: StateFlow<NoteSort> = _sort.asStateFlow()

    val notebooks: StateFlow<List<NotebookEntity>> = notebookDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val tags: StateFlow<List<TagEntity>> = tagDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _taskFilters = MutableStateFlow(TaskFilters())
    val taskFilters = _taskFilters.asStateFlow()
    private val _taskClock = MutableStateFlow(taskTimeSource())
    val taskClock = _taskClock.asStateFlow()
    private val _listSession = MutableStateFlow(0L)
    val listSession = _listSession.asStateFlow()
    var listSessionValue by mutableLongStateOf(0L)
        private set
    @androidx.annotation.MainThread
    fun markListHidden() {
        // Publish the observable UI guard before allowing a query for this generation.
        listSessionValue += 1
        _listSession.value = listSessionValue
    }
    private val queryKeys = combine(
        combine(_query, _filter, _sort, ProtectionSession.state) { search, filter, sort, protection ->
            NotesQueryKey(search, filter, sort, protection)
        }, _taskFilters, _taskClock, _listSession, cardSettings
    ) { key, tasks, clock, session, display -> key.copy(tasks = if (key.filter.isUnfinished()) tasks else TaskFilters(),
        clock = if (key.filter.isUnfinished()) clock else 0, zone = ZoneId.systemDefault().id, session = session,
        archiveCompleted = display.first, compact = display.second) }
        .distinctUntilChanged()

    internal val results: StateFlow<NotesResult?> = queryKeys.debounce(300)
        .flatMapLatest { key ->
            noteDao.rawCards(buildCardQuery(key.search, key.filter, key.sort, key.protection.notebookIds,
                key.protection.taskSyncIds, key.tasks, key.clock, ZoneId.of(key.zone), key.archiveCompleted,
                key.compact)).map { NotesResult(key, it) }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 0, replayExpirationMillis = 0), null)
    val nextTaskDue: StateFlow<Long?> = queryKeys.map { key -> if (key.compact) key.copy(compact = false) else key }
        .distinctUntilChanged().debounce(300).flatMapLatest { key ->
        if (!key.filter.isUnfinished()) flowOf(null)
        else noteDao.observeNextTaskDue(buildNextTaskDueQuery(key.search, key.protection.notebookIds,
            key.protection.taskSyncIds, key.tasks, key.clock, ZoneId.of(key.zone)))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 0, replayExpirationMillis = 0), null)

    internal fun boardCards(owner: NotebookEntity, search: String, sort: NoteSort,
        session: ProtectionState, objectId: String? = null, tasksOnly: Boolean = false): Flow<List<NoteCardEntry>> {
        val query = buildBoardCardQuery(owner, search, sort, session, objectId, tasksOnly)
        val flow = if (objectId == null) noteDao.rawBoardCards(query) else noteDao.rawObjectCards(query)
        return flow.distinctUntilChanged().flowOn(Dispatchers.Default)
    }

    fun chooseTaskFilters(value: TaskFilters) { _taskFilters.value = value.normalized() }
    fun refreshTaskClock() { _taskClock.value = taskTimeSource() }

    // One metadata query for first photos, not one query per visible card or all image bytes.
    val firstPhotos = db.attachmentDao().observeFirstPhotos()
        .map { photos -> photos.associateBy { it.noteId } }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 0, replayExpirationMillis = 0), emptyMap())

    internal val lockedResults: StateFlow<LockedTasksResult?> = combine(
        ProtectionSession.state, _filter, archiveSetting, _listSession, _query.map(String::isBlank).distinctUntilChanged()
    ) { protection, filter, archive, session, blankSearch ->
        val visible = when (filter) {
            NoteFilter.All, NoteFilter.Tasks, NoteFilter.Completed, NoteFilter.Trash, is NoteFilter.Notebook -> true
            else -> false
        }
        if (visible && blankSearch) LockedTasksScope(filter, archive, session, protection) else null
    }.flatMapLatest { key ->
        if (key == null) return@flatMapLatest flowOf(null)
        val completed = when (key.filter) {
            NoteFilter.Completed -> true
            NoteFilter.Trash -> null
            else -> if (key.archiveCompleted) false else null
        }
        noteDao.rawLockedTaskTargets(buildLockedTaskTargetsQuery(
            key.protection.notebookIds, key.protection.taskSyncIds, key.filter == NoteFilter.Trash,
            completed, (key.filter as? NoteFilter.Notebook)?.id
        )).map { LockedTasksResult(key, it) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 0, replayExpirationMillis = 0), null)

    fun onQueryChange(value: String) { _query.value = value }
    fun selectFilter(value: NoteFilter) { refreshTaskClock(); _filter.value = value }
    fun selectSort(value: NoteSort) { _sort.value = value }

    fun createNotebook(name: String) {
        viewModelScope.launch { notebookDao.upsert(NotebookEntity(name = name.trim())) }
    }

    fun renameNotebook(notebook: NotebookEntity, name: String) {
        viewModelScope.launch {
            db.withTransaction {
                val fresh = notebookDao.getById(notebook.id) ?: return@withTransaction
                if (fresh.isDiary || fresh.isDeleted || fresh.syncId != notebook.syncId || !ProtectionSession.isUnlocked(fresh)) return@withTransaction
                notebookDao.update(fresh.copy(name = name.trim(), updatedAt = nextChangeTimestamp(fresh.updatedAt), dirty = true))
            }
        }
    }

    fun protectNotebook(notebook: NotebookEntity, password: String) {
        biometrics.cancel()
        if (!viewModelScope.isActive) return
        val authorization = ProtectionSession.notebookAuthentication(notebook.id)
        if (!authorization.isCurrent()) return
        viewModelScope.launch {
            try {
                val record = withContext(Dispatchers.Default) { PasswordProtector.create(password) }
                val committed = db.withTransaction {
                    val fresh = notebookDao.getById(notebook.id) ?: return@withTransaction false
                    if (!authorization.isCurrent() || fresh.isDiary || fresh.isDeleted || fresh.isProtected ||
                        fresh.syncId != notebook.syncId) return@withTransaction false
                    notebookDao.update(fresh.copy(isProtected = true, passwordHash = record.hash, passwordSalt = record.salt,
                        updatedAt = nextChangeTimestamp(fresh.updatedAt), dirty = true))
                    true
                }
                if (committed) CalendarWidgetProvider.refreshAll(getApplication(), restore = true)
                // Publish access only after the credential write commits, with a fresh owner check.
                if (committed && authorization.isCurrent()) db.withTransaction {
                    val fresh = notebookDao.getById(notebook.id)
                    if (fresh != null && fresh.syncId == notebook.syncId && !fresh.isDiary && !fresh.isDeleted &&
                        fresh.isProtected && fresh.passwordHash == record.hash && fresh.passwordSalt == record.salt) {
                        withContext(Dispatchers.Main.immediate) { authorization.complete() }
                    }
                }
            } finally {
                authorization.close()
            }
        }.invokeOnCompletion { authorization.close() }
    }

    fun unlockNotebook(notebook: NotebookEntity, password: String, onResult: (Boolean) -> Unit) {
        biometrics.unlockPassword(notebook, password, onResult)
    }

    fun removeNotebookProtection(notebook: NotebookEntity, password: String, onResult: (Boolean) -> Unit) {
        biometrics.cancel()
        viewModelScope.launch {
            val fresh = notebookDao.getById(notebook.id)
            val expected = fresh?.passwordRecord()
            val verified = fresh?.syncId == notebook.syncId && verify(expected, password)
            val removed = db.withTransaction {
                val latest = notebookDao.getById(notebook.id)
                if (!verified || latest == null || latest.isDiary || latest.isDeleted || latest.syncId != notebook.syncId || latest.passwordRecord() != expected) false
                else {
                    notebookDao.update(latest.copy(isProtected = false, passwordHash = null, passwordSalt = null,
                        updatedAt = nextChangeTimestamp(latest.updatedAt), dirty = true))
                    ProtectionSession.lockNotebook(notebook.id)
                    true
                }
            }
            if (removed) {
                biometrics.revoke(notebook.syncId) {}
                CalendarWidgetProvider.refreshAll(getApplication())
            }
            onResult(removed)
        }
    }

    fun lockNotebook(notebook: NotebookEntity) {
        biometrics.cancel()
        ProtectionSession.lockNotebook(notebook.id)
    }

    fun unlockTask(note: NoteEntity, password: String, onResult: (Boolean) -> Unit) =
        unlockTask(note.id, note.syncId, note.isDeleted, password, onResult)

    fun unlockTask(id: Long, syncId: String, deleted: Boolean, password: String, onResult: (Boolean) -> Unit) =
        taskPasswords.unlock(id, syncId, deleted, password, onResult)

    private suspend fun verify(record: PasswordRecord?, password: String): Boolean {
        if (record == null) return false
        return withContext(Dispatchers.Default) { PasswordProtector.verify(password, record) }
    }

    /** Заметки блокнота не удаляются, а переходят в «Все заметки». */
    fun deleteNotebook(notebook: NotebookEntity) {
        biometrics.cancel()
        viewModelScope.launch {
            val removed = db.withTransaction {
                val fresh = notebookDao.getById(notebook.id) ?: return@withTransaction false
                if (fresh.isDiary || fresh.isDeleted || fresh.syncId != notebook.syncId || !ProtectionSession.isUnlocked(fresh)) return@withTransaction false
                noteDao.clearNotebook(fresh.id)
                notebookDao.softDelete(fresh.id)
                true
            }
            if (removed) {
                ProtectionSession.lockNotebook(notebook.id)
                biometrics.revoke(notebook.syncId) {}
                if ((_filter.value as? NoteFilter.Notebook)?.id == notebook.id) _filter.value = NoteFilter.All
            }
        }
    }

    override fun onCleared() { cancelAuthentication(); super.onCleared() }

    private val actions = NoteActions(application, db)

    suspend fun delete(note: NoteListEntry): Int = actions.apply(setOf(note.id), NoteActions.Action.TRASH, mapOf(note.id to note.syncId))
    suspend fun restore(noteId: Long, syncId: String? = null) {
        actions.apply(setOf(noteId), NoteActions.Action.RESTORE, syncId?.let { mapOf(noteId to it) })
    }
    suspend fun applyAction(ids: Set<Long>?, action: NoteActions.Action, identities: Map<Long, String>? = null): Int = actions.apply(ids, action, identities)

    fun toggleCompleted(note: NoteListEntry) {
        viewModelScope.launch {
            val changed = db.withTransaction {
                val fresh = noteDao.getById(note.id) ?: return@withTransaction false
                if (fresh.syncId != note.syncId || !fresh.isTask || fresh.isDeleted || fresh.isPurged || fresh.isCompleted != note.isCompleted || !actions.canAccess(fresh)) return@withTransaction false
                val updated = TaskCompletion.toggle(fresh)
                if (fresh.reminderAt != null || fresh.taskCountdownEndAt != null) com.notessync.app.reminders.AlarmReconciler.requireRecovery(getApplication())
                noteDao.update(updated)
                true
            }
            if (changed) {
                runCatching { com.notessync.app.reminders.AlarmReconciler.refreshNotes(getApplication(), db, setOf(note.id)) }
                CalendarWidgetProvider.refreshAll(getApplication())
            }
        }
    }

    fun toggleTaskTimer(note: NoteListEntry) {
        viewModelScope.launch {
            db.withTransaction {
                val fresh = noteDao.getById(note.id) ?: return@withTransaction
                if (fresh.syncId != note.syncId || !fresh.isTask || fresh.isDeleted || fresh.isPurged ||
                    (fresh.taskTimerStartedAt != null) != (note.taskTimerStartedAt != null) ||
                    !actions.canAccess(fresh) || (fresh.isCompleted && fresh.taskTimerStartedAt == null)) return@withTransaction
                val now = System.currentTimeMillis()
                val timer = TaskTimer.toggle(fresh.taskElapsedMillis, fresh.taskTimerStartedAt, now)
                noteDao.update(fresh.copy(taskElapsedMillis = timer.elapsedMillis, taskTimerStartedAt = timer.startedAt, updatedAt = nextChangeTimestamp(fresh.updatedAt, now), dirty = true))
            }
        }
    }

    internal fun toggleBoardTimer(owner: NotebookEntity, card: NoteCardEntry, objectId: String? = null,
        active: () -> Boolean) {
        viewModelScope.launch {
            db.withTransaction {
                val fresh = readBoardTask(owner, card, objectId, active) ?: return@withTransaction
                if (fresh.taskTimerStartedAt != card.taskTimerStartedAt ||
                    (fresh.isCompleted && fresh.taskTimerStartedAt == null)) return@withTransaction
                val now = System.currentTimeMillis()
                val timer = TaskTimer.toggle(fresh.taskElapsedMillis, fresh.taskTimerStartedAt, now)
                val applied = noteDao.setBoardStopwatch(fresh.id, fresh.syncId, owner.id, timer.elapsedMillis, timer.startedAt, now) == 1
                if (applied && fresh.isCompleted) noteDao.pauseSubtasks(fresh.id, now)
            }
        }
    }

    // Both board clocks run this check in the same transaction as their metadata-only write.
    private suspend fun readBoardTask(owner: NotebookEntity, card: NoteCardEntry, objectId: String?,
        active: () -> Boolean): TaskMetadataSnapshot? {
        val task = noteDao.getTaskMetadata(card.id) ?: return null
        val access = noteDao.getAccess(card.id) ?: return null
        val notebook = notebookDao.getById(owner.id) ?: return null
        if (objectId != null && !db.notebookObjectDao().isMember(owner.id, card.syncId, objectId)) return null
        val session = ProtectionSession.state.value
        return task.takeIf {
            active() && task.isTask && task.syncId == card.syncId && access.notebookId == owner.id &&
                notebook.isProtected == owner.isProtected && notebook.passwordHash == owner.passwordHash &&
                notebook.passwordSalt == owner.passwordSalt &&
                com.notessync.app.notes.NotebookTarget(owner.id, owner.syncId).allows(notebook, session) &&
                access.allowed(card.id, card.syncId, session)
        }
    }

    internal fun editBoardCountdown(
        owner: NotebookEntity,
        card: NoteCardEntry,
        command: BoardCountdown,
        objectId: String? = null,
        active: () -> Boolean
    ) {
        viewModelScope.launch {
            var acceptedTimer: com.notessync.app.reminders.AlarmReconciler.AcceptedTimer? = null
            val changed = db.withTransaction {
                val session = ProtectionSession.state.value
                val fresh = readBoardTask(owner, card, objectId, active) ?: return@withTransaction false
                if (fresh.isCompleted || fresh.taskCountdownEndAt != card.taskCountdownEndAt ||
                    fresh.taskCountdownMillis != card.taskCountdownMillis) return@withTransaction false

                val now = System.currentTimeMillis()
                val endAt = fresh.taskCountdownEndAt
                val newDeadline = (command as? BoardCountdown.StartUntil)?.takeIf { it.setDeadline }?.at
                if (!TaskDeadlines.valid(newDeadline)) return@withTransaction false
                val (remaining, target) = when (command) {
                    is BoardCountdown.Start -> {
                        val duration = command.durationMillis
                        if (duration <= 0 || duration > Long.MAX_VALUE - now) return@withTransaction false
                        duration to now + duration
                    }
                    is BoardCountdown.StartUntil -> {
                        if (command.at <= now) return@withTransaction false
                        TaskTimer.countdownRemaining(0L, command.at, now) to command.at
                    }
                    BoardCountdown.Toggle -> {
                        if (endAt != null) TaskTimer.countdownRemaining(fresh.taskCountdownMillis, endAt, now) to null
                        else {
                            val duration = fresh.taskCountdownMillis
                            if (duration <= 0 || duration > Long.MAX_VALUE - now) return@withTransaction false
                            duration to now + duration
                        }
                    }
                    BoardCountdown.Clear -> 0L to null
                }
                if (remaining == fresh.taskCountdownMillis && target == endAt &&
                    (newDeadline == null || newDeadline == card.taskDueAt)) return@withTransaction false
                com.notessync.app.reminders.AlarmReconciler.requireRecovery(getApplication())
                if (!active() || ProtectionSession.state.value !== session ||
                    (command is BoardCountdown.StartUntil && command.at <= System.currentTimeMillis())) return@withTransaction false
                val saved = noteDao.setBoardCountdown(card.id, card.syncId, owner.id, remaining, target, now, card.taskDueAt, newDeadline) == 1
                if (saved && command is BoardCountdown.StartUntil) {
                    acceptedTimer = com.notessync.app.reminders.AlarmReconciler.AcceptedTimer(card.id, card.syncId, command.at)
                }
                saved
            }
            if (changed) com.notessync.app.reminders.AlarmReconciler.refreshNotes(getApplication(), db, setOf(card.id), acceptedTimer)
        }
    }

    companion object {
        /** Экранирование служебных символов LIKE (при ESCAPE '\\'). */
        internal fun escapeLike(raw: String): String =
            raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

        fun buildLockedTaskTargetsQuery(unlockedNotebookIds: Set<Long> = emptySet(), unlockedTaskIds: Set<String> = emptySet(),
            trash: Boolean = false, completed: Boolean? = null, notebookId: Long? = null
        ): SupportSQLiteQuery {
            val sql = StringBuilder(
                "SELECT notes.id, notes.syncId, notes.notebookId, notes.isDeleted FROM notes" +
                    " WHERE notes.isPurged = 0 AND notes.isDeleted = ${if (trash) 1 else 0}" +
                    " AND notes.isTask = 1 AND notes.isProtected = 1"
            )
            sql.append(" AND (notes.notebookId IS NULL OR notes.notebookId NOT IN (SELECT id FROM notebooks WHERE isDiary = 1))")
            val args = mutableListOf<Any>()
            notebookId?.let { sql.append(" AND notes.notebookId = ?"); args.add(it) }
            completed?.let { sql.append(" AND notes.isCompleted = ?"); args.add(if (it) 1 else 0) }
            if (unlockedTaskIds.isNotEmpty()) {
                sql.append(" AND notes.syncId NOT IN (${unlockedTaskIds.joinToString(",") { "?" }})")
                args.addAll(unlockedTaskIds)
            }
            sql.append(
                " AND (notes.notebookId IS NULL OR notes.notebookId NOT IN " +
                    "(SELECT id FROM notebooks WHERE isProtected = 1)"
            )
            if (unlockedNotebookIds.isNotEmpty()) {
                sql.append(" OR notes.notebookId IN (${unlockedNotebookIds.joinToString(",") { "?" }})")
                args.addAll(unlockedNotebookIds)
            }
            sql.append(") ORDER BY notes.updatedAt DESC, notes.id DESC")
            return SimpleSQLiteQuery(sql.toString(), args.toTypedArray())
        }

        /** Один SQL-запрос под фильтр + поиск + сортировку. Параметры только связанные. */
        fun buildQuery(search: String, filter: NoteFilter, sort: NoteSort,
            unlockedNotebookIds: Set<Long> = emptySet(), unlockedTaskIds: Set<String> = emptySet(),
            tasks: TaskFilters = TaskFilters(), now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault(),
            archiveCompleted: Boolean = false
        ): SupportSQLiteQuery = buildQueryInternal(search, filter, sort, unlockedNotebookIds, unlockedTaskIds, tasks, now, zone, false, archiveCompleted = archiveCompleted)

        fun buildCardQuery(search: String, filter: NoteFilter, sort: NoteSort,
            unlockedNotebookIds: Set<Long> = emptySet(), unlockedTaskIds: Set<String> = emptySet(),
            tasks: TaskFilters = TaskFilters(), now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault(),
            archiveCompleted: Boolean = false, compact: Boolean = false
        ): SupportSQLiteQuery = buildQueryInternal(search, filter, sort, unlockedNotebookIds, unlockedTaskIds, tasks, now, zone,
            false, if (compact) COMPACT_NOTE_CARD_COLUMNS else NOTE_CARD_COLUMNS, archiveCompleted)

        fun buildNextTaskDueQuery(search: String, unlockedNotebookIds: Set<Long> = emptySet(),
            unlockedTaskIds: Set<String> = emptySet(), tasks: TaskFilters = TaskFilters(),
            now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()
        ): SupportSQLiteQuery = buildQueryInternal(search, NoteFilter.Unfinished, NoteSort.BY_DUE,
            unlockedNotebookIds, unlockedTaskIds, tasks.copy(due = TaskDueFilter.ALL, running = false), now, zone, true)

        private fun buildQueryInternal(
            search: String,
            filter: NoteFilter,
            sort: NoteSort,
            unlockedNotebookIds: Set<Long> = emptySet(),
            unlockedTaskIds: Set<String>, tasks: TaskFilters, now: Long, zone: ZoneId, minimum: Boolean, cardColumns: String? = null,
            archiveCompleted: Boolean = false
        ): SupportSQLiteQuery {
            val projection = if (minimum) "MIN(notes.taskDueAt)" else cardColumns ?: "notes.*"
            val sql = StringBuilder("SELECT $projection FROM notes WHERE notes.isPurged = 0 AND notes.isDeleted = ${if (filter == NoteFilter.Trash) 1 else 0}")
            sql.append(" AND (notes.notebookId IS NULL OR notes.notebookId NOT IN (SELECT id FROM notebooks WHERE isDiary = 1))")
            val args = mutableListOf<Any>()
            when (filter) {
                NoteFilter.All, NoteFilter.Trash -> Unit
                NoteFilter.Tasks -> sql.append(" AND notes.isTask = 1")
                NoteFilter.Completed -> sql.append(" AND notes.isTask = 1 AND notes.isCompleted = 1")
                NoteFilter.Unfinished, NoteFilter.Overdue -> {
                    sql.append(" AND notes.isTask = 1 AND notes.isCompleted = 0")
                    val choices = tasks.normalized()
                    val due = if (filter == NoteFilter.Overdue) TaskDueFilter.OVERDUE else choices.due
                    when (due) {
                        TaskDueFilter.ALL -> Unit
                        TaskDueFilter.NONE -> sql.append(" AND notes.taskDueAt IS NULL")
                        TaskDueFilter.OVERDUE -> { sql.append(" AND notes.taskDueAt < ?"); args.add(now) }
                        TaskDueFilter.UPCOMING -> { sql.append(" AND notes.taskDueAt >= ?"); args.add(now) }
                        TaskDueFilter.TODAY -> {
                            val ranges = TaskDeadlines.dayRanges(now, zone)
                            sql.append(ranges.joinToString(separator = " OR ", prefix = " AND (", postfix = ")") { (from, until) ->
                                args.add(from)
                                args.add(until)
                                "(notes.taskDueAt >= ? AND notes.taskDueAt < ?)"
                            })
                        }
                    }
                    choices.priority?.let { sql.append(" AND notes.taskPriority = ?"); args.add(it) }
                    choices.notebookId?.let { id ->
                        if (id == 0L) sql.append(" AND notes.notebookId IS NULL")
                        else { sql.append(" AND notes.notebookId = ?"); args.add(id) }
                    }
                    choices.tagId?.let { id ->
                        sql.append(" AND EXISTS (SELECT 1 FROM note_tag_cross_ref JOIN tags ON tags.id = note_tag_cross_ref.tagId WHERE note_tag_cross_ref.noteId = notes.id AND tags.id = ? AND tags.isDeleted = 0)"); args.add(id)
                    }
                    // Этап 80: «Запущенные» — идёт секундомер или обратный отсчёт (пауза не считается).
                    if (choices.running) {
                        sql.append(" AND (notes.taskTimerStartedAt IS NOT NULL OR (notes.taskCountdownEndAt IS NOT NULL AND notes.taskCountdownEndAt > ?))")
                        args.add(now)
                    }
                }
                NoteFilter.Favorites -> sql.append(" AND notes.isFavorite = 1")
                is NoteFilter.Notebook -> {
                    sql.append(" AND notes.notebookId = ?")
                    args.add(filter.id)
                }
                is NoteFilter.Tag -> {
                    sql.append(
                        " AND notes.id IN (SELECT noteId FROM note_tag_cross_ref" +
                            " JOIN tags ON tags.id = note_tag_cross_ref.tagId WHERE tags.name = ?)"
                    )
                    args.add(filter.name)
                }
            }
            if (archiveCompleted && filter != NoteFilter.Trash && filter != NoteFilter.Completed && !filter.isUnfinished())
                sql.append(" AND (notes.isTask = 0 OR notes.isCompleted = 0)")
            sql.appendCardProtection(unlockedTaskIds, args)
            sql.append(
                " AND (notes.notebookId IS NULL OR notes.notebookId NOT IN " +
                    "(SELECT id FROM notebooks WHERE isProtected = 1)"
            )
            if (unlockedNotebookIds.isNotEmpty()) {
                sql.append(" OR notes.notebookId IN (${unlockedNotebookIds.joinToString(",") { "?" }})")
                args.addAll(unlockedNotebookIds)
            }
            sql.append(")")
            sql.appendCardSearch(search, args)
            if (minimum) { sql.append(" AND notes.taskDueAt >= ?"); args.add(now) }
            else sql.appendCardOrder(sort)
            return SimpleSQLiteQuery(sql.toString(), args.toTypedArray())
        }
    }
}

private fun NotebookEntity.passwordRecord(): PasswordRecord? {
    if (!isProtected || passwordHash == null || passwordSalt == null) return null
    return PasswordRecord(passwordHash, passwordSalt)
}
