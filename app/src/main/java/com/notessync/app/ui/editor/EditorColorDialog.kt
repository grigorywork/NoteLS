package com.notessync.app.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.notessync.appearance.NoteBackgroundPreset
import com.notessync.app.i18n.uiText
import com.notessync.app.ui.board.boardColorOptions
import com.notessync.app.ui.notes.color
import com.notessync.app.ui.notes.notePresetForeground
import com.notessync.app.ui.tasks.taskColorOptionOrNull
import com.notessync.app.ui.tasks.taskColorOptions
import com.notessync.app.ui.theme.LocalGlassTheme
import com.notessync.app.ui.theme.overlayContainerColor

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun EditorColorDialog(background: String, taskColor: String?, boardCard: Boolean, onDismiss: () -> Unit,
    onBackground: (String) -> Unit, onTaskColor: (String) -> Unit) {
    val glass = LocalGlassTheme.current
    var showBackground by rememberSaveable(taskColor != null) { mutableStateOf(taskColor == null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(uiText(if (taskColor == null) "Фон заметки" else "Цвет задачи")) },
        containerColor = overlayContainerColor(AlertDialogDefaults.containerColor, glass.enabled),
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (taskColor != null) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(selected = !showBackground, onClick = { showBackground = false }, icon = {},
                        shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text(uiText("Цвет метки")) }
                    SegmentedButton(selected = showBackground, onClick = { showBackground = true }, icon = {},
                        shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text(uiText("Фон")) }
                }
                if (taskColor == null || showBackground) {
                    BackgroundSwatches(background, glass.dark, allowOrdinaryColors = taskColor == null, onSelect = onBackground)
                } else {
                    val options = if (boardCard) boardColorOptions else taskColorOptions
                    val extra = taskColorOptionOrNull(taskColor)?.takeUnless { it in options }
                    FlowRow(Modifier.heightIn(max = 284.dp).verticalScroll(rememberScrollState()).selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (options + listOfNotNull(extra)).forEach { color ->
                            FilterChip(selected = taskColor == color.key, onClick = { onTaskColor(color.key) },
                                label = { Text(color.label) }, leadingIcon = {
                                    Icon(Icons.Default.Palette, null, tint = color.accent)
                                })
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(uiText("Закрыть")) } },
        dismissButton = {
            if (taskColor == null || showBackground) {
                TextButton(enabled = background.isNotEmpty(), onClick = { onBackground("") }) { Text(uiText("По теме")) }
            } else if (boardCard) {
                TextButton(enabled = taskColor.isNotEmpty(), onClick = { onTaskColor("") }) { Text(uiText("По умолчанию")) }
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.BackgroundSwatches(selected: String, dark: Boolean, allowOrdinaryColors: Boolean,
    onSelect: (String) -> Unit) {
    val currentColor = if (allowOrdinaryColors) taskColorOptionOrNull(selected) else null
    var showColors by rememberSaveable(selected) { mutableStateOf(currentColor != null) }
    if (showColors) {
        val extra = currentColor?.takeUnless { it in taskColorOptions }
        FlowRow(Modifier.weight(1f, fill = false).heightIn(max = 248.dp).verticalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (taskColorOptions + listOfNotNull(extra)).forEach { color ->
                FilterChip(selected = selected == color.key, onClick = { onSelect(color.key) },
                    label = { Text(color.label) })
            }
        }
    } else LazyVerticalGrid(columns = GridCells.Adaptive(68.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = 304.dp).selectableGroup()) {
        items(NoteBackgroundPreset.entries, key = { it.key }) { preset ->
            val shape = MaterialTheme.shapes.medium
            val chosen = selected == preset.key
            Column(
                modifier = Modifier.fillMaxWidth().clip(shape)
                    .selectable(chosen, role = Role.RadioButton, onClick = { onSelect(preset.key) })
                    .padding(vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(Modifier.size(40.dp).background(preset.color(dark), shape)
                    .border(if (chosen) 2.dp else 1.dp,
                        if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        shape).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                    val ink = notePresetForeground(dark)
                    if (chosen) Icon(Icons.Default.Check, null, tint = ink, modifier = Modifier.size(20.dp))
                    else Text(uiText("Аа"), color = ink, style = MaterialTheme.typography.labelLarge)
                }
                Text(uiText(preset.labelRu), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
            }
        }
    }
    if (allowOrdinaryColors) TextButton(onClick = { showColors = !showColors }) {
        Text(uiText(if (showColors) "Выбрать фон" else "Обычные цвета"))
    }
}
