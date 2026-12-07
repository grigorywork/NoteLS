package com.notessync.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notessync.app.notes.board.BOARD_COMMENT_LIMIT
import com.notessync.app.notes.board.BOARD_RECIPIENT_LIMIT
import com.notessync.app.notes.board.BoardColumn
import com.notessync.app.notes.board.BoardColumnRole
import com.notessync.app.notes.board.BoardStageFact
import com.notessync.app.notes.board.BoardTemplate
import com.notessync.app.notes.board.BoardTemplateColumn
import com.notessync.app.notes.board.BoardTemplatePlan
import com.notessync.app.notes.board.ObjectBoard
import com.notessync.app.notes.board.planTemplate
import com.notessync.app.security.MAX_PASSWORD_LENGTH
import com.notessync.app.security.MIN_PASSWORD_LENGTH
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.sync.protocol.NotebookObjectDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

@Composable
internal fun NameDialog(title: String, initial: String, dismiss: () -> Unit, save: (String) -> Unit) {
    var name by remember(initial) { mutableStateOf(initial) }
    Form(title, dismiss, confirm = { save(name) }, enabled = name.isNotBlank()) {
        OutlinedTextField(name, { if (it.length <= 120) name = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(t("Название", "Name")) })
    }
}

@Composable
internal fun UnlockDialog(verify: (String) -> Boolean, dismiss: () -> Unit, unlocked: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Form(t("Пароль", "Password"), dismiss, confirm = {
        val secret = password
        password = ""
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { verify(secret) }
            busy = false
            if (result) unlocked() else error = true
        }
    }, enabled = !busy && password.isNotEmpty(), confirmLabel = t("Разблокировать", "Unlock")) {
        OutlinedTextField(password, { if (it.length <= MAX_PASSWORD_LENGTH) password = it; error = false },
            Modifier.fillMaxWidth(), visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            singleLine = true, enabled = !busy, isError = error,
            label = { Text(t("Пароль", "Password")) })
        if (error) Text(t("Неверный пароль.", "Incorrect password."), color = MaterialTheme.colorScheme.error)
    }
}

@Composable
internal fun PasswordDialog(busy: Boolean, dismiss: () -> Unit, title: String = t("Пароль блокнота", "Notebook password"),
    save: (String) -> Unit) {
    var secret by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    Form(title, dismiss, confirm = { save(secret) },
        enabled = !busy && secret.length >= MIN_PASSWORD_LENGTH && secret == repeat) {
        OutlinedTextField(secret, { if (it.length <= MAX_PASSWORD_LENGTH) secret = it }, Modifier.fillMaxWidth(),
            singleLine = true, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            label = { Text(t("Пароль", "Password")) })
        OutlinedTextField(repeat, { if (it.length <= MAX_PASSWORD_LENGTH) repeat = it }, Modifier.fillMaxWidth(),
            singleLine = true, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            label = { Text(t("Повторите пароль", "Confirm password")) })
    }
}

@Composable
internal fun ObjectChooser(objects: List<NotebookObjectDto>, dismiss: () -> Unit, choose: (String?) -> Unit) {
    var search by remember { mutableStateOf("") }
    Form(t("Назначить объект", "Assign object"), dismiss, scroll = false) {
        SearchField(search, { search = it }, t("Поиск объектов", "Find objects"))
        TextButton(onClick = { choose(null) }) { Text(t("Без объекта", "No object")) }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 350.dp)) {
            items(objects.filter { it.name.contains(search.trim(), true) }.sortedBy { it.name.lowercase() }, key = { it.id }) {
                TextButton(onClick = { choose(it.id) }) { Text(it.name) }
            }
        }
    }
}

@Composable
internal fun ColumnDialog(existing: BoardColumn?, dismiss: () -> Unit, save: (String, BoardColumnRole?) -> Unit) {
    var name by remember(existing) { mutableStateOf(existing?.name.orEmpty()) }
    var role by remember(existing) { mutableStateOf(existing?.role) }
    Form(t("Колонка", "Column"), dismiss, confirm = { save(name, role) }, enabled = name.isNotBlank()) {
        OutlinedTextField(name, { if (it.length <= 120) name = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(t("Название", "Name")) })
        RoleField(role) { role = it }
    }
}

