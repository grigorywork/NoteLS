package com.notessync.app.ui.board

import androidx.compose.foundation.gestures.detectDragGestures

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.i18n.uiText
import com.notessync.app.ui.notes.noteAccent
import com.notessync.app.ui.tasks.CountdownIndicator
import com.notessync.app.ui.tasks.TaskDeadlineLabel
import com.notessync.app.ui.tasks.TaskTimerIndicator

@Composable
internal fun BoardCardTile(
    note: NoteCardEntry,
    modifier: Modifier,
    background: Color,
    deadlineNow: Long,
    onOpen: () -> Unit,
    onComplete: () -> Unit,
    onDuplicate: () -> Unit,
    onMove: () -> Unit,
    onTimer: () -> Unit,
    onCountdown: () -> Unit,
    onMoveToObject: (() -> Unit)? = null,
    queueNumber: Int? = null,
    onHandlePosition: (Rect) -> Unit = {},
    onHandleDragStart: (Offset) -> Unit = {},
    onHandleDrag: (Offset) -> Unit = {},
    onHandleDragEnd: (Boolean) -> Unit = {},
    queueOptions: List<Pair<String, () -> Unit>> = emptyList()
) {
    val cardColor = boardTint(if (note.isTask) note.taskColor else note.noteColor,
        background, strength = if (note.isCompleted) .25f else .15f)
    Card(
        onClick = onOpen,
        colors = CardDefaults.cardColors(containerColor = cardColor, contentColor = noteAccent(note, cardColor)),
        modifier = modifier
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (queueNumber != null) {
                Text(queueNumber.toString(), Modifier.padding(start = 8.dp),
                    style = MaterialTheme.typography.labelSmall)
            }
            if (note.isTask) {
                Checkbox(checked = note.isCompleted, onCheckedChange = { onComplete() })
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
                    TaskTimerIndicator(note.taskElapsedMillis, note.taskTimerStartedAt, compact = true, trackedTime = true)
                }
                if (note.isTask && (note.taskCountdownMillis > 0 || note.taskCountdownEndAt != null)) {
                    CountdownIndicator(note.taskCountdownMillis, note.taskCountdownEndAt, animateIcon = false, compact = true)
                }
            }
            if (queueNumber != null) QueueDragHandle(note.syncId, onHandlePosition, onHandleDragStart, onHandleDrag,
                onHandleDragEnd)
            BoardMenu(uiText("Действия с карточкой")) { option ->
                option(Icons.Default.OpenInNew, uiText("Открыть карточку"), onOpen)
                option(Icons.Default.ContentCopy, uiText("Дублировать"), onDuplicate)
                option(Icons.AutoMirrored.Filled.ArrowForward, uiText("Перенести в…"), onMove)
                if (onMoveToObject != null) {
                    option(Icons.Default.Folder, uiText("Переместить в объект"), onMoveToObject)
                }
                queueOptions.forEach { (label, action) ->
                    option(Icons.Default.DragIndicator, uiText(label), action)
                }
                if (note.isTask) {
                    option(if (note.isCompleted) Icons.Default.RestartAlt else Icons.Default.Check,
                        uiText(if (note.isCompleted) "Вернуть в работу" else "Отметить выполненной"), onComplete)
                }
                if (note.isTask && !note.isCompleted) {
                    val running = note.taskTimerStartedAt != null
                    option(if (running) Icons.Default.Pause else Icons.Default.PlayArrow,
                        uiText(if (running) "Приостановить секундомер" else "Запустить секундомер"), onTimer)
                    option(Icons.Default.Timer, uiText("Таймер"), onCountdown)
                }
            }
        }
    }
}

@Composable
private fun QueueDragHandle(
    identity: String,
    boundsChanged: (Rect) -> Unit,
    dragStart: (Offset) -> Unit,
    drag: (Offset) -> Unit,
    dragEnd: (Boolean) -> Unit
) {
    var coordinates by remember(identity) { mutableStateOf<LayoutCoordinates?>(null) }
    val start by rememberUpdatedState(dragStart)
    val move by rememberUpdatedState(drag)
    val finished by rememberUpdatedState(dragEnd)
    Box(
        Modifier.size(width = 28.dp, height = 44.dp)
            .onGloballyPositioned {
                coordinates = it
                boundsChanged(it.boundsInRoot())
            }
            .pointerInput(identity) {
                detectDragGestures(
                    onDragStart = { point -> coordinates?.takeIf { it.isAttached }?.localToRoot(point)?.let(start) },
                    onDragEnd = { finished(true) },
                    onDragCancel = { finished(false) }
                ) { change, _ ->
                    change.consume()
                    coordinates?.takeIf { it.isAttached }?.localToRoot(change.position)?.let(move)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Default.DragIndicator, uiText("Место в очереди"), Modifier.size(20.dp))
    }
}

@Composable
internal fun BoardMenu(label: String, extraMenu: @Composable () -> Unit = {},
    content: @Composable (@Composable (ImageVector, String, () -> Unit) -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, label) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            content { icon, title, action ->
                DropdownMenuItem(text = { Text(title) }, leadingIcon = { Icon(icon, null) }, onClick = {
                    open = false
                    action()
                })
            }
        }
        extraMenu()
    }
}
