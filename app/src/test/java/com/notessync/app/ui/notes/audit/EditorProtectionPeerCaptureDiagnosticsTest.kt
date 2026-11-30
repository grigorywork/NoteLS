package com.notessync.app.ui.notes.audit

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.notessync.app.ai.TransformException
import com.notessync.app.ai.TransformProblem
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.security.ProtectionSession
import com.notessync.app.settings.BackupFrequency
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.ui.notes.NoteEditorViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*

/** Temporary diagnostic. The legacy failing assertion is left completely unchanged on this branch. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class EditorProtectionPeerCaptureDiagnosticsTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val db get() = AppDatabase.get(app)
    private val store = ViewModelStore()
    @Before fun before() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        ProtectionSession.lockAll(); AppDatabase.closeInstance(); app.deleteDatabase("notessync.db")
        SettingsRepository.get(app).apply { setBackupFrequency(BackupFrequency.MANUAL); setAiEnabled(true) }
    }
    @After fun after() {
        store.clear(); ProtectionSession.lockAll(); SettingsRepository.get(app).setAiEnabled(false)
        AppDatabase.closeInstance(); Dispatchers.resetMain()
    }
    private suspend fun open(note: NoteEntity): NoteEditorViewModel {
        val vm = NoteEditorViewModel(app, SavedStateHandle(mapOf("noteId" to note.id))); store.put("editor", vm)
        withTimeout(15000) { while (!vm.isReady) delay(2) }; return vm
    }
    @Test fun `diagnose exact visible body and capture after peer merge and own protection`() = runBlocking {
        val original = NoteEntity(id = 1, title = "Before", content = "Old editor body", isTask = true)
        db.noteDao().upsert(original); val vm = open(original)
        assertEquals(original.content, vm.contentField.text)
        val peer = original.copy(content = "New peer body", updatedAt = original.updatedAt + 1)
        db.noteDao().update(peer)
        vm.protectTask("PUBLIC OWNER PASSWORD"); assertTrue(vm.saveNow(force = true))
        val committed = db.noteDao().getById(1)!!
        assertTrue(committed.isProtected); assertEquals(peer.content, committed.content)
        assertEquals("Only the current visible peer document may become transform input", peer.content, vm.contentField.text)
        val capture = vm.captureTransformSource()
        assertEquals(peer.content, capture.text); assertEquals(peer.content, capture.body)
        assertEquals("Capture of the already adopted peer body is a whole-row no-op", committed, db.noteDao().getById(1))
        println("PROTECTION_PEER_DIAGNOSTIC api=${RuntimeEnvironment.getApiLevel()} visiblePeer=true capturedPeer=true wholeCommittedRowUnchanged=true")
    }
    @Test fun `peer edit after completed own protection remains stale without a document write`() = runBlocking {
        val original = NoteEntity(id = 1, title = "Before", content = "Old editor body", isTask = true)
        db.noteDao().upsert(original); val vm = open(original)
        vm.protectTask("PUBLIC OWNER PASSWORD"); assertTrue(vm.saveNow(force = true))
        val protected = db.noteDao().getById(1)!!; assertTrue(protected.isProtected)
        val peer = protected.copy(content = "New peer body after protection", updatedAt = protected.updatedAt + 1)
        db.noteDao().update(peer)
        assertEquals(original.content, vm.contentField.text)
        val error = runCatching { vm.captureTransformSource() }.exceptionOrNull()
        assertTrue("A genuinely stale visible body is still refused", error is TransformException)
        assertEquals(TransformProblem.STALE, (error as TransformException).problem)
        assertEquals(peer, db.noteDao().getById(1))
        assertEquals(original.content, vm.contentField.text)
        println("PROTECTION_PEER_DIAGNOSTIC api=${RuntimeEnvironment.getApiLevel()} staleVisibleRefused=true wholePeerRowUnchanged=true")
    }
}
