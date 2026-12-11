package com.notessync.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import java.awt.Cursor
import kotlin.math.roundToInt
import com.notessync.app.notes.board.BoardColumn
import com.notessync.app.notes.board.BoardColumnRole
import com.notessync.app.notes.board.ObjectBoard
import com.notessync.app.notes.board.QueueTarget
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.ui.tasks.taskColorOption
import com.notessync.app.ui.tasks.TaskPriority
import com.notessync.app.ui.tasks.taskColorOptionOrNull
import com.notessync.app.notes.photos.PhotoDisplaySize
import com.notessync.app.sync.protocol.AttachmentDto
import java.nio.file.Path
import java.time.Instant
import java.time.format.DateTimeFormatter
import com.notessync.app.ui.calendar.calendarTimeLabel

internal fun Modifier.menuDescription(label: String) = semantics { contentDescription = label }

internal fun unplaced() = t("Без колонки", "Unplaced")

@Composable
internal fun NoteRow(note: NoteDto, readable: Boolean, active: Boolean, showPriority: Boolean, onOpen: () -> Unit, onDone: () -> Unit,
    actions: (() -> List<Pair<String, () -> Unit>>)?, modifier: Modifier = Modifier, showCalendarTime: Boolean = false,
    compact: Boolean = false, timestampFormatter: DateTimeFormatter, loadPhoto: (AttachmentDto) -> Path) {
    val palette = if (!readable) null else taskColorOptionOrNull(if (note.isTask) note.taskColor else note.noteColor)
    val colors = MaterialTheme.colorScheme
    val dark = LocalDesktopDark.current
    val background = remember(readable, palette, note.isTask, note.isCompleted, note.noteColor, colors.surfaceVariant, dark) {
        if (!readable) return@remember colors.surfaceVariant
        val fallback = when {
            !note.isTask || palette == null -> colors.surfaceVariant
            note.isCompleted -> palette.completedContainer
            else -> lerp(colors.surfaceVariant, palette.accent, .08f)
        }
        desktopNoteBackground(note.noteColor, fallback, dark, task = note.isTask)
    }
    val accent = readableAccent(palette?.accent, background)
    val subtitle = readableAccent(colors.onSurfaceVariant, background)
    val shape = MaterialTheme.shapes.medium
    val cardModifier = modifier.fillMaxWidth().clickable(onClick = onOpen)
    val content: @Composable () -> Unit = {
        Row(Modifier.padding(start = if (note.isTask && readable) 4.dp else 12.dp, end = 2.dp,
            top = if (compact) 0.dp else 5.dp, bottom = if (compact) 0.dp else 5.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (note.isTask && readable && !note.deleted) Checkbox(note.isCompleted, { onDone() },
                Modifier.menuDescription(t("Отметить выполнение", "Toggle completion")),
                colors = CheckboxDefaults.colors(checkedColor = accent, uncheckedColor = accent))
            Column(Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 4.dp)) {
                val title = if (!readable) t("Защищённая запись", "Protected item") else {
                    val time = if (showCalendarTime) calendarTimeLabel(note.calendarTime?.minute) else null
                    if (time == null) displayTitle(note) else "$time · " + displayTitle(note)
                }
                Text(title,
                    color = accent, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textDecoration = if (readable && note.isCompleted) TextDecoration.LineThrough else null)
                if (readable && !compact) {
                    if (!note.tablesData.isNullOrBlank()) {
                        Text(t("Таблица", "Table"), style = MaterialTheme.typography.labelSmall, color = subtitle)
                    }
                    val photo = remember(note.attachments) { note.attachments.firstOrNull { inlinePhoto(it.mimeType) } }
                    if (photo != null) key(photo.syncId, photo.sha256) {
                        val size = PhotoDisplaySize(photo.displayWidthDp ?: PhotoDisplaySize.DEFAULT_WIDTH,
                            photo.displayHeightDp ?: PhotoDisplaySize.DEFAULT_HEIGHT).bounded()
                        DesktopInlinePhoto(size, { loadPhoto(photo) }, previewHeight = 120)
                    }
                }
                if (readable && !compact && note.content.isNotBlank()) Text(note.content.take(300), maxLines = 2,
                    overflow = TextOverflow.Ellipsis, color = subtitle, style = MaterialTheme.typography.bodyMedium)
                if (readable) {
                    val timestamp = remember(note.updatedAt, timestampFormatter) {
                        timestampFormatter.format(Instant.ofEpochMilli(note.updatedAt))
                    }
                    Text(timestamp, color = subtitle, style = MaterialTheme.typography.bodySmall)
                    TaskDueLabel(note)
                    if (showPriority) PriorityLabel(note)
                    TaskClockStatus(note, active)
                }
            }
            if (actions != null) MenuButton(t("Действия записи", "Item actions"), actions)
        }
    }
    if (compact) Box(cardModifier.background(background, shape)) { content() }
    else Surface(cardModifier, color = background, shape = shape, content = content)
}

