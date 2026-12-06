package com.notessync.app.ui.board

import android.app.Application
import android.os.Bundle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.SavedStateHandle
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.dao.NotebookObjectSummary
import com.notessync.app.data.board.BoardStageFactPayload
import com.notessync.app.data.board.NotebookObjectStore
import com.notessync.app.data.board.ObjectBoardStore
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.notes.board.BoardPayload
import com.notessync.app.notes.board.BoardPayloads
import com.notessync.app.notes.board.BoardColumn
import com.notessync.app.notes.board.BoardColumnRole
import com.notessync.app.notes.board.BoardRevision
import com.notessync.app.notes.board.BoardStageFact
import com.notessync.app.notes.board.BoardTemplate
import com.notessync.app.notes.board.BoardTemplateColumn
import com.notessync.app.notes.board.ObjectBoard
import com.notessync.app.notes.board.documentStageNames
import com.notessync.app.settings.BackupFrequency
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.ui.notes.NoteFilter
import com.notessync.app.ui.notes.NotesViewModel
import com.notessync.app.ui.screens.NotesListScreen
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "ru-w320dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NotebookObjectsUiTest {
    // Let the test clock run Compose on the UI thread when Room emits from a worker.
    @OptIn(ExperimentalTestApi::class)
    @get:Rule val compose = createComposeRule(effectContext = StandardTestDispatcher())
    private val context get() = RuntimeEnvironment.getApplication()
    private val models = ViewModelStore()

    @Before fun setUp() {
        AppDatabase.closeInstance()
        context.deleteDatabase("notessync.db")
        SettingsRepository.get(context).apply {
            setUiLanguage(UiLanguage.RUSSIAN)
            setBackupFrequency(BackupFrequency.MANUAL)
        }
    }

    @After fun tearDown() {
        models.clear()
        AppDatabase.closeInstance()
    }

    @Test fun `enable objects and assign an existing task from the notebook list`() {
        val db = AppDatabase.get(context)
        val id = runBlocking {
            db.notebookDao().upsert(NotebookEntity(name = "Работа"))
                .also { db.noteDao().upsert(NoteEntity(notebookId = it, title = "Старый акт", isTask = true)) }
        }
        val model = NotesViewModel(context).also {
            models.put("home", it)
            it.selectFilter(NoteFilter.Notebook(id, "Работа"))
        }
        compose.setContent {
            MaterialTheme { NotesListScreen({}, {}, {}, {}, {}, { _, _ -> }, viewModel = model) }
        }

        await("Старый акт")
        compose.onNodeWithContentDescription("Действия со списком").performClick()
        compose.onNode(hasText("Режим «Объекты»") and hasAnyAncestor(isPopup())).performClick()
        await("Все задачи блокнота")
        compose.onNodeWithText("Объект").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Школа")
        compose.onNodeWithText("Добавить").performClick()
        await("Список")
        compose.onNodeWithText("Объекты").performClick()
        compose.onNodeWithText("Все задачи блокнота").performClick()
        await("Старый акт")
        compose.onNodeWithContentDescription("Переместить в объект").performClick()
        compose.onNodeWithText("Школа").performClick()
        await("Старый акт")
        compose.onNodeWithText("Объекты").performClick()
        compose.onNodeWithText("Школа").performClick()
        compose.onNodeWithText("Список").performClick()
        await("Старый акт")
        compose.onNodeWithText("Старый акт").assertIsDisplayed()
    }

    @Test fun `drawer reaches object index from an ordinary board and keeps all tasks visible`() {
        val db = AppDatabase.get(context)
        val legacy = runBlocking {
            val old = NotebookEntity(name = "Обычный блокнот")
            val left = old.copy(id = db.notebookDao().upsert(old))
            db.noteDao().upsert(NoteEntity(notebookId = left.id, title = "Карточка обычной доски", isTask = true))
            val selected = NotebookEntity(name = "Работа")
            val right = selected.copy(id = db.notebookDao().upsert(selected))
            val store = NotebookObjectStore(context, db)
            check(store.setMode(right, true) { true })
            repeat(30) { index -> check(store.create(right, "Объект ${index + 1}") { true } != null) }
            left
        }
        val home = NotesViewModel(context).also { models.put("home", it) }
        val state = SavedStateHandle(mapOf("board_workspace" to Bundle().apply {
            putBoolean("open", true)
            putString("notebook", legacy.syncId)
        }))
        compose.setContent {
            MaterialTheme {
                NotesListScreen({}, {}, {}, {}, {}, { _, _ -> }, viewModel = home, boardSavedState = state)
            }
        }

        await("Карточка обычной доски")
        compose.onNodeWithContentDescription("Меню").performClick()
        await("Работа")
        compose.onNodeWithText("Работа").performClick()
        await("Все задачи блокнота")
        compose.onNodeWithText("Все задачи блокнота").assertIsDisplayed()
        compose.onNodeWithText("Объект 1").assertIsDisplayed()
        compose.onNodeWithText("Карточка обычной доски").assertDoesNotExist()
    }

    @Test fun `documents template opens from board overflow and persists all five stages`() {
        val db = AppDatabase.get(context)
        val (book, objectId) = runBlocking {
            val newBook = NotebookEntity(name = "Работа")
            val book = newBook.copy(id = db.notebookDao().upsert(newBook))
            val store = NotebookObjectStore(context, db)
            check(store.setMode(book, true) { true })
            book to requireNotNull(store.create(book, "Школа") { true }).id
        }
        val model = NotesViewModel(context).also {
            models.put("home", it)
            it.selectFilter(NoteFilter.Notebook(book.id, book.name))
        }
        compose.setContent {
            MaterialTheme { NotesListScreen({}, {}, {}, {}, {}, { _, _ -> }, viewModel = model) }
        }
        await("Школа")
        compose.onNodeWithText("Школа").performClick()
        await("Без колонки")
        compose.onNodeWithContentDescription("Действия с доской").performClick()
        compose.onNode(hasText("Шаблоны") and hasAnyAncestor(isPopup())).performClick()
        compose.onNodeWithText("Применить к доске").performClick()
        compose.waitUntil(10_000) {
            runBlocking { db.notebookObjectDao().get(book.id, objectId)?.boardPayload != null }
        }
        await("В очереди")
        val stored = runBlocking { requireNotNull(db.notebookObjectDao().get(book.id, objectId)?.boardPayload) }
        val board = (BoardPayloads.decode(stored) as BoardPayload.Editable).board
        assertEquals(documentStageNames, board.visibleColumns().map { it.name })
    }

    @Test fun `tapping a custom template name selects it`() {
        val template = BoardTemplate(
            UUID.randomUUID().toString(), "Мой порядок",
            listOf(BoardTemplateColumn(UUID.randomUUID().toString(), "Подготовить комплект")),
            BoardRevision(1, UUID.randomUUID().toString())
        )
        var applied: BoardTemplate? = null
        compose.setContent {
            MaterialTheme {
                BoardTemplatesDialog(ObjectBoard(), listOf(template), dismiss = {}, save = { _, _, _ -> true },
                    apply = { selected, _, _ -> applied = selected; true })
            }
        }
        compose.onNodeWithText("Мой порядок").performClick().assertIsSelected()
        compose.onNodeWithText("Применить к доске").performClick()
        compose.runOnIdle { assertEquals(template, applied) }
    }

    @Test fun `custom template can save a handover stage with its own name`() {
        val template = BoardTemplate(
            UUID.randomUUID().toString(), "Мой порядок",
            listOf(BoardTemplateColumn(UUID.randomUUID().toString(), "Сдать заказчику")),
            BoardRevision(1, UUID.randomUUID().toString())
        )
        var saved: List<BoardTemplateColumn>? = null
        compose.setContent {
            MaterialTheme {
                BoardTemplatesDialog(ObjectBoard(), listOf(template), dismiss = {},
                    save = { _, _, columns -> saved = columns; true }, apply = { _, _, _ -> true })
            }
        }
        compose.onNodeWithContentDescription("Редактировать шаблон").performClick()
        compose.onNodeWithText("Обычная колонка").performClick()
        compose.onNode(hasText("Очередь") and hasAnyAncestor(isPopup())).assertIsDisplayed()
        compose.onNode(hasText("Подписание") and hasAnyAncestor(isPopup())).assertIsDisplayed()
        compose.onNode(hasText("Сдача") and hasAnyAncestor(isPopup())).performClick()
        compose.onNodeWithText("Сохранить шаблон").performClick()
        compose.runOnIdle {
            assertEquals(template.columns.single().copy(role = BoardColumnRole.HANDOVER), saved?.single())
        }
    }

    @Test fun `analytics input from board overflow saves details without moving the card`() {
        val db = AppDatabase.get(context)
        val columnId = UUID.randomUUID().toString()
        val (book, objectId, note) = runBlocking {
            val newBook = NotebookEntity(name = "Работа")
            val book = newBook.copy(id = db.notebookDao().upsert(newBook))
            val task = NoteEntity(notebookId = book.id, title = "Комплект документов", isTask = true)
            val noteId = db.noteDao().upsert(task)
            val store = NotebookObjectStore(context, db)
            check(store.setMode(book, true) { true })
            val objectId = requireNotNull(store.create(book, "Школа") { true }).id
            check(store.move(book, noteId, task.syncId, objectId) { true })
            check(ObjectBoardStore(context, db).edit(book, { true }, objectId = objectId) { board, revision ->
                board.putColumn(BoardColumn(columnId, "Сдано", 0, revision, role = BoardColumnRole.HANDOVER))
                    .placeAtEnd(task.syncId, columnId, revision)
            })
            Triple(book, objectId, task.copy(id = noteId))
        }
        val model = NotesViewModel(context).also {
            models.put("home", it)
            it.selectFilter(NoteFilter.Notebook(book.id, book.name))
        }
        compose.setContent {
            MaterialTheme { NotesListScreen({}, {}, {}, {}, {}, { _, _ -> }, viewModel = model) }
        }
        await("Школа")
        compose.onNodeWithText("Школа").performClick()
        await("Без колонки")
        compose.onNodeWithContentDescription("Действия с доской").performClick()
        compose.onNode(hasText("Аналитика") and hasAnyAncestor(isPopup())).performClick()
        await("Сейчас на этапах")
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Внести данные").fetchSemanticsNodes().any {
                !it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)
            }
        }
        compose.onNodeWithText("Внести данные").assertIsEnabled().performClick()
        compose.onNodeWithTag("board-fact-recipient").performTextInput("Технадзор")
        compose.onNodeWithTag("board-fact-comment").performTextInput("Рег. № 17")
        compose.onNodeWithText("Сохранить").performClick()
        await("Сохранённые данные")
        val stored = runBlocking { requireNotNull(db.notebookObjectDao().get(book.id, objectId)?.boardPayload) }
        val board = (BoardPayloads.decode(stored) as BoardPayload.Editable).board
        val fact = runBlocking {
            val row = requireNotNull(db.boardStageFactDao().get(book.id, objectId, note.syncId, columnId))
            BoardStageFactPayload.decode(row.payload)
        }
        org.junit.Assert.assertTrue(board.facts.isEmpty())
        compose.onNodeWithText("Технадзор").assertIsDisplayed()
        compose.onNodeWithText("Рег. № 17").performClick()
        compose.onNodeWithTag("board-fact-recipient").assertIsDisplayed()
        runBlocking { db.noteDao().update(note.copy(isProtected = true)) }
        await("Сейчас на этапах")
        compose.onNodeWithText("Технадзор").assertDoesNotExist()
        compose.onNodeWithTag("board-fact-recipient").assertDoesNotExist()
        assertEquals("Технадзор", fact.recipient)
        assertEquals("Рег. № 17", fact.comment)
        assertEquals(columnId, board.visibleColumnId(fact.noteId))
    }

    @Test fun `analytics keeps a draft until newer peer details are reviewed`() {
        val task = NoteCardEntry(id = 1, syncId = UUID.randomUUID().toString(), title = "Акт", isTask = true)
        val stage = UUID.randomUUID().toString()
        val replica = UUID.randomUUID().toString()
        val revision = BoardRevision(1, replica)
        val board = ObjectBoard().putColumn(BoardColumn(stage, "Сдано", 0, revision))
            .placeAtEnd(task.syncId, stage, revision)
        val before = BoardStageFact(task.syncId, stage, null, "Руководитель", "", revision)
        val after = before.copy(recipient = "Технадзор", revision = BoardRevision(2, replica))
        var facts by mutableStateOf(mapOf(before.key to before))
        var savedAgainst: BoardStageFact? = null
        compose.setContent {
            MaterialTheme {
                BoardAnalyticsDialog(board, listOf(task), facts, dismiss = {}) { _, _, expected, _, _, _ ->
                    savedAgainst = expected
                    true
                }
            }
        }
        compose.onNodeWithText("Внести данные").performClick()
        compose.onNodeWithTag("board-fact-recipient").performTextReplacement("Моя правка")
        compose.runOnIdle { facts = mapOf(after.key to after) }
        compose.onNodeWithTag("board-fact-recipient").assertTextContains("Моя правка")
        compose.onNodeWithText("Сохранить").assertIsNotEnabled()
        compose.onNodeWithText("Загрузить новые данные").performClick()
        compose.onNodeWithTag("board-fact-recipient").assertTextContains("Технадзор")
        compose.onNodeWithText("Сохранить").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(after, savedAgainst) }
    }

    @Test fun `move dialog keeps unassign visible and finds an object in a long list`() {
        val targets = List(50) { index -> NotebookObjectSummary("id-$index", "Склад $index") }
        var chosen: String? = null
        compose.setContent {
            MaterialTheme { NotebookObjectDestinationDialog(targets, dismiss = {}, select = { chosen = it }) }
        }
        compose.onNodeWithText("Без объекта").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("склад 49")
        compose.onNodeWithText("Склад 49").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("id-49", chosen) }
    }

    private fun await(label: String) = compose.waitUntil(10_000) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(350))
        compose.waitForIdle()
        compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
    }
}
