package com.notessync.app.ui.navigation

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.notessync.app.widget.WidgetNoteLinks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.dialog
import androidx.navigation.navArgument
import com.notessync.app.sync.android.SyncViewModel
import com.notessync.app.ui.board.BoardEditorCard
import com.notessync.app.ui.board.BoardTaskPanel
import com.notessync.app.ui.notes.NoteEditorViewModel
import com.notessync.app.ui.screens.AnalyticsScreen
import com.notessync.app.ui.screens.CalendarScreen
import com.notessync.app.ui.screens.NoteEditorScreen
import com.notessync.app.ui.screens.NotesListScreen
import com.notessync.app.ui.screens.QuotesScreen
import com.notessync.app.ui.screens.ScannerScreen
import com.notessync.app.ui.screens.SettingsScreen
import com.notessync.app.ui.screens.SyncScreen

object Routes {
    const val NOTES = "notes"
    const val SETTINGS = "settings"
    const val SYNC = "sync"
    const val SCANNER = "scanner"
    const val ANALYTICS = "analytics"
    const val CALENDAR = "calendar"
    const val DIARY = "diary"
    const val AGENDA = "agenda" // Legacy in-app route; no Daily Planner menu item.
    const val QUOTES = "quotes"
    private const val EDITOR_ARGUMENTS = "?noteId={noteId}&isTask={isTask}&dayKey={dayKey}&notebookId={notebookId}&notebookSyncId={notebookSyncId}&boardColumnId={boardColumnId}"
    const val EDITOR = "editor$EDITOR_ARGUMENTS&widgetNoteSyncId={widgetNoteSyncId}"
    const val BOARD_EDITOR = "board-editor$EDITOR_ARGUMENTS&expectedNoteSyncId={expectedNoteSyncId}&boardObjectId={boardObjectId}&compactTask={compactTask}"

    fun editor(noteId: Long = -1L, isTask: Boolean = false, dayKey: Long = -1L,
        notebookId: Long = -1L, notebookSyncId: String = "", boardColumnId: String = "",
        boardCard: Boolean = false, expectedNoteSyncId: String = "", widgetNoteSyncId: String = "",
        boardObjectId: String = "", compactTask: Boolean = false) =
        "${if (boardCard) "board-editor" else "editor"}?noteId=$noteId&isTask=$isTask&dayKey=$dayKey" +
            (if (notebookId > 0) "&notebookId=$notebookId&notebookSyncId=${android.net.Uri.encode(notebookSyncId)}" else "") +
            (if (boardColumnId.isNotEmpty()) "&boardColumnId=${android.net.Uri.encode(boardColumnId)}" else "") +
            (if (boardCard && expectedNoteSyncId.isNotEmpty()) "&expectedNoteSyncId=${android.net.Uri.encode(expectedNoteSyncId)}" else "") +
            (if (boardCard && boardObjectId.isNotEmpty()) "&boardObjectId=${android.net.Uri.encode(boardObjectId)}" else "") +
            (if (boardCard && compactTask) "&compactTask=true" else "") +
            (if (!boardCard && widgetNoteSyncId.isNotEmpty()) "&widgetNoteSyncId=${android.net.Uri.encode(widgetNoteSyncId)}" else "")
}

