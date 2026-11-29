package com.notessync.app.notes.photos

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.security.ProtectionSession
import com.notessync.app.settings.BackupFrequency
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.ui.notes.NoteEditorViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/** The actual external-open authorizer, without invoking another app or granting a URI. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class PhotoAuthorizationTest {
    private val models = ViewModelStore()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val db get() = AppDatabase.get(app)
    @Before fun before() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        AppDatabase.closeInstance(); app.deleteDatabase("notessync.db"); ProtectionSession.lockAll()
        SettingsRepository.get(app).setBackupFrequency(BackupFrequency.MANUAL)
    }
    @After fun after() { models.clear(); ProtectionSession.lockAll(); AppDatabase.closeInstance(); Dispatchers.resetMain() }
    @Test fun `original photo authorization rechecks session parent and exact current attachment`() = runBlocking<Unit> {
        val rawBook = NotebookEntity(name = "Private", isProtected = true)
        val book = rawBook.copy(id = db.notebookDao().upsert(rawBook))
        ProtectionSession.unlockNotebook(book.id)
        val raw = NoteEntity(title = "Unchanged photo owner", content = "Exact private body", notebookId = book.id)
        val note = raw.copy(id = db.noteDao().upsert(raw))
        val rawPhoto = AttachmentEntity(noteId = note.id, filePath = "synthetic-original", mimeType = "image/jpeg", sizeBytes = 3)
        db.attachmentDao().upsert(rawPhoto)
        val photo = db.attachmentDao().getByNoteId(note.id).single()
        val vm = NoteEditorViewModel(app, SavedStateHandle(mapOf("noteId" to note.id))).also { models.put("editor", it) }
        withTimeout(15_000) { while (!vm.isReady) delay(5) }
        assertTrue(vm.canOpenAttachment(photo))
        ProtectionSession.lockNotebook(book.id)
        assertFalse(vm.canOpenAttachment(photo))
        ProtectionSession.unlockNotebook(book.id)
        assertTrue(vm.canOpenAttachment(photo))
        val changed = photo.copy(filePath = "synthetic-replaced-original")
        db.attachmentDao().upsert(changed)
        assertFalse(vm.canOpenAttachment(photo)); assertTrue(vm.canOpenAttachment(changed))
        db.noteDao().update(note.copy(syncId = "replaced-owner"))
        assertFalse(vm.canOpenAttachment(changed))
        assertEquals(note.copy(syncId = "replaced-owner"), db.noteDao().getById(note.id))
        assertEquals(book, db.notebookDao().getById(book.id))
    }
}
