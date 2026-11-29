package com.notessync.app.notes.audit

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.security.ProtectionSession
import com.notessync.app.settings.BackupFrequency
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.sync.android.RoomSyncDataSource
import com.notessync.app.sync.protocol.ChangeSet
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

/** Actual ordinary editor favourite action must not undo a committed peer body edit. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class EditorPeerMetadataAuditTest {
    private val dispatcher = StandardTestDispatcher()
    private val models = ViewModelStore()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var db: AppDatabase
    @Before fun before() {
        Dispatchers.setMain(dispatcher); AppDatabase.closeInstance(); app.deleteDatabase("notessync.db")
        db = AppDatabase.get(app); ProtectionSession.lockAll()
        SettingsRepository.get(app).setBackupFrequency(BackupFrequency.MANUAL)
    }
    @After fun after() { models.clear(); dispatcher.scheduler.runCurrent(); AppDatabase.closeInstance(); ProtectionSession.lockAll(); Dispatchers.resetMain() }
    private suspend fun check(task: Boolean, peerEdit: Boolean) {
        val raw = NoteEntity(title = "Original title", content = "Original body", isTask = task,
            createdAt = 1000, updatedAt = 2000, dirty = false)
        val original = raw.copy(id = db.noteDao().upsert(raw))
        val vm = NoteEditorViewModel(app, SavedStateHandle(mapOf("noteId" to original.id, "isTask" to task)))
        models.put("editor", vm)
        withTimeout(15_000) { while (!vm.isReady && !vm.accessDenied) { dispatcher.scheduler.runCurrent(); delay(1) } }
        assertTrue(vm.isReady); assertFalse(vm.accessDenied)
        assertEquals(original.content, vm.contentField.text)
        val source = RoomSyncDataSource(app, db)
        val sent = source.getChangesSince(0).notes.single()
        val incoming = sent.copy(content = "New committed peer body", updatedAt = 3000)
        if (peerEdit) {
            val applied = source.applyChanges(ChangeSet(notes = listOf(incoming)))
            assertEquals(1, applied.appliedNotes)
            assertEquals(incoming.content, db.noteDao().getById(original.id)!!.content)
        }
        val committedBeforeLocalAction = db.noteDao().getById(original.id)!!
        // Public production metadata action. No local body-edit callback or AI transform.
        vm.toggleFavorite()
        assertEquals("No local body edit was submitted", original.content, vm.contentField.text)
        assertTrue(vm.saveNow(force = true))
        val after = db.noteDao().getById(original.id)!!
        println("EDITOR_PEER_METADATA task=$task peerEdit=$peerEdit favorite=${after.isFavorite} retainedPeerBody=${after.content == committedBeforeLocalAction.content} localBodyWasUntouched=true createdPreserved=${after.createdAt == original.createdAt} identityPreserved=${after.syncId == original.syncId}")
        assertTrue(after.isFavorite); assertEquals(original.syncId, after.syncId); assertEquals(original.createdAt, after.createdAt)
        assertEquals("A favourite-only editor action must not overwrite a newer committed peer body", committedBeforeLocalAction.content, after.content)
    }
    @Test fun `ordinary note favorite preserves already committed peer body`() = runTest(dispatcher) { check(task = false, peerEdit = true) }
    @Test fun `task favorite preserves already committed peer body`() = runTest(dispatcher) { check(task = true, peerEdit = true) }
    @Test fun `ordinary note favorite works with no competing peer edit`() = runTest(dispatcher) { check(task = false, peerEdit = false) }
    @Test fun `task favorite works with no competing peer edit`() = runTest(dispatcher) { check(task = true, peerEdit = false) }
}
