package com.notessync.desktop

import androidx.compose.runtime.withFrameNanos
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
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.roundToInt

internal suspend fun exerciseBoardMouse(window: Window, store: DesktopStore, book: String, item: String,
    geometry: BoardGeometry, reopen: Boolean) {
    fun board() = (store.current.decodedBoard(book, item) as BoardPayload.Editable).board
    val lanes = board().visibleColumns().map { it.id }
    val queue = lanes.first()
    val work = lanes[1]
    val final = lanes.last()
    val register = store.current.notes.values.single { it.content == "Проверить комплект документов" }.syncId
    val other = store.current.notes.values.single { it.title == "Аксонометрия" }.syncId
    val editedTitle = "4277"
    val zone = ZoneId.systemDefault()
    fun storedDeadline() = store.current.notes.getValue(register).taskDeadline?.at?.let { Instant.ofEpochMilli(it).atZone(zone) }
    fun queueOrder() = board().orderedNoteIds(listOf(register, other).filter {
        board().visibleColumnId(it) == queue
    }, queue)
    if (reopen) {
        check(board().visibleColumnId(register) == final && queueOrder() == listOf(other)) {
            "The mouse drop did not survive reopening NoteLS"
        }
        check(store.current.notes.getValue(register).title == editedTitle) { "The edit did not survive reopening NoteLS" }
        check(storedDeadline()?.toLocalTime() == LocalTime.of(23, 59)) { "The due date did not survive reopening NoteLS" }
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
    suspend fun dragColumn(source: String, target: String, order: List<String>, left: Float) {
        val before = board()
        val grip = center(geometry.columnGrips.getValue(source))
        val destination = Offset(center(geometry.lanes.getValue(target)).x, grip.y)
        withContext(Dispatchers.IO) {
            move(grip)
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
        }
        try {
            moveBetween(grip, destination)
            until("The native mouse gesture did not pick up the column grip") { geometry.draggedColumnId == source }
            check(geometry.draggedId == null && board() == before) { "Dragging the column changed the board before release" }
        } finally {
            robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
        }
        until("The released column did not move to the target position") { board().visibleColumns().map { it.id } == order }
        check(board().placements == before.placements) { "Reordering a column changed card placements" }
        until("The board viewport did not keep both columns in view after reordering") {
            val first = geometry.lanes[order.first()] ?: return@until false
            val second = geometry.lanes[order[1]] ?: return@until false
            !first.isEmpty && !second.isEmpty && abs(first.left - left) < 2 && first.right <= second.left
        }
    }

    val left = geometry.lanes.getValue(queue).left
    dragColumn(queue, work, listOf(work, queue) + lanes.drop(2), left)
    dragColumn(queue, work, lanes, left)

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
    delay(180)
    val clickTitle = center(geometry.titles.getValue(final to register))
    withContext(Dispatchers.IO) {
        move(clickTitle)
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
        Thread.sleep(60)
        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
    }
    until("The native click did not open the task editor") { geometry.editorId == register }
    fun compactEditor(): Boolean {
        val panel = geometry.editorPanel
        return !panel.isEmpty && panel.width < geometry.viewport.width &&
            panel.width <= 622 * transform.scaleX && panel.height <= 502 * transform.scaleY
    }
    until("The task editor did not open compactly over the board") {
        compactEditor() && !geometry.editorResize.isEmpty && geometry.lanes.values.any { !it.isEmpty }
    }
    delay(230)
    val editorField = center(geometry.editorField)
    withContext(Dispatchers.IO) {
        move(editorField)
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
        Thread.sleep(60)
        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
        Thread.sleep(60)
        robot.keyPress(KeyEvent.VK_CONTROL)
        robot.keyPress(KeyEvent.VK_A)
        robot.keyRelease(KeyEvent.VK_A)
        robot.keyRelease(KeyEvent.VK_CONTROL)
        Thread.sleep(60)
        for (letter in editedTitle) {
            val key = KeyEvent.getExtendedKeyCodeForChar(letter.code)
            robot.keyPress(key)
            Thread.sleep(40)
            robot.keyRelease(key)
            Thread.sleep(35)
        }
    }
    until("The editor did not receive the title from the native keyboard") { geometry.editorTitle == editedTitle }
    until("The editor did not show the quick date action") { !geometry.editorToday.isEmpty }
    val today = LocalDate.now(zone)
    suspend fun click(bounds: Rect) = withContext(Dispatchers.IO) {
        move(center(bounds))
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
        Thread.sleep(60)
        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
        robot.waitForIdle()
    }
    click(geometry.editorResize)
    until("The task editor did not expand with its draft") {
        geometry.editorPanel.width >= geometry.viewport.width && !geometry.editorResize.isEmpty && geometry.editorTitle == editedTitle
    }
    click(geometry.editorResize)
    until("The task editor did not return to compact size with its draft") {
        compactEditor() && !geometry.editorToday.isEmpty && geometry.editorTitle == editedTitle
    }
    click(geometry.editorToday)
    until("The deadline controls did not appear after selecting Today") {
        !geometry.editorDeadlineTime.isEmpty && !geometry.editorClearDeadline.isEmpty
    }
    click(geometry.editorDeadlineTime)
    try {
        until("The native mouse did not focus the deadline time field") { geometry.editorDeadlineTimeFocused }
        withContext(Dispatchers.IO) {
            fun press(key: Int) {
                robot.keyPress(key)
                Thread.sleep(40)
                robot.keyRelease(key)
                Thread.sleep(35)
            }
            press(KeyEvent.VK_HOME)
            repeat(DEFAULT_DEADLINE_TIME.length) { press(KeyEvent.VK_DELETE) }
        }
        until("The native keyboard did not clear the deadline time") { geometry.editorDeadlineTimeValue == "" }
    } catch (failure: IllegalStateException) {
        sample("deadline-input-failure.png")
        error("${failure.message}. Focus=${geometry.editorDeadlineTimeFocused}, time=${geometry.editorDeadlineTimeValue}")
    }
    click(geometry.editorClearDeadline)
    until("Clearing the deadline kept its time field visible") { geometry.editorDeadlineTimeValue == null }
    click(geometry.editorToday)
    until("The Today action did not restore the default time") { geometry.editorDeadlineTimeValue == DEFAULT_DEADLINE_TIME }
    delay(180)
    sample("editor.png")
    withContext(Dispatchers.IO) {
        robot.keyPress(KeyEvent.VK_ESCAPE)
        robot.keyRelease(KeyEvent.VK_ESCAPE)
    }
    until("The task editor did not close") { geometry.editorId == null }
    check(store.current.notes.getValue(register).title == editedTitle) { "The editor did not save its title when going back" }
    val savedDeadline = requireNotNull(storedDeadline()) { "The Today action did not save a due date" }
    check(savedDeadline.toLocalDate() in setOf(today, LocalDate.now(zone)) && savedDeadline.toLocalTime() == LocalTime.of(23, 59))
    until("The board did not lay out after closing the editor") {
        geometry.lanes.values.any { !it.isEmpty } && geometry.cards.values.any { !it.visible.isEmpty }
    }
    repeat(2) { withFrameNanos { } }
    Files.writeString(store.directory.resolve("mouse-proof.txt"),
        "Column grip reorder, queue reorder, cross-column move, horizontal auto-scroll, outside drop cancellation, compact editor resize with draft, editor save-on-back, and Today after clearing a blank deadline passed.\n")
}