@Composable
internal fun AppNavHost(navController: NavHostController, entries: MainEntryRequests,
    isEntryAuthorized: () -> Boolean, onEntryError: () -> Unit) {
    // Синхронизация — процессная сессия: ViewModel живёт в Activity,
    // чтобы сканер и экран синхронизации видели один и тот же экземпляр.
    val context = LocalContext.current
    val activity = remember(context) { requireNotNull(componentActivity(context)) { "Navigation requires a ComponentActivity" } }
    fun navigate(route: String) { activity.runOnUiThread { if (!activity.isDestroyed) navController.navigate(route) } }
    fun back() { activity.runOnUiThread { if (!activity.isDestroyed) navController.popBackStack() } }
    fun currentEditor(): com.notessync.app.ui.notes.NoteEditorViewModel? {
        val entry = navController.currentBackStackEntry ?: return null
        if (entry.destination.route != Routes.EDITOR && entry.destination.route != Routes.BOARD_EDITOR) return null
        return androidx.lifecycle.ViewModelProvider(entry)[com.notessync.app.ui.notes.NoteEditorViewModel::class.java]
    }
    fun canHandleEntry(): Boolean = !activity.isDestroyed && !activity.isFinishing &&
        activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && isEntryAuthorized()

    val navigationRequest by entries.navigation.collectAsStateWithLifecycle()
    LaunchedEffect(navigationRequest) {
        val request = navigationRequest ?: return@LaunchedEffect
        fun current(): Boolean = canHandleEntry() && entries.navigation.value === request
        suspend fun canOpenWidget(widget: NavigationRequest.Widget): Boolean? = withContext(Dispatchers.IO) {
            if (isEntryAuthorized() && entries.navigation.value === widget) WidgetNoteLinks.canOpen(context, widget.note)
            else null
        }

        activity.repeatStartedOnMain {
            if (!current()) return@repeatStartedOnMain
            try {
                when (request) {
                    is NavigationRequest.Widget -> {
                        val canOpen = canOpenWidget(request) ?: return@repeatStartedOnMain
                        if (!current()) return@repeatStartedOnMain
                        val note = request.note
                        if (canOpen) {
                            val editor = currentEditor()
                            val alreadyOpen = editor != null && editor.currentNoteId == note.noteId &&
                                editor.editorIdentity == note.syncId
                            if (!alreadyOpen && editor?.saveNow() != false && current()) {
                                val stillOpen = canOpenWidget(request) ?: return@repeatStartedOnMain
                                if (stillOpen && current()) {
                                    navController.navigate(Routes.editor(note.noteId, widgetNoteSyncId = note.syncId))
                                }
                            }
                        }
                    }
                    is NavigationRequest.Calendar, is NavigationRequest.CreateNote -> {
                        if (currentEditor()?.saveNow() != false && current()) {
                            if (request is NavigationRequest.Calendar) {
                                navController.navigate(Routes.CALENDAR) { launchSingleTop = true }
                            } else navController.navigate(Routes.editor())
                        }
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (current()) onEntryError()
            }
            // A stop or lock during the IO check must leave the request pending for the next authorized host.
            if (current()) entries.finishNavigation(request)
        }
    }

    val shareRequest by entries.share.collectAsStateWithLifecycle()
    LaunchedEffect(shareRequest) {
        val request = shareRequest ?: return@LaunchedEffect
        activity.repeatStartedOnMain {
            if (!canHandleEntry() || entries.share.value !== request) return@repeatStartedOnMain
            val previous = navController.currentBackStackEntry
            try {
                navController.navigate(Routes.editor())
                checkNotNull(currentEditor()).acceptSharedNote(request.draft)
            } catch (_: Exception) {
                if (navController.currentBackStackEntry !== previous) navController.popBackStack()
                onEntryError()
            }
            entries.finishShare(request)
        }
    }

    val editorArguments = remember {
        listOf(
            navArgument("noteId") { type = NavType.LongType; defaultValue = -1L },
            navArgument("isTask") { type = NavType.BoolType; defaultValue = false },
            navArgument("dayKey") { type = NavType.LongType; defaultValue = -1L },
            navArgument("notebookId") { type = NavType.LongType; defaultValue = -1L },
            navArgument("notebookSyncId") { type = NavType.StringType; defaultValue = "" },
            navArgument("boardColumnId") { type = NavType.StringType; defaultValue = "" }
        )
    }
    val editorContent: @Composable (Boolean) -> Unit = { boardCard ->
        NoteEditorScreen(
            boardCard = boardCard,
            onBack = { back() },
            onOpenCalendar = { navigate(Routes.CALENDAR) },
            onOpenTransformSettings = { navigate("${Routes.SETTINGS}?section=transform") },
            onDeleted = { event -> activity.runOnUiThread {
                if (!activity.isDestroyed) {
                    if (event.id > 0) navController.previousBackStackEntry?.savedStateHandle?.set("deleted_note_event", event)
                    navController.popBackStack()
                }
            } }
        )
    }
    AppNavigationHost(controller = navController, start = Routes.NOTES) {
        publicScreen(Routes.NOTES) { backStackEntry ->
            NotesListScreen(
                onExit = activity::finish,
                onOpenSettings = { navigate(Routes.SETTINGS) },
                onOpenSync = { navigate(Routes.SYNC) },
                onOpenAnalytics = { navigate(Routes.ANALYTICS) },
                onOpenCalendar = { navigate(Routes.CALENDAR) },
                onOpenDiary = { navigate(Routes.DIARY) },
                onOpenQuotes = { navigate(Routes.QUOTES) },
                onOpenEditor = { noteId, isTask ->
                    navigate(Routes.editor(noteId, isTask))
                },
                onCreateEntry = { isTask, book ->
                    navigate(Routes.editor(isTask = isTask, notebookId = book?.id ?: -1L,
                        notebookSyncId = book?.syncId.orEmpty()))
                },
                onCreateBoardEntry = { book, column, task, objectId ->
                    navigate(Routes.editor(isTask = task, notebookId = book.id, notebookSyncId = book.syncId,
                        boardColumnId = column.orEmpty(), boardCard = true, boardObjectId = objectId.orEmpty()))
                },
                onOpenBoardEntry = { book, entry, compact ->
                    navigate(Routes.editor(entry.id, entry.isTask, notebookId = book.id, notebookSyncId = book.syncId,
                        boardCard = true, expectedNoteSyncId = entry.syncId, compactTask = compact && entry.isTask))
                },
                boardSavedState = backStackEntry.savedStateHandle,
                deletedNoteEvents = backStackEntry.savedStateHandle.getStateFlow<com.notessync.app.data.local.model.NoteIdentity?>("deleted_note_event", null),
                onDeletedEventHandled = {
                    backStackEntry.savedStateHandle["deleted_note_event"] = null
                }
            )
        }
        appScreen(Routes.EDITOR, editorArguments + navArgument("widgetNoteSyncId") { type = NavType.StringType; defaultValue = "" }) {
            editorContent(false)
        }
        dialog(
            route = Routes.BOARD_EDITOR,
            arguments = editorArguments + listOf(
                navArgument("expectedNoteSyncId") { type = NavType.StringType; defaultValue = "" },
                navArgument("boardObjectId") { type = NavType.StringType; defaultValue = "" },
                navArgument("compactTask") { type = NavType.BoolType; defaultValue = false }
            ),
            dialogProperties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false,
                usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) { entry ->
            val editor: NoteEditorViewModel = viewModel(viewModelStoreOwner = entry)
            val expanded = rememberSaveable { mutableStateOf(false) }
            val compact = entry.arguments?.getBoolean("compactTask") == true && !expanded.value &&
                (!editor.isReady || editor.isTask)
            BoardEditorCard(compact = compact, hostWindowManager = activity.windowManager) {
                if (compact) BoardTaskPanel(editor, onClose = { back() }, onOpenEditor = { expanded.value = true })
                else editorContent(true)
            }
        }
        appScreen(Routes.DIARY) {
            com.notessync.app.ui.screens.DiaryScreen(onBack = { back() }, onOpenNote = { id -> navigate(Routes.editor(id)) })
        }
        publicScreen(Routes.ANALYTICS) {
            AnalyticsScreen(
                onBack = { back() },
                onOpenNote = { noteId -> navigate(Routes.editor(noteId, true)) }
            )
        }
        publicScreen(Routes.CALENDAR) {
            CalendarScreen(
                onBack = { back() },
                onOpenNote = { noteId, isTask ->
                    navigate(Routes.editor(noteId, isTask))
                },
                onAddEntry = { dayKey, isTask ->
                    navigate(Routes.editor(-1L, isTask, dayKey))
                }
            )
        }
        publicScreen(Routes.AGENDA) {
            CalendarScreen(onBack = { back() }, agendaMode = true,
                onOpenNote = { id, task -> navigate(Routes.editor(id, task)) },
                onAddEntry = { day, task -> navigate(Routes.editor(-1L, task, day)) })
        }
        publicScreen(Routes.QUOTES) {
            QuotesScreen(onBack = { back() })
        }
        appScreen("${Routes.SETTINGS}?section={section}", arguments = listOf(
            navArgument("section") { type = NavType.StringType; nullable = true; defaultValue = null }
        )) { entry ->
            SettingsScreen(
                onBack = { back() },
                onOpenSync = { navigate(Routes.SYNC) },
                initialGroup = entry.arguments?.getString("section")
            )
        }
        appScreen(Routes.SYNC) {
            val syncViewModel: SyncViewModel = viewModel(viewModelStoreOwner = activity)
            DisposableEffect(activity, syncViewModel) {
                activity.lifecycle.addObserver(syncViewModel)
                onDispose { activity.lifecycle.removeObserver(syncViewModel) }
            }
            SyncScreen(
                onBack = { back() },
                onOpenScanner = { navigate(Routes.SCANNER) },
                viewModel = syncViewModel
            )
        }
        appScreen(Routes.SCANNER) {
            val syncViewModel: SyncViewModel = viewModel(viewModelStoreOwner = activity)
            ScannerScreen(
                onResult = { payload ->
                    syncViewModel.connectFromQr(payload)
                    back()
                },
                onBack = { back() }
            )
        }
    }
}

/** Run entry handling on Android Main, including its continuation after Room returns from IO. */
private suspend fun ComponentActivity.repeatStartedOnMain(block: suspend CoroutineScope.() -> Unit) =
    withContext(Dispatchers.Main.immediate) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED, block) }

/** Scoped language/theme wrappers retain the Activity as a base context. */
private fun componentActivity(context: Context): ComponentActivity? {
    var current = context
    repeat(16) {
        val candidate = current
        if (candidate is ComponentActivity) return candidate
        current = (candidate as? ContextWrapper)?.baseContext ?: return null
    }
    return null
}
