package com.notessync.app.ui.home

import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerDefaults
import androidx.compose.material3.contentColorFor
import com.notessync.app.i18n.uiText
import com.notessync.app.security.biometrics.*
import com.notessync.app.security.applock.supportsDeviceCredentialOnly
import androidx.compose.foundation.lazy.staggeredgrid.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.QueryStats
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.map
import com.notessync.app.data.local.AppDatabase
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.notessync.app.data.local.entity.NotebookEntity
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.EventBusy
import com.notessync.app.ui.tasks.*
import com.notessync.app.ui.notes.NoteFilter
import com.notessync.app.ui.notes.NotesViewModel
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import com.notessync.app.settings.SettingsState
import com.notessync.app.security.ProtectionState
import com.notessync.app.ui.settings.openPhoneSecuritySettings
import com.notessync.app.ui.theme.AppDropdownMenu
import com.notessync.app.ui.theme.LocalGlassTheme
import com.notessync.app.ui.theme.overlayContainerColor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NotesDrawer(viewModel: NotesViewModel, notebookUi: HomeNotebookState, filter: NoteFilter,
    notebooks: List<NotebookEntity>, protectionState: ProtectionState, biometricBindings: Map<String, String>,
    displaySettings: SettingsState, drawerQuoteIndex: Int, drawerState: DrawerState, scope: CoroutineScope,
    snackbarHostState: SnackbarHostState, settingsContext: android.content.Context,
    onSelectFilter: (NoteFilter) -> Unit, onSelectNotebook: (NotebookEntity) -> Unit,
    onOpenCalendar: () -> Unit, onOpenQuotes: () -> Unit, onOpenDiary: () -> Unit = {}) {
    val drawerContainer = DrawerDefaults.modalContainerColor
    ModalDrawerSheet(
        drawerContainerColor = overlayContainerColor(drawerContainer, LocalGlassTheme.current.enabled),
        drawerContentColor = contentColorFor(drawerContainer),
    ) {
        // Collect the one-row selection only while the open drawer is displayed.
        val pin = if (drawerState.isOpen && displaySettings.drawerQuote.enabled) {
            val pinnedFlow = remember(settingsContext) { AppDatabase.get(settingsContext).customQuoteDao().observePinned().map { PinValue(it?.draft()?.formatted()) } }
            val value by pinnedFlow.collectAsStateWithLifecycle(initialValue = null)
            value
        } else null
        com.notessync.app.ui.quotes.PinnedDrawerContent(displaySettings.drawerQuote, drawerQuoteIndex, pin?.text,
            showQuote = drawerState.isOpen && pin != null, onQuote = { scope.launch { drawerState.close() }; onOpenQuotes() }) {
        val fontScale = LocalDensity.current.fontScale
        val rowHeight = (44 * maxOf(1f, fontScale / 1.3f)).dp
        val compactRow = Modifier.padding(horizontal = 12.dp).height(rowHeight)
        val selectFilter: (NoteFilter) -> Unit = {
            onSelectFilter(it)
            scope.launch { drawerState.close() }
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(uiText("Заметки"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            NotesSectionsMenu(filter, onSelect = selectFilter, onOpenDiary = {
                scope.launch { drawerState.close() }
                onOpenDiary()
            })
        }
        NavigationDrawerItem(
            label = { Text(uiText("Все заметки")) },
            icon = { Icon(Icons.Default.Edit, contentDescription = null) },
            selected = filter == NoteFilter.All,
            onClick = { selectFilter(NoteFilter.All) },
            modifier = compactRow
        )
        NavigationDrawerItem(
            label = { Text(uiText("Задачи")) },
            icon = { Icon(Icons.Default.CheckBox, contentDescription = null) },
            selected = filter == NoteFilter.Tasks,
            onClick = { selectFilter(NoteFilter.Tasks) },
            modifier = compactRow
        )
        NavigationDrawerItem(
            label = { Text(uiText("Невыполненные")) },
            icon = { Icon(Icons.Default.CheckBoxOutlineBlank, contentDescription = null) },
            selected = filter == NoteFilter.Unfinished,
            onClick = { selectFilter(NoteFilter.Unfinished) },
            modifier = compactRow
        )
        NavigationDrawerItem(
            label = { Text(uiText("Просроченные")) },
            icon = { Icon(Icons.Default.EventBusy, contentDescription = null) },
            selected = filter == NoteFilter.Overdue,
            onClick = { selectFilter(NoteFilter.Overdue) },
            modifier = compactRow
        )
        NavigationDrawerItem(
            label = { Text(uiText("Календарь")) },
            icon = { Icon(Icons.Default.CalendarMonth, contentDescription = null) },
            selected = false,
            onClick = {
                scope.launch { drawerState.close() }
                onOpenCalendar()
            },
            modifier = compactRow
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
        NavigationDrawerItem(
            label = { Text(uiText("Цитаты"), style = MaterialTheme.typography.titleMedium) },
            icon = {
                Icon(
                    Icons.Default.FormatQuote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            selected = false,
            onClick = {
                scope.launch { drawerState.close() }
                onOpenQuotes()
            },
            modifier = compactRow
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
        var notebookSearchOpen by remember(drawerState.isOpen) { mutableStateOf(false) }
        var notebookSearch by remember(drawerState.isOpen) { mutableStateOf("") }
        val ordinaryNotebooks = notebooks.filterNot { it.isDiary }
        val notebookSearchFocus = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                uiText("Блокноты"),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = {
                notebookSearchOpen = !notebookSearchOpen
                if (!notebookSearchOpen) {
                    notebookSearch = ""
                    keyboard?.hide()
                }
            }) {
                Icon(if (notebookSearchOpen) Icons.Default.Close else Icons.Default.Search,
                    contentDescription = uiText(if (notebookSearchOpen) "Закрыть поиск" else "Поиск блокнотов"),
                    modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = { notebookUi.showCreateNotebook = true }) {
                Icon(Icons.Default.Add, contentDescription = uiText("Новый блокнот"))
            }
        }
        if (notebookSearchOpen) {
            TextField(
                value = notebookSearch,
                onValueChange = { notebookSearch = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    .focusRequester(notebookSearchFocus).testTag("notebook-search-input"),
                singleLine = true,
                label = { Text(uiText("Поиск блокнотов")) }
            )
            LaunchedEffect(notebookSearchFocus) { notebookSearchFocus.requestFocus() }
        }
        ordinaryNotebooks.filter { it.name.contains(notebookSearch.trim(), ignoreCase = true) }.forEach { notebook ->
            var menuOpen by remember(notebook.id) { mutableStateOf(false) }
            val biometricTag = remember(notebook) { NotebookBiometricBinding.from(notebook)?.credentialTag }
            val biometricEnrolled = biometricTag != null && biometricBindings[notebook.syncId] == biometricTag
            val unlocked = !notebook.isProtected || notebook.id in protectionState.notebookIds
            NavigationDrawerItem(
                label = { Text(notebook.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                icon = {
                    Icon(
                        if (notebook.isProtected && !unlocked) Icons.Default.Lock
                        else Icons.Default.LockOpen,
                        contentDescription = null
                    )
                },
                selected = unlocked && (filter as? NoteFilter.Notebook)?.id == notebook.id,
                onClick = {
                    if (unlocked) {
                        onSelectNotebook(notebook)
                        scope.launch { drawerState.close() }
                    } else {
                        notebookUi.notebookUnlockError = false
                        notebookUi.notebookToUnlock = NotebookUnlockRequest(notebook)
                    }
                },
                badge = {
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(44.dp)) {
                            Icon(Icons.Default.MoreVert, contentDescription = uiText("Действия с блокнотом"))
                        }
                        AppDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (!notebook.isProtected) {
                                DropdownMenuItem(
                                    text = { Text(uiText("Защитить паролем")) },
                                    leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                                    onClick = {
                                        menuOpen = false
                                        notebookUi.notebookToProtect = notebook
                                    }
                                )
                            } else {
                                if (unlocked) {
                                    DropdownMenuItem(
                                        text = { Text(uiText("Заблокировать")) },
                                        leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                                        onClick = {
                                            menuOpen = false
                                            viewModel.lockNotebook(notebook)
                                        }
                                    )
                                }
                                if (biometricTag != null && (unlocked || !biometricEnrolled)) DropdownMenuItem(
                                    text = { Text(uiText(if (biometricEnrolled) "Отключить вход по отпечатку" else "Включить вход по отпечатку")) },
                                    leadingIcon = { Icon(Icons.Default.Fingerprint, contentDescription = null) },
                                    onClick = {
                                        menuOpen = false
                                        if (biometricEnrolled) {
                                            viewModel.biometrics.revoke(notebook.syncId) { success -> scope.launch { snackbarHostState.showSnackbar(if (success) uiText("Биометрия выключена") else uiText("Не удалось выключить биометрию")) } }
                                        } else if (!supportsDeviceCredentialOnly()) {
                                            scope.launch {
                                                drawerState.close()
                                                snackbarHostState.showSnackbar(uiText("Для включения входа по отпечатку нужен Android 11 или новее."))
                                            }
                                        } else if (canUseNotebookBiometrics(settingsContext)) {
                                            notebookUi.biometricPasswordError = false
                                            notebookUi.notebookToEnrollBiometric = notebook
                                        } else scope.launch {
                                            val choice = snackbarHostState.showSnackbar(
                                                uiText("Биометрия недоступна. Проверьте отпечаток в настройках телефона."),
                                                actionLabel = uiText("Настроить отпечаток")
                                            )
                                            if (choice == SnackbarResult.ActionPerformed &&
                                                !openPhoneSecuritySettings(settingsContext, enrollFingerprint = true)) {
                                                snackbarHostState.showSnackbar(uiText("Не удалось открыть настройки телефона."))
                                            }
                                        }
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(uiText("Снять защиту")) },
                                    leadingIcon = { Icon(Icons.Default.LockOpen, contentDescription = null) },
                                    onClick = {
                                        menuOpen = false
                                        notebookUi.notebookRemoveError = false
                                        notebookUi.notebookToUnprotect = notebook
                                    }
                                )
                            }
                            if (unlocked) DropdownMenuItem(
                                text = { Text(uiText("Переименовать")) },
                                leadingIcon = { Icon(Icons.Default.Create, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    notebookUi.notebookToEdit = notebook
                                }
                            )
                            if (unlocked) DropdownMenuItem(
                                text = { Text(uiText("Удалить")) },
                                leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    notebookUi.notebookToDelete = notebook
                                }
                            )
                        }
                    }
                },
                modifier = compactRow
            )
        }
        }
    }
}

private data class PinValue(val text: String?)
