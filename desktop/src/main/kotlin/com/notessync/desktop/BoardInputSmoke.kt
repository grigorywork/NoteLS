package com.notessync.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.notessync.app.notes.board.BoardPayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Window
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.math.roundToInt

internal suspend fun exerciseBoardMouse(window: Window, store: DesktopStore, book: String, item: String,
    geometry: BoardGeometry, reopen: Boolean) {
    fun board() = (store.current.decodedBoard(book, item) as BoardPayload.Editable).board
    val lanes = board().visibleColumns().map { it.id }
    val queue = lanes.first()
    val work = lanes[1]
    val final = lanes.last()
    val register = store.current.notes.values.single { it.title == "Реестр" }.syncId
    val other = store.current.notes.values.single { it.title == "Аксонометрия" }.syncId
    fun queueOrder() = board().orderedNoteIds(listOf(register, other).filter {
        board().visibleColumnId(it) == queue
    }, queue)
    if (reopen) {
        check(board().visibleColumnId(register) == final && queueOrder() == listOf(other)) {
            "The mouse drop did not survive reopening NoteLS"
        }
        return
    }

    val robot = Robot(window.graphicsConfiguration.device)
    val transform = window.graphicsConfiguration.defaultTransform
    val location = window.locationOnScreen
    val client = window.insets
    fun move(point: Offset) {
        robot.mouseMove(location.x + client.left + (point.x / transform.scaleX).roundToInt(),
            location.y + client.top + (point.y / transform.scaleY).roundToInt())
    }
    suspend fun moveBetween(from: Offset, to: Offset) = withContext(Dispatchers.IO) {
        repeat(16) { step ->
            move(from + (to - from) * ((step + 1) / 16f))
            Thread.sleep(16)
        }
    }
    suspend fun sample(name: String): Unit = withContext(Dispatchers.IO) {
        val bounds = Rectangle(location.x, location.y, window.width, window.height)
        val image = robot.createScreenCapture(bounds)
        check(ImageIO.write(image, "png", store.directory.resolve(name).toFile()))
    }
    suspend fun until(message: String, test: () -> Boolean) {
        try {
            withTimeout(4500) { while (!test()) delay(30) }
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
            error(message)
        }
    }
    fun center(bounds: Rect) = bounds.takeUnless { it.isEmpty }?.center ?: error("Missing visible drop target")
    suspend fun drag(from: Offset, first: Offset, id: String, finish: suspend () -> Unit = {}) {
        withContext(Dispatchers.IO) {
            move(from)
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
        }
        try {
            moveBetween(from, first)
            until("The native mouse gesture did not pick up a card") { geometry.draggedId == id }
            finish()
        } finally {
            robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
        }
        until("The native mouse gesture did not release its card") { geometry.draggedId == null }
    }

    check(queueOrder() == listOf(register, other))
    val handle = center(geometry.handles.getValue(queue to register))
    val after = geometry.cards.getValue(queue to other).visible.let { Offset(it.center.x, it.bottom - 3) }
    drag(handle, after, register)
    until("The mouse did not reorder the queue") { queueOrder() == listOf(other, register) }
    delay(230)
    val title = center(geometry.titles.getValue(queue to register))
    val workDrop = center(geometry.lists.getValue(work).visible)
    drag(title, workDrop, register) { sample("mouse-hold.png") }
    until("The mouse did not move the card to another column") { board().visibleColumnId(register) == work }
    delay(230)

    val rightEdge = Offset(geometry.viewport.right - 5, geometry.viewport.center.y)
    val workTitle = center(geometry.titles.getValue(work to register))
    drag(workTitle, rightEdge, register) {
        until("Dragging at the right edge did not scroll the board") {
            geometry.lanes[final]?.let { it.width >= 160 } == true
        }
        moveBetween(rightEdge, center(geometry.lists.getValue(final).visible))
    }
    until("The mouse did not move the card to the newly revealed column") { board().visibleColumnId(register) == final }
    delay(230)

    val finalTitle = center(geometry.titles.getValue(final to register))
    val outside = Offset(finalTitle.x, geometry.viewport.top - 16)
    drag(finalTitle, finalTitle + Offset(0f, 35f), register) {
        moveBetween(finalTitle + Offset(0f, 35f), outside)
    }
    check(board().visibleColumnId(register) == final) { "A drop outside the board changed the task" }
    withContext(Dispatchers.IO) {
        move(finalTitle)
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
        Thread.sleep(60)
        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
    }
    fun editorShowing() = Window.getWindows().any { it !== window && it.isShowing && it.width > 300 && it.height > 200 }
    until("The native click did not open the task editor", ::editorShowing)
    delay(230)
    sample("editor.png")
    withContext(Dispatchers.IO) {
        robot.keyPress(KeyEvent.VK_ESCAPE)
        robot.keyRelease(KeyEvent.VK_ESCAPE)
    }
    until("The task editor did not close", { !editorShowing() })
    Files.writeString(store.directory.resolve("mouse-proof.txt"),
        "Queue reorder, cross-column move, horizontal auto-scroll, outside drop cancellation, and opening the editor passed.\n")
}
