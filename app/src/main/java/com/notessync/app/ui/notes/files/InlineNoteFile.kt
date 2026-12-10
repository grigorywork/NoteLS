package com.notessync.app.ui.notes.files

import android.text.format.Formatter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.i18n.uiText
import com.notessync.app.ui.theme.AppDropdownMenu
import java.util.Locale

@Composable
internal fun InlineNoteFile(
    attachment: AttachmentEntity,
    enabled: Boolean,
    editable: Boolean,
    onOpen: () -> Unit,
    onSaveCopy: () -> Unit,
    onRemove: () -> Unit
) {
    val displayName = attachment.displayName?.takeIf { it.isNotBlank() }
    val name = displayName ?: uiText("Файл")
    val extension = displayName?.substringAfterLast('.', "")
        ?.takeIf { it.length in 1..8 && it.all(Char::isLetterOrDigit) }
        ?.uppercase(Locale.ROOT)
    val size = Formatter.formatShortFileSize(LocalContext.current, attachment.sizeBytes)
    var menuOpen by remember(attachment.syncId, enabled) { mutableStateOf(false) }

    OutlinedCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("inline-file")) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.AutoMirrored.Filled.InsertDriveFile, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp)) {
                Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                Text(if (extension == null) size else "$extension · $size", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = onOpen, enabled = enabled) { Text(uiText("Открыть")) }
            if (enabled) Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Default.MoreVert, uiText("Действия с файлом %1\$s", name))
                }
                AppDropdownMenu(menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(uiText("Сохранить копию")) },
                        leadingIcon = { Icon(Icons.Default.Download, null) },
                        onClick = { menuOpen = false; onSaveCopy() }
                    )
                    if (editable) DropdownMenuItem(
                        text = { Text(uiText("Убрать из заметки")) },
                        leadingIcon = { Icon(Icons.Default.Delete, null) },
                        onClick = { menuOpen = false; onRemove() }
                    )
                }
            }
        }
    }
}
