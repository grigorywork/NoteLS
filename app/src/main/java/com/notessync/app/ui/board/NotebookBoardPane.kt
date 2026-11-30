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
import com.notessync.app.security.ProtectionState
import com.notessync.app.security.visibleNotes
import com.notessync.app.ui.notes.NoteSort
import com.notessync.app.ui.notes.NotesViewModel
import kotlinx.coroutines.CancellationException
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
    onError: () -> Unit,
    onCreate: (String?, Boolean) -> Unit,
    onOpen: (NoteCardEntry) -> Unit,
    onDuplicate: (NoteCardEntry) -> Unit,
    onComplete: (NoteCardEntry) -> Unit,
    onMoveCompleted: (NoteCardEntry, String?) -> Unit
) {
    val scope = rememberCoroutineScope()
    val currentActive by rememberUpdatedState(active)
    val boardFlow = remember(owner.id, owner.syncId) { database.objectBoardDao().observe(owner.id, owner.syncId) }
    val row by boardFlow.collectAsStateWithLifecycle(null)
    val payload = remember(row) { row?.let { BoardPayloads.decode(it.payload) } }
    suspend fun edit(card: NoteCardEntry?, enable: Boolean, change: BoardEdit) {
        val success = try {
            store.edit(owner, { currentActive() }, card, enable, change)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            false
        }
        if (!success && currentActive()) onError()
    }
    LaunchedEffect(owner.id, owner.syncId) {
        if (row == null) edit(null, true) { board, _ -> board }
    }
    when (payload) {
        is BoardPayload.Editable -> {
            val cardsFlow = remember(owner.id, owner.syncId, search, sort, protection) { model.boardCards(owner, search, sort, protection) }
            val boardCards by cardsFlow.collectAsStateWithLifecycle(emptyList())
            val cards = visibleNotes(boardCards, notebooks, protection, false).filter { it.notebookId == owner.id }
            ObjectBoardView(payload.board, cards,
                edit = { card, change -> scope.launch { edit(card, false, change) } },
                onCreate = onCreate, onOpen = onOpen, onDuplicate = onDuplicate,
                onComplete = onComplete, onMoveCompleted = onMoveCompleted,
                onTimer = { model.toggleBoardTimer(owner, it) { currentActive() } },
                onCountdown = { card, command -> model.editBoardCountdown(owner, card, command) { currentActive() } },
                deadlineNow = deadlineNow)
        }
        is BoardPayload.Unsupported -> Text(uiText("Для просмотра доски обновите NoteLS"), Modifier.padding(16.dp))
        null -> Unit
    }
}
