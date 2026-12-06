package com.notessync.app.ui.notes.tables

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.uiText
import com.notessync.app.notes.history.EditorField
import com.notessync.app.notes.tables.NoteTable
import com.notessync.app.ui.notes.NoteEditorViewModel

@Composable
internal fun InlineNoteTable(
    table: NoteTable,
    viewModel: NoteEditorViewModel,
    maxGridHeight: Dp,
    showFormatting: Boolean,
    imeVisible: Boolean,
    editable: Boolean,
    restoreVersion: Long,
    onFocusRestored: () -> Unit,
    onSelect: () -> Unit,
) {
    var geometry by rememberSaveable(table.id) { mutableStateOf(false) }
    var options by remember(table.id) { mutableStateOf(false) }
    var confirmDelete by remember(table.id) { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
        .testTag("inline-table-${table.id}").onPreviewKeyEvent {
            if (!editable || !viewModel.historyEnabled || !it.isCtrlPressed || it.type != KeyEventType.KeyDown) false
            else when (it.key) {
                Key.Z -> { if (it.isShiftPressed) viewModel.redo() else viewModel.undo(); true }
                Key.Y -> { viewModel.redo(); true }
                Key.V, Key.X -> { viewModel.prepareClipboardEdit(); false }
                else -> false
            }
        }, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(uiText("Таблица %1\$s × %2\$s", table.rowCount, table.columnCount), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall)
                if (editable) Box {
                    IconButton(onClick = { options = true }, modifier = Modifier.testTag("inline-table-options")) {
                        Icon(Icons.Default.MoreVert, uiText("Ещё"))
                    }
                    DropdownMenu(options, { options = false }) {
                        DropdownMenuItem(text = { Text(uiText("Удалить таблицу")) }, onClick = {
                            options = false
                            confirmDelete = true
                        })
                    }
                }
            }
            if (showFormatting && editable) TableFormattingBar(table, viewModel) {
                geometry = !geometry
                if (geometry && imeVisible) {
                    focus.clearFocus()
                    keyboard?.hide()
                }
            }
            TableGrid(table, viewModel::onTableCellChange, viewModel::resizeTableColumn, viewModel::resizeTableRow,
                onFocus = { ref ->
                    if (editable) {
                        viewModel.focusTableCell(ref)
                        onSelect()
                    }
                },
                onClipboardEdit = viewModel::prepareClipboardEdit,
                restoreVersion = restoreVersion,
                restoreCell = viewModel.focusedTableCell.takeIf { editable && viewModel.editorField == EditorField.TABLE },
                restoreSelection = viewModel.focusedTableSelection,
                showControls = showFormatting && geometry && !imeVisible,
                editable = editable,
                onFocusRestored = onFocusRestored,
                modifier = Modifier.fillMaxWidth().heightIn(max = maxGridHeight))
        }
    }
    if (confirmDelete && editable) AlertDialog(onDismissRequest = { confirmDelete = false },
        title = { Text(uiText("Удалить таблицу?")) }, text = { Text(uiText("Будут удалены все её ячейки.")) },
        confirmButton = { TextButton(onClick = { confirmDelete = false; viewModel.removeTable(table.id) }) { Text(uiText("Удалить")) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(uiText("Отмена")) } })
}
