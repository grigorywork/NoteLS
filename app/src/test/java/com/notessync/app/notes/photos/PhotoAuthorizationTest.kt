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
    @Test fun `inline resize rechecks session parent and attachment identity`() = runBlocking<Unit> {
        val rawBook = NotebookEntity(name = "Private", isProtected = true)
        val book = rawBook.copy(id = db.notebookDao().upsert(rawBook))
        ProtectionSession.unlockNotebook(book.id)
        val raw = NoteEntity(title = "Unchanged photo owner", content = "Exact private body", notebookId = book.id)
        val note = raw.copy(id = db.noteDao().upsert(raw))
        val rawPhoto = AttachmentEntity(noteId = note.id, filePath = "synthetic-original", mimeType = "image/jpeg", sizeBytes = 3)
        db.attachmentDao().upsert(rawPhoto)
        val photo = db.attachmentDao().getByNoteId(note.id).single()
        suspend fun openEditor(key: String): NoteEditorViewModel {
            val editor = NoteEditorViewModel(app, SavedStateHandle(mapOf("noteId" to note.id)))
            models.put(key, editor)
            withTimeout(15_000) { while (!editor.isReady) delay(5) }
            return editor
        }
        val vm = openEditor("editor")
        val firstSize = PhotoDisplaySize(256, 192)
        val secondSize = PhotoDisplaySize(280, 210)
        assertTrue(vm.savePhotoSize(photo, firstSize))
        ProtectionSession.lockNotebook(book.id)
        assertFalse(vm.savePhotoSize(photo, secondSize))
        val lockedPhoto = requireNotNull(db.attachmentDao().getBySyncId(photo.syncId))
        assertEquals(firstSize, PhotoDisplaySize(lockedPhoto.displayWidthDp, lockedPhoto.displayHeightDp))
        ProtectionSession.unlockNotebook(book.id)
        val reopened = openEditor("unlocked")
        val changed = photo.copy(syncId = "replacement", filePath = "synthetic-replaced-original")
        db.attachmentDao().upsert(changed)
        assertFalse(reopened.savePhotoSize(photo, secondSize))
        assertTrue(reopened.savePhotoSize(changed, secondSize))
        val replacement = requireNotNull(db.noteDao().getById(note.id)).copy(syncId = "replaced-owner")
        db.noteDao().update(replacement)
        assertFalse(reopened.savePhotoSize(changed, firstSize))
        assertEquals(replacement, db.noteDao().getById(note.id))
        val remaining = requireNotNull(db.attachmentDao().getBySyncId(changed.syncId))
        assertEquals(secondSize, PhotoDisplaySize(remaining.displayWidthDp, remaining.displayHeightDp))
        assertEquals(book, db.notebookDao().getById(book.id))
    }
}
