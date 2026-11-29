package com.notessync.app.notes.drawing.audit

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.notes.drawing.*
import com.notessync.app.security.PasswordProtector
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

/** Empty new drafts can choose a notebook before their first content-bearing operation. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class DraftNotebookDrawingAuditTest {
    private val models = ViewModelStore()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val db get() = AppDatabase.get(app)
    @Before fun before() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        AppDatabase.closeInstance(); app.deleteDatabase("notessync.db"); ProtectionSession.lockAll()
        SettingsRepository.get(app).setBackupFrequency(BackupFrequency.MANUAL)
    }
    @After fun after() {
        models.clear(); ProtectionSession.lockAll(); AppDatabase.closeInstance(); Dispatchers.resetMain()
    }
    private suspend fun book(protected: Boolean): NotebookEntity {
        val password = if (protected) PasswordProtector.create("synthetic notebook password") else null
        val raw = NotebookEntity(name = "Synthetic chosen notebook", isProtected = protected,
            passwordHash = password?.hash, passwordSalt = password?.salt)
        return raw.copy(id = db.notebookDao().upsert(raw)).also {
            if (protected) ProtectionSession.unlockNotebook(it.id)
        }
    }
    private suspend fun editor(parent: NotebookEntity? = null): NoteEditorViewModel {
        val state = mutableMapOf<String, Any?>("noteId" to -1L)
        if (parent != null) { state["notebookId"] = parent.id; state["notebookSyncId"] = parent.syncId }
        return NoteEditorViewModel(app, SavedStateHandle(state)).also {
            models.put("editor", it)
            withTimeout(15_000) { while (!it.isReady) delay(5) }
        }
    }
    private suspend fun addAndPersist(vm: NoteEditorViewModel, parent: NotebookEntity?) {
        assertEquals(-1L, vm.currentNoteId)
        val readable = vm.editorReadable(ProtectionSession.state.value)
        vm.addDrawing()
        println("DRAFT_CHOSEN_DRAWING parent=${parent?.id} protected=${parent?.isProtected} readable=$readable drawingPresent=${vm.hasDrawing} titleEmpty=${vm.title.isEmpty()} bodyEmpty=${vm.contentField.text.isEmpty()}")
        assertTrue("An allowed blank draft must accept Add drawing after choosing its notebook", vm.hasDrawing)
        val stroke = InkStroke("first-completed", listOf(InkPoint(300, 400), InkPoint(3000, 4000)))
        vm.appendStroke(stroke); assertTrue(vm.saveNow(true))
        val saved = db.noteDao().getById(vm.currentNoteId)!!
        assertEquals(parent?.id, saved.notebookId)
        assertEquals(listOf(stroke), Drawings.decode(db.drawingDao().get(saved.id)!!.data).document!!.strokes)
        if (parent != null) assertEquals(parent, db.notebookDao().getById(parent.id))
    }
    @Test fun `empty draft can add first drawing after assigning an ordinary notebook`() = runBlocking<Unit> {
        val chosen = book(false); val vm = editor(); vm.assignNotebook(chosen)
        assertTrue(vm.saveNow()); assertEquals(-1L, vm.currentNoteId)
        addAndPersist(vm, chosen)
    }
    @Test fun `empty draft can add first drawing after assigning an unlocked protected notebook`() = runBlocking<Unit> {
        val chosen = book(true); val vm = editor(); vm.assignNotebook(chosen)
        assertTrue(vm.saveNow()); assertTrue(ProtectionSession.isUnlocked(chosen))
        addAndPersist(vm, chosen)
    }
    @Test fun `new draft created directly in protected notebook can still draw`() = runBlocking<Unit> {
        val chosen = book(true); addAndPersist(editor(chosen), chosen)
    }
    @Test fun `new draft without any notebook can still draw`() = runBlocking<Unit> {
        addAndPersist(editor(), null)
    }
    @Test fun `a newly protected selected draft parent invalidates drawing without inserting an unfiled row`() = runBlocking<Unit> {
        val chosen = book(false); val vm = editor(); vm.assignNotebook(chosen)
        assertTrue(vm.editorReadable(ProtectionSession.state.value))
        val record = PasswordProtector.create("changed owner password")
        val locked = chosen.copy(isProtected = true, passwordHash = record.hash, passwordSalt = record.salt)
        db.notebookDao().update(locked)
        withTimeout(15_000) { while (vm.editorReadable(ProtectionSession.state.value)) delay(5) }
        vm.addDrawing()
        assertFalse(vm.hasDrawing); assertEquals(-1L, vm.currentNoteId)
        assertEquals(locked, db.notebookDao().getById(chosen.id))
    }
}
