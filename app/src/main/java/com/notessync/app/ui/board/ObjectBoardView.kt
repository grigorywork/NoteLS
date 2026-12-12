package com.notessync.app.ui.board

import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.ViewQuilt
import androidx.compose.material.icons.filled.QueryStats
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import com.notessync.app.ui.motion.LocalAppMotion
import com.notessync.app.ui.tasks.CountdownDeadlineDialog
import com.notessync.app.ui.tasks.CountdownDurationDialog
import com.notessync.app.ui.tasks.CountdownTarget
import com.notessync.app.ui.tasks.MAX_TASK_CUSTOM_COUNTDOWN_MINUTES
import com.notessync.app.ui.tasks.taskCountdownPresets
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.data.local.model.NoteIdentity
import com.notessync.app.i18n.uiText
import com.notessync.app.notes.board.BoardColumn
import com.notessync.app.notes.board.BoardColumnRole
import com.notessync.app.notes.board.BoardRevision
import com.notessync.app.notes.board.ObjectBoard
import com.notessync.app.notes.board.QueueTarget
import com.notessync.app.notes.board.moveInQueue
import com.notessync.app.notes.board.removeColumnTo
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import com.notessync.app.ui.theme.AppDropdownMenu
import kotlinx.coroutines.launch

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
    onMoveToObject: ((NoteCardEntry) -> Unit)? = null,
    onQueueMove: ((NoteCardEntry, String, QueueTarget) -> Unit)? = null,
    onTemplates: (() -> Unit)? = null,
    onAnalytics: (() -> Unit)? = null,
    deadlineNow: Long = System.currentTimeMillis(),
    onOpenFull: (NoteCardEntry) -> Unit = onOpen
) {
    val columns = remember(board) { board.visibleColumns() }
    val colors = MaterialTheme.colorScheme
    val columnBackground = lerp(colors.surface, colors.surfaceVariant, .25f)
    val cardBackground = lerp(colors.surface, colors.surfaceVariant, .43f)
    val columnBorder = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .50f))
    val workflow = columns.any { it.templateColumnId != null }
    val (completed, active) = remember(notes, board, workflow) {
        notes.partition { isCompletedBoardCard(board, workflow, it) }
    }
    val notesByIdentity = remember(notes) { notes.associateBy(NoteCardEntry::identity) }
    val cards = remember(active, board) {
        if (board.placements.isEmpty()) return@remember mapOf<String?, List<NoteCardEntry>>(null to active)
        active.groupBy { board.visibleColumnId(it.syncId) }
            .mapValues { (columnId, members) ->
                val (ranked, unranked) = members.partition { note ->
                    board.placements[note.syncId]?.let { !it.deleted && it.columnId == columnId } == true
                }
                if (ranked.isEmpty()) members else {
                    val indexed = ranked.associateBy { it.syncId }
                    board.orderedNoteIds(indexed.keys, columnId).mapNotNull(indexed::get) + unranked
                }
            }
    }
    val columnBounds = remember { mutableStateMapOf<String?, Rect>() }
    val columnHandles = remember { mutableMapOf<String, Rect>() }
    val cardBounds = remember { mutableStateMapOf<NoteIdentity, BoardCardBounds>() }
    val handleBounds = remember { mutableMapOf<NoteIdentity, Rect>() }
    val columnLists = remember { mutableStateMapOf<String, Pair<LazyListState, Rect>>() }
    val scroll = rememberLazyListState()
    val firstWorkflowColumn = columns.firstOrNull()?.takeIf {
        it.templateColumnId != null || it.role == BoardColumnRole.QUEUE
    }?.id
    var initialColumnAligned by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(firstWorkflowColumn) {
        if (firstWorkflowColumn != null && !initialColumnAligned) {
            initialColumnAligned = true
            scroll.scrollToItem(0)
        }
    }
    var dragging by remember { mutableStateOf<BoardDrag?>(null) }
    var draggingColumn by remember { mutableStateOf<String?>(null) }
    var dragPoint by remember { mutableStateOf(Offset.Zero) }
    val activeDrag = dragging?.takeIf { it.identity in notesByIdentity }
    var boardOrigin by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val animate = LocalAppMotion.current.enabled
    val scope = rememberCoroutineScope()
    var countdownTarget by remember { mutableStateOf<NoteIdentity?>(null) }
    var countdownDeadline by remember(countdownTarget) { mutableStateOf<NoteCardEntry?>(null) }
    var countdownCustom by remember(countdownTarget) { mutableStateOf(false) }
    var moveTarget by remember { mutableStateOf<NoteIdentity?>(null) }
    val countdownCard = countdownTarget?.let(notesByIdentity::get)?.takeIf { it.isTask && !it.isCompleted }
    val movingCard = moveTarget?.let(notesByIdentity::get)
    LaunchedEffect(countdownTarget, countdownCard == null) {
        if (countdownCard == null) countdownTarget = null
    }
    LaunchedEffect(moveTarget, movingCard == null) {
        if (movingCard == null) moveTarget = null
    }
    var viewport by remember { mutableStateOf(Rect.Zero) }
    val moveCard by rememberUpdatedState<(NoteCardEntry, String?) -> Unit>({ card, column -> move(card, column, edit) })
    var naming by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<BoardColumn?>(null) }
    var delete by remember { mutableStateOf<BoardColumn?>(null) }
    val latestColumnIds by rememberUpdatedState(remember(columns) { columns.mapTo(hashSetOf(), BoardColumn::id) })
    fun orderColumn(columnId: String, indexFor: (List<BoardColumn>, Int) -> Int) {
        edit(null) { fresh, revision ->
            val order = fresh.visibleColumns()
            val index = order.indexOfFirst { it.id == columnId }
            if (index < 0) fresh else {
                fresh.placeColumn(order[index], indexFor(order, index).coerceIn(order.indices), revision)
            }
        }
    }
    val moveColumnTo by rememberUpdatedState<(String, String) -> Unit>({ source, target ->
        orderColumn(source) { order, index -> order.indexOfFirst { it.id == target }.takeIf { it >= 0 } ?: index }
    })
    fun scrollBoard(direction: Int) {
        val lastIndex = scroll.layoutInfo.totalItemsCount - 1
        if (lastIndex < 0) return
        val next = (scroll.firstVisibleItemIndex + direction).coerceIn(0, lastIndex)
        scope.launch { if (animate) scroll.animateScrollToItem(next) else scroll.scrollToItem(next) }
    }
    fun drop(card: NoteCardEntry, destination: String?) {
        when {
            destination == COMPLETED_COLUMN -> if (card.isTask && !card.isCompleted) onComplete(card)
            isCompletedBoardCard(board, workflow, card) ->
                onMoveCompleted(card, destination)
            else -> moveCard(card, destination)
        }
    }
    val dropCard by rememberUpdatedState<(NoteCardEntry, String?) -> Unit>(::drop)
    val latestCards by rememberUpdatedState(notesByIdentity)
    val queueColumns = remember(columns) {
        columns.filter { it.role == BoardColumnRole.QUEUE }.mapTo(hashSetOf()) { it.id }
    }
    val latestQueueColumns by rememberUpdatedState(queueColumns)
    val queueMove by rememberUpdatedState<(NoteCardEntry, String, QueueTarget) -> Unit>(
        onQueueMove ?: { card, column, target ->
            edit(card) { current, revision -> current.moveInQueue(card.syncId, column, target, revision) }
        }
    )
    fun queueGuide(columnId: String, moving: NoteIdentity): Pair<NoteIdentity, Boolean>? {
        val anchors = cardBounds.values.filter {
            it.identity != moving && it.columnId == columnId && it.identity in latestCards && it.bounds.height > 0f
        }.sortedBy { it.bounds.top }
        val following = anchors.firstOrNull { dragPoint.y < it.bounds.center.y }
        return following?.let { it.identity to true } ?: anchors.lastOrNull()?.let { it.identity to false }
    }
    val dropGuide by remember {
        derivedStateOf {
            val moving = dragging?.identity ?: return@derivedStateOf null
            val queue = columnBounds.entries.firstNotNullOfOrNull { (column, rect) ->
                column?.takeIf { it in latestQueueColumns && dragPoint in rect }
            } ?: return@derivedStateOf null
            if (latestCards[moving]?.isCompleted != false) null else queueGuide(queue, moving)
        }
    }
    fun releaseDrag(source: BoardDrag) {
        val target = columnBounds.entries.firstOrNull { dragPoint in it.value } ?: return
        val latest = latestCards[source.identity] ?: return
        val destination = target.key
        if (destination != null && destination in latestQueueColumns && !latest.isCompleted) {
            val position = queueGuide(destination, source.identity)?.let { (anchor, before) ->
                if (before) QueueTarget.Before(anchor.syncId) else QueueTarget.After(anchor.syncId)
            } ?: QueueTarget.Last
            queueMove(latest, destination, position)
        } else if (destination != source.columnId) dropCard(latest, destination)
    }
    val edge = with(density) { 38.dp.toPx() }
    val scrollDirection by remember(edge, scroll) {
        derivedStateOf {
            val isDragging = dragging?.identity?.let(latestCards::containsKey) == true ||
                draggingColumn?.let(latestColumnIds::contains) == true
            when {
                !isDragging -> 0
                dragPoint.x < viewport.left + edge && scroll.canScrollBackward -> -1
                dragPoint.x > viewport.right - edge && scroll.canScrollForward -> 1
                else -> 0
            }
        }
    }
    val scrollSpeed = with(density) { 11.dp.toPx() }
    LaunchedEffect(activeDrag?.identity, draggingColumn, scrollDirection, scrollSpeed) {
        if (scrollDirection == 0) return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            if (scroll.scrollBy(scrollDirection * scrollSpeed) == 0f) break
        }
    }
    val verticalScroll by remember(edge) {
        derivedStateOf {
            if (dragging?.identity?.let(latestCards::containsKey) != true) return@derivedStateOf null
            columnLists.values.firstNotNullOfOrNull { (state, bounds) ->
                if (!bounds.contains(dragPoint)) null else when {
                    dragPoint.y < bounds.top + edge && state.canScrollBackward -> state to -1
                    dragPoint.y > bounds.bottom - edge && state.canScrollForward -> state to 1
                    else -> null
                }
            }
        }
    }
    LaunchedEffect(activeDrag?.identity, verticalScroll, scrollSpeed) {
        val (list, direction) = verticalScroll ?: return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            if (list.scrollBy(direction * scrollSpeed) == 0f) break
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Row {
                IconButton(enabled = scroll.canScrollBackward && dragging == null && draggingColumn == null,
                    onClick = { scrollBoard(-1) }) {
                    Icon(Icons.Default.ChevronLeft, uiText("Прокрутить доску влево"))
                }
                IconButton(enabled = scroll.canScrollForward && dragging == null && draggingColumn == null,
                    onClick = { scrollBoard(1) }) {
                    Icon(Icons.Default.ChevronRight, uiText("Прокрутить доску вправо"))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { rename = null; naming = true }) {
                    Icon(Icons.Default.Add, null)
                    Text(uiText("Колонка"))
                }
                if (onTemplates != null || onAnalytics != null) BoardMenu(uiText("Действия с доской")) { option ->
                    if (onTemplates != null) option(Icons.Default.ViewQuilt, uiText("Шаблоны"), onTemplates)
                    if (onAnalytics != null) option(Icons.Default.QueryStats, uiText("Аналитика"), onAnalytics)
                }
            }
        }
        BoxWithConstraints(Modifier.weight(1f).onGloballyPositioned {
            boardOrigin = it.localToRoot(Offset.Zero)
            viewport = it.boundsInRoot()
        }.pointerInput(scroll) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val point = boardOrigin + down.position
                val column = if (latestColumnIds.size < 2) null else columnHandles.entries.firstOrNull { (id, bounds) ->
                    id in latestColumnIds && point in bounds
                }?.key
                if (column != null) {
                    val start = awaitBoardHandleDrag(down) ?: return@awaitEachGesture
                    draggingColumn = column
                    dragPoint = boardOrigin + start.position
                    try {
                        val released = drag(start.id) { change ->
                            dragPoint = boardOrigin + change.position
                            change.consume()
                        }
                        if (released) {
                            currentEvent.changes.filter { it.changedToUp() }.forEach { it.consume() }
                            val destination = columnBounds.entries.firstOrNull { (id, bounds) ->
                                id != null && id in latestColumnIds && dragPoint in bounds
                            }?.key
                            if (destination != null && destination != column) moveColumnTo(column, destination)
                        }
                    } finally { draggingColumn = null }
                    return@awaitEachGesture
                }
                val source = cardBounds.values.firstOrNull { point in it.bounds } ?: return@awaitEachGesture
                val fromQueueHandle = source.columnId != null && source.columnId in latestQueueColumns &&
                    handleBounds[source.identity]?.contains(point) == true
                val start = when {
                    fromQueueHandle -> awaitBoardHandleDrag(down)
                    down.type == PointerType.Mouse -> awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                    else -> awaitLongPressOrCancellation(down.id)
                }
                if (start == null) return@awaitEachGesture
                start.consume()
                dragPoint = boardOrigin + start.position
                val active = BoardDrag(source.identity, source.columnId, point - source.origin, source.width)
                dragging = active
                try {
                    val released = drag(start.id) { change ->
                        dragPoint = boardOrigin + change.position
                        change.consume()
                    }
                    if (released) {
                        currentEvent.changes.filter { it.changedToUp() }.forEach { it.consume() }
                        releaseDrag(active)
                    }
                } finally { dragging = null }
            }
        }) {
            val columnWidth = boardColumnWidth(maxWidth)
            LazyRow(
                Modifier.fillMaxSize().padding(horizontal = 8.dp),
                state = scroll, userScrollEnabled = dragging == null && draggingColumn == null,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val displayed = when {
                    workflow -> buildList {
                        addAll(columns)
                        if (!cards[null].isNullOrEmpty()) add(null)
                        if (completed.isNotEmpty()) add(completedColumn)
                    }
                    latestQueueColumns.isEmpty() -> listOf(null) + columns + completedColumn
                    else -> columns + listOf(null, completedColumn)
                }
                items(displayed, key = { it?.id ?: "unassigned" }) { column ->
                    val columnId = column?.id
                    val isCompletedColumn = columnId == COMPLETED_COLUMN
                    val isQueue = column?.role == BoardColumnRole.QUEUE
                    val columnIndex = remember(columns, columnId) { columns.indexOfFirst { it.id == columnId } }
                    val orderedCards = if (isCompletedColumn) completed else cards[columnId].orEmpty()
                    val highlighted by remember(columnId) {
                        derivedStateOf {
                            val isCardTarget = dragging?.identity?.let(latestCards::containsKey) == true
                            val isColumnTarget = draggingColumn?.let {
                                it in latestColumnIds && columnId != null && columnId in latestColumnIds && it != columnId
                            } == true
                            (isCardTarget || isColumnTarget) && columnBounds[columnId]?.contains(dragPoint) == true
                        }
                    }
                    DisposableEffect(columnId, isQueue) {
                        onDispose {
                            columnBounds.remove(columnId)
                            if (columnId != null) columnLists.remove(columnId)
                        }
                    }
                    Surface(
                        modifier = Modifier.width(columnWidth).fillMaxHeight().onGloballyPositioned {
                            columnBounds[columnId] = it.boundsInRoot()
                        }.graphicsLayer { alpha = if (columnId != null && draggingColumn == columnId) .65f else 1f },
                        shape = MaterialTheme.shapes.medium,
                        border = columnBorder,
                        color = if (highlighted)
                            colors.secondaryContainer else boardTint(column?.color, columnBackground)
                    ) {
                        Column(Modifier.padding(8.dp)) {
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (columnIndex >= 0 && columnId != null && columns.size > 1) {
                                    DisposableEffect(columnId) { onDispose { columnHandles.remove(columnId) } }
                                    Box(Modifier.size(44.dp).testTag("board-column-grip-$columnId").onGloballyPositioned {
                                        columnHandles[columnId] = it.boundsInRoot()
                                    }, contentAlignment = Alignment.Center) {
                                        Icon(Icons.Default.DragIndicator, uiText("Перетащить колонку"), Modifier.size(20.dp))
                                    }
                                }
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
                                    AppDropdownMenu(addMenu, onDismissRequest = { addMenu = false }) {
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
                                        if (column.role == null || isQueue) {
                                            option(Icons.Default.DragIndicator, uiText(if (isQueue) "Обычная колонка" else "Сделать очередью")) {
                                                edit(null) { fresh, revision ->
                                                    val current = fresh.columns[column.id]?.takeUnless { it.deleted } ?: return@edit fresh
                                                    if (current.role != column.role) fresh else fresh.putColumn(current.copy(
                                                        role = if (isQueue) null else BoardColumnRole.QUEUE, revision = revision
                                                    ))
                                                }
                                            }
                                        }
                                        if (columnIndex > 0) {
                                            option(Icons.Default.ArrowBack, uiText("Сдвинуть влево")) {
                                                orderColumn(column.id) { _, index -> index - 1 }
                                            }
                                            if (columnIndex > 1) option(Icons.Default.VerticalAlignTop, uiText("В начало")) {
                                                orderColumn(column.id) { _, _ -> 0 }
                                            }
                                        }
                                        if (columnIndex in 0 until columns.lastIndex) {
                                            option(Icons.Default.ArrowForward, uiText("Сдвинуть вправо")) {
                                                orderColumn(column.id) { _, index -> index + 1 }
                                            }
                                            if (columnIndex < columns.lastIndex - 1) option(Icons.Default.VerticalAlignBottom, uiText("В конец")) {
                                                orderColumn(column.id) { order, _ -> order.lastIndex }
                                            }
                                        }
                                        option(Icons.Default.DeleteOutline, uiText("Удалить колонку")) { delete = column }
                                    }
                                }
                            }
                            val listState = rememberLazyListState()
                            if (isQueue) {
                                val order = remember(orderedCards) { orderedCards.map { it.identity() } }
                                val previous = remember { QueueViewport(order) }
                                SideEffect {
                                    val index = listState.firstVisibleItemIndex
                                    val first = previous.order.getOrNull(index)
                                    if (previous.order.size == order.size && first != null &&
                                        order.getOrNull(index) != first && first in order && !listState.isScrollInProgress) {
                                        listState.requestScrollToItem(index, listState.firstVisibleItemScrollOffset)
                                    }
                                    previous.order = order
                                }
                            }
                            val listModifier = if (columnId != null && isQueue) Modifier.onGloballyPositioned {
                                columnLists[columnId] = listState to it.boundsInRoot()
                            } else Modifier
                            LazyColumn(listModifier, state = listState, verticalArrangement = Arrangement.spacedBy(6.dp),
                                userScrollEnabled = dragging == null) {
                                itemsIndexed(orderedCards, key = { _, note -> note.identity() }) { index, note ->
                                    val identity = note.identity()
                                    key(identity) {
                                        DisposableEffect(identity) { onDispose { cardBounds.remove(identity); handleBounds.remove(identity) } }
                                        val placement = if (animate) Modifier.animateItem(
                                            fadeInSpec = tween(160), placementSpec = tween(160), fadeOutSpec = null
                                        ) else Modifier
                                        BoardCardTile(
                                            note = note,
                                            background = cardBackground,
                                            deadlineNow = deadlineNow,
                                            modifier = placement.testTag("board-card-${note.syncId}").drawWithContent {
                                                drawContent()
                                                val guide = dropGuide
                                                if (guide?.first == identity) {
                                                    val y = if (guide.second) 1.dp.toPx() else size.height - 1.dp.toPx()
                                                    drawLine(colors.primary, Offset(0f, y), Offset(size.width, y), 2.dp.toPx())
                                                }
                                            }.onGloballyPositioned {
                                                cardBounds[identity] = BoardCardBounds(identity, columnId,
                                                    it.boundsInRoot(), it.localToRoot(Offset.Zero), it.size.width)
                                            }.graphicsLayer { alpha = if (dragging?.identity == identity) 0.45f else 1f },
                                            onOpen = { onOpen(note) },
                                            onComplete = { onComplete(note) },
                                            onDuplicate = { onDuplicate(note) },
                                            onMove = { moveTarget = identity },
                                            onMoveToObject = onMoveToObject?.let { move -> { move(note) } },
                                            onTimer = { onTimer(note) },
                                            onCountdown = { countdownTarget = identity },
                                            queueNumber = if (isQueue) index + 1 else null,
                                            onHandlePosition = { handleBounds[identity] = it },
                                            queueOptions = if (isQueue && columnId != null) buildList {
                                                if (index > 0) {
                                                    add("В начало очереди" to { queueMove(note, columnId, QueueTarget.First) })
                                                    val previous = orderedCards[index - 1].syncId
                                                    add("На позицию выше" to { queueMove(note, columnId, QueueTarget.Before(previous)) })
                                                }
                                                if (index < orderedCards.lastIndex) {
                                                    val next = orderedCards[index + 1].syncId
                                                    add("На позицию ниже" to { queueMove(note, columnId, QueueTarget.After(next)) })
                                                    add("В конец очереди" to { queueMove(note, columnId, QueueTarget.Last) })
                                                }
                                            } else emptyList()
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val preview = activeDrag
            val previewNote = preview?.identity?.let(notesByIdentity::get)
            if (preview != null && previewNote != null) {
                Surface(
                    modifier = Modifier.offset {
                        val position = dragPoint - boardOrigin - preview.grab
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
    movingCard?.let { card ->
        AlertDialog(
            onDismissRequest = { moveTarget = null },
            title = { Text(uiText("Перенести в…")) },
            text = {
                LazyColumn {
                    item {
                        TextButton(onClick = { moveTarget = null; drop(card, null) }) { Text(uiText("Без колонки")) }
                    }
                    items(columns, key = { it.id }) { column ->
                        TextButton(onClick = { moveTarget = null; drop(card, column.id) }) { Text(column.name) }
                    }
                    if (card.isTask && !card.isCompleted) item {
                        TextButton(onClick = { moveTarget = null; drop(card, COMPLETED_COLUMN) }) { Text(uiText("Выполненные")) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { moveTarget = null }) { Text(uiText("Отмена")) } }
        )
    }
    countdownCard?.let { card ->
        val draft = countdownDeadline
        if (draft != null) CountdownDeadlineDialog(
            value = draft.taskDueAt,
            onDismiss = { countdownDeadline = null },
            onStart = { target ->
                if (target <= System.currentTimeMillis()) false else {
                    countdownTarget = null
                    onCountdown(draft, BoardCountdown.StartUntil(target, setDeadline = true))
                    true
                }
            }
        ) else if (countdownCustom) CountdownDurationDialog(
            initialMinutes = 0L,
            maxMinutes = MAX_TASK_CUSTOM_COUNTDOWN_MINUTES,
            onDismiss = { countdownCustom = false },
            onStart = { duration ->
                countdownTarget = null
                onCountdown(card, BoardCountdown.Start(duration))
                true
            },
            onStartUntil = { target ->
                if (target <= System.currentTimeMillis()) false else {
                    countdownTarget = null
                    onCountdown(card, BoardCountdown.StartUntil(target))
                    true
                }
            }
        ) else AlertDialog(
            onDismissRequest = { countdownTarget = null },
            title = { Text(uiText("Таймер")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    val active = card.taskCountdownEndAt != null || card.taskCountdownMillis > 0
                    if (active) {
                        TextButton(onClick = {
                            countdownTarget = null
                            onCountdown(card, BoardCountdown.Toggle)
                        }) { Text(uiText(if (card.taskCountdownEndAt != null) "Пауза" else "Продолжить")) }
                        TextButton(onClick = {
                            countdownTarget = null
                            onCountdown(card, BoardCountdown.Clear)
                        }) { Text(uiText("Снять таймер")) }
                    }
                    taskCountdownPresets.forEach { (label, minutes) ->
                        TextButton(onClick = {
                            countdownTarget = null
                            onCountdown(card, BoardCountdown.Start(minutes * 60_000L))
                        }) { Text(uiText(label)) }
                    }
                    TextButton(onClick = {
                        CountdownTarget.endOfDay(Instant.now(), ZoneId.systemDefault())?.let { target ->
                            countdownTarget = null
                            onCountdown(card, BoardCountdown.StartUntil(target.toEpochMilli()))
                        }
                    }) { Text(uiText("До конца дня")) }
                    TextButton(onClick = { countdownCustom = true }) { Text(uiText("Своё время…")) }
                    TextButton(onClick = {
                        val dueAt = card.taskDueAt
                        if (dueAt != null && dueAt > System.currentTimeMillis()) {
                            countdownTarget = null
                            onCountdown(card, BoardCountdown.StartUntil(dueAt, setDeadline = true))
                        } else countdownDeadline = card
                    }) { Text(uiText("До срока выполнения")) }
                }
            },
            confirmButton = { TextButton(onClick = { countdownTarget = null }) { Text(uiText("Закрыть")) } }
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
        var destination by remember(target.id) { mutableStateOf<String?>(null) }
        val destinations = columns.filterNot { it.id == target.id }
        val canRemove = columns.any { it.id == target.id } &&
            (destination == null || destinations.any { it.id == destination })
        AlertDialog(
            onDismissRequest = { delete = null },
            title = { Text(uiText("Удалить колонку?")) },
            text = {
                Column {
                    Text(uiText("Куда переместить карточки"))
                    LazyColumn(Modifier.heightIn(max = 240.dp).selectableGroup()) {
                        item { ColumnDestination(uiText("Без колонки"), destination == null) { destination = null } }
                        items(destinations, key = BoardColumn::id) { column ->
                            ColumnDestination(column.name, destination == column.id) { destination = column.id }
                        }
                    }
                }
            },
            confirmButton = { TextButton(enabled = canRemove, onClick = {
                val destinationId = destination
                delete = null
                edit(null) { fresh, revision ->
                    checkNotNull(fresh.removeColumnTo(target.id, destinationId, revision))
                }
            }) { Text(uiText("Удалить")) } },
            dismissButton = { TextButton(onClick = { delete = null }) { Text(uiText("Отмена")) } }
        )
    }
}

@Composable
private fun ColumnDestination(label: String, selected: Boolean, choose: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = choose)
        .padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null)
        Text(label)
    }
}

internal sealed interface BoardCountdown {
    data class Start(val durationMillis: Long) : BoardCountdown
    data class StartUntil(val at: Long, val setDeadline: Boolean = false) : BoardCountdown
    data object Toggle : BoardCountdown
    data object Clear : BoardCountdown
}

internal fun boardColumnWidth(container: Dp): Dp = (container - 36.dp).coerceIn(220.dp, 304.dp)

internal fun isCompletedBoardCard(board: ObjectBoard, workflow: Boolean, card: NoteCardEntry) =
    card.isTask && card.isCompleted && (!workflow || board.visibleColumnId(card.syncId) == null)

private const val COMPLETED_COLUMN = "completed"
private val completedColumn = BoardColumn(COMPLETED_COLUMN, "", Long.MAX_VALUE, BoardRevision(0, ""))

private data class BoardCardBounds(val identity: NoteIdentity, val columnId: String?,
    val bounds: Rect, val origin: Offset, val width: Int)

private data class BoardDrag(val identity: NoteIdentity, val columnId: String?, val grab: Offset, val width: Int)

private class QueueViewport(var order: List<NoteIdentity>)

private suspend fun AwaitPointerEventScope.awaitBoardHandleDrag(down: PointerInputChange): PointerInputChange? {
    while (true) {
        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: return null
        if (!change.pressed || change.isConsumed) return null
        if ((change.position - down.position).getDistance() <= viewConfiguration.touchSlop) continue
        change.consume()
        awaitPointerEvent(PointerEventPass.Main)
        return change
    }
}

private fun NoteCardEntry.identity() = NoteIdentity(id, syncId)

private fun move(note: NoteCardEntry, target: String?, edit: (NoteCardEntry?, BoardEdit) -> Unit) {
    edit(note) { fresh, revision ->
        if (target != null && fresh.columns[target]?.deleted != false) fresh
        else fresh.placeAtEnd(note.syncId, target, revision)
    }
}

private fun Long.incrementPosition() = if (this == Long.MAX_VALUE) this else this + 1
