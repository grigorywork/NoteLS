package com.notessync.app.ui.board

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.notessync.app.data.board.ObjectBoardStore
import com.notessync.app.data.board.BoardTemplateStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.i18n.uiText
import com.notessync.app.notes.board.BoardPayload
import com.notessync.app.notes.board.BoardPayloads
import com.notessync.app.notes.board.BoardPlacement
import com.notessync.app.notes.board.ObjectBoard
import com.notessync.app.notes.board.QueueTarget
import com.notessync.app.notes.board.applyTemplate
import com.notessync.app.notes.board.moveInQueue
import com.notessync.app.notes.board.boardFactOrder
import com.notessync.app.notes.board.stableTemplateColumnIds
import com.notessync.app.security.ProtectionState
import com.notessync.app.security.visibleNotes
import com.notessync.app.ui.notes.NoteSort
import com.notessync.app.ui.notes.NotesViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
internal fun NotebookBoardPane(
    owner: NotebookEntity,
    database: AppDatabase,
    store: ObjectBoardStore,
    model: NotesViewModel,
    notebooks: List<NotebookEntity>,
    protection: ProtectionState,
    search: String,
    sort: NoteSort,
    deadlineNow: Long,
    active: () -> Boolean,
    onDeadlineChanged: (Long?) -> Unit,
    onError: () -> Unit,
    onCreate: (String?, Boolean) -> Unit,
    onOpen: (NoteCardEntry, Boolean) -> Unit,
    onDuplicate: (NoteCardEntry) -> Unit,
    onComplete: (NoteCardEntry) -> Unit,
    onMoveCompleted: (NoteCardEntry, String?) -> Unit,
    objectId: String? = null,
    showList: Boolean = false,
    onMoveToObject: ((NoteCardEntry) -> Unit)? = null,
    snackbar: SnackbarHostState? = null
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val templates = remember(database, context) { BoardTemplateStore(context, database) }
    var showTemplates by remember(owner.syncId, objectId, showList) { mutableStateOf(false) }
    var showAnalytics by remember(owner.syncId, objectId, showList) { mutableStateOf(false) }
    val currentActive by rememberUpdatedState(active)
    val reportDeadline by rememberUpdatedState(onDeadlineChanged)
    val boardFlow = remember(owner.id, owner.syncId, objectId, protection, showList) {
        val payload = if (showList) {
            flowOf(null)
        } else if (objectId == null) {
            database.objectBoardDao().observe(owner.id, owner.syncId).map { it?.payload }
        } else {
            database.notebookObjectDao().observeBoard(owner.id, owner.syncId, objectId, owner.id in protection.notebookIds)
        }
        payload.distinctUntilChanged().map { raw ->
            raw?.let { BoardPayloads.decode(it) } ?: BoardPayload.Editable(ObjectBoard())
        }.flowOn(Dispatchers.Default)
    }
    val payload by boardFlow.collectAsStateWithLifecycle(null, context = Dispatchers.Main.immediate)
    val cardsFlow = remember(owner.id, owner.syncId, objectId, search, sort, protection, showList) {
        model.boardCards(owner, search, sort, protection, objectId, tasksOnly = showList)
    }
    val boardCards = if (payload is BoardPayload.Unsupported) emptyList()
        else cardsFlow.collectAsStateWithLifecycle(emptyList(), context = Dispatchers.Main.immediate).value
    val queueChangedText = uiText("Порядок очереди изменён")
    val undoText = uiText("Отменить")
    suspend fun edit(card: NoteCardEntry?, change: BoardEdit): Boolean {
        val success = try {
            store.edit(owner, { currentActive() }, card, objectId, change)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            false
        }
        if (!success && currentActive()) onError()
        return success
    }
    suspend fun reorder(card: NoteCardEntry, column: String, target: QueueTarget) {
        var oldPlacement: BoardPlacement? = null
        var newPlacement: BoardPlacement? = null
        val success = edit(card) { board, revision ->
            val updated = board.moveInQueue(card.syncId, column, target, revision)
            if (updated != board) {
                oldPlacement = board.placements[card.syncId]
                newPlacement = updated.placements[card.syncId]
            }
            updated
        }
        val applied = newPlacement
        if (!success || applied == null || snackbar == null || !currentActive()) return
        snackbar.currentSnackbarData?.takeIf { it.visuals.message == queueChangedText }?.dismiss()
        if (snackbar.showSnackbar(queueChangedText, actionLabel = undoText) == SnackbarResult.ActionPerformed) {
            edit(card) { current, revision ->
                if (current.placements[card.syncId] != applied) return@edit current
                val old = oldPlacement
                if (old?.columnId != null && !old.deleted && current.columns[old.columnId]?.deleted != false) return@edit current
                val restore = if (old == null || old.deleted) {
                    BoardPlacement(card.syncId, null, 0, revision, deleted = true)
                } else old.copy(revision = revision)
                current.putPlacement(restore)
            }
        }
    }
    when (val currentPayload = payload) {
        is BoardPayload.Editable -> {
            val cards = remember(boardCards, notebooks, protection) { visibleNotes(boardCards, notebooks, protection) }
            val nextDeadline = remember(cards, deadlineNow) {
                cards.asSequence().filter { it.isTask && !it.isCompleted }.mapNotNull { it.taskDueAt }
                    .filter { it >= deadlineNow }.minOrNull()
            }
            DisposableEffect(owner.syncId, objectId) { onDispose { reportDeadline(null) } }
            LaunchedEffect(owner.syncId, objectId, nextDeadline) { reportDeadline(nextDeadline) }
            if (showList) NotebookObjectTasks(cards, { onOpen(it, false) }, onComplete, onCreate = { onCreate(null, true) },
                onMove = onMoveToObject)
            else ObjectBoardView(currentPayload.board, cards,
                edit = { card, change -> scope.launch { edit(card, change) } },
                onCreate = onCreate, onOpen = { onOpen(it, true) }, onDuplicate = onDuplicate,
                onOpenFull = { onOpen(it, false) },
                onComplete = onComplete, onMoveCompleted = onMoveCompleted,
                onTimer = { model.toggleBoardTimer(owner, it, objectId) { currentActive() } },
                onCountdown = { card, command -> model.editBoardCountdown(owner, card, command, objectId) { currentActive() } },
                onMoveToObject = onMoveToObject,
                onQueueMove = { card, column, target -> scope.launch { reorder(card, column, target) } },
                onTemplates = { showTemplates = true },
                onAnalytics = { showAnalytics = true },
                deadlineNow = deadlineNow)
            if (showTemplates && !showList && currentActive()) {
                val flow = remember(templates) { templates.observe() }
                val items by flow.collectAsStateWithLifecycle(emptyList(), context = Dispatchers.Main.immediate)
                BoardTemplatesDialog(
                    currentPayload.board, items, dismiss = { showTemplates = false },
                    save = { previous, name, columns ->
                        val saved = try {
                            templates.save(previous, name, columns) { currentActive() }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            false
                        }
                        if (!saved && currentActive()) onError()
                        saved
                    },
                    apply = { template, preview, destinations ->
                        var mapped = false
                        val saved = edit(null) { board, revision ->
                            val newIds = board.stableTemplateColumnIds(owner.syncId, objectId, template, preview)
                            val updated = board.applyTemplate(template, preview, destinations, newIds, revision)
                            mapped = updated != null
                            updated ?: board
                        }
                        if (saved && !mapped && currentActive()) onError()
                        saved && mapped
                    }
                )
            }
            if (showAnalytics && !showList && currentActive()) {
                val analysisCards = if (search.isBlank()) cards else {
                    val flow = remember(owner.id, owner.syncId, objectId, sort, protection) {
                        model.boardCards(owner, "", sort, protection, objectId, tasksOnly = true)
                    }
                    val rows by flow.collectAsStateWithLifecycle(emptyList(), context = Dispatchers.Main.immediate)
                    remember(rows, notebooks, protection) { visibleNotes(rows, notebooks, protection) }
                }
                val factsFlow = remember(owner.id, owner.syncId, objectId, protection) { store.observeFacts(owner, objectId, protection) }
                val storedFacts by factsFlow.collectAsStateWithLifecycle(null, context = Dispatchers.Main.immediate)
                val inlineFacts = currentPayload.board.facts
                val facts = remember(storedFacts, inlineFacts) {
                    storedFacts?.let { values ->
                        val merged = inlineFacts.toMutableMap()
                        for (value in values) {
                            val previous = merged[value.key]
                            if (previous == null || boardFactOrder.compare(value, previous) > 0) merged[value.key] = value
                        }
                        merged
                    }
                }
                BoardAnalyticsDialog(currentPayload.board, analysisCards, facts, dismiss = { showAnalytics = false }) {
                        task, stage, expected, date, recipient, comment ->
                    try {
                        store.saveFact(owner, { currentActive() }, task, objectId, stage.id, expected, date, recipient, comment)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        false
                    }
                }
            }
        }
        is BoardPayload.Unsupported -> Text(uiText("Для просмотра доски обновите NoteLS"), Modifier.padding(16.dp))
        null -> Unit
    }
}