@Composable
internal fun TemplatesDialog(board: ObjectBoard, templates: List<BoardTemplate>, busy: Boolean, dismiss: () -> Unit,
    save: (BoardTemplate?, String, List<BoardTemplateColumn>, () -> Unit) -> Unit,
    apply: (BoardTemplate, BoardTemplatePlan, Map<String, String?>) -> Unit) {
    val builtIn = remember { documentsTemplate() }
    var editing by remember { mutableStateOf(false) }
    var editingTemplate by remember { mutableStateOf<BoardTemplate?>(null) }
    var selected by remember { mutableStateOf<BoardTemplate?>(null) }
    val template = selected
    if (editing) {
        val prior = editingTemplate
        TemplateEditor(prior, busy, { editing = false }) { name, columns -> save(prior, name, columns) { editing = false } }
    } else if (template != null) {
        val plan = remember(board, template) { board.planTemplate(template) }
        var destinations by remember(plan) { mutableStateOf(emptyMap<String, String?>()) }
        val removed = board.visibleColumns().filter { it.id in plan.removed }
        Form(template.name, { selected = null }, confirm = { apply(template, plan, destinations) },
            enabled = !busy && removed.all { it.id in destinations }, confirmLabel = t("Применить", "Apply")) {
            template.columns.forEach { Text(it.name) }
            if (removed.isNotEmpty()) Text(t("Выберите, куда перенести задачи из каждой заменяемой колонки.",
                "Choose where to move tasks for each column being replaced."))
            removed.forEach { column ->
                val stage = template.columns.firstOrNull { it.id == destinations[column.id] }
                Choice(column.name + " → " + when {
                    stage != null -> stage.name
                    column.id in destinations -> t("Без колонки", "Unplaced")
                    else -> t("Выбрать", "Choose")
                }, listOf(null to t("Без колонки", "Unplaced")) + template.columns.map { it.id to it.name }) {
                    destinations = destinations + (column.id to it)
                }
            }
        }
    } else {
        Form(t("Шаблоны", "Templates"), dismiss) {
            TextButton(onClick = { editingTemplate = null; editing = true }) { Text(t("+ Свой шаблон", "+ Custom template")) }
            (listOf(builtIn) + templates.filter { it.id != builtIn.id }).forEach { item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { selected = item }, modifier = Modifier.weight(1f)) { Text(item.name) }
                    if (item != builtIn) TextButton(onClick = { editingTemplate = item; editing = true }) {
                        Text(t("Изменить", "Edit"))
                    }
                }
            }
        }
    }
}

@Composable
private fun TemplateEditor(template: BoardTemplate?, busy: Boolean, dismiss: () -> Unit,
    save: (String, List<BoardTemplateColumn>) -> Unit) {
    var name by remember(template) { mutableStateOf(template?.name.orEmpty()) }
    var columns by remember(template) { mutableStateOf(template?.columns ?: listOf(BoardTemplateColumn(uuid(), ""))) }
    fun update(index: Int, item: BoardTemplateColumn) {
        columns = columns.toMutableList().apply { set(index, item) }
    }
    Form(t("Свой шаблон", "Custom template"), dismiss,
        confirm = { save(name, columns.map { it.copy(name = it.name.trim()) }) },
        enabled = !busy && name.isNotBlank() && columns.isNotEmpty() && columns.all { it.name.isNotBlank() }) {
        OutlinedTextField(name, { if (it.length <= 120) name = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(t("Название шаблона", "Template name")) })
        columns.forEachIndexed { index, item -> key(item.id) {
            OutlinedTextField(item.name, { if (it.length <= 120) update(index, item.copy(name = it)) },
                Modifier.fillMaxWidth(), singleLine = true, label = { Text(t("Колонка", "Column")) })
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoleField(item.role) { update(index, item.copy(role = it)) }
                TextButton(onClick = {
                    columns = columns.toMutableList().apply { add(index - 1, removeAt(index)) }
                }, enabled = index > 0) { Text("↑", Modifier.menuDescription(t("Выше", "Move up"))) }
                TextButton(onClick = {
                    columns = columns.toMutableList().apply { add(index + 1, removeAt(index)) }
                }, enabled = index < columns.lastIndex) { Text("↓", Modifier.menuDescription(t("Ниже", "Move down"))) }
                TextButton(onClick = { columns = columns.filterNot { it.id == item.id } }, enabled = columns.size > 1) {
                    Text("×", Modifier.menuDescription(t("Удалить", "Remove")))
                }
            }
        } }
        TextButton(onClick = { columns = columns + BoardTemplateColumn(uuid(), "") }, enabled = columns.size < 128) {
            Text(t("+ Колонка", "+ Column"))
        }
    }
}

