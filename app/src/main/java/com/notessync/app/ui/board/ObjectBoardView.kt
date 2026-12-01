package com.notessync.app.ui.board

import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import com.notessync.app.ui.motion.LocalAppMotion
import com.notessync.app.ui.notes.noteAccent
import com.notessync.app.ui.tasks.CountdownIndicator
import com.notessync.app.ui.tasks.TaskTimerIndicator
import com.notessync.app.ui.tasks.TaskDeadlineLabel
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextDecoration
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
    onCreate: (String?, Boolean) -> Unit,
    onOpen: (NoteCardEntry) -> Unit,
    onComplete: (NoteCardEntry) -> Unit,
    onTimer: (NoteCardEntry) -> Unit,
    onCountdown: (NoteCardEntry, BoardCountdown) -> Unit,
    onDuplicate: (NoteCardEntry) -> Unit = {},
    onMoveCompleted: (NoteCardEntry, String?) -> Unit = { _, _ -> },
    deadlineNow: Long = System.currentTimeMillis()
) {
    val columns = remember(board) { board.visibleColumns() }
    val colors = MaterialTheme.colorScheme
    val columnBackground = lerp(colors.surface, colors.surfaceVariant, .25f)
    val cardBackground = lerp(colors.surface, colors.surfaceVariant, .43f)
    val columnBorder = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .50f))
    val (completed, active) = remember(notes) { notes.partition { it.isTask && it.isCompleted } }
    val cards = remember(active, board) {
        active.groupBy { board.visibleColumnId(it.syncId) }
            .mapValues { (columnId, members) ->
                val indexed = members.associateBy { it.syncId }
                board.orderedNoteIds(indexed.keys, columnId).mapNotNull(indexed::get)
            }
    }
    val columnBounds = remember { mutableMapOf<String?, Rect>() }
    val cardBounds = remember { mutableMapOf<Long, BoardCardBounds>() }
    val scroll = rememberLazyListState()
    var dragging by remember { mutableStateOf<BoardDrag?>(null) }
    val dragPoint = dragging?.point
    var boardOrigin by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val animate = LocalAppMotion.current.enabled
    var countdownCard by remember { mutableStateOf<Long?>(null) }
    var moveCardId by remember { mutableStateOf<Long?>(null) }
    var viewport by remember { mutableStateOf(Rect.Zero) }
    val moveCard by rememberUpdatedState<(NoteCardEntry, String?) -> Unit>({ card, column -> move(card, column, edit) })
    var naming by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<BoardColumn?>(null) }
    var delete by remember { mutableStateOf<BoardColumn?>(null) }
    fun drop(card: NoteCardEntry, destination: String?) {
        when {
            destination == COMPLETED_COLUMN -> if (card.isTask && !card.isCompleted) onComplete(card)
            card.isTask && card.isCompleted -> onMoveCompleted(card, destination)
            else -> moveCard(card, destination)
        }
    }
    val dropCard by rememberUpdatedState<(NoteCardEntry, String?) -> Unit>(::drop)
    val latestCards by rememberUpdatedState(notes)
    val edge = with(density) { 38.dp.toPx() }
    val scrollDirection = when {
        dragPoint == null -> 0
        dragPoint.x < viewport.left + edge && scroll.canScrollBackward -> -1
        dragPoint.x > viewport.right - edge && scroll.canScrollForward -> 1
        else -> 0
    }
    val scrollSpeed = with(density) { 11.dp.toPx() }
    LaunchedEffect(dragging?.noteId, scrollDirection, scrollSpeed) {
        if (scrollDirection == 0) return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            if (scroll.scrollBy(scrollDirection * scrollSpeed) == 0f) break
        }
    }
    Column(Modifier.fillMaxSize()) {
        TextButton(onClick = { rename = null; naming = true }, modifier = Modifier.align(Alignment.End)) {
            Icon(Icons.Default.Add, null)
            Text(uiText("Колонка"))
        }
        BoxWithConstraints(Modifier.weight(1f).onGloballyPositioned {
            boardOrigin = it.localToRoot(Offset.Zero)
            viewport = it.boundsInRoot()
        }.pointerInput(scroll) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val point = boardOrigin + down.position
                val source = cardBounds.values.firstOrNull { point in it.bounds } ?: return@awaitEachGesture
                val start = if (down.type == PointerType.Mouse) {
                    awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                } else awaitLongPressOrCancellation(down.id)
                if (start == null) return@awaitEachGesture
                start.consume()
                dragging = BoardDrag(source.noteId, boardOrigin + start.position, point - source.origin, source.width)
                try {
                    val released = drag(start.id) { change ->
                        dragging = dragging?.copy(point = boardOrigin + change.position)
                        change.consume()
                    }
                    if (released) {
                        currentEvent.changes.filter { it.changedToUp() }.forEach { it.consume() }
                        val position = dragging?.point
                        val target = position?.let { hit -> columnBounds.entries.firstOrNull { hit in it.value } }
                        val latest = latestCards.firstOrNull { it.id == source.noteId && it.syncId == source.syncId }
                        if (target != null && target.key != source.columnId && latest != null) dropCard(latest, target.key)
                    }
                } finally { dragging = null }
            }
        }) {
            val columnWidth = boardColumnWidth(maxWidth)
            LazyRow(
                Modifier.fillMaxSize().padding(horizontal = 8.dp),
                state = scroll, userScrollEnabled = dragging == null,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(listOf(null) + columns + completedColumn, key = { it?.id ?: "unassigned" }) { column ->
                    val columnId = column?.id
                    val isCompletedColumn = columnId == COMPLETED_COLUMN
                    val orderedCards = if (isCompletedColumn) completed else cards[columnId].orEmpty()
                    DisposableEffect(columnId) {
                        onDispose { columnBounds.remove(columnId) }
                    }
                    Surface(
                        modifier = Modifier.width(columnWidth).fillMaxHeight().onGloballyPositioned {
                            columnBounds[columnId] = it.boundsInRoot()
                        },
                        shape = MaterialTheme.shapes.medium,
                        border = columnBorder,
                        color = if (dragPoint?.let { columnBounds[columnId]?.contains(it) } == true)
                            colors.secondaryContainer else boardTint(column?.color, columnBackground)
                    ) {
                        Column(Modifier.padding(8.dp)) {
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(if (isCompletedColumn) uiText("Выполненные") else column?.name ?: uiText("Без колонки"),
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(orderedCards.size.toString(), style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 4.dp))
                                var addMenu by remember { mutableStateOf(false) }
                                if (!isCompletedColumn) Box {
                                    IconButton(onClick = { addMenu = true }) {
                                        Icon(Icons.Default.Add, uiText("Добавить"))
                                    }
                                    DropdownMenu(addMenu, onDismissRequest = { addMenu = false }) {
                                        DropdownMenuItem(text = { Text(uiText("Новая задача")) },
                                            onClick = { addMenu = false; onCreate(columnId, true) })
                                        DropdownMenuItem(text = { Text(uiText("Новая заметка")) },
                                            onClick = { addMenu = false; onCreate(columnId, false) })
                                    }
                                }
                                if (column != null && !isCompletedColumn) {
                                    var colorOpen by remember { mutableStateOf(false) }
                                    BoardMenu(uiText("Действия с колонкой"), extraMenu = {
                                        BoardColorMenu(colorOpen, uiText("Цвет колонки"), column.color.orEmpty(),
                                            onDismiss = { colorOpen = false }) { key ->
                                            colorOpen = false
                                            edit(null) { fresh, revision ->
                                                val target = fresh.columns[column.id]?.takeUnless { it.deleted } ?: return@edit fresh
                                                fresh.putColumn(target.copy(color = key, revision = revision))
                                            }
                                        }
                                    }) { option ->
                                        option(Icons.Default.Edit, uiText("Переименовать")) { rename = column; naming = true }
                                        option(Icons.Default.Palette, uiText("Цвет колонки")) { colorOpen = true }
                                        option(Icons.Default.VerticalAlignTop, uiText("В начало")) { edit(null) { fresh, revision ->
                                            val current = fresh.columns[columnId]?.takeUnless { it.deleted } ?: return@edit fresh
                                            val minimum = fresh.visibleColumns().firstOrNull()?.position ?: 0L
                                            fresh.putColumn(current.copy(position = minimum.decrementPosition(), revision = revision))
                                        } }
                                        option(Icons.Default.VerticalAlignBottom, uiText("В конец")) { edit(null) { fresh, revision ->
                                            val current = fresh.columns[columnId]?.takeUnless { it.deleted } ?: return@edit fresh
                                            val maximum = fresh.visibleColumns().lastOrNull()?.position ?: 0L
                                            fresh.putColumn(current.copy(position = maximum.incrementPosition(), revision = revision))
                                        } }
                                        option(Icons.Default.DeleteOutline, uiText("Удалить")) { delete = column }
                                    }
                                }
                            }
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), userScrollEnabled = dragging == null) {
                                items(orderedCards, key = { it.id }) { note ->
                                    key(note.syncId) {
                                        DisposableEffect(note.id) { onDispose { cardBounds.remove(note.id) } }
                                        val placement = if (animate) Modifier.animateItem(
                                            fadeInSpec = tween(160), placementSpec = tween(160), fadeOutSpec = null
                                        ) else Modifier
                                        val cardColor = boardTint(if (note.isTask) note.taskColor else note.noteColor,
                                            cardBackground, strength = if (note.isCompleted) .25f else .15f)
                                        Card(
                                            onClick = { onOpen(note) },
                                            colors = CardDefaults.cardColors(containerColor = cardColor, contentColor = noteAccent(note, cardColor)),
                                            modifier = placement.onGloballyPositioned {
                                                cardBounds[note.id] = BoardCardBounds(note.id, note.syncId, columnId,
                                                    it.boundsInRoot(), it.localToRoot(Offset.Zero), it.size.width)
                                            }.graphicsLayer { alpha = if (dragging?.noteId == note.id) 0.45f else 1f }
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                if (note.isTask) {
                                                    Checkbox(checked = note.isCompleted, onCheckedChange = { onComplete(note) })
                                                } else {
                                                    Icon(Icons.Default.Description, null, Modifier.padding(12.dp))
                                                }
                                                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                                    Text(note.title.ifBlank { uiText("Без названия") },
                                                        maxLines = 3, overflow = TextOverflow.Ellipsis,
                                                        textDecoration = if (note.isCompleted) TextDecoration.LineThrough else null)
                                                    if (!note.isTask && note.content.isNotBlank()) {
                                                        Text(note.content, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                                            style = MaterialTheme.typography.bodySmall)
                                                    }
                                                    if (note.isTask) TaskDeadlineLabel(note.taskDueAt, deadlineNow, note.isCompleted)
                                                    if (note.isTask && (note.taskElapsedMillis > 0 || note.taskTimerStartedAt != null)) {
                                                        TaskTimerIndicator(note.taskElapsedMillis, note.taskTimerStartedAt)
                                                    }
                                                    if (note.isTask && (note.taskCountdownMillis > 0 || note.taskCountdownEndAt != null)) {
                                                        CountdownIndicator(note.taskCountdownMillis, note.taskCountdownEndAt)
                                                    }
                                                }
                                                BoardMenu(uiText("Действия с карточкой")) { option ->
                                                    option(Icons.Default.OpenInNew, uiText("Открыть карточку")) { onOpen(note) }
                                                    option(Icons.Default.ContentCopy, uiText("Дублировать")) { onDuplicate(note) }
                                                    option(Icons.AutoMirrored.Filled.ArrowForward, uiText("Перенести в…")) { moveCardId = note.id }
                                                    if (note.isTask) {
                                                        option(if (note.isCompleted) Icons.Default.RestartAlt else Icons.Default.Check,
                                                            uiText(if (note.isCompleted) "Вернуть в работу" else "Отметить выполненной")) {
                                                            onComplete(note)
                                                        }
                                                    }
                                                    if (note.isTask && !note.isCompleted) {
                                                        option(if (note.taskTimerStartedAt == null) Icons.Default.PlayArrow else Icons.Default.Pause,
                                                            uiText(if (note.taskTimerStartedAt == null)
                                                            "Запустить секундомер" else "Приостановить секундомер")) { onTimer(note) }
                                                        option(Icons.Default.Timer, uiText("Таймер")) { countdownCard = note.id }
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
            val preview = dragging
            val previewNote = notes.firstOrNull { it.id == preview?.noteId }
            if (preview != null && previewNote != null) {
                Surface(
                    modifier = Modifier.offset {
                        val position = preview.point - boardOrigin - preview.grab
                        IntOffset(position.x.roundToInt(), position.y.roundToInt())
                    }.width(with(density) { preview.width.toDp() }),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shadowElevation = 6.dp
                ) {
                    Text(previewNote.title.ifBlank { uiText("Без названия") }, Modifier.padding(12.dp),
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    notes.firstOrNull { it.id == moveCardId }?.let { card ->
        AlertDialog(
            onDismissRequest = { moveCardId = null },
            title = { Text(uiText("Перенести в…")) },
            text = {
                LazyColumn {
                    item {
                        TextButton(onClick = { moveCardId = null; drop(card, null) }) { Text(uiText("Без колонки")) }
                    }
                    items(columns, key = { it.id }) { column ->
                        TextButton(onClick = { moveCardId = null; drop(card, column.id) }) { Text(column.name) }
                    }
                    if (card.isTask && !card.isCompleted) item {
                        TextButton(onClick = { moveCardId = null; drop(card, COMPLETED_COLUMN) }) { Text(uiText("Выполненные")) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { moveCardId = null }) { Text(uiText("Отмена")) } }
        )
    }
    notes.firstOrNull { it.id == countdownCard && it.isTask && !it.isCompleted }?.let { card ->
        AlertDialog(
            onDismissRequest = { countdownCard = null },
            title = { Text(uiText("Таймер")) },
            text = {
                Column {
                    val active = card.taskCountdownEndAt != null || card.taskCountdownMillis > 0
                    if (active) {
                        TextButton(onClick = {
                            countdownCard = null
                            onCountdown(card, BoardCountdown.Toggle)
                        }) { Text(uiText(if (card.taskCountdownEndAt != null) "Пауза" else "Продолжить")) }
                        TextButton(onClick = {
                            countdownCard = null
                            onCountdown(card, BoardCountdown.Clear)
                        }) { Text(uiText("Снять таймер")) }
                    }
                    listOf("10 минут" to 10, "15 минут" to 15, "30 минут" to 30,
                        "1 час" to 60, "2 часа" to 120).forEach { (label, minutes) ->
                        TextButton(onClick = {
                            countdownCard = null
                            onCountdown(card, BoardCountdown.Start(minutes * 60_000L))
                        }) { Text(uiText(label)) }
                    }
                    TextButton(onClick = { countdownCard = null; onOpen(card) }) { Text(uiText("Своё время…")) }
                }
            },
            confirmButton = { TextButton(onClick = { countdownCard = null }) { Text(uiText("Закрыть")) } }
        )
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

internal sealed interface BoardCountdown {
    data class Start(val durationMillis: Long) : BoardCountdown
    data object Toggle : BoardCountdown
    data object Clear : BoardCountdown
}

internal fun boardColumnWidth(container: Dp): Dp = (container - 36.dp).coerceIn(220.dp, 304.dp)

private const val COMPLETED_COLUMN = "completed"
private val completedColumn = BoardColumn(COMPLETED_COLUMN, "", Long.MAX_VALUE, BoardRevision(0, ""))

private data class BoardCardBounds(val noteId: Long, val syncId: String, val columnId: String?,
    val bounds: Rect, val origin: Offset, val width: Int)

private data class BoardDrag(val noteId: Long, val point: Offset, val grab: Offset, val width: Int)

private fun move(note: NoteCardEntry, target: String?, edit: (NoteCardEntry?, BoardEdit) -> Unit) {
    edit(note) { fresh, revision ->
        if (target != null && fresh.columns[target]?.deleted != false) fresh
        else fresh.putPlacement(BoardPlacement(note.syncId, target, fresh.nextCardPosition(target), revision))
    }
}

private fun Long.incrementPosition() = if (this == Long.MAX_VALUE) this else this + 1
private fun Long.decrementPosition() = if (this == Long.MIN_VALUE) this else this - 1

@Composable
private fun BoardMenu(label: String, extraMenu: @Composable () -> Unit = {},
    content: @Composable (@Composable (ImageVector, String, () -> Unit) -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, label) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            content { icon, title, action ->
                DropdownMenuItem(text = { Text(title) }, leadingIcon = { Icon(icon, null) },
                    onClick = { open = false; action() })
            }
        }
        extraMenu()
    }
}
