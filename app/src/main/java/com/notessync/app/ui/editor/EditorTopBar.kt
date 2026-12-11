package com.notessync.app.ui.editor

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.uiText
import com.notessync.app.settings.SettingsState
import com.notessync.app.settings.FormattingBarPosition
import com.notessync.app.ui.notes.NoteEditorViewModel
import com.notessync.app.ui.notes.text.*
import com.notessync.app.ai.QuickTransformAvailability
import com.notessync.app.ai.quickTransformAvailability
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.notessync.appearance.NoteBackgroundPreset
import com.notessync.app.ui.board.BoardPaintBlob
import com.notessync.app.ui.board.BoardColorMenu
import com.notessync.app.ui.board.boardColor
import com.notessync.app.ui.notes.color
import com.notessync.app.ui.theme.AppDropdownMenu
import com.notessync.app.ui.theme.LocalGlassTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorTopBar(viewModel: NoteEditorViewModel, ui: EditorUiState, settings: SettingsState,
    onExit: () -> Unit, onCalendar: () -> Unit, voiceEnabled: Boolean, onVoice: () -> Unit,
    onFormattingPanelChange: (FormattingBarPosition) -> Unit, transformIdle: Boolean = true,
    onFind: () -> Unit = { ui.showVoice = false; ui.find.start(viewModel.editorIdentity) },
    boardCard: Boolean = false, hasAudioAttachments: Boolean = false,
    titleContent: (@Composable () -> Unit)? = null) {
    val context = LocalContext.current.applicationContext
    val quickTransform = remember(context) { quickTransformAvailability(context) }
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 44.dp) {
        TopAppBar(title = {
            Column {
                if (titleContent != null) titleContent()
                else Text(uiText(if (viewModel.isTask) "Задача" else "Заметка"),
                    style = MaterialTheme.typography.titleMedium, maxLines = 1)
                viewModel.calendarDay?.let(::calendarDayLabel)?.let {
                    val time = com.notessync.app.ui.calendar.calendarTimeLabel(viewModel.calendarMinute)
                    Text(if (time == null) it else "$it · $time", style = MaterialTheme.typography.labelSmall, maxLines = 1,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
            navigationIcon = { if (!boardCard) IconButton(onClick = onExit, modifier = Modifier.size(44.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText("Назад"), Modifier.size(20.dp))
            } }, actions = {
                if (settings.aiEnabled && settings.quickTransformButton && quickTransform == QuickTransformAvailability.AVAILABLE) {
                    IconButton(onClick = { ui.dismissMenus(); ui.showVoice = false; ui.showTransform = true },
                        enabled = viewModel.isReady && !viewModel.isClosing && !viewModel.accessDenied &&
                            !viewModel.previewMode && !viewModel.isPhotoBusy && !ui.modalOpen && transformIdle &&
                            viewModel.contentField.text.isNotBlank(),
                        modifier = Modifier.size(44.dp).testTag("quick-transform")) {
                        Icon(Icons.Default.AutoFixHigh, uiText("Преобразовать текст"), Modifier.size(20.dp))
                    }
                }
                if (viewModel.historyEnabled && !boardCard) {
                    IconButton(onClick = viewModel::undo, enabled = viewModel.canUndo && !viewModel.isClosing, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.AutoMirrored.Filled.Undo, uiText("Отменить"), Modifier.size(20.dp))
                    }
                    IconButton(onClick = viewModel::redo, enabled = viewModel.canRedo && !viewModel.isClosing, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.AutoMirrored.Filled.Redo, uiText("Повторить", context = "history"), Modifier.size(20.dp))
                    }
                }
                if (boardCard) Box {
                    val key = if (viewModel.isTask) viewModel.taskColor else viewModel.noteColor
                    val paletteLabel = uiText(if (viewModel.isTask) "Цвет задачи" else "Цвет заметки")
                    val notePreset = if (viewModel.isTask) null else NoteBackgroundPreset.forKey(key)
                    IconButton(onClick = { ui.dismissMenus(); ui.showColorDialog = true },
                        enabled = viewModel.isReady && !viewModel.isClosing && !viewModel.accessDenied,
                        modifier = Modifier.size(44.dp).semantics { contentDescription = paletteLabel }) {
                        BoardPaintBlob(notePreset?.color(LocalGlassTheme.current.dark) ?: boardColor(key) ?: MaterialTheme.colorScheme.primary)
                    }
                    if (viewModel.isTask) BoardColorMenu(ui.showColorDialog, paletteLabel, key, onDismiss = { ui.showColorDialog = false }) {
                        viewModel.chooseTaskColor(it)
                        ui.showColorDialog = false
                    }
                }
                Box {
                    val day = viewModel.calendarDay
                    IconButton(
                        onClick = { ui.popup = EditorPopup.CALENDAR },
                        enabled = viewModel.isReady && !viewModel.isClosing && !viewModel.accessDenied &&
                            !ui.modalOpen && !ui.calendarBusy,
                        modifier = Modifier.size(44.dp).testTag("editor-calendar-day")
                    ) {
                        Icon(Icons.Default.CalendarMonth, uiText(if (viewModel.canScheduleCalendar) "Дата в календаре" else "Календарь"),
                            Modifier.size(20.dp),
                            tint = if (day != null) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                    }
                    AppDropdownMenu(ui.popup == EditorPopup.CALENDAR, { ui.dismissMenus() }) {
                        if (viewModel.canScheduleCalendar) {
                            val canEditDate = voiceEnabled && !viewModel.isPhotoBusy
                            val canCopy = canEditDate && viewModel.canCopyToCalendar
                            DropdownMenuItem(
                                text = { Text(uiText(if (day == null) "Назначить дату" else "Перенести на другой день")) },
                                leadingIcon = { Icon(Icons.Default.Event, null) },
                                enabled = canEditDate,
                                onClick = { ui.dismissMenus(); ui.calendarDayAction = CalendarDayAction.MOVE }
                            )
                            DropdownMenuItem(
                                text = { Text(uiText("Дублировать на день")) },
                                leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                                enabled = canCopy,
                                onClick = { ui.dismissMenus(); ui.calendarDayAction = CalendarDayAction.COPY }
                            )
                            DropdownMenuItem(
                                text = { Text(uiText("Еженедельный повтор")) },
                                leadingIcon = { Icon(Icons.Default.Repeat, null) },
                                enabled = canCopy,
                                onClick = { ui.dismissMenus(); ui.calendarDayAction = CalendarDayAction.WEEKLY }
                            )
                        }
                        DropdownMenuItem(text = { Text(uiText("Календарь")) },
                            leadingIcon = { Icon(Icons.Default.CalendarMonth, null) },
                            onClick = { ui.dismissMenus(); onCalendar() })
                    }
                }
                Box {
                    IconButton(onClick = { ui.popup = EditorPopup.MORE }, enabled = !viewModel.isClosing, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Default.MoreVert, uiText("Действия"), Modifier.size(20.dp))
                    }
                    AppDropdownMenu(ui.popup == EditorPopup.MORE, { ui.dismissMenus() }) {
                        DropdownMenuItem(text = { Text(uiText("Голосовой ввод")) },
                            leadingIcon = { Icon(Icons.Default.Mic, null) }, enabled = voiceEnabled,
                            onClick = { ui.dismissMenus(); onVoice() })
                        DropdownMenuItem(text = { Text(uiText("Избранное")) },
                            leadingIcon = { Icon(if (viewModel.isFavorite) Icons.Default.Star else Icons.Default.StarBorder, null) },
                            onClick = { viewModel.toggleFavorite(); ui.dismissMenus() })
                        DropdownMenuItem(text = { Text(uiText("Предпросмотр")) }, leadingIcon = {
                            Icon(if (viewModel.previewMode) Icons.Default.VisibilityOff else Icons.Default.Visibility, null)
                        }, onClick = { viewModel.previewMode = !viewModel.previewMode; ui.dismissMenus() })
                        DropdownMenuItem(text = { Text(uiText("Найти в тексте")) },
                            leadingIcon = { Icon(Icons.Default.Search, null) },
                            enabled = viewModel.isReady && !viewModel.isClosing && !viewModel.accessDenied,
                            onClick = { ui.dismissMenus(); onFind() })
                        // Этап 79: одна панель оформления — переключаем её место прямо здесь.
                        val panelOnTop = settings.formattingBarPosition == FormattingBarPosition.TOP
                        if (!boardCard) DropdownMenuItem(text = { Text(uiText(if (panelOnTop) "Панель снизу" else "Панель сверху")) },
                            leadingIcon = { Icon(if (panelOnTop) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp, null) },
                            onClick = {
                                ui.dismissMenus()
                                onFormattingPanelChange(if (panelOnTop) FormattingBarPosition.BOTTOM else FormattingBarPosition.TOP)
                            })
                        // Task mode and task colour have one visible entry in the editor row.
                        if (!viewModel.isTask && !boardCard) {
                            DropdownMenuItem(text = { Text(uiText("Фон заметки")) },
                                leadingIcon = { Icon(Icons.Default.Palette, null) }, onClick = { ui.dismissMenus(); ui.showColorDialog = true })
                        }
                        if (hasAudioAttachments) DropdownMenuItem(text = { Text(uiText("Вложения")) }, leadingIcon = { Icon(Icons.Default.AttachFile, null) },
                            onClick = { ui.dismissMenus(); ui.showMedia = true })
                        if (viewModel.exists) DropdownMenuItem(text = { Text(uiText("Удалить")) },
                            enabled = !viewModel.isPhotoBusy, leadingIcon = { Icon(Icons.Default.Delete, null) },
                            onClick = { ui.dismissMenus(); ui.showDeleteDialog = true })
                    }
                }
                if (boardCard) IconButton(onClick = onExit, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Default.Close, uiText("Закрыть карточку"), Modifier.size(20.dp))
                }
            })
    }
}
