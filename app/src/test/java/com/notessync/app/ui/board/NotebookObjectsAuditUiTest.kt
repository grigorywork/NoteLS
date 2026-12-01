package com.notessync.app.ui.board

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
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
import androidx.lifecycle.ViewModelStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.board.NotebookObjectStore
import com.notessync.app.data.board.ObjectBoardStore
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.notes.board.BoardPayload
import com.notessync.app.notes.board.BoardPayloads
import com.notessync.app.notes.board.BoardColumn
import com.notessync.app.notes.board.BoardColumnRole
import com.notessync.app.notes.board.BoardStageFact
import com.notessync.app.notes.board.putFact
import com.notessync.app.notes.actions.NoteActions
import com.notessync.app.settings.BackupFrequency
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.ui.notes.NoteFilter
import com.notessync.app.ui.notes.NotesViewModel
import com.notessync.app.ui.screens.NotesListScreen
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
class NotebookObjectsAuditUiTest {
    @get:Rule val compose = createComposeRule()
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

    @Test fun `draft analytics leaks an established fact title after its task becomes protected`() {
        val db = AppDatabase.get(context)
        val stageId = UUID.randomUUID().toString()
        val noteTitle = "Audit fixture task"
        val privateRecipient = "Audit fixture private recipient"
        val (book, note) = runBlocking {
            val candidate = NotebookEntity(name = "Работа")
            val owner = candidate.copy(id = db.notebookDao().upsert(candidate))
            val created = NoteEntity(notebookId = owner.id, title = noteTitle, isTask = true)
            val note = created.copy(id = db.noteDao().upsert(created))
            val objects = NotebookObjectStore(context, db)
            check(objects.setMode(owner, true) { true })
            val objectId = requireNotNull(objects.create(owner, "Школа") { true }).id
            check(objects.move(owner, note.id, note.syncId, objectId) { true })
            check(ObjectBoardStore(context, db).edit(owner, { true }, objectId = objectId) { current, edit ->
                current.putColumn(BoardColumn(stageId, "Сдано", 0, edit, role = BoardColumnRole.HANDOVER))
                    .placeAtEnd(note.syncId, stageId, edit)
                    .putFact(BoardStageFact(note.syncId, stageId, null, privateRecipient, "", edit))
            })
            owner to note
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
        await(noteTitle)
        compose.onNodeWithContentDescription("Действия с доской").performClick()
        compose.onNode(hasText("Аналитика") and hasAnyAncestor(isPopup())).performClick()
        await("Сейчас на этапах")
        compose.onNodeWithText("Внести данные").performClick()
        await(privateRecipient)
        runBlocking { db.noteDao().update(note.copy(isProtected = true)) }
        compose.waitUntil(10_000) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(350))
            compose.waitForIdle()
            compose.onAllNodesWithText(noteTitle).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText(privateRecipient).assertExists()
    }

    @Test fun `draft note purge leaves manual analytics text in the board record`() = runBlocking {
        val db = AppDatabase.get(context)
        val newBook = NotebookEntity(name = "Purge audit workbook")
        val owner = newBook.copy(id = db.notebookDao().upsert(newBook))
        val created = NoteEntity(notebookId = owner.id, title = "Audit old record", isTask = true)
        val note = created.copy(id = db.noteDao().upsert(created))
        val objects = NotebookObjectStore(context, db)
        check(objects.setMode(owner, true) { true })
        val objectId = requireNotNull(objects.create(owner, "Audit project") { true })
        check(objects.move(owner, note.id, note.syncId, objectId.id) { true })
        val stageId = UUID.randomUUID().toString()
        val beforePurge = "Audit fixture stored recipient"
        check(ObjectBoardStore(context, db).edit(owner, { true }, objectId = objectId.id) { board, edit ->
            board.putColumn(BoardColumn(stageId, "Сдано", 0, edit, role = BoardColumnRole.HANDOVER))
                .placeAtEnd(note.syncId, stageId, edit)
                .putFact(BoardStageFact(note.syncId, stageId, 20791, beforePurge, "", edit))
        })
        val actions = NoteActions(context, db)
        assertEquals(1, actions.apply(setOf(note.id), NoteActions.Action.TRASH))
        assertEquals(1, actions.apply(setOf(note.id), NoteActions.Action.PURGE))
        assertTrue(db.noteDao().getById(note.id)?.isPurged == true)
        val persisted = requireNotNull(db.notebookObjectDao().get(owner.id, objectId.id)?.boardPayload)
        assertTrue(persisted.contains(beforePurge))
    }

    @Test fun `draft legacy records without sync ids cannot enter objects mode or be assigned`() = runBlocking {
        val db = AppDatabase.get(context)
        val oldBook = NotebookEntity(syncId = "", name = "Pre-sync workbook")
        val owner = oldBook.copy(id = db.notebookDao().upsert(oldBook))
        val objects = NotebookObjectStore(context, db)
        org.junit.Assert.assertFalse(objects.setMode(owner, true) { true })

        val newBook = NotebookEntity(name = "Identified workbook")
        val current = newBook.copy(id = db.notebookDao().upsert(newBook))
        val old = NoteEntity(syncId = "", notebookId = current.id, title = "Pre-sync note", isTask = true)
        val note = old.copy(id = db.noteDao().upsert(old))
        assertTrue(objects.setMode(current, true) { true })
        val target = requireNotNull(objects.create(current, "Old data audit") { true })
        org.junit.Assert.assertFalse(objects.move(current, note.id, note.syncId, target.id) { true })
        assertEquals(note, db.noteDao().getById(note.id))
    }

    private fun await(label: String) = compose.waitUntil(10_000) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(350))
        compose.waitForIdle()
        compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
    }
}
