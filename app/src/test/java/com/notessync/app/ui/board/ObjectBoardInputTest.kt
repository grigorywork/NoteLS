package com.notessync.app.ui.board

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.notes.board.BoardColumn
import com.notessync.app.notes.board.BoardColumnRole
import com.notessync.app.notes.board.BoardRevision
import com.notessync.app.notes.board.ObjectBoard
import com.notessync.app.ui.theme.NoteSyncTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "ru-w800dp-h740dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ObjectBoardInputTest {
    @get:Rule val compose = createComposeRule()

    private val replica = "10000000-0000-0000-0000-000000000001"
    private val destination = "10000000-0000-0000-0000-000000000002"
    private val card = NoteCardEntry(
        id = 1, syncId = "10000000-0000-0000-0000-000000000003", title = "Подготовить акт",
        isTask = true
    )
    private var board by mutableStateOf(ObjectBoard().putColumn(
        BoardColumn(destination, "На подписи", 0, BoardRevision(1, replica))
    ))
    private var moves = 0
    private var opens = 0

    private fun display(): Pair<Offset, Offset> {
        compose.setContent {
            NoteSyncTheme(darkTheme = false, dynamicColor = false) {
                Box(Modifier.requiredSize(720.dp, 500.dp).testTag("board-test-surface")) {
                    ObjectBoardView(board, listOf(card),
                        edit = { _, command -> board = command(board, board.nextRevision(replica)); moves++ },
                        onCreate = { _, _ -> }, onOpen = { opens++ }, onComplete = {}, onTimer = {},
                        onCountdown = { _, _ -> })
                }
            }
        }
        val viewport = compose.onNodeWithTag("board-test-surface").fetchSemanticsNode().boundsInRoot
        val start = compose.onNodeWithText("Подготовить акт").fetchSemanticsNode().boundsInRoot.center
        val endX = compose.onNodeWithText("На подписи").fetchSemanticsNode().boundsInRoot.center.x
        return (start - viewport.topLeft) to (Offset(endX, start.y) - viewport.topLeft)
    }

    @Test
    fun fingerMovesOnceOnRelease() {
        val (start, end) = display()
        val surface = compose.onNodeWithTag("board-test-surface")
        surface.performTouchInput { down(start); advanceEventTime(650) }
        compose.mainClock.advanceTimeBy(650)
        surface.performTouchInput { moveTo(end) }
        compose.runOnIdle {
            assertEquals(0, moves)
            assertNull(board.visibleColumnId(card.syncId))
        }
        surface.performTouchInput { up() }
        assertMoved()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun mouseMovesWithoutWaitingForLongPress() {
        val (start, end) = display()
        compose.onNodeWithTag("board-test-surface").performMouseInput {
            moveTo(start)
            press()
            moveTo(start + Offset(45f, 0f))
            moveTo(end)
            release()
        }
        assertMoved()
    }

    private fun assertMoved() {
        compose.runOnIdle {
            assertEquals(0, opens)
            assertEquals(1, moves)
            assertEquals(destination, board.visibleColumnId(card.syncId))
        }
    }

    @Test fun unplacedCardsKeepTheSelectedListSort() {
        val second = card.copy(id = 2, syncId = "10000000-0000-0000-0000-000000000004", title = "First result")
        val first = card.copy(isTask = false, title = "Second result")
        compose.setContent {
            NoteSyncTheme(darkTheme = false, dynamicColor = false) {
                ObjectBoardView(board, listOf(second, first), edit = { _, _ -> }, onCreate = { _, _ -> },
                    onOpen = {}, onComplete = {}, onTimer = {}, onCountdown = { _, _ -> })
            }
        }
        assertTrue(compose.onNodeWithText(second.title).fetchSemanticsNode().boundsInRoot.top <
            compose.onNodeWithText(first.title).fetchSemanticsNode().boundsInRoot.top)
    }

    @Test fun replacingTheRowDoesNotRetargetAnOpenMoveDialog() {
        var entries by mutableStateOf(listOf(card))
        compose.setContent {
            NoteSyncTheme(darkTheme = false, dynamicColor = false) {
                ObjectBoardView(board, entries, edit = { _, _ -> }, onCreate = { _, _ -> },
                    onOpen = {}, onComplete = {}, onTimer = {}, onCountdown = { _, _ -> })
            }
        }
        compose.onNodeWithContentDescription("Действия с карточкой").performClick()
        compose.onNodeWithText("Перенести в…").performClick()
        compose.onNodeWithText("Перенести в…").assertExists()
        compose.runOnIdle {
            entries = listOf(card.copy(title = "Replacement", syncId = "10000000-0000-0000-0000-000000000004"))
        }
        compose.onNodeWithText("Перенести в…").assertDoesNotExist()
        compose.onNodeWithText("Replacement").assertExists()
    }

    @Test fun queueActionsAndHandleReorderExistingCards() {
        val other = card.copy(id = 2, syncId = "10000000-0000-0000-0000-000000000004", title = "Реестр")
        val members = listOf(card.syncId, other.syncId)
        val column = board.columns.getValue(destination)
        board = board.putColumn(column.copy(role = BoardColumnRole.QUEUE, revision = board.nextRevision(replica)))
        for (id in members) board = board.placeAtEnd(id, destination, board.nextRevision(replica))
        compose.setContent {
            NoteSyncTheme(darkTheme = false, dynamicColor = false) {
                Box(Modifier.requiredSize(720.dp, 500.dp).testTag("queue-test")) {
                    ObjectBoardView(board, listOf(card, other),
                        edit = { _, command -> board = command(board, board.nextRevision(replica)) },
                        onCreate = { _, _ -> }, onOpen = {}, onComplete = {}, onTimer = {}, onCountdown = { _, _ -> })
                }
            }
        }
        compose.onNode(hasContentDescription("Действия с карточкой") and
            hasAnyAncestor(hasTestTag("board-card-${other.syncId}"))).performClick()
        compose.onNodeWithText("В начало очереди").performClick()
        compose.runOnIdle {
            assertEquals(listOf(other.syncId, card.syncId), board.orderedNoteIds(members, destination))
        }
        val surface = compose.onNodeWithTag("queue-test")
        val origin = surface.fetchSemanticsNode().boundsInRoot.topLeft
        val handle = compose.onNode(hasContentDescription("Место в очереди") and
            hasAnyAncestor(hasTestTag("board-card-${card.syncId}")), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.center
        val first = compose.onNodeWithTag("board-card-${other.syncId}").fetchSemanticsNode().boundsInRoot
        surface.performTouchInput {
            down(handle - origin)
            moveTo(Offset(handle.x, first.top + 6f) - origin)
            up()
        }
        compose.runOnIdle { assertEquals(members, board.orderedNoteIds(members, destination)) }
    }

    @Test fun movingTheFirstQueueCardKeepsEarlierPositionsInView() {
        val entries = (1L..25L).map { number ->
            card.copy(id = number, syncId = UUID(1, number).toString(), title = "Queue item $number")
        }
        val column = board.columns.getValue(destination)
        board = board.putColumn(column.copy(role = BoardColumnRole.QUEUE, revision = board.nextRevision(replica)))
        for (entry in entries) board = board.placeAtEnd(entry.syncId, destination, board.nextRevision(replica))
        compose.setContent {
            NoteSyncTheme(darkTheme = false, dynamicColor = false) {
                Box(Modifier.requiredSize(720.dp, 500.dp).testTag("long-queue")) {
                    ObjectBoardView(board, entries,
                        edit = { _, command -> board = command(board, board.nextRevision(replica)) },
                        onCreate = { _, _ -> }, onOpen = {}, onComplete = {}, onTimer = {}, onCountdown = { _, _ -> })
                }
            }
        }
        val surface = compose.onNodeWithTag("long-queue")
        val origin = surface.fetchSemanticsNode().boundsInRoot.topLeft
        val handle = compose.onNode(hasContentDescription("Место в очереди") and
            hasAnyAncestor(hasTestTag("board-card-${entries[0].syncId}")), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.center
        val third = compose.onNodeWithTag("board-card-${entries[2].syncId}").fetchSemanticsNode().boundsInRoot
        val target = Offset(handle.x, third.bottom - 6f) - origin
        surface.performTouchInput {
            down(handle - origin)
            moveTo(target)
            cancel()
        }
        compose.runOnIdle {
            val unchanged = entries.map { it.syncId }
            assertEquals(unchanged, board.orderedNoteIds(unchanged, destination))
        }
        surface.performTouchInput {
            down(handle - origin)
            moveTo(target)
            up()
        }
        compose.runOnIdle {
            val identities = entries.map { it.syncId }
            assertEquals(listOf(identities[1], identities[2], identities[0]) + identities.drop(3),
                board.orderedNoteIds(identities, destination))
        }
        compose.onNodeWithText(entries[1].title).assertIsDisplayed()
        compose.onNodeWithText(entries[2].title).assertIsDisplayed()
        compose.onNodeWithText(entries[0].title).assertIsDisplayed()
    }

}
