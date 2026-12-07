package com.notessync.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.notessync.app.notes.drawing.DrawingState
import com.notessync.app.notes.drawing.Drawings
import com.notessync.app.notes.drawing.InkDocument
import com.notessync.app.notes.drawing.InkPoint
import com.notessync.app.notes.drawing.InkStroke
import com.notessync.app.notes.subtasks.Subtask
import com.notessync.app.notes.subtasks.Subtasks
import com.notessync.app.notes.tables.NoteTables
import com.notessync.app.notes.tables.TableCellRef
import com.notessync.app.notes.tables.TableFormatScope
import com.notessync.app.notes.text.FormatKind
import com.notessync.app.ui.notes.text.tableCellTextStyle
import kotlin.math.min
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditorTables(tables: NoteTables, editable: Boolean, create: Boolean, closeCreator: () -> Unit,
    change: ((NoteTables) -> NoteTables) -> Unit) {
    if (create && editable) {
        var rows by remember { mutableStateOf("3") }
        var columns by remember { mutableStateOf("3") }
        val rowCount = rows.toIntOrNull()
        val columnCount = columns.toIntOrNull()
        Form(t("Новая таблица", "New table"), closeCreator,
            enabled = tables.blocks.size < NoteTables.MAX_TABLES && rowCount != null && rowCount in 1..NoteTables.MAX_ROWS &&
                columnCount != null && columnCount in 1..NoteTables.MAX_COLUMNS,
            confirm = {
                val id = uuid()
                change { it.add(id, requireNotNull(rowCount), requireNotNull(columnCount)) }
                closeCreator()
            }, confirmLabel = t("Добавить", "Add")) {
            OutlinedTextField(rows, { if (it.length <= 2 && it.all(Char::isDigit)) rows = it },
                label = { Text(t("Строки", "Rows")) }, singleLine = true)
            OutlinedTextField(columns, { if (it.length <= 2 && it.all(Char::isDigit)) columns = it },
                label = { Text(t("Колонки", "Columns")) }, singleLine = true)
        }
    }
    tables.blocks.forEach { table ->
        key(table.id) {
            var cell by remember { mutableStateOf<TableCellRef?>(null) }
            var scope by remember { mutableStateOf(TableFormatScope.CELL) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t("Таблица", "Table") + " ${table.rowCount} × ${table.columnCount}",
                    style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (editable) TextButton(onClick = { change { it.remove(table.id) } }) { Text(t("Удалить таблицу", "Remove table")) }
            }
            cell?.takeIf { editable }?.let { active ->
                val scopes = listOf(TableFormatScope.CELL to t("Ячейка", "Cell"), TableFormatScope.ROW to t("Строка", "Row"),
                    TableFormatScope.COLUMN to t("Колонка", "Column"), TableFormatScope.TABLE to t("Таблица", "Table"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Choice(scopes.first { it.first == scope }.second, scopes) { scope = it }
                    Choice(t("Начертание", "Text style"), listOf(FormatKind.BOLD to t("Жирный", "Bold"),
                        FormatKind.ITALIC to t("Курсив", "Italic"), FormatKind.UNDERLINE to t("Подчеркнуть", "Underline"),
                        FormatKind.STRIKE to t("Зачеркнуть", "Strikethrough"))) { kind ->
                        val next = if (table.styleAt(active.row, active.column)[kind] == "1") null else "1"
                        change { it.formatCells(active, scope, kind, next) }
                    }
                    Choice(t("Цвет текста", "Text color"), formatColors()) { color ->
                        change { it.formatCells(active, scope, FormatKind.COLOR, color) }
                    }
                    Choice(t("Фон", "Fill"), highlights()) { fill ->
                        change { it.formatCells(active, scope, FormatKind.HIGHLIGHT, fill) }
                    }
                    Choice(t("Ширина", "Width") + " ${table.columnWidths[active.column]}",
                        listOf(80, 120, 160, 240, 320, 480, 600).map { it to it.toString() }) { width ->
                        change { it.resizeColumn(table.id, active.column, width) }
                    }
                    Choice(t("Высота", "Height") + " ${table.rowHeights[active.row]}",
                        listOf(64, 80, 100, 140, 180, 260, 400).map { it to it.toString() }) { height ->
                        change { it.resizeRow(table.id, active.row, height) }
                    }
                    TextButton(onClick = { change { it.clearStyles(active, scope) } }) {
                        Text(t("Сбросить формат", "Clear formatting"))
                    }
                }
            }
            val horizontal = rememberScrollState()
            val base = MaterialTheme.typography.bodyMedium
            val contentWidth = (table.columnWidths.sum() + 6 * (table.columnCount - 1)).dp
            Row(Modifier.fillMaxWidth().horizontalScroll(horizontal)) {
                LazyColumn(Modifier.width(contentWidth).heightIn(max = 300.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(table.cells) { row, cells ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            cells.forEachIndexed { column, text ->
                                val style = tableCellTextStyle(base, table.styleAt(row, column))
                                OutlinedTextField(text, { value ->
                                    if (value.length <= NoteTables.MAX_CELL_TEXT)
                                        change { it.editCell(TableCellRef(table.id, row, column), value) }
                                }, Modifier.width(table.columnWidths[column].dp).height(table.rowHeights[row].dp)
                                    .onFocusChanged { if (it.isFocused) cell = TableCellRef(table.id, row, column) }
                                    .menuDescription(t("Ячейка", "Cell") + " ${row + 1}, ${column + 1}"),
                                    textStyle = style, readOnly = !editable)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun EditorSubtasks(subtasks: List<Subtask>, editable: Boolean,
    change: ((List<Subtask>) -> List<Subtask>) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { open = !open }) {
            Text(t("Подзадачи", "Subtasks") + if (subtasks.isEmpty()) "" else " (${subtasks.count { it.completed }}/${subtasks.size})")
        }
        if (editable) TextButton(enabled = subtasks.size < Subtasks.MAX_ITEMS, onClick = {
            change { it + Subtask(uuid()) }
            open = true
        }) { Text(t("Добавить подзадачу", "Add subtask")) }
    }
    if (open && subtasks.isNotEmpty()) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(subtasks, key = { _, row -> row.id }) { _, subtask ->
                fun edit(transform: (Subtask) -> Subtask) {
                    change { rows -> rows.map { if (it.id == subtask.id) transform(it) else it } }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(subtask.completed, {
                        edit { row -> if (it) row.paused(System.currentTimeMillis()).copy(completed = true)
                            else row.copy(completed = false) }
                    }, enabled = editable)
                    OutlinedTextField(subtask.text, { value ->
                        if (value.length <= Subtasks.MAX_TEXT) edit { it.copy(text = value) }
                    }, Modifier.weight(1f), readOnly = !editable, label = { Text(t("Подзадача", "Subtask")) })
                    if (editable) TextButton(onClick = { change { rows -> rows.filterNot { it.id == subtask.id } } }) {
                        Text(t("Удалить", "Remove"))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditorDrawing(drawing: DrawingState, editable: Boolean, change: (DrawingState) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = !open }) {
        Icon(Icons.Default.Edit, null)
        Text(if (drawing.present || open) t("Рисунок", "Drawing") else t("Добавить рисунок", "Add drawing"),
            Modifier.padding(start = 8.dp))
    }
    if (!open) return
    val document = drawing.document ?: InkDocument()
    var color by remember { mutableStateOf(0xff202124L) }
    var width by remember { mutableStateOf(60) }
    val draft = remember(document) { mutableStateListOf<InkPoint>() }
    val currentChange by rememberUpdatedState(change)
    val publish: (List<InkPoint>) -> Unit = { points ->
        if (points.isNotEmpty()) currentChange(DrawingState(document.copy(
            strokes = document.strokes + InkStroke(uuid(), points, color, width)
        )))
    }
    fun point(position: Offset, viewport: IntSize): InkPoint {
        val scale = min(viewport.width / document.width.toFloat(), viewport.height / document.height.toFloat())
        val x = (viewport.width - document.width * scale) / 2
        val y = (viewport.height - document.height * scale) / 2
        return InkPoint(((position.x - x) / scale).roundToInt().coerceIn(0, document.width),
            ((position.y - y) / scale).roundToInt().coerceIn(0, document.height))
    }
    if (editable) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Choice(t("Цвет", "Color"), listOf(0xff202124L to t("Чёрный", "Black"),
                0xff225cabL to t("Синий", "Blue"), 0xffa51b3dL to t("Красный", "Red"))) { color = it }
            Choice(t("Толщина", "Width"), listOf(30, 60, 120, 240).map { it to it.toString() }) { width = it }
            if (document.strokes.isNotEmpty()) {
                TextButton(onClick = { change(DrawingState(document.copy(strokes = document.strokes.dropLast(1)))) }) {
                    Text(t("Убрать последний штрих", "Remove last stroke"))
                }
                TextButton(onClick = { change(DrawingState()) }) { Text(t("Очистить", "Clear")) }
            }
        }
    }
    val input = if (!editable) Modifier else Modifier
        .pointerInput(document, color, width) { detectTapGestures { publish(listOf(point(it, size))) } }
        .pointerInput(document, color, width) {
            detectDragGestures(
                onDragStart = { draft.clear(); draft.add(point(it, size)) },
                onDragEnd = { publish(draft.toList()); draft.clear() },
                onDragCancel = { draft.clear() }
            ) { event, _ ->
                event.consume()
                val next = point(event.position, size)
                if (draft.size < Drawings.MAX_STROKE_POINTS && draft.lastOrNull() != next) draft.add(next)
            }
        }
    Canvas(Modifier.fillMaxWidth().heightIn(min = 170.dp, max = 260.dp).height(240.dp)
        .background(Color(0xfffafafa)).border(1.dp, MaterialTheme.colorScheme.outlineVariant)
        .menuDescription(t("Поле рисунка", "Drawing canvas")).then(input)) {
        val scale = min(size.width / document.width, size.height / document.height)
        val origin = Offset((size.width - document.width * scale) / 2, (size.height - document.height * scale) / 2)
        fun position(point: InkPoint) = origin + Offset(point.x * scale, point.y * scale)
        fun paint(points: List<InkPoint>, shade: Long, thickness: Int) {
            val strokeWidth = (thickness * scale).coerceAtLeast(1f)
            if (points.size == 1) drawCircle(Color(shade), strokeWidth / 2, position(points[0]))
            for (index in 1 until points.size) drawLine(Color(shade), position(points[index - 1]),
                position(points[index]), strokeWidth, cap = StrokeCap.Round)
        }
        document.strokes.forEach { paint(it.points, it.color, it.width) }
        paint(draft, color, width)
    }
    HorizontalDivider(Modifier.padding(top = 4.dp))
}
