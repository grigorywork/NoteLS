package com.notessync.app.ui.board

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.i18n.uiText
import com.notessync.app.ui.theme.AppDropdownMenu

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun BoardWorkspaceToolbar(
    owner: NotebookEntity?,
    notebooks: List<NotebookEntity>,
    comparisonBooks: List<NotebookEntity>,
    comparison: List<String>,
    query: String,
    setQuery: (String) -> Unit,
    onPick: (NotebookEntity) -> Unit,
    onCompare: (List<String>) -> Unit,
    onList: () -> Unit,
    onCreate: (Boolean) -> Unit
) {
    var picker by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf(false) }
    var add by remember { mutableStateOf(false) }
    var comparing by remember { mutableStateOf(false) }
    var stagedIds by remember { mutableStateOf(emptyList<String>()) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    Column(Modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 480.dp
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(if (compact) Modifier.weight(1f) else Modifier.widthIn(max = 320.dp)) {
                    OutlinedButton(onClick = { picker = true }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Icon(Icons.Default.Book, null, Modifier.size(18.dp))
                        Text(owner?.name ?: uiText("Выбрать блокнот"), Modifier.weight(1f, fill = false).padding(horizontal = 6.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp))
                    }
                    AppDropdownMenu(picker, { picker = false }) {
                        notebooks.forEach { book ->
                            DropdownMenuItem(text = { Text(book.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                modifier = Modifier.testTag("board-notebook-${book.id}"),
                                leadingIcon = {
                                    Icon(when {
                                        book.syncId == owner?.syncId -> Icons.Default.Check
                                        comparisonBooks.none { it.syncId == book.syncId } -> Icons.Default.Lock
                                        else -> Icons.Default.Book
                                    }, null)
                                },
                                onClick = { picker = false; onPick(book) })
                        }
                        DropdownMenuItem(text = { Text(uiText("Сравнить блокноты")) }, enabled = comparisonBooks.size >= 2,
                            leadingIcon = { Icon(Icons.Default.ViewColumn, null) },
                            onClick = {
                                picker = false
                                stagedIds = comparison.ifEmpty { listOfNotNull(owner?.syncId) }
                                comparing = true
                            })
                    }
                }
                val searchVisible = search || query.isNotEmpty()
                IconButton(onClick = {
                    search = !searchVisible
                    if (!search) { setQuery(""); keyboard?.hide() }
                }) {
                    Icon(if (searchVisible) Icons.Default.Close else Icons.Default.Search,
                        uiText(if (searchVisible) "Закрыть поиск" else "Поиск заметок"))
                }
                if (!compact) Spacer(Modifier.weight(1f))
                SingleChoiceSegmentedButtonRow {
                    SegmentedButton(selected = false, onClick = onList, icon = {},
                        modifier = if (compact) Modifier.width(48.dp) else Modifier,
                        shape = SegmentedButtonDefaults.itemShape(0, 2)) {
                        if (compact) Icon(Icons.AutoMirrored.Filled.ViewList, uiText("Список"), Modifier.size(20.dp))
                        else Text(uiText("Список"), maxLines = 1)
                    }
                    SegmentedButton(selected = true, onClick = {}, icon = {},
                        modifier = if (compact) Modifier.width(48.dp) else Modifier,
                        shape = SegmentedButtonDefaults.itemShape(1, 2)) {
                        if (compact) Icon(Icons.Default.ViewColumn, uiText("Доска"), Modifier.size(20.dp))
                        else Text(uiText("Доска"), maxLines = 1)
                    }
                }
                Box {
                    FilledTonalIconButton(enabled = owner != null, onClick = { add = true }) {
                        Icon(Icons.Default.Add, uiText("Добавить"))
                    }
                    AppDropdownMenu(add, { add = false }) {
                        DropdownMenuItem(text = { Text(uiText("Новая заметка")) }, onClick = { add = false; onCreate(false) })
                        DropdownMenuItem(text = { Text(uiText("Новая задача")) }, onClick = { add = false; onCreate(true) })
                    }
                }
            }
        }
        if (search || query.isNotEmpty()) {
            TextField(query, setQuery, singleLine = true,
                placeholder = { Text(uiText("Поиск")) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).focusRequester(focus))
            LaunchedEffect(search) { if (search) focus.requestFocus() }
        }
        if (comparison.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onCompare(emptyList()) }) { Text(uiText("Закрыть сравнение")) }
            }
        }
    }
    if (comparing) {
        AlertDialog(
            onDismissRequest = { comparing = false },
            title = { Text(uiText("Сравнить блокноты")) },
            text = {
                androidx.compose.foundation.lazy.LazyColumn {
                    items(comparisonBooks.size) { index ->
                        val book = comparisonBooks[index]
                        val checked = book.syncId in stagedIds
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked, onCheckedChange = {
                                stagedIds = if (checked) stagedIds - book.syncId else stagedIds + book.syncId
                            })
                            Text(book.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            confirmButton = { TextButton(enabled = stagedIds.size >= 2, onClick = {
                comparing = false
                onCompare(stagedIds)
            }) { Text(uiText("Сравнить")) } },
            dismissButton = { TextButton(onClick = { comparing = false }) { Text(uiText("Отмена")) } }
        )
    }
}