@Composable
internal fun AnalyticsDialog(board: ObjectBoard, notes: List<NoteDto>, facts: Map<String, BoardStageFact>, settings: DesktopSettings,
    busy: Boolean, dismiss: () -> Unit,
    save: (String, String, BoardStageFact?, LocalDate?, String, String, () -> Unit) -> Unit) {
    var selection by remember { mutableStateOf<Pair<String, String>?>(null) }
    var chooseTask by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    val columns = remember(board) { board.visibleColumns() }
    val byId = remember(notes) { notes.associateBy { it.syncId } }
    val byColumn = remember(columns) { columns.associateBy { it.id } }
    val item = selection?.let { (note, col) -> byId[note]?.let { n -> byColumn[col]?.let { n to it } } }
    when {
        chooseTask -> Form(t("Выберите задачу", "Choose a task"), { chooseTask = false }, scroll = false) {
            SearchField(search, { search = it }, t("Поиск задач", "Find tasks"))
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 370.dp)) {
                items(notes.filter { displayTitle(it).contains(search.trim(), true) }, key = NoteDto::syncId) { note ->
                    TextButton(onClick = {
                        selection = note.syncId to (board.visibleColumnId(note.syncId) ?: columns.first().id)
                        chooseTask = false
                    }, enabled = columns.isNotEmpty()) { Text(displayTitle(note)) }
                }
            }
        }
        item != null -> {
            val (note, column) = item
            val latest = facts["${note.syncId}/${column.id}"]
            StageFactEditor(note, column, columns, latest, settings, busy, { selection = null },
                chooseStage = { selection = note.syncId to it }) { old, date, recipient, comment ->
                save(note.syncId, column.id, old, date, recipient, comment) { selection = null }
            }
        }
        else -> {
            val (completed, totals) = remember(notes, board, columns) {
                val workflow = columns.any { it.templateColumnId != null }
                val (done, active) = notes.partition {
                    it.isCompleted && (!workflow || board.visibleColumnId(it.syncId) == null)
                }
                done.size to active.groupingBy { board.visibleColumnId(it.syncId) }.eachCount()
            }
            val saved = remember(byId, byColumn, facts) {
                facts.values.filter { it.noteId in byId && it.columnId in byColumn &&
                    (it.dateEpochDay != null || it.recipient.isNotBlank() || it.comment.isNotBlank()) }
                    .sortedWith(compareBy({ displayTitle(byId.getValue(it.noteId)) }, { byColumn.getValue(it.columnId).position }, { it.key }))
            }
            Form(t("Аналитика", "Analytics"), dismiss, confirm = { search = ""; chooseTask = true },
                enabled = byId.isNotEmpty() && columns.isNotEmpty(), confirmLabel = t("Внести данные", "Add details"), scroll = false) {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 430.dp)) {
                    item {
                        Text(t("Сейчас на этапах", "Tasks by stage") + " · ${notes.size}",
                            style = MaterialTheme.typography.titleSmall)
                    }
                    items(columns, key = { it.id }) { column -> StageTotal(column.name, totals[column.id] ?: 0) }
                    val unplaced = totals[null] ?: 0
                    if (unplaced > 0) item { StageTotal(t("Без колонки", "Unplaced"), unplaced) }
                    if (completed > 0) item { StageTotal(t("Выполненные", "Completed"), completed) }
                    if (saved.isNotEmpty()) item {
                        Text(t("Сохранённые данные", "Saved details"), Modifier.padding(top = 12.dp),
                            style = MaterialTheme.typography.titleSmall)
                    }
                    items(saved, key = { it.key }) { fact ->
                        TextButton(onClick = { selection = fact.noteId to fact.columnId }) {
                            Column {
                                Text(displayTitle(byId.getValue(fact.noteId)))
                                Text(listOfNotNull(byColumn.getValue(fact.columnId).name,
                                    fact.dateEpochDay?.let { LocalDate.ofEpochDay(it).toString() }).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall)
                                if (fact.recipient.isNotBlank()) Text(fact.recipient, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (fact.comment.isNotBlank()) Text(fact.comment, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StageTotal(label: String, count: Int) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label, Modifier.weight(1f))
        Text(count.toString(), color = MaterialTheme.colorScheme.primary)
    }
    HorizontalDivider()
}

@Composable
private fun StageFactEditor(note: NoteDto, column: BoardColumn, columns: List<BoardColumn>,
    latest: BoardStageFact?, settings: DesktopSettings, busy: Boolean, dismiss: () -> Unit, chooseStage: (String) -> Unit,
    save: (BoardStageFact?, LocalDate?, String, String) -> Unit) {
    var base by remember(note.syncId, column.id) { mutableStateOf(latest) }
    val zone = ZoneId.systemDefault()
    var date by remember(note.syncId, column.id, base) {
        mutableStateOf(if (base == null) LocalDate.now(zone) else base?.dateEpochDay?.let(LocalDate::ofEpochDay))
    }
    var recipient by remember(note.syncId, column.id, base) { mutableStateOf(base?.recipient.orEmpty()) }
    var comment by remember(note.syncId, column.id, base) { mutableStateOf(base?.comment.orEmpty()) }
    val dateLabel = when (column.role) {
        BoardColumnRole.SIGNED -> t("Дата подписания", "Signing date")
        BoardColumnRole.HANDOVER -> t("Дата сдачи", "Delivery date")
        else -> t("Дата", "Date")
    }
    val recipientLabel = when (column.role) {
        BoardColumnRole.SIGNED -> t("Кто подписал", "Signed by")
        BoardColumnRole.HANDOVER -> t("Кому передали", "Delivered to")
        else -> t("Получатель", "Recipient")
    }
    Form(displayTitle(note), dismiss, confirm = { save(base, date, recipient, comment) },
        enabled = !busy && latest == base) {
        Choice(column.name, columns.map { it.id to it.name }, select = chooseStage)
        if (latest != base) TextButton(onClick = { base = latest }) {
            Text(t("Загрузить свежие сведения", "Reload latest details"))
        }
        CalendarDateField(date, !busy, settings, zone, 1..9999, dateLabel, t("Убрать дату", "Clear date"),
            selectedLabel = { "$dateLabel · $it" }) { date = it }
        OutlinedTextField(recipient, { if (it.length <= BOARD_RECIPIENT_LIMIT) recipient = it }, Modifier.fillMaxWidth(),
            label = { Text(recipientLabel) }, singleLine = true)
        OutlinedTextField(comment, { if (it.length <= BOARD_COMMENT_LIMIT) comment = it }, Modifier.fillMaxWidth(),
            label = { Text(t("Комментарий", "Comment")) }, maxLines = 5)
    }
}

@Composable
private fun RoleField(role: BoardColumnRole?, change: (BoardColumnRole?) -> Unit) {
    fun label(value: BoardColumnRole?) = when (value) {
        BoardColumnRole.QUEUE -> t("Очередь", "Queue")
        BoardColumnRole.SIGNED -> t("Подписание", "Signing")
        BoardColumnRole.HANDOVER -> t("Сдача", "Handover")
        null -> t("Обычная", "Standard")
    }
    Choice(label(role), (listOf(null) + BoardColumnRole.entries).map { it to label(it) }, select = change)
}

@Composable
internal fun <T> Choice(label: String, choices: List<Pair<T, String>>, enabled: Boolean = true,
    icon: ImageVector? = null, select: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        if (icon == null) {
            OutlinedButton(onClick = { expanded = true }, enabled = enabled) { Text("$label ▾") }
        } else {
            EditorTool(icon, label, enabled) { expanded = true }
        }
        DesktopDropdownMenu(expanded, { expanded = false }) {
            choices.forEach { (value, text) ->
                DropdownMenuItem(text = { Text(text) }, enabled = enabled, onClick = { expanded = false; select(value) })
            }
        }
    }
}

@Composable
internal fun DesktopDropdownMenu(expanded: Boolean, dismiss: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    var opened by remember { mutableStateOf(false) }
    if (expanded || opened) {
        androidx.compose.runtime.SideEffect { if (expanded) opened = true }
        DesktopOverlayTheme {
            DropdownMenu(expanded, dismiss, content = content)
        }
    }
}

@Composable
internal fun Form(title: String, dismiss: () -> Unit, confirm: (() -> Unit)? = null,
    enabled: Boolean = true, confirmLabel: String = t("Сохранить", "Save"), scroll: Boolean = true,
    content: @Composable () -> Unit) {
    DesktopOverlayTheme {
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(title) },
            text = {
                val scrolling = if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier
                Column(Modifier.fillMaxWidth().heightIn(max = 510.dp).onPreviewKeyEvent { key ->
                    if (confirm != null && enabled && key.type == KeyEventType.KeyDown && key.isCtrlPressed && key.key == Key.S) {
                        confirm(); true
                    } else false
                }.then(scrolling).padding(end = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
            },
            confirmButton = {
                if (confirm != null) Button(onClick = confirm, enabled = enabled) { Text(confirmLabel) }
                else TextButton(onClick = dismiss) { Text(t("Закрыть", "Close")) }
            },
            dismissButton = { if (confirm != null) TextButton(onClick = dismiss) { Text(t("Отмена", "Cancel")) } }
        )
    }
}
