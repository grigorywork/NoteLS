package com.notessync.app.ui.board

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.i18n.uiText
import com.notessync.app.notes.board.BOARD_COMMENT_LIMIT
import com.notessync.app.notes.board.BOARD_RECIPIENT_LIMIT
import com.notessync.app.notes.board.BoardColumn
import com.notessync.app.notes.board.BoardColumnRole
import com.notessync.app.notes.board.BoardStageFact
import com.notessync.app.notes.board.ObjectBoard
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
internal fun BoardAnalyticsDialog(
    board: ObjectBoard,
    entries: List<NoteCardEntry>,
    dismiss: () -> Unit,
    save: suspend (NoteCardEntry, BoardColumn, BoardStageFact?, Long?, String, String) -> Boolean
) {
    val tasks = remember(entries) { entries.filter { it.isTask } }
    val columns = remember(board) { board.visibleColumns() }
    val totals = remember(tasks, board) { tasks.groupingBy { board.visibleColumnId(it.syncId) }.eachCount() }
    var editing by remember { mutableStateOf(false) }
    if (editing) {
        EditBoardFact(board, tasks, columns, { editing = false }, save)
        return
    }

    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(uiText("Аналитика")) },
        text = {
            LazyColumn(Modifier.heightIn(max = 440.dp)) {
                item {
                    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                        Text(uiText("Сейчас на этапах"), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        Text(tasks.size.toString(), style = MaterialTheme.typography.titleSmall)
                    }
                }
                items(columns, key = { it.id }) { column ->
                    StageTotal(column.name, totals[column.id] ?: 0)
                }
                if ((totals[null] ?: 0) > 0) item {
                    StageTotal(uiText("Без колонки"), totals.getValue(null))
                }
            }
        },
        confirmButton = {
            TextButton(enabled = columns.isNotEmpty() && tasks.isNotEmpty(), onClick = { editing = true }) {
                Text(uiText("Внести данные"))
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(uiText("Закрыть")) } }
    )
}

@Composable
private fun StageTotal(label: String, count: Int) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(label, Modifier.weight(1f))
        Text(count.toString(), color = MaterialTheme.colorScheme.primary)
    }
    HorizontalDivider()
}

@Composable
private fun EditBoardFact(
    board: ObjectBoard,
    tasks: List<NoteCardEntry>,
    columns: List<BoardColumn>,
    dismiss: () -> Unit,
    save: suspend (NoteCardEntry, BoardColumn, BoardStageFact?, Long?, String, String) -> Boolean
) {
    var taskId by remember { mutableStateOf(tasks.firstOrNull()?.syncId) }
    val task = tasks.firstOrNull { it.syncId == taskId }
    var stageId by remember(taskId) { mutableStateOf(taskId?.let(board::visibleColumnId) ?: columns.firstOrNull()?.id) }
    val stage = columns.firstOrNull { it.id == stageId }
    key(taskId, stageId) {
        val existing = remember { board.facts["$taskId/$stageId"] }
        FactFields(task, stage, tasks, columns, existing, dismiss, { taskId = it }, { stageId = it }, save)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FactFields(
    task: NoteCardEntry?,
    stage: BoardColumn?,
    tasks: List<NoteCardEntry>,
    columns: List<BoardColumn>,
    existing: BoardStageFact?,
    dismiss: () -> Unit,
    chooseTask: (String) -> Unit,
    chooseColumn: (String) -> Unit,
    save: suspend (NoteCardEntry, BoardColumn, BoardStageFact?, Long?, String, String) -> Boolean
) {
    var date by remember { mutableStateOf(existing?.dateEpochDay) }
    var recipient by remember { mutableStateOf(existing?.recipient.orEmpty()) }
    var comment by remember { mutableStateOf(existing?.comment.orEmpty()) }
    var dateOpen by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val dateLabel = uiText(when (stage?.role) {
        BoardColumnRole.SIGNED -> "Дата подписания"
        BoardColumnRole.HANDOVER -> "Дата сдачи"
        else -> "Дата"
    })
    val recipientLabel = uiText(when (stage?.role) {
        BoardColumnRole.SIGNED -> "Кто подписал"
        BoardColumnRole.HANDOVER -> "Кому передали"
        else -> "Получатель"
    })
    val noTitle = uiText("Без названия")
    val dateText = date?.let { LocalDate.ofEpochDay(it).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) }
    AlertDialog(
        onDismissRequest = { if (!working) dismiss() },
        title = { Text(uiText("Внести данные")) },
        text = {
            LazyColumn(Modifier.heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item {
                    FactChoice(uiText("Карточка"), task?.title?.ifBlank { noTitle }, tasks, { it.title.ifBlank { noTitle } }, !working) {
                        chooseTask(it.syncId)
                    }
                }
                item {
                    FactChoice(uiText("Этап"), stage?.name, columns, { it.name }, !working) {
                        chooseColumn(it.id)
                    }
                }
                item {
                    Row {
                        TextButton(onClick = { dateOpen = true }, enabled = !working) {
                            Text(dateText ?: dateLabel)
                        }
                        if (date != null) TextButton(onClick = { date = null }, enabled = !working) {
                            Text(uiText("Очистить"))
                        }
                    }
                }
                item {
                    OutlinedTextField(recipient, { if (it.length <= BOARD_RECIPIENT_LIMIT) recipient = it },
                        enabled = !working, singleLine = true, label = { Text(recipientLabel) },
                        modifier = Modifier.testTag("board-fact-recipient"))
                }
                item {
                    OutlinedTextField(comment, { if (it.length <= BOARD_COMMENT_LIMIT) comment = it },
                        enabled = !working, label = { Text(uiText("Комментарий")) }, minLines = 2,
                        modifier = Modifier.testTag("board-fact-comment"))
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !working && task != null && stage != null, onClick = {
                if (task == null || stage == null) return@TextButton
                working = true
                scope.launch {
                    try {
                        if (save(task, stage, existing, date, recipient.trim(), comment.trim())) dismiss()
                    } finally {
                        working = false
                    }
                }
            }) { Text(uiText("Сохранить")) }
        },
        dismissButton = { TextButton(onClick = dismiss, enabled = !working) { Text(uiText("Отмена")) } }
    )
    if (dateOpen) {
        val initialDate = date?.let(LocalDate::ofEpochDay)?.takeIf { it.year in 1900..2100 }
        val picker = rememberDatePickerState(initialSelectedDateMillis = initialDate?.toEpochDay()?.times(DAY_MILLIS),
            yearRange = 1900..2100)
        DatePickerDialog(
            onDismissRequest = { dateOpen = false },
            confirmButton = {
                TextButton(onClick = {
                    date = picker.selectedDateMillis?.div(DAY_MILLIS)
                    dateOpen = false
                }) { Text(uiText("Выбрать")) }
            },
            dismissButton = { TextButton(onClick = { dateOpen = false }) { Text(uiText("Отмена")) } }
        ) { DatePicker(picker) }
    }
}

@Composable
private fun <T> FactChoice(label: String, selected: String?, options: List<T>, name: (T) -> String, enabled: Boolean, choose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall)
        Box {
            TextButton(onClick = { open = true }, enabled = enabled && options.isNotEmpty()) {
                Text(selected ?: uiText("Выбрать"))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { option ->
                    DropdownMenuItem(text = { Text(name(option)) }, onClick = { open = false; choose(option) })
                }
            }
        }
    }
}

private const val DAY_MILLIS = 86_400_000L
