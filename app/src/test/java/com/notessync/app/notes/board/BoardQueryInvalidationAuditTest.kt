package com.notessync.app.notes.board

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.entity.TagEntity
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.security.ProtectionState
import com.notessync.app.ui.notes.NoteSort
import com.notessync.app.ui.notes.NotesViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class BoardQueryInvalidationAuditTest {
    @Test fun changingAnUnrelatedTagDoesNotRerunTheNotebookBoardRows() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        AppDatabase.closeInstance()
        app.deleteDatabase("notessync.db")
        val db = AppDatabase.get(app)
        val store = ViewModelStore()
        try {
            val book = NotebookEntity(name = "Current board").let { it.copy(id = db.notebookDao().upsert(it)) }
            val note = NoteEntity(notebookId = book.id, title = "Board note").let { it.copy(id = db.noteDao().upsert(it)) }
            db.invalidationTracker.refreshVersionsSync()
            val model = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[NotesViewModel::class.java]
            val events = Channel<List<NoteCardEntry>>(Channel.UNLIMITED)
            val board = launch { model.boardCards(book, "", NoteSort.BY_DATE, ProtectionState()).collect { events.send(it) } }
            try {
                val before = withTimeout(3_000) { events.receive() }
                assertEquals("Board note", before.single().title)
                db.tagDao().insert(TagEntity(name = "Unrelated drawer tag"))
                val afterTag = withTimeoutOrNull(1_500) { events.receive() }
                db.noteDao().update(note.copy(title = "Real board update"))
                val afterNote = withTimeout(3_000) { events.receive() }
                assertEquals("Real board update", afterNote.single().title)
                assertNull("Tag-only writes should not execute a board projection", afterTag)
            } finally {
                board.cancel()
            }
        } finally {
            store.clear()
            AppDatabase.closeInstance()
        }
    }
}
