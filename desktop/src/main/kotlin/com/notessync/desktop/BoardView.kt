package com.notessync.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notessync.app.notes.board.BoardColumn
import com.notessync.app.notes.board.BoardColumnRole
import com.notessync.app.notes.board.ObjectBoard
import com.notessync.app.notes.board.QueueTarget
import com.notessync.app.sync.protocol.NoteDto

internal fun Modifier.menuDescription(label: String) = semantics { contentDescription = label }

private fun unplaced() = t("Без колонки", "Unplaced")

@Composable
internal fun NoteRow(note: NoteDto, readable: Boolean, onOpen: () -> Unit, onDone: () -> Unit,
    actions: List<Pair<String, () -> Unit>>) {
    Surface(Modifier.fillMaxWidth().clickable(onClick = onOpen),
        shape = MaterialTheme.shapes.medium, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (note.isTask && readable && !note.deleted) Checkbox(note.isCompleted, { onDone() })
            Column(Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 4.dp)) {
                Text(if (readable) displayTitle(note) else t("Защищённая запись", "Protected item"),
                    style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (readable && note.content.isNotBlank()) Text(note.content.take(300), maxLines = 2,
                    overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (actions.isNotEmpty()) MenuButton(t("Действия записи", "Item actions"), actions)
        }
    }
}

internal fun displayTitle(note: NoteDto) = note.title.ifBlank { t("Без названия", "Untitled") }

private data class Lane(val id: String?, val name: String, val column: BoardColumn?)
private data class Drop(val column: String?, val target: QueueTarget?)
private class BoardGeometry {
    val lanes = mutableMapOf<String?, Rect>()
    val cards = mutableMapOf<Pair<String?, String>, Rect>()

    fun drop(point: Offset, dragged: String, columns: Map<String, BoardColumn>): Drop? {
        val lane = lanes.entries.firstOrNull { !it.value.isEmpty && it.value.contains(point) } ?: return null
        val id = lane.key
        if (id == null || columns[id]?.role != BoardColumnRole.QUEUE) return Drop(id, null)
        val displayed = cards.entries.asSequence().filter {
            it.key.first == id && it.key.second != dragged && !it.value.isEmpty
        }.sortedBy { it.value.center.y }.toList()
        val before = displayed.firstOrNull { point.y < it.value.center.y }
        return Drop(id, if (before != null) QueueTarget.Before(before.key.second)
            else displayed.lastOrNull()?.let { QueueTarget.After(it.key.second) } ?: QueueTarget.Last)
    }
}

@Composable
internal fun BoardView(board: ObjectBoard, notes: List<NoteDto>, onOpen: (NoteDto) -> Unit,
    onMove: (NoteDto, String?, QueueTarget?) -> Unit, onNew: (String?) -> Unit,
    onColumn: (BoardColumn) -> Unit, orderColumn: (BoardColumn, Int) -> Unit, onDone: (NoteDto) -> Unit) {
    val ordered = remember(board, notes) {
        val byId = notes.associateBy { it.syncId }
        notes.groupBy { board.visibleColumnId(it.syncId) }.mapValues { (column, cards) ->
            board.orderedNoteIds(cards.map { it.syncId }, column).map(byId::getValue)
        }
    }
    val lanes = remember(board) {
        board.visibleColumns().map { Lane(it.id, it.name, it) } + Lane(null, unplaced(), null)
    }
    val geometry = remember { BoardGeometry() }
    var hovering by remember { mutableStateOf<Drop?>(null) }
    var dragging by remember { mutableStateOf<String?>(null) }
    val horizontal = rememberLazyListState()
    Column(Modifier.fillMaxSize()) {
        LazyRow(state = horizontal, modifier = Modifier.fillMaxWidth().weight(1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(lanes, key = { _, lane -> lane.id ?: "unplaced" }) { index, lane ->
                DisposableEffect(lane.id) { onDispose { geometry.lanes.remove(lane.id) } }
                val laneCards = ordered[lane.id].orEmpty()
                Surface(Modifier.width(268.dp).fillMaxHeight().onGloballyPositioned {
                    geometry.lanes[lane.id] = it.boundsInRoot()
                }, shape = MaterialTheme.shapes.large,
                    border = BorderStroke(1.dp, if (hovering?.let { it.column == lane.id } == true)
                        MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)) {
                    Column(Modifier.fillMaxSize().padding(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                                Text(lane.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(laneCards.size.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelMedium)
                            }
                            if (lane.column != null) MenuButton(t("Меню колонки", "Column menu"), buildList {
                                add(t("Изменить", "Edit") to { onColumn(lane.column) })
                                if (index > 0) add(t("Левее", "Move left") to { orderColumn(lane.column, -1) })
                                if (index < lanes.lastIndex - 1) add(t("Правее", "Move right") to { orderColumn(lane.column, 1) })
                            })
                        }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(laneCards, key = { _, note -> note.syncId }) { position, note ->
                                val key = lane.id to note.syncId
                                DisposableEffect(key) { onDispose { geometry.cards.remove(key) } }
                                Surface(Modifier.fillMaxWidth().onGloballyPositioned {
                                    geometry.cards[key] = it.boundsInRoot()
                                }, shape = MaterialTheme.shapes.medium,
                                    color = if (dragging == note.syncId) MaterialTheme.colorScheme.secondaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant) {
                                    Column(Modifier.padding(6.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            DragHandle(note.syncId, onPosition = { point ->
                                                dragging = note.syncId
                                                hovering = geometry.drop(point, note.syncId, board.columns)
                                            }, onEnd = { dropped ->
                                                val target = hovering
                                                dragging = null
                                                hovering = null
                                                if (dropped && target != null && (target.column != lane.id || target.target != null)) {
                                                    onMove(note, target.column, target.target)
                                                }
                                            })
                                            if (lane.column?.role == BoardColumnRole.QUEUE) {
                                                Text("${position + 1}", modifier = Modifier.padding(end = 4.dp),
                                                    color = MaterialTheme.colorScheme.primary)
                                            }
                                            Text(displayTitle(note), Modifier.weight(1f).clickable { onOpen(note) }.padding(vertical = 8.dp),
                                                maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                                            MenuButton(t("Действия задачи", "Task actions"), buildList {
                                                add(t("Открыть", "Open") to { onOpen(note) })
                                                add((if (note.isCompleted) t("Вернуть в работу", "Reopen") else t("Выполнить", "Complete")) to { onDone(note) })
                                                if (lane.column?.role == BoardColumnRole.QUEUE && position > 0) {
                                                    add(t("Выше в очереди", "Move up in queue") to {
                                                        onMove(note, lane.id, QueueTarget.Before(laneCards[position - 1].syncId))
                                                    })
                                                    add(t("В начало очереди", "Move to front") to { onMove(note, lane.id, QueueTarget.First) })
                                                }
                                                if (lane.column?.role == BoardColumnRole.QUEUE && position < laneCards.lastIndex) {
                                                    add(t("Ниже в очереди", "Move down in queue") to {
                                                        onMove(note, lane.id, QueueTarget.After(laneCards[position + 1].syncId))
                                                    })
                                                    add(t("В конец очереди", "Move to end") to { onMove(note, lane.id, QueueTarget.Last) })
                                                }
                                                lanes.filter { it.id != lane.id }.forEach { to ->
                                                    add((t("Перенести → ", "Move → ") + to.name) to { onMove(note, to.id, null) })
                                                }
                                            })
                                        }
                                        if (note.isCompleted) Text(t("Выполнено", "Complete"), Modifier.padding(start = 30.dp),
                                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                        if (note.content.isNotBlank()) Text(note.content.take(150), Modifier.padding(start = 30.dp),
                                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                        TextButton(onClick = { onNew(lane.id) }) { Text(t("+ Задача", "+ Task")) }
                    }
                }
            }
        }
        HorizontalScrollbar(rememberScrollbarAdapter(horizontal), Modifier.fillMaxWidth().padding(top = 5.dp))
    }
}

@Composable
private fun DragHandle(id: String, onPosition: (Offset) -> Unit, onEnd: (Boolean) -> Unit) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val update by rememberUpdatedState(onPosition)
    val finish by rememberUpdatedState(onEnd)
    Box(Modifier.size(28.dp).onGloballyPositioned { origin = it.positionInRoot() }
        .menuDescription(t("Порядок карточки", "Drag task"))
        .pointerInput(id) {
            var point = Offset.Zero
            detectDragGestures(
                onDragStart = { point = origin + it; update(point) },
                onDragEnd = { finish(true) },
                onDragCancel = { finish(false) }
            ) { change, amount ->
                change.consume()
                point += amount
                update(point)
            }
        }, contentAlignment = Alignment.Center) {
        Text("⠿", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
