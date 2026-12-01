package com.notessync.app.data.board

import android.app.Application
import androidx.room.Room
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.security.ProtectionSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class NotebookObjectStoreTest {
    private lateinit var db: AppDatabase
    private lateinit var store: NotebookObjectStore

    @Before fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        store = NotebookObjectStore(context, db)
        ProtectionSession.lockAll()
    }

    @After fun tearDown() {
        ProtectionSession.lockAll()
        db.close()
    }

    @Test fun `existing tasks retain notebook and identity when assigned to objects`() = runBlocking {
        val book = save(NotebookEntity(name = "Работа"))
        val note = NoteEntity(notebookId = book.id, title = "Акт", content = "Сохранённый текст", isTask = true)
        val id = db.noteDao().upsert(note)

        assertNull(store.create(book, "Школа") { true })
        assertTrue(store.setMode(book, true) { true })
        val school = requireNotNull(store.create(book, " Школа ") { true })
        val warehouse = requireNotNull(store.create(book, "Склад") { true })
        assertTrue(store.move(book, id, note.syncId, school.id) { true })
        assertTrue(store.move(book, id, note.syncId, warehouse.id) { true })

        val assignment = db.notebookObjectDao().assignment(note.syncId)
        assertEquals(warehouse.id, assignment?.objectId)
        assertEquals(2L, assignment?.revisionCounter)
        assertEquals(note.copy(id = id), db.noteDao().getById(id))
        assertEquals(
            listOf(school, warehouse).toSet(),
            db.notebookObjectDao().observeSummaries(book.id, book.syncId, false).first().toSet()
        )
    }

    @Test fun `locked parent and invalid destinations cannot create or move objects`() = runBlocking {
        val book = save(NotebookEntity(name = "Закрытая работа", isProtected = true))
        val other = save(NotebookEntity(name = "Другой блокнот"))
        val note = NoteEntity(notebookId = book.id, title = "Задача", isTask = true)
        val id = db.noteDao().upsert(note)
        assertFalse(store.setMode(book, true) { true })
        ProtectionSession.unlockNotebook(book.id)
        assertTrue(store.setMode(book, true) { true })
        val local = requireNotNull(store.create(book, "Школа") { true })
        assertTrue(store.setMode(other, true) { true })
        val elsewhere = requireNotNull(store.create(other, "Склад") { true })
        assertFalse(store.move(book, id, note.syncId, elsewhere.id) { true })
        assertFalse(store.move(book, id, note.syncId, local.id) { false })
        assertNull(db.notebookObjectDao().assignment(note.syncId))
        assertTrue(store.move(book, id, note.syncId, local.id) { true })

        ProtectionSession.lockNotebook(book.id)
        assertFalse(store.move(book, id, note.syncId, null) { true })
        assertNull(store.create(book, "После блокировки") { true })
        assertTrue(db.notebookObjectDao().observeSummaries(book.id, book.syncId, false).first().isEmpty())
        assertNotNull(db.notebookObjectDao().assignment(note.syncId))
        Unit
    }

    private suspend fun save(book: NotebookEntity) = book.copy(id = db.notebookDao().upsert(book))
}
