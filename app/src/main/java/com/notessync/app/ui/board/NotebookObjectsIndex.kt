package com.notessync.app.ui.board

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notessync.app.data.local.dao.NotebookObjectSummary
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.i18n.uiText

@Composable
internal fun NotebookObjectsIndex(
    objects: List<NotebookObjectSummary>,
    onPick: (NotebookObjectSummary) -> Unit,
    onCreate: (String) -> Unit,
    onShowAll: () -> Unit
) {
    var naming by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                uiText("Объекты"),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium
            )
            TextButton(onClick = { naming = true }) {
                Icon(Icons.Default.Add, null)
                Text(uiText("Объект"), Modifier.padding(start = 4.dp))
            }
        }
        TextButton(onClick = onShowAll, modifier = Modifier.padding(start = 16.dp)) {
            Text(uiText("Все задачи блокнота"))
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(objects, key = { it.id }) { item ->
                Surface(
                    onClick = { onPick(item) },
                    modifier = Modifier.fillMaxWidth().testTag("notebook-object-${item.id}"),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.primary)
                        Text(item.name, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
                    }
                }
            }
        }
    }

    if (naming) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text(uiText("Новый объект")) },
            text = {
                OutlinedTextField(
                    name,
                    onValueChange = { if (it.length <= 120) name = it },
                    label = { Text(uiText("Название")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        naming = false
                        onCreate(name.trim())
                    },
                    enabled = name.isNotBlank()
                ) { Text(uiText("Добавить")) }
            },
            dismissButton = { TextButton(onClick = { naming = false }) { Text(uiText("Отмена")) } }
        )
    }
}

@Composable
internal fun NotebookObjectDestinationDialog(
    targets: List<NotebookObjectSummary>,
    dismiss: () -> Unit,
    select: (String?) -> Unit
) {
    var search by remember { mutableStateOf("") }
    val matching = remember(search, targets) {
        val phrase = search.trim()
        if (phrase.isEmpty()) targets else targets.filter { it.name.contains(phrase, ignoreCase = true) }
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(uiText("Переместить в объект")) },
        text = {
            Column(Modifier.heightIn(max = 440.dp)) {
                if (targets.size > 8 || search.isNotEmpty()) OutlinedTextField(
                    value = search, onValueChange = { if (it.length <= 120) search = it },
                    label = { Text(uiText("Поиск объектов")) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(onClick = { select(null) }) { Text(uiText("Без объекта")) }
                if (matching.isEmpty() && search.isNotBlank()) {
                    Text(uiText("Ничего не найдено"), Modifier.padding(vertical = 8.dp))
                }
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(matching, key = { it.id }) { target ->
                        TextButton(onClick = { select(target.id) }, modifier = Modifier.fillMaxWidth()) {
                            Text(target.name, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text(uiText("Отмена")) } }
    )
}

@Composable
internal fun NotebookObjectTasks(
    cards: List<NoteCardEntry>,
    onOpen: (NoteCardEntry) -> Unit,
    onComplete: (NoteCardEntry) -> Unit,
    onCreate: () -> Unit,
    onMove: ((NoteCardEntry) -> Unit)? = null
) {
    val tasks = remember(cards) { cards.filter { it.isTask } }
    Column(Modifier.fillMaxSize()) {
        TextButton(onClick = onCreate, modifier = Modifier.padding(start = 12.dp)) {
            Icon(Icons.Default.Add, null)
            Text(uiText("Новая задача"), Modifier.padding(start = 4.dp))
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 12.dp)) {
            items(tasks, key = { it.id }) { task ->
                ListItem(
                    headlineContent = { Text(task.title.ifBlank { uiText("Без названия") }) },
                    leadingContent = {
                        IconButton(onClick = { onComplete(task) }) {
                            Icon(
                                if (task.isCompleted) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                uiText(if (task.isCompleted) "Снять выполнение" else "Выполнить")
                            )
                        }
                    },
                    trailingContent = {
                        if (onMove != null) IconButton(onClick = { onMove(task) }) {
                            Icon(Icons.Default.Folder, uiText("Переместить в объект"))
                        }
                    },
                    modifier = Modifier.clickable { onOpen(task) }.testTag("object-task-${task.syncId}")
                )
            }
        }
    }
}