@Composable
private fun PriorityLabel(note: NoteDto) {
    val priority = TaskPriority.from(note.taskPriority)
    if (!note.isTask || priority == TaskPriority.NONE) return
    val dark = MaterialTheme.colorScheme.onSurface.luminance() > .5f
    Text(priority.label, color = Color(if (dark) priority.dark else priority.light),
        style = MaterialTheme.typography.labelSmall)
}

@Composable
private fun readableAccent(accent: Color?, background: Color): Color {
    val backdrop = if (MaterialTheme.colorScheme.onSurface.luminance() > .5f) Color(0xff121318) else Color(0xfffaf8ff)
    return remember(accent, background, backdrop) {
        val luminance = background.compositeOver(backdrop).luminance()
        val fallback = if (luminance > .179f) Color(0xff191b22) else Color.White
        if (accent != null) {
            for (step in 0..20) {
                val color = lerp(accent, fallback, step / 20f)
                val value = color.luminance()
                if ((maxOf(value, luminance) + .05f) / (minOf(value, luminance) + .05f) >= 4.5f) return@remember color
            }
        }
        fallback
    }
}

internal fun displayTitle(note: NoteDto) = note.title.ifBlank { t("Без названия", "Untitled") }

private data class Lane(val id: String?, val name: String, val column: BoardColumn?)
internal data class BoardTarget(val column: String?, val position: QueueTarget? = null)
internal data class BoardList(val state: LazyListState, val visible: Rect)
internal data class BoardCardBounds(val visible: Rect, val origin: Offset, val width: Int)
private data class BoardDrag(val note: NoteDto, val source: String?, val grab: Offset, val width: Int)
private data class ScrollStep(val list: LazyListState, val direction: Int)

internal class BoardGeometry {
    var origin = Offset.Zero
    var viewport = Rect.Zero
    var draggedId: String? = null
    var draggedColumnId: String? = null
    var editorId: String? = null
    var editorPanel = Rect.Zero
    var editorResize = Rect.Zero
    var editorField = Rect.Zero
    var editorToday = Rect.Zero
    var editorClearDeadline = Rect.Zero
    var editorDeadlineTime = Rect.Zero
    var editorDeadlineTimeValue: String? = null
    var editorDeadlineTimeFocused = false
    var editorTitle: String? = null
    val lanes = mutableMapOf<String?, Rect>()
    val columnGrips = mutableMapOf<String, Rect>()
    val lists = mutableMapOf<String?, BoardList>()
    val cards = mutableMapOf<Pair<String?, String>, BoardCardBounds>()
    val titles = mutableMapOf<Pair<String?, String>, Rect>()
    val handles = mutableMapOf<Pair<String?, String>, Rect>()

    fun source(point: Offset) = handles.entries.firstOrNull { it.value.contains(point) }?.key
        ?: titles.entries.firstOrNull { it.value.contains(point) }?.key

    fun columnTarget(point: Offset, source: String, columns: Set<String>): String? {
        if (!viewport.contains(point)) return null
        return lanes.entries.firstNotNullOfOrNull { (id, bounds) ->
            id?.takeIf { it != source && it in columns && bounds.contains(point) }
        }
    }

