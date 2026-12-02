package com.notessync.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.notessync.app.notes.board.BoardColumn
import com.notessync.app.notes.board.BoardColumnRole
import com.notessync.app.notes.board.ObjectBoard
import com.notessync.app.notes.board.QueueTarget
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.ui.tasks.taskColorOption
import com.notessync.app.ui.tasks.taskColorOptionOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.notessync.app.i18n.UiStrings

internal fun Modifier.menuDescription(label: String) = semantics { contentDescription = label }

private fun unplaced() = t("Без колонки", "Unplaced")

@Composable
internal fun NoteRow(note: NoteDto, readable: Boolean, onOpen: () -> Unit, onDone: () -> Unit,
    actions: List<Pair<String, () -> Unit>>) {
    val palette = if (!readable) null else taskColorOptionOrNull(if (note.isTask) note.taskColor else note.noteColor)
    val colors = MaterialTheme.colorScheme
    val background = when {
        palette == null -> colors.surfaceVariant
        note.isTask && note.isCompleted -> palette.completedContainer
        else -> lerp(colors.surfaceVariant, palette.accent, .08f)
    }
    val accent = readableAccent(palette?.accent, background)
    val subtitle = readableAccent(colors.onSurfaceVariant, background)
    Surface(Modifier.fillMaxWidth().clickable(onClick = onOpen), color = background, shape = MaterialTheme.shapes.medium) {
        Row(Modifier.padding(start = if (note.isTask && readable) 4.dp else 12.dp, end = 2.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (note.isTask && readable && !note.deleted) Checkbox(note.isCompleted, { onDone() },
                Modifier.menuDescription(t("Отметить выполнение", "Toggle completion")),
                colors = CheckboxDefaults.colors(checkedColor = accent, uncheckedColor = accent))
            Column(Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 4.dp)) {
                Text(if (readable) displayTitle(note) else t("Защищённая запись", "Protected item"),
                    color = accent, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textDecoration = if (readable && note.isCompleted) TextDecoration.LineThrough else null)
                if (readable && note.content.isNotBlank()) Text(note.content.take(300), maxLines = 2,
                    overflow = TextOverflow.Ellipsis, color = subtitle, style = MaterialTheme.typography.bodyMedium)
                if (readable) {
                    val locale = UiStrings.locale
                    val timestamp = remember(note.updatedAt, locale) {
                        DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", locale).withZone(ZoneId.systemDefault())
                            .format(Instant.ofEpochMilli(note.updatedAt))
                    }
                    Text(timestamp, color = subtitle, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (actions.isNotEmpty()) MenuButton(t("Действия записи", "Item actions"), actions)
        }
    }
}

@Composable
private fun readableAccent(accent: Color?, background: Color): Color {
    val fallback = if (background.luminance() > .179f) Color(0xff191b22) else Color.White
    return remember(accent, background, fallback) {
        if (accent == null) fallback else (0..20).asSequence().map { lerp(accent, fallback, it / 20f) }
            .firstOrNull {
                val a = it.luminance()
                val b = background.luminance()
                (maxOf(a, b) + .05f) / (minOf(a, b) + .05f) >= 4.5f
            } ?: fallback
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
    val unplacedLabel = unplaced()
    val lanes = remember(board, unplacedLabel) {
        board.visibleColumns().map { Lane(it.id, it.name, it) } + Lane(null, unplacedLabel, null)
    }
    val geometry = remember { BoardGeometry() }
    var hovering by remember { mutableStateOf<Drop?>(null) }
    var dragging by remember { mutableStateOf<String?>(null) }
    val horizontal = rememberLazyListState()
    val colors = MaterialTheme.colorScheme
    val laneColor = lerp(colors.surface, colors.surfaceVariant, .25f)
    val cardColor = lerp(colors.surface, colors.surfaceVariant, .43f)
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val columnWidth = (maxWidth - 36.dp).coerceIn(220.dp, 304.dp)
    Column(Modifier.fillMaxSize()) {
        LazyRow(state = horizontal, modifier = Modifier.fillMaxWidth().weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(lanes, key = { _, lane -> lane.id ?: "unplaced" }) { index, lane ->
                DisposableEffect(lane.id) { onDispose { geometry.lanes.remove(lane.id) } }
                val laneCards = ordered[lane.id].orEmpty()
                val columnColor = taskColorOptionOrNull(lane.column?.color)?.accent?.let { lerp(laneColor, it, .21f) }
                    ?: laneColor
                Surface(Modifier.width(columnWidth).fillMaxHeight().onGloballyPositioned {
                    geometry.lanes[lane.id] = it.boundsInRoot()
                }, shape = MaterialTheme.shapes.medium, color = columnColor,
                    border = BorderStroke(1.dp, if (hovering?.let { it.column == lane.id } == true)
                        colors.primary else colors.outlineVariant.copy(alpha = .5f))) {
                    Column(Modifier.fillMaxSize().padding(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(lane.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(laneCards.size.toString(), style = MaterialTheme.typography.labelSmall)
                            IconButton(onClick = { onNew(lane.id) }) {
                                Icon(Icons.Default.Add, t("Новая задача", "New task"))
                            }
                            if (lane.column != null) MenuButton(t("Меню колонки", "Column menu"), buildList {
                                add(t("Изменить", "Edit") to { onColumn(lane.column) })
                                if (index > 0) add(t("Левее", "Move left") to { orderColumn(lane.column, -1) })
                                if (index < lanes.lastIndex - 1) add(t("Правее", "Move right") to { orderColumn(lane.column, 1) })
                            })
                        }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            itemsIndexed(laneCards, key = { _, note -> note.syncId }) { position, note ->
                                val key = lane.id to note.syncId
                                DisposableEffect(key) { onDispose { geometry.cards.remove(key) } }
                                val taskHue = taskColorOption(note.taskColor).accent
                                val taskBackground = if (dragging == note.syncId) colors.secondaryContainer
                                    else lerp(cardColor, taskHue, if (note.isCompleted) .25f else .15f)
                                val taskAccent = readableAccent(taskHue, taskBackground)
                                Surface(Modifier.fillMaxWidth().onGloballyPositioned {
                                    geometry.cards[key] = it.boundsInRoot()
                                }, shape = MaterialTheme.shapes.medium, color = taskBackground) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (lane.column?.role == BoardColumnRole.QUEUE) {
                                                Text("${position + 1}", Modifier.padding(start = 8.dp),
                                                    color = taskAccent, style = MaterialTheme.typography.labelSmall)
                                            }
                                            Checkbox(note.isCompleted, { onDone(note) },
                                                Modifier.menuDescription(t("Отметить выполнение", "Toggle completion")))
                                            Text(displayTitle(note), Modifier.weight(1f).clickable { onOpen(note) }.padding(vertical = 8.dp),
                                                maxLines = 3, overflow = TextOverflow.Ellipsis, color = taskAccent,
                                                style = MaterialTheme.typography.bodyLarge,
                                                textDecoration = if (note.isCompleted) TextDecoration.LineThrough else null)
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
                                }
                            }
                        }
                    }
                }
            }
        }
        HorizontalScrollbar(rememberScrollbarAdapter(horizontal), Modifier.fillMaxWidth().padding(top = 5.dp))
    }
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
