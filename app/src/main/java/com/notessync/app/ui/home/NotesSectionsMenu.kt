package com.notessync.app.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.uiText
import com.notessync.app.ui.notes.NoteFilter
import com.notessync.app.ui.theme.AppDropdownMenu

private data class NoteSection(val filter: NoteFilter, val label: String, val icon: ImageVector)
private val completedSection = NoteSection(NoteFilter.Completed, "Выполненные задачи", Icons.Default.DoneAll)
private val trashSection = NoteSection(NoteFilter.Trash, "Корзина", Icons.Default.Delete)
private val noteSections = listOf(
    NoteSection(NoteFilter.Unfinished, "Невыполненные", Icons.Default.CheckBoxOutlineBlank),
    NoteSection(NoteFilter.Overdue, "Просроченные", Icons.Default.EventBusy),
    completedSection,
    trashSection
)
private val favoriteSection = NoteSection(NoteFilter.Favorites, "Избранное", Icons.Default.Star)

@Composable
internal fun NotesSectionsMenu(filter: NoteFilter, onSelect: (NoteFilter) -> Unit, onOpenDiary: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.semantics {
            selected = filter == NoteFilter.Favorites || filter == NoteFilter.Completed || filter == NoteFilter.Trash
        }) { Icon(Icons.Default.MoreVert, uiText("Разделы заметок")) }
        AppDropdownMenu(open, { open = false }, modifier = Modifier.widthIn(max = 232.dp)) {
            val selectSection: (NoteFilter) -> Unit = {
                open = false
                onSelect(it)
            }
            NoteSectionMenuItem(favoriteSection, filter, selectSection)
            NoteSectionMenuItem(completedSection, filter, selectSection)
            DropdownMenuItem(
                text = { Text(uiText("Дневник")) },
                leadingIcon = { Icon(Icons.Default.Book, null) },
                onClick = {
                    open = false
                    onOpenDiary()
                }
            )
            NoteSectionMenuItem(trashSection, filter, selectSection)
        }
    }
}

@Composable
internal fun NoteSectionItems(filter: NoteFilter, onSelect: (NoteFilter) -> Unit, close: () -> Unit) {
    noteSections.forEach { section ->
        NoteSectionMenuItem(section, filter) { close(); onSelect(it) }
    }
}

@Composable
private fun NoteSectionMenuItem(section: NoteSection, filter: NoteFilter, onSelect: (NoteFilter) -> Unit) {
    val selected = filter == section.filter
    DropdownMenuItem(
        text = { Text(uiText(section.label)) },
        leadingIcon = { Icon(section.icon, null) },
        trailingIcon = if (selected) { { Icon(Icons.Default.Check, null) } } else null,
        modifier = Modifier.semantics { this.selected = selected },
        onClick = { onSelect(section.filter) }
    )
}