    fun drop(point: Offset, dragged: NoteDto, columns: Map<String, BoardColumn>): BoardTarget? {
        if (!viewport.contains(point)) return null
        val lane = lanes.entries.firstOrNull { !it.value.isEmpty && it.value.contains(point) } ?: return null
        val id = lane.key
        if (id == null || columns[id]?.role != BoardColumnRole.QUEUE || dragged.isCompleted) return BoardTarget(id)
        val displayed = cards.entries.asSequence().filter {
            it.key.first == id && it.key.second != dragged.syncId && !it.value.visible.isEmpty
        }.sortedBy { it.value.visible.center.y }.toList()
        val before = displayed.firstOrNull { point.y < it.value.visible.center.y }
        return BoardTarget(id, if (before != null) QueueTarget.Before(before.key.second)
            else displayed.lastOrNull()?.let { QueueTarget.After(it.key.second) } ?: QueueTarget.Last)
    }
}

@Composable
internal fun BoardView(board: ObjectBoard, notes: List<NoteDto>, onOpen: (NoteDto) -> Unit,
    onMove: (NoteDto, String?, QueueTarget?) -> Unit, onNew: (String?) -> Unit,
    onColumn: (BoardColumn) -> Unit, orderColumn: (String, String) -> Unit, onDeleteColumn: (BoardColumn) -> Unit,
    onDone: (NoteDto) -> Unit,
    enabled: Boolean, animate: Boolean, geometry: BoardGeometry, active: Boolean, horizontal: LazyListState, showPriority: Boolean,
    extraActions: (NoteDto) -> List<Pair<String, () -> Unit>>) {
    val byId = remember(notes) { notes.associateBy { it.syncId } }
    val ordered = remember(board, byId) {
        notes.groupBy { board.visibleColumnId(it.syncId) }.mapValues { (column, cards) ->
            board.orderedNoteIds(cards.map { it.syncId }, column).map(byId::getValue)
        }
    }
    val unplacedLabel = unplaced()
    val columns = remember(board) { board.visibleColumns() }
    val lanes = remember(columns, unplacedLabel) {
        columns.map { Lane(it.id, it.name, it) } + Lane(null, unplacedLabel, null)
    }
    val latestColumnIds by rememberUpdatedState(remember(columns) { columns.mapTo(hashSetOf(), BoardColumn::id) })
    val latestColumnMove by rememberUpdatedState(orderColumn)
    val latestNotes by rememberUpdatedState(byId)
    val latestBoard by rememberUpdatedState(board)
    val latestMove by rememberUpdatedState(onMove)
    var dragging by remember { mutableStateOf<BoardDrag?>(null) }
    var draggingColumn by remember { mutableStateOf<String?>(null) }
    var point by remember { mutableStateOf(Offset.Zero) }
    var hovering by remember { mutableStateOf<BoardTarget?>(null) }
    var hoveringColumn by remember { mutableStateOf<String?>(null) }
    val density = LocalDensity.current
    val edge = with(density) { 38.dp.toPx() }
    val speed = with(density) { 10.dp.toPx() }
    val colors = MaterialTheme.colorScheme
    val dark = LocalDesktopDark.current
    val laneColor = lerp(colors.surface, colors.surfaceVariant, .25f)
    val cardColor = lerp(colors.surface, colors.surfaceVariant, .43f)

    LaunchedEffect(dragging?.note?.syncId, draggingColumn, edge, speed) {
        val drag = dragging
        val column = draggingColumn
        if (drag == null && column == null) return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            val viewport = geometry.viewport
            val position = point
            val h = when {
                position.y !in viewport.top..viewport.bottom -> 0
                position.x in viewport.left..(viewport.left + edge) && horizontal.canScrollBackward -> -1
                position.x in (viewport.right - edge)..viewport.right && horizontal.canScrollForward -> 1
                else -> 0
            }
            if (h != 0) horizontal.scrollBy(h * speed)
            if (column != null) {
                hoveringColumn = geometry.columnTarget(position, column, latestColumnIds)
            }
            if (drag == null) continue
            val vertical = geometry.lists.values.firstNotNullOfOrNull { (list, visible) ->
                if (!visible.contains(position)) null
                else if (position.y < visible.top + edge && list.canScrollBackward) ScrollStep(list, -1)
                else if (position.y > visible.bottom - edge && list.canScrollForward) ScrollStep(list, 1)
                else null
            }
            vertical?.let { it.list.scrollBy(it.direction * speed) }
            hovering = geometry.drop(position, drag.note, latestBoard.columns)
        }
    }

    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned {
            geometry.origin = it.localToRoot(Offset.Zero)
            geometry.viewport = it.boundsInRoot()
        }.pointerInput(geometry, enabled) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                val initial = geometry.origin + down.position
                val column = if (latestColumnIds.size < 2) null else geometry.columnGrips.entries.firstNotNullOfOrNull { (id, bounds) ->
                    id.takeIf { it in latestColumnIds && bounds.contains(initial) }
                }
                if (column != null) {
                    val start = awaitColumnGripDrag(down) ?: return@awaitEachGesture
                    draggingColumn = column
                    geometry.draggedColumnId = column
                    point = geometry.origin + start.position
                    try {
                        val released = drag(start.id) { change ->
                            point = geometry.origin + change.position
                            hoveringColumn = geometry.columnTarget(point, column, latestColumnIds)
                            change.consume()
                        }
                        if (released) {
                            val up = currentEvent.changes.firstOrNull { it.id == start.id && it.changedToUp() }
                            val destination = geometry.columnTarget(up?.let { geometry.origin + it.position } ?: point,
                                column, latestColumnIds)
                            up?.consume()
                            if (destination != null && column in latestColumnIds) latestColumnMove(column, destination)
                        }
                    } finally {
                        hoveringColumn = null
                        draggingColumn = null
                        geometry.draggedColumnId = null
                    }
                    return@awaitEachGesture
                }
                val key = geometry.source(initial) ?: return@awaitEachGesture
                val card = geometry.cards[key] ?: return@awaitEachGesture
                val note = latestNotes[key.second] ?: return@awaitEachGesture
                val fromHandle = geometry.handles[key]?.contains(initial) == true
                val start = if (fromHandle || down.type == PointerType.Mouse) {
                    awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                } else awaitLongPressOrCancellation(down.id)
                if (start == null) return@awaitEachGesture
                start.consume()
                val preview = BoardDrag(note, key.first, initial - card.origin, card.width)
                point = geometry.origin + start.position
                dragging = preview
                geometry.draggedId = note.syncId
                hovering = geometry.drop(point, note, latestBoard.columns)
                try {
                    val released = drag(start.id) { change ->
                        point = geometry.origin + change.position
                        hovering = geometry.drop(point, note, latestBoard.columns)
                        change.consume()
                    }
                    if (released) {
                        val up = currentEvent.changes.firstOrNull { it.id == start.id && it.changedToUp() }
                        val target = geometry.drop(up?.let { geometry.origin + it.position } ?: point,
                            note, latestBoard.columns)
                        up?.consume()
                        if (target != null && latestNotes[note.syncId] == note &&
                            (target.column != preview.source || target.position != null)) {
                            latestMove(note, target.column, target.position)
                        }
                    }
                } finally {
                    hovering = null
                    dragging = null
                    geometry.draggedId = null
                }
            }
        }) {
            val columnWidth = (maxWidth - 36.dp).coerceIn(220.dp, 304.dp)
            LazyRow(state = horizontal, modifier = Modifier.fillMaxSize(), userScrollEnabled = dragging == null && draggingColumn == null,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(lanes, key = { _, lane -> lane.id ?: "unplaced" }) { index, lane ->
                    DisposableEffect(lane.id) {
                        onDispose {
                            geometry.lanes.remove(lane.id)
                            geometry.lists.remove(lane.id)
                        }
                    }
                    val listState = rememberLazyListState()
                    val laneCards = ordered[lane.id].orEmpty()
                    val columnColor = taskColorOptionOrNull(lane.column?.color)?.accent?.let { lerp(laneColor, it, .21f) }
                        ?: laneColor
                    val targeted = hovering?.let { it.column == lane.id } == true ||
                        (hoveringColumn != null && hoveringColumn == lane.id)
                    val nextBorder = if (targeted) colors.primary else colors.outlineVariant.copy(alpha = .5f)
                    val border = if (animate) animateColorAsState(nextBorder, tween(120)).value else nextBorder
                    val lanePlacement = if (animate) Modifier.animateItem(fadeInSpec = null,
                        placementSpec = tween(180), fadeOutSpec = null) else Modifier
                    Surface(lanePlacement.width(columnWidth).fillMaxHeight().onGloballyPositioned {
                        geometry.lanes[lane.id] = it.boundsInRoot()
                    }.graphicsLayer { alpha = if (draggingColumn != null && draggingColumn == lane.id) .65f else 1f },
                        shape = MaterialTheme.shapes.medium, color = columnColor,
                        border = BorderStroke(if (targeted) 2.dp else 1.dp, border)) {
                        Column(Modifier.fillMaxSize().padding(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (lane.id != null && columns.size > 1) {
                                    DisposableEffect(lane.id) { onDispose { geometry.columnGrips.remove(lane.id) } }
                                    BoardGrip(t("Перетащить колонку", "Drag column"), Modifier.size(44.dp).onGloballyPositioned {
                                        geometry.columnGrips[lane.id] = it.boundsInRoot()
                                    })
                                }
                                Text(lane.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(laneCards.size.toString(), style = MaterialTheme.typography.labelSmall)
                                IconButton(onClick = { onNew(lane.id) }) {
                                    Icon(Icons.Default.Add, t("Новая задача", "New task"))
                                }
                                if (lane.column != null) MenuButton(t("Меню колонки", "Column menu"), buildList {
                                    add(t("Изменить", "Edit") to { onColumn(lane.column) })
                                    columns.getOrNull(index - 1)?.let { previous ->
                                        add(t("Левее", "Move left") to { orderColumn(lane.column.id, previous.id) })
                                    }
                                    columns.getOrNull(index + 1)?.let { next ->
                                        add(t("Правее", "Move right") to { orderColumn(lane.column.id, next.id) })
                                    }
                                    add(t("Удалить колонку…", "Delete column…") to { onDeleteColumn(lane.column) })
                                })
                            }
                            LazyColumn(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned {
                                geometry.lists[lane.id] = BoardList(listState, it.boundsInRoot())
                            }, state = listState, userScrollEnabled = dragging == null && draggingColumn == null,
                                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                itemsIndexed(laneCards, key = { _, note -> note.syncId }) { position, note ->
                                    val key = lane.id to note.syncId
                                    DisposableEffect(key) {
                                        onDispose {
                                            geometry.cards.remove(key)
                                            geometry.titles.remove(key)
                                            geometry.handles.remove(key)
                                        }
                                    }
                                    val taskHue = taskColorOption(note.taskColor).accent
                                    val defaultBackground = lerp(cardColor, taskHue, if (note.isCompleted) .25f else .15f)
                                    val taskBackground = desktopNoteBackground(note.noteColor, defaultBackground, dark, task = true)
                                    val taskAccent = readableAccent(taskHue, taskBackground)
                                    val placement = if (animate) Modifier.animateItem(fadeInSpec = null,
                                        placementSpec = tween(180), fadeOutSpec = null) else Modifier
                                    Surface(placement.fillMaxWidth().onGloballyPositioned {
                                        geometry.cards[key] = BoardCardBounds(it.boundsInRoot(),
                                            it.localToRoot(Offset.Zero), it.size.width)
                                    }.graphicsLayer {
                                        alpha = if (dragging?.note?.syncId == note.syncId) .40f else 1f
                                    }.drawWithContent {
                                        drawContent()
                                        val target = hovering?.takeIf { it.column == lane.id }?.position
                                        val before = (target as? QueueTarget.Before)?.noteId == note.syncId
                                        val after = (target as? QueueTarget.After)?.noteId == note.syncId
                                        if (before || after) {
                                            val y = if (before) 1.dp.toPx() else size.height - 1.dp.toPx()
                                            drawLine(colors.primary, Offset(0f, y), Offset(size.width, y), 2.dp.toPx())
                                        }
                                    }, shape = MaterialTheme.shapes.medium, color = taskBackground) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (lane.column?.role == BoardColumnRole.QUEUE) {
                                                Text("${position + 1}", Modifier.padding(start = 8.dp),
                                                    color = taskAccent, style = MaterialTheme.typography.labelSmall)
                                            }
                                            Checkbox(note.isCompleted, { onDone(note) },
                                                Modifier.menuDescription(t("Отметить выполнение", "Toggle completion")))
                                            Column(Modifier.weight(1f).onGloballyPositioned {
                                                geometry.titles[key] = it.boundsInRoot()
                                            }.clickable { onOpen(note) }.padding(vertical = 8.dp)) {
                                                Text(displayTitle(note), maxLines = 3, overflow = TextOverflow.Ellipsis,
                                                    color = taskAccent, style = MaterialTheme.typography.bodyLarge,
                                                    textDecoration = if (note.isCompleted) TextDecoration.LineThrough else null)
                                                TaskDueLabel(note)
                                                TaskClockStatus(note, active)
                                                if (showPriority) PriorityLabel(note)
                                            }
                                            BoardGrip(t("Перетащить карточку", "Drag task"), Modifier.size(36.dp).onGloballyPositioned {
                                                geometry.handles[key] = it.boundsInRoot()
                                            })
                                            MenuButton(t("Действия задачи", "Task actions"), buildList {
                                                add(t("Открыть", "Open") to { onOpen(note) })
                                                add((if (note.isCompleted) t("Вернуть в работу", "Reopen") else t("Выполнить", "Complete")) to { onDone(note) })
                                                addAll(extraActions(note))
                                                if (lane.column?.role == BoardColumnRole.QUEUE && !note.isCompleted && position > 0) {
                                                    add(t("Выше в очереди", "Move up in queue") to {
                                                        onMove(note, lane.id, QueueTarget.Before(laneCards[position - 1].syncId))
                                                    })
                                                    add(t("В начало очереди", "Move to front") to { onMove(note, lane.id, QueueTarget.First) })
                                                }
                                                if (lane.column?.role == BoardColumnRole.QUEUE && !note.isCompleted && position < laneCards.lastIndex) {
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
            dragging?.let { preview ->
                Surface(Modifier.offset {
                    val position = point - geometry.origin - preview.grab
                    IntOffset(position.x.roundToInt(), position.y.roundToInt())
                }.width(with(density) { preview.width.toDp() }), shape = MaterialTheme.shapes.medium,
                    color = colors.primaryContainer, shadowElevation = 8.dp) {
                    Text(displayTitle(preview.note), Modifier.padding(12.dp), maxLines = 2,
                        overflow = TextOverflow.Ellipsis, color = colors.onPrimaryContainer)
                }
            }
        }
        HorizontalScrollbar(rememberScrollbarAdapter(horizontal), Modifier.fillMaxWidth().padding(top = 5.dp))
    }
}

private suspend fun AwaitPointerEventScope.awaitColumnGripDrag(down: PointerInputChange): PointerInputChange? {
    while (true) {
        // Reserve a drag from the grip before the horizontal list can start scrolling it.
        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: return null
        if (!change.pressed || change.isConsumed) return null
        if ((change.position - down.position).getDistance() <= viewConfiguration.touchSlop) continue
        change.consume()
        awaitPointerEvent(PointerEventPass.Main)
        return change
    }
}

@Composable
private fun BoardGrip(label: String, modifier: Modifier) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Box(modifier.pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR))),
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(18.dp).menuDescription(label)) {
            for (row in 0..2) for (column in 0..1) {
                val x = center.x + (column - .5f) * 5.dp.toPx()
                val y = center.y + (row - 1) * 5.dp.toPx()
                drawCircle(color, 1.65.dp.toPx(), Offset(x, y))
            }
        }
    }
}
