package com.notessync.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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

internal val russian get() = Locale.getDefault().language == "ru"
internal fun t(ru: String, en: String): String = if (russian) ru else en

internal fun documentsTemplate() = documentBoardTemplate(t("Документы", "Documents"),
    if (russian) documentStageNames else listOf("In queue", "In progress", "To sign", "Signed", "Delivered"))

private val dark = darkColorScheme(
    primary = Color(0xff7de0dc), onPrimary = Color(0xff003737),
    background = Color(0xff11191e), surface = Color(0xff182228),
    surfaceVariant = Color(0xff243138), outlineVariant = Color(0xff35464d)
)
private val light = lightColorScheme(
    primary = Color(0xff006a69), background = Color(0xfff5f8f7),
    surface = Color(0xffffffff), surfaceVariant = Color(0xffe4eeee),
    outlineVariant = Color(0xffcad9d9)
)

fun main(args: Array<String>) {
    val smoke = args.contentEquals(arrayOf("--smoke"))
    if (args.isNotEmpty() && !smoke) error("Unknown command-line argument")
    if (smoke) {
        Locale.setDefault(Locale.forLanguageTag("ru-RU"))
        check(Month.DECEMBER.getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault()).equals("декабрь", true))
    }
    UiStrings.language = if (russian) UiLanguage.RUSSIAN else UiLanguage.ENGLISH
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
    val snapshot = if (smoke) seedSmoke(store) else null
    Runtime.getRuntime().addShutdownHook(Thread(store::close))
    application(exitProcessOnExit = true) {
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
        Window(onCloseRequest = ::exitApplication, title = "NoteLS", state = windowState) {
            val library by store.library.collectAsState()
            remember(window) {
                window.minimumSize = Dimension(minOf(720, availableWidth), minOf(440, availableHeight))
                true
            }
            val colors = if (library.dark) dark else light
            MaterialTheme(colorScheme = colors) {
                Surface(Modifier.fillMaxSize(), color = colors.background, contentColor = colors.onBackground) {
                    NoteLS(store, library, minimized = windowState.isMinimized, startBook = snapshot?.book,
                        startObject = snapshot?.objectId)
                }
            }
            if (smoke) LaunchedEffect(window) {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
                while (!window.isShowing && System.nanoTime() < deadline) delay(50)
                check(window.isShowing && window.width >= window.minimumSize.width)
                window.toFront()
                delay(750)
                val origin = window.locationOnScreen
                val bounds = Rectangle(origin.x, origin.y, window.width, window.height)
                check(workArea.contains(bounds)) { "Window $bounds exceeds the available area $workArea" }
                val image = Robot(window.graphicsConfiguration.device).createScreenCapture(bounds)
                check(ImageIO.write(image, "png", directory.resolve("window.png").toFile()))
                Files.writeString(directory.resolve("window-ready.txt"), if (snapshot?.reopened == true)
                    "NoteLS Windows library reopened" else "NoteLS Windows ready")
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
