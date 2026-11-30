package com.notessync.app.ui.board

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notessync.app.data.board.nextCardPosition
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.i18n.uiText
import com.notessync.app.notes.board.BoardColumn
import com.notessync.app.notes.board.BoardPlacement
import com.notessync.app.notes.board.BoardRevision
import com.notessync.app.notes.board.ObjectBoard
import java.util.UUID

internal typealias BoardEdit = (ObjectBoard, BoardRevision) -> ObjectBoard

@Composable
internal fun ObjectBoardView(
    board: ObjectBoard,
    notes: List<NoteCardEntry>,
    edit: (NoteCardEntry?, BoardEdit) -> Unit,
    onCreate: (String?) -> Unit,
    onOpen: (NoteCardEntry) -> Unit,
    onComplete: (NoteCardEntry) -> Unit,
    onTimer: (NoteCardEntry) -> Unit
) {
    val columns = remember(board) { board.visibleColumns() }
    val cards = remember(notes, board) {
        notes.filter { it.isTask }.groupBy { board.visibleColumnId(it.syncId) }
            .mapValues { (columnId, members) ->
                val indexed = members.associateBy { it.syncId }
                board.orderedNoteIds(indexed.keys, columnId).mapNotNull(indexed::get)
            }
    }
    val columnBounds = remember { mutableMapOf<String?, Rect>() }
    var dragPoint by remember { mutableStateOf<Offset?>(null) }
    val moveCard by rememberUpdatedState<(NoteCardEntry, String?) -> Unit>({ card, column -> move(card, column, edit) })
    var naming by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<BoardColumn?>(null) }
    var delete by remember { mutableStateOf<BoardColumn?>(null) }
    Column(Modifier.fillMaxSize()) {
        TextButton(onClick = { rename = null; naming = true }, modifier = Modifier.align(Alignment.End)) {
            Icon(Icons.Default.Add, null)
            Text(uiText("Колонка"))
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val columnWidth = (maxWidth - 36.dp).coerceIn(220.dp, 304.dp)
            LazyRow(
                Modifier.fillMaxSize().padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(listOf(null) + columns, key = { it?.id ?: "unassigned" }) { column ->
                    val columnId = column?.id
                    val orderedCards = cards[columnId].orEmpty()
                    DisposableEffect(columnId) {
                        onDispose { columnBounds.remove(columnId) }
                    }
                    Surface(
                        modifier = Modifier.width(columnWidth).fillMaxHeight().onGloballyPositioned {
                            columnBounds[columnId] = it.boundsInRoot()
                        },
                        shape = MaterialTheme.shapes.medium,
                        color = if (dragPoint?.let { columnBounds[columnId]?.contains(it) } == true)
                            MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Column(Modifier.padding(8.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(column?.name ?: uiText("Без колонки"), Modifier.weight(1f),
                                    style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                IconButton(onClick = { onCreate(columnId) }) {
                                    Icon(Icons.Default.Add, uiText("Новая задача"))
                                }
                                if (column != null) BoardMenu { BoardOption ->
                                    BoardOption(uiText("Переименовать")) { rename = column; naming = true }
                                    BoardOption(uiText("В начало")) { edit(null) { fresh, revision ->
                                        val current = fresh.columns[columnId]?.takeUnless { it.deleted } ?: return@edit fresh
                                        val minimum = fresh.visibleColumns().firstOrNull()?.position ?: 0L
                                        fresh.putColumn(current.copy(position = minimum.decrementPosition(), revision = revision))
                                    } }
                                    BoardOption(uiText("В конец")) { edit(null) { fresh, revision ->
                                        val current = fresh.columns[columnId]?.takeUnless { it.deleted } ?: return@edit fresh
                                        val maximum = fresh.visibleColumns().lastOrNull()?.position ?: 0L
                                        fresh.putColumn(current.copy(position = maximum.incrementPosition(), revision = revision))
                                    } }
                                    BoardOption(uiText("Удалить")) { delete = column }
                                }
                            }
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(orderedCards, key = { it.id }) { note ->
                                    key(note.syncId) {
                                        var origin by remember { mutableStateOf(Offset.Zero) }
                                        val latestNote by rememberUpdatedState(note)
                                        Card(
                                            onClick = { onOpen(note) },
                                            modifier = Modifier.onGloballyPositioned { origin = it.localToRoot(Offset.Zero) }
                                                .pointerInput(note.syncId, columnId) {
                                                    try {
                                                        detectDragGesturesAfterLongPress(
                                                            onDragStart = { dragPoint = origin + it },
                                                            onDragCancel = { dragPoint = null },
                                                            onDragEnd = {
                                                                val point = dragPoint
                                                                dragPoint = null
                                                                if (point != null) {
                                                                    val destination = columnBounds.entries.firstOrNull { point in it.value }
                                                                    if (destination != null && destination.key != columnId) {
                                                                        moveCard(latestNote, destination.key)
                                                                    }
                                                                }
                                                            }
                                                        ) { change, delta ->
                                                            change.consume()
                                                            dragPoint = dragPoint?.plus(delta)
                                                        }
                                                    } finally {
                                                        dragPoint = null
                                                    }
                                                }
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Checkbox(checked = note.isCompleted, onCheckedChange = { onComplete(note) })
                                                Text(note.title.ifBlank { uiText("Без названия") }, Modifier.weight(1f),
                                                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                                                BoardMenu { BoardOption ->
                                                    if (!note.isCompleted) BoardOption(uiText(
                                                        if (note.taskTimerStartedAt == null) "Запустить таймер" else "Остановить таймер"
                                                    )) { onTimer(note) }
                                                    BoardOption(uiText("В начало")) {
                                                        edit(note) { fresh, revision ->
                                                            val target = fresh.visibleColumnId(note.syncId)
                                                            val min = fresh.placements.values.filter {
                                                                !it.deleted && fresh.visibleColumnId(it.noteId) == target
                                                            }.minOfOrNull { it.position } ?: 0L
                                                            fresh.putPlacement(BoardPlacement(note.syncId, target, min.decrementPosition(), revision))
                                                        }
                                                    }
                                                    BoardOption(uiText("В конец")) {
                                                        move(note, columnId, edit)
                                                    }
                                                    if (columnId != null) BoardOption(uiText("Без колонки")) { move(note, null, edit) }
                                                    columns.filter { it.id != columnId }.forEach { destination ->
                                                        BoardOption(destination.name) { move(note, destination.id, edit) }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (naming) {
        val previous = rename
        var name by remember(previous?.id) { mutableStateOf(previous?.name.orEmpty()) }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text(uiText(if (previous == null) "Новая колонка" else "Переименовать")) },
            text = { OutlinedTextField(name, { if (it.length <= 120) name = it }, singleLine = true, label = { Text(uiText("Название")) }) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = {
                naming = false
                val title = name.trim()
                val newId = previous?.id ?: UUID.randomUUID().toString()
                edit(null) { fresh, revision ->
                    val current = fresh.columns[newId]
                    val last = fresh.visibleColumns().lastOrNull()?.position ?: -1L
                    when {
                        previous == null -> fresh.putColumn(BoardColumn(newId, title, last.incrementPosition(), revision))
                        current?.deleted == false -> fresh.putColumn(current.copy(name = title, revision = revision))
                        else -> fresh
                    }
                }
            }) { Text(uiText("Сохранить")) } },
            dismissButton = { TextButton(onClick = { naming = false }) { Text(uiText("Отмена")) } }
        )
    }
    delete?.let { target ->
        AlertDialog(
            onDismissRequest = { delete = null },
            title = { Text(uiText("Удалить колонку?")) },
            text = { Text(uiText("Задачи останутся без колонки.")) },
            confirmButton = { TextButton(onClick = {
                delete = null
                edit(null) { fresh, revision ->
                    val current = fresh.columns[target.id]
                    if (current?.deleted == false) fresh.putColumn(current.copy(deleted = true, revision = revision)) else fresh
                }
            }) { Text(uiText("Удалить")) } },
            dismissButton = { TextButton(onClick = { delete = null }) { Text(uiText("Отмена")) } }
        )
    }
}

private fun move(note: NoteCardEntry, target: String?, edit: (NoteCardEntry?, BoardEdit) -> Unit) {
    edit(note) { fresh, revision ->
        if (target != null && fresh.columns[target]?.deleted != false) fresh
        else fresh.putPlacement(BoardPlacement(note.syncId, target, fresh.nextCardPosition(target), revision))
    }
}

private fun Long.incrementPosition() = if (this == Long.MAX_VALUE) this else this + 1
private fun Long.decrementPosition() = if (this == Long.MIN_VALUE) this else this - 1

@Composable
private fun BoardMenu(content: @Composable (@Composable (String, () -> Unit) -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, uiText("Меню")) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            content { title, action ->
                DropdownMenuItem(text = { Text(title) }, onClick = { open = false; action() })
            }
        }
    }
}
