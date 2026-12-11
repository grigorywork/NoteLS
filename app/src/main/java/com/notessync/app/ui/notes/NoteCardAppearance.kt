package com.notessync.app.ui.notes

import com.notessync.app.i18n.uiText

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.compositeOver
import com.notessync.appearance.NoteBackgroundPreset
import com.notessync.app.data.local.model.*
import com.notessync.app.ui.tasks.taskColorOption
import com.notessync.app.ui.tasks.taskColorOptionOrNull
import com.notessync.app.ui.theme.LocalGlassTheme
import com.notessync.app.ui.theme.AppDropdownMenu

@Composable
internal fun noteCardContainer(note: NoteListEntry): Color {
    val base = MaterialTheme.colorScheme.surfaceVariant
    val glass = LocalGlassTheme.current
    if (!note.isTask) return noteBackground(note.noteColor, base, glass.dark)
    NoteBackgroundPreset.forKey(note.noteColor)?.let { return it.color(glass.dark) }
    val palette = taskColorOption(note.taskColor)
    return if (note.isCompleted) palette.completedContainer.copy(alpha = if (glass.enabled) .55f else 1f)
        else lerp(base, palette.accent, .08f)
}

internal fun NoteBackgroundPreset.color(darkMode: Boolean): Color = Color(if (darkMode) dark else light)

internal fun notePresetForeground(dark: Boolean): Color = if (dark) Color(0xFFF3F1F4) else Color(0xFF242127)

@Composable
internal fun noteCardContentColor(note: NoteListEntry): Color = when {
    NoteBackgroundPreset.forKey(note.noteColor) != null -> notePresetForeground(LocalGlassTheme.current.dark)
    note.isTask && note.isCompleted -> Color(0xFF1D1B20)
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

internal fun noteBackground(key: String, base: Color, dark: Boolean): Color {
    NoteBackgroundPreset.forKey(key)?.let { return it.color(dark) }
    val accent = taskColorOptionOrNull(key)?.accent ?: return base
    return if (base.alpha == 0f) accent.copy(alpha = .22f)
        else lerp(base, accent.copy(alpha = base.alpha), .22f)
}

/** Keep the selected hue, with readable text in both themes. No per-frame color calculation. */
@Composable
internal fun noteAccent(note: NoteListEntry, container: Color): Color {
    if (!note.isTask && NoteBackgroundPreset.forKey(note.noteColor) != null) {
        return notePresetForeground(LocalGlassTheme.current.dark)
    }
    val surface = MaterialTheme.colorScheme.surface
    val color = if (note.isTask) note.taskColor else note.noteColor.takeIf(String::isNotEmpty)
    return remember(surface, container, color) {
        val background = container.compositeOver(surface).luminance()
        val fallback = if (background > .179f) Color(0xFF1D1B20) else Color.White
        if (color == null) return@remember fallback
        val raw = taskColorOption(color).accent
        for (step in 0..20) {
            val candidate = lerp(raw, fallback, step / 20f)
            val foreground = candidate.luminance()
            if ((maxOf(foreground, background) + .05f) / (minOf(foreground, background) + .05f) >= 4.5f) {
                return@remember candidate
            }
        }
        fallback
    }
}

@Composable
internal fun NoteCardMenu(note: NoteCardEntry, onDelete: () -> Unit, onSelect: () -> Unit,
    onPin: () -> Unit, onRestore: () -> Unit, onProtection: (() -> Unit)? = null) {
    // Keep a previously opened menu for its exit transition. Unused rows need no popup setup.
    var open by remember { mutableStateOf<Boolean?>(null) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, uiText("Действия")) }
        if (open != null) AppDropdownMenu(open == true, { open = false }) {
            DropdownMenuItem(text = { Text(uiText("Выбрать")) }, leadingIcon = { Icon(Icons.Default.CheckBox, null) },
                onClick = { open = false; onSelect() })
            if (!note.isDeleted) DropdownMenuItem(text = { Text(if (note.isPinned) uiText("Открепить") else uiText("Закрепить")) },
                leadingIcon = { Icon(Icons.Default.PushPin, null) }, onClick = { open = false; onPin() })
            if (note.isTask && !note.isDeleted && onProtection != null) DropdownMenuItem(
                text = { Text(uiText(if (note.isProtected) "Снять защиту" else "Защитить паролем")) },
                leadingIcon = { Icon(if (note.isProtected) Icons.Default.LockOpen else Icons.Default.Lock, null) },
                onClick = { open = false; onProtection() })
            if (note.isDeleted) DropdownMenuItem(text = { Text(uiText("Восстановить")) }, leadingIcon = { Icon(Icons.Default.RestoreFromTrash, null) },
                onClick = { open = false; onRestore() })
            DropdownMenuItem(text = { Text(if (note.isDeleted) uiText("Удалить навсегда") else uiText("Удалить")) }, leadingIcon = { Icon(Icons.Default.Delete, null) },
                onClick = { open = false; onDelete() })
        }
    }
}
