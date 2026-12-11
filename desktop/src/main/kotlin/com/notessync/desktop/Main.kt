package com.notessync.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.i18n.UiStrings
import com.notessync.app.notes.board.BoardPayload
import com.notessync.app.notes.board.documentBoardTemplate
import com.notessync.app.notes.board.documentStageNames
import com.notessync.app.notes.board.planTemplate
import kotlinx.coroutines.delay
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Robot
import java.nio.file.Files
import java.nio.file.Path
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.swing.JOptionPane
import javax.swing.SwingUtilities
import javax.imageio.ImageIO

internal val russian get() = UiStrings.language == UiLanguage.RUSSIAN
internal fun t(ru: String, en: String): String = if (russian) ru else en
private fun systemLanguage() = if (Locale.getDefault().language == "ru") UiLanguage.RUSSIAN else UiLanguage.ENGLISH

internal fun documentsTemplate() = documentBoardTemplate(t("Документы", "Documents"),
    if (russian) documentStageNames else listOf("In queue", "In progress", "To sign", "Signed", "Delivered"))

fun main(args: Array<String>) {
    val smoke = args.contentEquals(arrayOf("--smoke"))
    if (args.isNotEmpty() && !smoke) error("Unknown command-line argument")
    if (smoke) {
        Locale.setDefault(Locale.forLanguageTag("ru-RU"))
        check(Month.DECEMBER.getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault()).equals("декабрь", true))
    }
    UiStrings.language = systemLanguage()
    val directory = if (smoke) Path.of(requireNotNull(System.getenv("NOTELS_SMOKE_PATH"))) else dataDirectory()
    val store = try {
        DesktopStore(directory)
    } catch (failure: Exception) {
        if (smoke) throw failure
        SwingUtilities.invokeLater {
            JOptionPane.showMessageDialog(null,
                t("Не удалось открыть хранилище NoteLS. Проверьте, не запущена ли ещё одна копия.",
                    "NoteLS could not open its library. Check whether another copy is running."),
                "NoteLS", JOptionPane.ERROR_MESSAGE)
        }
        return
    }
    UiStrings.language = store.current.settings.language ?: systemLanguage()
    val snapshot = if (smoke) seedSmoke(store) else null
    val smokeView = if (smoke) System.getenv("NOTELS_SMOKE_VIEW") ?: "board" else null
    require(smokeView == null || smokeView in setOf("home", "drawer", "objects", "board", "settings",
        "board-drag", "board-reopen", "settings-edit", "settings-reopen", "glass"))
    val smokeTheme = if (smoke) System.getenv("NOTELS_SMOKE_THEME")?.let(ThemeMode::valueOf) else null
    val dragSmoke = smokeView == "board-drag" || smokeView == "board-reopen"
    val settingsSmoke = smokeView == "settings-edit" || smokeView == "settings-reopen"
    val glassSmoke = smokeView == "glass"
    Runtime.getRuntime().addShutdownHook(Thread(store::close))
    application(exitProcessOnExit = true) {
        val library by store.library.collectAsState()
        val settings = library.settings
        val scope = rememberCoroutineScope()
        val automatic = remember(store) { if (smoke) null else DesktopAutomaticSync(store, scope) }
        var visible by remember { mutableStateOf(true) }
        var tray by remember { mutableStateOf<DesktopTray?>(null) }
        val workArea = remember { GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }
        val availableWidth = (workArea.width - 24).coerceAtLeast(1)
        val availableHeight = (workArea.height - 24).coerceAtLeast(1)
        val width = minOf(1180, availableWidth)
        val height = minOf(780, availableHeight)
        val windowState = rememberWindowState(
            position = WindowPosition.Absolute(
                (workArea.x + (workArea.width - width) / 2).dp,
                (workArea.y + (workArea.height - height) / 2).dp
            ),
            width = width.dp,
            height = height.dp
        )
        SideEffect { UiStrings.language = settings.language ?: systemLanguage() }
        DisposableEffect(automatic) { onDispose { automatic?.close() } }
        SideEffect { automatic?.open(visible && !windowState.isMinimized) }
        DisposableEffect(settings.notifications, settings.keepInTray, settings.language) {
            val nativeTray = if (smoke || !settings.notifications && !settings.keepInTray) null
                else DesktopTray.open(show = { visible = true; windowState.isMinimized = false }, exit = ::exitApplication)
            tray = nativeTray
            if (nativeTray == null) visible = true
            onDispose { nativeTray?.close() }
        }
        DesktopReminders(store, library, tray, settings.notifications)
        val automaticBackupFailed = DesktopAutoBackup(store, settings, active = !smoke)
        Window(onCloseRequest = {
            if (settings.keepInTray && tray != null) visible = false else exitApplication()
        }, title = "NoteLS", icon = painterResource("notels-tray.png"), state = windowState, visible = visible) {
            remember(window) {
                window.minimumSize = Dimension(minOf(720, availableWidth), minOf(440, availableHeight))
                true
            }
            val boardGeometry = remember { BoardGeometry() }.takeIf { dragSmoke }
            val settingsGeometry = remember { SettingsMouseGeometry() }.takeIf { settingsSmoke }
            val appearance = if (smokeTheme == null) settings else settings.copy(theme = smokeTheme)
            DesktopTheme(if (glassSmoke) appearance.copy(glassStyle = true, glassFrost = .4f) else appearance) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    NoteLS(store, library, minimized = windowState.isMinimized || !visible,
                        startBook = snapshot?.book?.takeIf { smokeView == "objects" || smokeView == "board" || dragSmoke || glassSmoke },
                        startObject = snapshot?.objectId?.takeIf { smokeView == "board" || dragSmoke || glassSmoke },
                        startDrawer = smokeView == "drawer", startSettings = smokeView == "settings" || settingsSmoke,
                        boardGeometry = boardGeometry, settingsGeometry = settingsGeometry, automatic = automatic,
                        automaticBackupFailed = automaticBackupFailed)
                }
            }
            if (smoke) LaunchedEffect(window) {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
                while (!window.isShowing && System.nanoTime() < deadline) delay(50)
                check(window.isShowing && window.width >= window.minimumSize.width)
                check(window.iconImages.isNotEmpty()) { "The NoteLS window is missing its branded icon" }
                window.toFront()
                delay(750)
                if (dragSmoke) {
                    val target = requireNotNull(snapshot)
                    try {
                        exerciseBoardMouse(window, store, target.book, target.objectId, requireNotNull(boardGeometry),
                            reopen = smokeView == "board-reopen")
                    } catch (failure: Exception) {
                        Files.writeString(directory.resolve("mouse-error.txt"), failure.stackTraceToString())
                        throw failure
                    }
                }
                if (settingsSmoke) {
                    try {
                        exerciseSettingsMouse(window, store, requireNotNull(settingsGeometry),
                            reopen = smokeView == "settings-reopen")
                    } catch (failure: Exception) {
                        Files.writeString(directory.resolve("mouse-error.txt"), failure.stackTraceToString())
                        throw failure
                    }
                }
                val origin = window.locationOnScreen
                val bounds = Rectangle(origin.x, origin.y, window.width, window.height)
                check(workArea.contains(bounds)) { "Window $bounds exceeds the available area $workArea" }
                val image = Robot(window.graphicsConfiguration.device).createScreenCapture(bounds)
                check(ImageIO.write(image, "png", directory.resolve("window.png").toFile()))
                val platform = if (com.sun.jna.Platform.isLinux()) "Linux" else "Windows"
                Files.writeString(directory.resolve("window-ready.txt"), if (snapshot?.reopened == true)
                    "NoteLS $platform library reopened" else "NoteLS $platform ready")
                exitApplication()
            }
        }
    }
}

