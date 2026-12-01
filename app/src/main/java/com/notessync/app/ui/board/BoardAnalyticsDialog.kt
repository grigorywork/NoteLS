package com.notessync.app.ui.board

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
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

@Composable
internal fun BoardAnalyticsDialog(
    board: ObjectBoard,
    entries: List<NoteCardEntry>,
    facts: Map<String, BoardStageFact>?,
    dismiss: () -> Unit,
    save: suspend (NoteCardEntry, BoardColumn, BoardStageFact?, Long?, String, String) -> Boolean
) {
    val tasks = remember(entries) { entries.filter { it.isTask } }
    val columns = remember(board) { board.visibleColumns() }
    val workflow = columns.any { it.templateColumnId != null }
    val (completed, totals) = remember(tasks, board, workflow) {
        val (done, active) = tasks.partition { isCompletedBoardCard(board, workflow, it) }
        done.size to active.groupingBy { board.visibleColumnId(it.syncId) }.eachCount()
    }
    val notesById = remember(tasks) { tasks.associateBy { it.syncId } }
    val stagesById = remember(columns) { columns.associateBy { it.id } }
    val saved = remember(notesById, stagesById, facts) {
        facts.orEmpty().values.filter {
            it.noteId in notesById && it.columnId in stagesById &&
                (it.dateEpochDay != null || it.recipient.isNotBlank() || it.comment.isNotBlank())
        }.sortedWith(compareBy({ notesById.getValue(it.noteId).title }, { stagesById.getValue(it.columnId).position }, { it.key }))
    }
    var editing by remember { mutableStateOf<Pair<String, String>?>(null) }
    val selected = editing
    if (selected != null && facts != null) {
        EditBoardFact(board, tasks, columns, facts, selected, { editing = null }, save)
        return
    }
    val noTitle = uiText("Без названия")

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
                if (completed > 0) item { StageTotal(uiText("Выполненные"), completed) }
                if (saved.isNotEmpty()) item {
                    Text(uiText("Сохранённые данные"), Modifier.padding(top = 16.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.titleSmall)
                }
                items(saved, key = { "fact/${it.key}" }) { fact ->
                    val task = notesById.getValue(fact.noteId)
                    val stage = stagesById.getValue(fact.columnId)
                    SavedBoardFact(task.title.ifBlank { noTitle }, stage.name, fact) {
                        editing = fact.noteId to fact.columnId
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = facts != null && columns.isNotEmpty() && tasks.isNotEmpty(), onClick = {
                val task = tasks.first()
                editing = task.syncId to (board.visibleColumnId(task.syncId) ?: columns.first().id)
            }) {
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
private fun SavedBoardFact(title: String, stage: String, fact: BoardStageFact, onEdit: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onEdit).padding(vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge)
        Text(listOfNotNull(stage, fact.dateEpochDay?.let { boardFactDateText(it) }).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall)
        if (fact.recipient.isNotBlank()) Text(fact.recipient, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (fact.comment.isNotBlank()) Text(fact.comment, maxLines = 4, overflow = TextOverflow.Ellipsis)
    }
    HorizontalDivider()
}

@Composable
private fun EditBoardFact(
    board: ObjectBoard,
    tasks: List<NoteCardEntry>,
    columns: List<BoardColumn>,
    facts: Map<String, BoardStageFact>,
    initial: Pair<String, String>,
    dismiss: () -> Unit,
    save: suspend (NoteCardEntry, BoardColumn, BoardStageFact?, Long?, String, String) -> Boolean
) {
    var taskId by remember(initial) { mutableStateOf(initial.first) }
    var stageId by remember(initial) { mutableStateOf(initial.second) }
    val task = tasks.firstOrNull { it.syncId == taskId }
    val stage = columns.firstOrNull { it.id == stageId }
    if (task == null || stage == null) {
        LaunchedEffect(taskId, stageId) { dismiss() }
        return
    }
    key(taskId, stageId) {
        FactFields(task, stage, tasks, columns, facts["$taskId/$stageId"], dismiss, chooseTask = { identity ->
            taskId = identity
            stageId = board.visibleColumnId(identity) ?: columns.first().id
        }, chooseColumn = { stageId = it }, save = save)
    }
}
@Composable
private fun FactFields(
    task: NoteCardEntry,
    stage: BoardColumn,
    tasks: List<NoteCardEntry>,
    columns: List<BoardColumn>,
    current: BoardStageFact?,
    dismiss: () -> Unit,
    chooseTask: (String) -> Unit,
    chooseColumn: (String) -> Unit,
    save: suspend (NoteCardEntry, BoardColumn, BoardStageFact?, Long?, String, String) -> Boolean
) {
    var baseline by remember { mutableStateOf(current) }
    var date by remember { mutableStateOf(current?.dateEpochDay) }
    var recipient by remember { mutableStateOf(current?.recipient.orEmpty()) }
    var comment by remember { mutableStateOf(current?.comment.orEmpty()) }
    var dateOpen by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    val stale = baseline != current
    if (baseline != null && current == null) {
        // Loss of the readable record can precede the task list's invalidation.
        LaunchedEffect(task.syncId, stage.id) { dismiss() }
        return
    }
    val scope = rememberCoroutineScope()
    val dateLabel = uiText(when (stage.role) {
        BoardColumnRole.SIGNED -> "Дата подписания"
        BoardColumnRole.HANDOVER -> "Дата сдачи"
        else -> "Дата"
    })
    val recipientLabel = uiText(when (stage.role) {
        BoardColumnRole.SIGNED -> "Кто подписал"
        BoardColumnRole.HANDOVER -> "Кому передали"
        else -> "Получатель"
    })
    val noTitle = uiText("Без названия")
    val dateText = date?.let { boardFactDateText(it) }
    AlertDialog(
        onDismissRequest = { if (!working) dismiss() },
        title = { Text(uiText("Внести данные")) },
        text = {
            LazyColumn(Modifier.heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (stale) item {
                    Text(uiText("Сведения по этапу изменились."), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = {
                        baseline = current
                        date = current?.dateEpochDay
                        recipient = current?.recipient.orEmpty()
                        comment = current?.comment.orEmpty()
                        saveFailed = false
                    }, enabled = !working) { Text(uiText("Загрузить новые данные")) }
                } else if (saveFailed) item {
                    Text(uiText("Не удалось сохранить данные. Повторите."), color = MaterialTheme.colorScheme.error)
                }
                item {
                    FactChoice(uiText("Карточка"), task.title.ifBlank { noTitle }, tasks, { it.title.ifBlank { noTitle } }, !working) {
                        chooseTask(it.syncId)
                    }
                }
                item {
                    FactChoice(uiText("Этап"), stage.name, columns, { it.name }, !working) {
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
            TextButton(enabled = !working && !stale, onClick = {
                working = true
                saveFailed = false
                scope.launch {
                    try {
                        if (save(task, stage, baseline, date, recipient.trim(), comment.trim())) dismiss()
                        else saveFailed = true
                    } finally {
                        working = false
                    }
                }
            }) { Text(uiText("Сохранить")) }
        },
        dismissButton = { TextButton(onClick = dismiss, enabled = !working) { Text(uiText("Отмена")) } }
    )
    if (dateOpen) {
        BoardFactDatePicker(date, dismiss = { dateOpen = false }) {
            date = it
            dateOpen = false
        }
    }
}

@Composable
private fun <T> FactChoice(label: String, selected: String?, options: List<T>, name: (T) -> String, enabled: Boolean, choose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall)
        TextButton(onClick = { open = true }, enabled = enabled && options.isNotEmpty()) {
            Text(selected ?: uiText("Выбрать"))
        }
    }
    if (open && enabled) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(label) },
        text = {
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(options) { option ->
                    TextButton(onClick = { open = false; choose(option) }, modifier = Modifier.fillMaxWidth()) {
                        Text(name(option), Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(uiText("Отмена")) } }
    )
}
