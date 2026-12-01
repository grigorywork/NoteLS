package com.notessync.app.ui.board

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.notessync.app.data.board.ObjectBoardStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.i18n.uiText
import com.notessync.app.notes.board.BoardPayload
import com.notessync.app.notes.board.BoardPayloads
import com.notessync.app.notes.board.ObjectBoard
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
    onOpen: (NoteCardEntry) -> Unit,
    onDuplicate: (NoteCardEntry) -> Unit,
    onComplete: (NoteCardEntry) -> Unit,
    onMoveCompleted: (NoteCardEntry, String?) -> Unit,
    objectId: String? = null,
    showList: Boolean = false,
    onMoveToObject: ((NoteCardEntry) -> Unit)? = null
) {
    val scope = rememberCoroutineScope()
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
    val payload by boardFlow.collectAsStateWithLifecycle(null)
    val cardsFlow = remember(owner.id, owner.syncId, objectId, search, sort, protection) {
        model.boardCards(owner, search, sort, protection, objectId)
    }
    val boardCards = if (payload is BoardPayload.Unsupported) emptyList()
        else cardsFlow.collectAsStateWithLifecycle(emptyList()).value
    suspend fun edit(card: NoteCardEntry?, change: BoardEdit) {
        val success = try {
            store.edit(owner, { currentActive() }, card, objectId, change)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            false
        }
        if (!success && currentActive()) onError()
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
            if (showList) NotebookObjectTasks(cards, onOpen, onComplete, onCreate = { onCreate(null, true) },
                onMove = onMoveToObject)
            else ObjectBoardView(currentPayload.board, cards,
                edit = { card, change -> scope.launch { edit(card, change) } },
                onCreate = onCreate, onOpen = onOpen, onDuplicate = onDuplicate,
                onComplete = onComplete, onMoveCompleted = onMoveCompleted,
                onTimer = { model.toggleBoardTimer(owner, it, objectId) { currentActive() } },
                onCountdown = { card, command -> model.editBoardCountdown(owner, card, command, objectId) { currentActive() } },
                onMoveToObject = onMoveToObject,
                deadlineNow = deadlineNow)
        }
        is BoardPayload.Unsupported -> Text(uiText("Для просмотра доски обновите NoteLS"), Modifier.padding(16.dp))
        null -> Unit
    }
}
