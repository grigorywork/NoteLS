package com.notessync.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.notessync.app.notes.board.documentBoardTemplate
import com.notessync.app.notes.board.documentStageNames
import com.notessync.app.notes.board.planTemplate
import kotlinx.coroutines.delay
import java.awt.Dimension
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.swing.JOptionPane
import javax.swing.SwingUtilities

internal val russian = Locale.getDefault().language == "ru"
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
    val startBook = if (smoke) seedSmoke(store) else null
    Runtime.getRuntime().addShutdownHook(Thread(store::close))
    application(exitProcessOnExit = true) {
        val windowState = rememberWindowState(width = 1180.dp, height = 780.dp)
        Window(onCloseRequest = ::exitApplication, title = "NoteLS", state = windowState) {
            val library by store.library.collectAsState()
            remember(window) { window.minimumSize = Dimension(720, 440); true }
            val colors = if (library.dark) dark else light
            MaterialTheme(colorScheme = colors) {
                Box(Modifier.fillMaxSize().background(colors.background)) {
                    NoteLS(store, library, minimized = windowState.isMinimized, startBook = startBook)
                }
            }
            if (smoke) LaunchedEffect(window) {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
                while (!window.isShowing && System.nanoTime() < deadline) delay(50)
                check(window.isShowing && window.width >= 720)
                delay(500)
                Files.writeString(directory.resolve("window-ready.txt"), "NoteLS Windows ready")
                exitApplication()
            }
        }
    }
}

private fun seedSmoke(store: DesktopStore): String {
    val commands = WorkspaceCommands(store)
    val book = commands.createNotebook(t("Работа", "Work"))
    commands.setObjectMode(book, true)
    val objectId = commands.createObject(book, t("Школа", "School"))
    val template = documentsTemplate()
    val board = (store.current.decodedBoard(book, objectId) as com.notessync.app.notes.board.BoardPayload.Editable).board
    commands.applyTemplate(book, objectId, template, board.planTemplate(template), emptyMap())
    commands.saveNote(null, book, objectId, true, t("Реестр", "Register"), "", null)
    return book
}
