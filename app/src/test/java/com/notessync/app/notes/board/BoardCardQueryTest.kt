package com.notessync.app.notes.board

import android.app.Application
import androidx.room.Room
import com.notessync.app.data.board.NotebookObjectStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.entity.TagEntity
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.security.ProtectionState
import com.notessync.app.ui.notes.NoteSort
import com.notessync.app.ui.notes.buildBoardCardQuery
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class BoardCardQueryTest {
    private lateinit var db: AppDatabase
    private lateinit var reads: Channel<Unit>

    @Before
    fun openDatabase() {
        val app: Application = RuntimeEnvironment.getApplication()
        reads = Channel(Channel.UNLIMITED)
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .setQueryCallback({ sql, _ ->
                if (sql.contains("FROM notes JOIN notebooks")) reads.trySend(Unit)
            }, Executor { it.run() }).build()
    }

    @After
    fun closeDatabase() { db.close() }

    @Test
    fun searchesFullTaskBodyButReadsOnlyCardFieldsForTheExactNotebook() = runBlocking {
        val book = NotebookEntity(name = "Board", isProtected = true).let { it.copy(id = db.notebookDao().upsert(it)) }
        val task = NoteEntity(notebookId = book.id, title = "Task", isTask = true, isProtected = true,
            content = "a".repeat(2_500) + "%_literal", textFormat = "editor formatting")
        val taskId = db.noteDao().upsert(task)
        db.noteDao().upsert(NoteEntity(notebookId = book.id, title = "Different note", content = "aaa literal"))

        suspend fun cards(owner: NotebookEntity, access: ProtectionState) =
            db.noteDao().rawBoardCards(buildBoardCardQuery(owner, "%_LITERAL", NoteSort.BY_NAME, access)).first()

        val unlocked = ProtectionState(setOf(book.id), setOf(task.syncId))
        val result = cards(book, unlocked).single()
        assertEquals(taskId, result.id)
        assertEquals("", result.content)
        assertEquals("", result.textFormat)
        assertTrue(cards(book, unlocked.copy(notebookIds = emptySet())).isEmpty())
        assertTrue(cards(book, unlocked.copy(taskSyncIds = emptySet())).isEmpty())
        db.notebookDao().update(book.copy(syncId = "restored-notebook"))
        assertTrue(cards(book, unlocked).isEmpty())
    }

    @Test
    fun taskListsSkipNoteBodiesButTheObjectBoardStillShowsNoteCards() = runBlocking {
        val book = NotebookEntity(name = "Работа").let { it.copy(id = db.notebookDao().upsert(it)) }
        val store = NotebookObjectStore(RuntimeEnvironment.getApplication(), db)
        assertTrue(store.setMode(book, true) { true })
        val objectId = requireNotNull(store.create(book, "Школа") { true }).id
        val note = NoteEntity(notebookId = book.id, title = "Описание", content = "x".repeat(200_000))
        val task = NoteEntity(notebookId = book.id, title = "Задача", isTask = true)
        val unassigned = NoteEntity(notebookId = book.id, title = "Другая задача", isTask = true)
        for (entry in listOf(note, task)) {
            val id = db.noteDao().upsert(entry)
            assertTrue(store.move(book, id, entry.syncId, objectId) { true })
        }
        db.noteDao().upsert(unassigned)
        val session = ProtectionState()
        val board = db.noteDao().rawObjectCards(buildBoardCardQuery(book, "", NoteSort.BY_DATE, session, objectId)).first()
        assertEquals(setOf(note.syncId, task.syncId), board.map { it.syncId }.toSet())
        assertTrue(board.single { it.syncId == note.syncId }.content.isNotEmpty())
        val scoped = db.noteDao().rawObjectCards(
            buildBoardCardQuery(book, "", NoteSort.BY_DATE, session, objectId, tasksOnly = true)
        ).first()
        assertEquals(task.syncId, scoped.single().syncId)
        val all = db.noteDao().rawBoardCards(
            buildBoardCardQuery(book, "", NoteSort.BY_DATE, session, tasksOnly = true)
        ).first()
        assertEquals(setOf(task.syncId, unassigned.syncId), all.map { it.syncId }.toSet())
    }

    @Test
    fun boardDeadlineAndCountdownWriteTogetherAndRejectAStaleDeadline() = runBlocking {
        val notebookId = db.notebookDao().upsert(NotebookEntity(name = "Board"))
        val now = 1_800_000_000_000L
        val task = NoteEntity(notebookId = notebookId, title = "Task", content = "Original text", isTask = true,
            reminderAt = now + 15_000, updatedAt = now - 1, dirty = false)
        val dao = db.noteDao()
        val id = dao.upsert(task)
        val due = now + 60_000

        assertEquals(1, dao.setBoardCountdown(id, task.syncId, notebookId, due - now, due, now,
            expectedDeadline = null, newDeadline = due))
        val saved = task.copy(id = id, taskDueAt = due, taskCountdownMillis = due - now, taskCountdownEndAt = due,
            updatedAt = now, dirty = true)
        assertEquals(saved, dao.getById(id))

        assertEquals(0, dao.setBoardCountdown(id, task.syncId, notebookId, 90_000, now + 90_000, now,
            expectedDeadline = null, newDeadline = now + 90_000))
        assertEquals(saved, dao.getById(id))

        assertEquals(1, dao.setBoardCountdown(id, task.syncId, notebookId, 0, null, now,
            expectedDeadline = null, newDeadline = null))
        assertEquals(saved.copy(taskCountdownMillis = 0, taskCountdownEndAt = null, updatedAt = now + 1), dao.getById(id))
    }

    @Test
    fun unrelatedTagDoesNotExecuteBoardProjectionAgain() = runBlocking {
        val book = NotebookEntity(name = "Board").let { it.copy(id = db.notebookDao().upsert(it)) }
        val note = NoteEntity(notebookId = book.id, title = "First title").let { it.copy(id = db.noteDao().upsert(it)) }
        db.invalidationTracker.refreshVersionsSync()
        val events = Channel<List<NoteCardEntry>>(Channel.UNLIMITED)
        val observer = launch {
            db.noteDao().rawBoardCards(buildBoardCardQuery(book, "", NoteSort.BY_DATE, ProtectionState()))
                .collect { events.send(it) }
        }
        try {
            assertEquals("First title", withTimeout(3_000) { events.receive() }.single().title)
            withTimeout(3_000) { reads.receive() }
            db.tagDao().insert(TagEntity(name = "Unrelated tag"))
            assertNull(withTimeoutOrNull(1_500) { reads.receive() })
            db.noteDao().update(note.copy(title = "Updated title"))
            assertEquals("Updated title", withTimeout(3_000) { events.receive() }.single().title)
            withTimeout(3_000) { reads.receive() }
        } finally {
            observer.cancelAndJoin()
        }
    }
}
