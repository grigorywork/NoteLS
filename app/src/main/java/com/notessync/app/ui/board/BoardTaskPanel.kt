package com.notessync.app.ui.board

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.uiText
import com.notessync.app.security.ProtectionSession
import com.notessync.app.ui.notes.EditorMessage
import com.notessync.app.ui.notes.NoteEditorViewModel
import com.notessync.app.ui.tasks.TaskDeadlinePicker
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BoardTaskPanel(editor: NoteEditorViewModel, onClose: () -> Unit, onOpenEditor: () -> Unit) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val protection by ProtectionSession.state.collectAsState()
    val visible = editor.editorVisible(protection)
    val editable = editor.editorReadable(protection)
    fun close() {
        scope.launch {
            if (!editor.isClosing && editor.flushOnExit()) onClose()
        }
    }
    LaunchedEffect(editor.accessDenied) { if (editor.accessDenied) onClose() }
    BackHandler { close() }

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                uiText(if (visible) "Задача" else if (editor.isReady) "Запись недоступна" else "Загрузка…"),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium
            )
            IconButton(onClick = ::close, enabled = !editor.isClosing) {
                Icon(Icons.Default.Close, uiText("Закрыть карточку"))
            }
        }
        if (visible) {
            OutlinedTextField(
                value = editor.titleField,
                onValueChange = editor::onTitleChange,
                modifier = Modifier.fillMaxWidth().testTag("board-task-title"),
                enabled = editable,
                singleLine = true,
                label = { Text(uiText("Название")) }
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TaskDeadlinePicker(editor.taskDueAt, editable) {
                    if (editor.editorReadable(ProtectionSession.state.value)) editor.chooseTaskDeadline(it)
                }
                FilterChip(
                    selected = editor.isCompleted,
                    onClick = { if (editor.editorReadable(ProtectionSession.state.value)) editor.toggleCompleted() },
                    enabled = editable,
                    label = { Text(uiText(if (editor.isCompleted) "Выполнена" else "Не выполнена")) },
                    leadingIcon = if (editor.isCompleted) ({ Icon(Icons.Default.Check, null) }) else null,
                    modifier = Modifier.testTag("board-task-completion")
                )
            }
            editor.message?.let { message ->
                Text(
                    uiText(when (message) {
                        EditorMessage.SAVE_CONFLICT -> "Заметка изменена в другом окне или на другом устройстве. Ваши правки остались в редакторе."
                        EditorMessage.HISTORY_LIMIT -> "Изменение слишком велико для истории. Текст сохранён в редакторе."
                        else -> "Не удалось сохранить заметку. Повторите попытку."
                    }),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(
                    onClick = {
                        if (editor.editorReadable(ProtectionSession.state.value)) {
                            focus.clearFocus()
                            onOpenEditor()
                        }
                    },
                    enabled = editable,
                    modifier = Modifier.testTag("board-task-open-editor")
                ) { Text(uiText("Открыть задачу")) }
                Button(onClick = ::close, enabled = editable) { Text(uiText("Готово")) }
            }
        }
    }
}