private data class SmokeSelection(val book: String, val objectId: String, val reopened: Boolean)

private fun seedSmoke(store: DesktopStore): SmokeSelection {
    val existing = store.current.notebooks.values.singleOrNull { it.name == "Работа" }
    if (existing != null) {
        val item = store.current.project(existing.syncId).objects.single()
        val board = (store.current.decodedBoard(existing.syncId, item.id) as BoardPayload.Editable).board
        check(board.visibleColumns().map { it.name } == documentStageNames)
        check(store.current.notes.size == 3 && store.current.notes.values.all { store.current.objectFor(it) == item.id })
        return SmokeSelection(existing.syncId, item.id, true)
    }
    val commands = WorkspaceCommands(store)
    val book = commands.createNotebook(t("Работа", "Work"))
    commands.setObjectMode(book, true)
    val objectId = commands.createObject(book, "Школа · Юбилейная, 3")
    val template = documentsTemplate()
    val board = (store.current.decodedBoard(book, objectId) as BoardPayload.Editable).board
    commands.applyTemplate(book, objectId, template, board.planTemplate(template), emptyMap())
    val columns = (store.current.decodedBoard(book, objectId) as BoardPayload.Editable).board.visibleColumns()
    commands.saveNote(null, book, objectId, true, "Реестр", "Проверить комплект документов", null, columns.first().id)
    commands.saveNote(null, book, objectId, true, "Аксонометрия", "Подготовить листы на согласование", null, columns.first().id)
    commands.saveNote(null, book, objectId, true, "Акт", "Согласован с подрядчиком", null, columns[1].id)
    return SmokeSelection(book, objectId, false)
}
