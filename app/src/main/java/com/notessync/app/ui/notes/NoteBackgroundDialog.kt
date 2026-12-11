package com.notessync.app.ui.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import com.notessync.app.ui.tasks.taskColorOptionOrNull
import com.notessync.app.ui.tasks.taskColorOptions
import com.notessync.app.ui.theme.LocalGlassTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NoteBackgroundDialog(selected: String, onDismiss: () -> Unit, onSelect: (String) -> Unit) {
    val dark = LocalGlassTheme.current.dark
    val currentColor = taskColorOptionOrNull(selected)
    var showColors by rememberSaveable(selected) { mutableStateOf(currentColor != null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(uiText("Фон заметки")) },
        text = {
            Column {
                if (showColors) {
                    val extraColor = currentColor?.takeUnless { it in taskColorOptions }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (taskColorOptions + listOfNotNull(extraColor)).forEach { color ->
                            FilterChip(selected = selected == color.key, onClick = { onSelect(color.key) },
                                label = { Text(color.label) })
                        }
                    }
                } else LazyVerticalGrid(columns = GridCells.Adaptive(68.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 304.dp).selectableGroup()) {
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
                TextButton(onClick = { showColors = !showColors }) {
                    Text(uiText(if (showColors) "Выбрать фон" else "Обычные цвета"))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(uiText("Закрыть")) } },
        dismissButton = { TextButton(enabled = selected.isNotEmpty(), onClick = { onSelect("") }) { Text(uiText("По теме")) } }
    )
}
