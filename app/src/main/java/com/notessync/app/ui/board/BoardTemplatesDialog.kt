package com.notessync.app.ui.board

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.uiText
import com.notessync.app.notes.board.BoardColumnRole
import com.notessync.app.notes.board.BoardTemplate
import com.notessync.app.notes.board.BoardTemplateColumn
import com.notessync.app.notes.board.BoardTemplatePlan
import com.notessync.app.notes.board.ObjectBoard
import com.notessync.app.notes.board.documentBoardTemplate
import com.notessync.app.notes.board.documentStageNames
import com.notessync.app.notes.board.planTemplate
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.abs
import com.notessync.app.ui.theme.AppDropdownMenu

@Composable
internal fun BoardTemplatesDialog(
    board: ObjectBoard,
    templates: List<BoardTemplate>,
    dismiss: () -> Unit,
    save: suspend (BoardTemplate?, String, List<BoardTemplateColumn>) -> Boolean,
    apply: suspend (BoardTemplate, BoardTemplatePlan, Map<String, String?>) -> Boolean
) {
    val document = documentBoardTemplate(uiText("Документы"), documentStageNames.map { uiText(it) })
    val available = listOf(document) + templates
    var selectedId by remember { mutableStateOf(document.id) }
    val selected = available.firstOrNull { it.id == selectedId } ?: document
    var editing by remember { mutableStateOf(false) }
    var existing by remember { mutableStateOf<BoardTemplate?>(null) }
    var mapping by remember { mutableStateOf<Pair<BoardTemplate, BoardTemplatePlan>?>(null) }
    var working by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    if (editing) {
        TemplateEditor(existing, working, dismiss = { if (!working) editing = false }) { name, columns ->
            working = true
            scope.launch {
                try {
                    if (save(existing, name, columns)) editing = false
                } finally {
                    working = false
                }
            }
        }
        return
    }
    val planned = mapping
    if (planned != null) {
        val (template, plan) = planned
        TemplateMapping(board, template, plan, working, dismiss = { if (!working) mapping = null }) { destinations ->
            working = true
            scope.launch {
                try {
                    if (apply(template, plan, destinations)) dismiss()
                } finally {
                    working = false
                }
            }
        }
        return
    }
    AlertDialog(
        onDismissRequest = { if (!working) dismiss() },
        title = { Text(uiText("Шаблоны")) },
        text = {
            LazyColumn(Modifier.heightIn(max = 440.dp).selectableGroup()) {
                items(available, key = { it.id }) { template ->
                    Row(
                        Modifier.fillMaxWidth().selectable(
                            selected = template.id == selected.id, enabled = !working, role = Role.RadioButton,
                            onClick = { selectedId = template.id }
                        ).padding(start = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = template.id == selected.id, onClick = null, enabled = !working)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(template.name)
                            Text(template.columns.joinToString(" → ") { it.name },
                                style = MaterialTheme.typography.bodySmall)
                        }
                        if (template.id != document.id) IconButton(
                            enabled = !working,
                            onClick = { existing = template; editing = true }
                        ) { Icon(Icons.Default.Edit, uiText("Редактировать шаблон")) }
                    }
                }
                item {
                    TextButton(onClick = { existing = null; editing = true }, enabled = !working) {
                        Icon(Icons.Default.Add, null)
                        Text(uiText("Новый шаблон"), Modifier.padding(start = 4.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !working,
                onClick = {
                    val plan = board.planTemplate(selected)
                    if (plan.removed.isNotEmpty()) mapping = selected to plan
                    else {
                        working = true
                        scope.launch {
                            try {
                                if (apply(selected, plan, emptyMap())) dismiss()
                            } finally {
                                working = false
                            }
                        }
                    }
                }
            ) { Text(uiText("Применить к доске")) }
        },
        dismissButton = { TextButton(onClick = dismiss, enabled = !working) { Text(uiText("Отмена")) } }
    )
}

@Composable
private fun TemplateEditor(
    existing: BoardTemplate?,
    working: Boolean,
    dismiss: () -> Unit,
    save: (String, List<BoardTemplateColumn>) -> Unit
) {
    var name by remember(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var columns by remember(existing?.id) { mutableStateOf(existing?.columns ?: listOf(newTemplateColumn())) }
    fun move(id: String, delta: Int): Boolean {
        val from = columns.indexOfFirst { it.id == id }
        val target = from + delta
        if (from < 0 || target !in columns.indices) return false
        columns = columns.toMutableList().apply { add(target, removeAt(from)) }
        return true
    }
    val moveColumn by rememberUpdatedState(::move)
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(uiText(if (existing == null) "Новый шаблон" else "Редактировать шаблон")) },
        text = {
            LazyColumn(Modifier.heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item {
                    OutlinedTextField(name, { if (it.length <= 120) name = it }, singleLine = true,
                        enabled = !working, label = { Text(uiText("Название")) })
                }
                items(columns, key = { it.id }) { column ->
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val up = uiText("На позицию выше")
                            val down = uiText("На позицию ниже")
                            Box(Modifier.size(44.dp).semantics {
                                customActions = listOf(
                                    CustomAccessibilityAction(up) { moveColumn(column.id, -1) },
                                    CustomAccessibilityAction(down) { moveColumn(column.id, 1) }
                                )
                            }.pointerInput(column.id, working) {
                                if (working) return@pointerInput
                                var total = 0f
                                detectDragGesturesAfterLongPress(onDragStart = { total = 0f }) { change, amount ->
                                    change.consume()
                                    total += amount.y
                                    if (abs(total) >= 60.dp.toPx()) {
                                        moveColumn(column.id, if (total < 0f) -1 else 1)
                                        total = 0f
                                    }
                                }
                            }, contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.DragIndicator, uiText("Порядок колонок"))
                            }
                            OutlinedTextField(
                                value = column.name,
                                onValueChange = { value ->
                                    if (value.length <= 120) columns = columns.map {
                                        if (it.id == column.id) it.copy(name = value) else it
                                    }
                                },
                                singleLine = true,
                                enabled = !working,
                                label = { Text(uiText("Колонка")) },
                                modifier = Modifier.weight(1f)
                            )
                            if (columns.size > 1) IconButton(enabled = !working, onClick = {
                                columns = columns.filterNot { it.id == column.id }
                            }) { Icon(Icons.Default.DeleteOutline, uiText("Удалить")) }
                        }
                        TemplateColumnRole(column.role, enabled = !working) { role ->
                            columns = columns.map { if (it.id == column.id) it.copy(role = role) else it }
                        }
                    }
                }
                item {
                    TextButton(enabled = !working && columns.size < 128, onClick = { columns = columns + newTemplateColumn() }) {
                        Icon(Icons.Default.Add, null)
                        Text(uiText("Колонка"), Modifier.padding(start = 4.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(
            enabled = !working && name.isNotBlank() && columns.all { it.name.isNotBlank() },
            onClick = { save(name.trim(), columns.map { it.copy(name = it.name.trim()) }) }
        ) { Text(uiText("Сохранить шаблон")) } },
        dismissButton = { TextButton(enabled = !working, onClick = dismiss) { Text(uiText("Отмена")) } }
    )
}

@Composable
private fun TemplateColumnRole(role: BoardColumnRole?, enabled: Boolean, change: (BoardColumnRole?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = role != null, enabled = enabled, onClick = { open = true },
            label = { Text(templateRoleName(role)) },
            trailingIcon = { Icon(Icons.Default.KeyboardArrowDown, uiText("Тип этапа"), Modifier.size(18.dp)) }
        )
        AppDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (choice in listOf(null, BoardColumnRole.QUEUE, BoardColumnRole.SIGNED, BoardColumnRole.HANDOVER)) {
                DropdownMenuItem(text = { Text(templateRoleName(choice)) }, onClick = {
                    open = false
                    change(choice)
                })
            }
        }
    }
}

private fun templateRoleName(role: BoardColumnRole?): String = uiText(when (role) {
    BoardColumnRole.QUEUE -> "Очередь"
    BoardColumnRole.SIGNED -> "Подписание"
    BoardColumnRole.HANDOVER -> "Сдача"
    null -> "Обычная колонка"
})

@Composable
private fun TemplateMapping(
    board: ObjectBoard,
    template: BoardTemplate,
    plan: BoardTemplatePlan,
    working: Boolean,
    dismiss: () -> Unit,
    apply: (Map<String, String?>) -> Unit
) {
    var destinations by remember(plan) { mutableStateOf(emptyMap<String, String?>()) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(uiText("Перенос карточек")) },
        text = {
            LazyColumn(Modifier.heightIn(max = 440.dp)) {
                items(plan.removed, key = { it }) { id ->
                    var open by remember { mutableStateOf(false) }
                    Column(Modifier.fillMaxWidth()) {
                        Text(board.columns[id]?.name.orEmpty())
                        Box {
                            val chosen = when {
                                id !in destinations -> uiText("Выбрать колонку")
                                destinations[id] == null -> uiText("Без колонки")
                                else -> template.columns.first { it.id == destinations[id] }.name
                            }
                            TextButton(enabled = !working, onClick = { open = true }) { Text(chosen) }
                            AppDropdownMenu(open, onDismissRequest = { open = false }) {
                                for (column in template.columns) DropdownMenuItem(text = { Text(column.name) }, onClick = {
                                    destinations = destinations + (id to column.id)
                                    open = false
                                })
                                DropdownMenuItem(text = { Text(uiText("Без колонки")) }, onClick = {
                                    destinations = destinations + (id to null)
                                    open = false
                                })
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = !working && destinations.keys.containsAll(plan.removed),
            onClick = { apply(destinations) }) { Text(uiText("Применить к доске")) } },
        dismissButton = { TextButton(enabled = !working, onClick = dismiss) { Text(uiText("Отмена")) } }
    )
}

private fun newTemplateColumn() = BoardTemplateColumn(UUID.randomUUID().toString(), "")
