package com.notessync.app.ai.audit

import android.app.Application
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.notessync.app.ai.EditorTransformSource
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.dao.NoteDao
import com.notessync.app.data.local.model.TransformAccess
import com.notessync.app.settings.*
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
import java.util.concurrent.atomic.AtomicBoolean

/** Offline apply only: no transport or recognizer. Real Room read boundary, no production hooks. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class TransformApplyRevisionAuditTest {
    private val dispatcher=StandardTestDispatcher()
    private val models=ViewModelStore()
    private val app:Application get()=RuntimeEnvironment.getApplication()
    private lateinit var vm:NoteEditorViewModel
    private lateinit var db:AppDatabase
    @Before fun before() {
        Dispatchers.setMain(dispatcher);AppDatabase.closeInstance();app.deleteDatabase("notessync.db")
        SettingsRepository.get(app).apply{setBackupFrequency(BackupFrequency.MANUAL);setAiEnabled(true)}
        vm=NoteEditorViewModel(app,SavedStateHandle());models.put("editor",vm);dispatcher.scheduler.runCurrent()
        assertTrue(vm.isReady);db=AppDatabase.get(app)
    }
    @After fun after() {
        models.clear();dispatcher.scheduler.runCurrent();SettingsRepository.get(app).setAiEnabled(false)
        AppDatabase.closeInstance();Dispatchers.resetMain()
    }
    private suspend fun source():EditorTransformSource {
        vm.onContentChange(TextFieldValue("Original source"))
        return vm.captureTransformSource()
    }
    private class Barrier(private val actual:NoteDao):NoteDao by actual {
        val read=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
        private val first=AtomicBoolean(true)
        override suspend fun getTransformAccess(id:Long):TransformAccess? {
            val snapshot=actual.getTransformAccess(id)
            if(first.compareAndSet(true,false)){read.complete(Unit);release.await()}
            return snapshot
        }
    }
    @Test fun `peer revision committed after apply access read must not be overwritten by stale result`()=runBlocking<Unit> {
        val source=source();val dao=db.noteDao();val original=dao.getById(vm.currentNoteId)!!
        val barrier=Barrier(dao)
        NoteEditorViewModel::class.java.getDeclaredField("noteDao").apply{isAccessible=true;set(vm,barrier)}
        val applying=async(Dispatchers.Default){vm.applyTransform(source,"Generated offline result")}
        withTimeout(15_000){barrier.read.await()}
        val peer=original.copy(content="Newer peer body",updatedAt=original.updatedAt+1)
        try {dao.update(peer);assertEquals(peer,dao.getById(peer.id))}
        finally {barrier.release.complete(Unit)}
        val accepted=withTimeout(15_000){applying.await()}
        val after=dao.getById(peer.id)!!
        println("AUDIT_TRANSFORM_APPLY accepted=$accepted peerPreserved=${peer==after} body=${after.content}")
        assertEquals("A committed peer revision must survive stale transformation apply",peer,after)
        assertFalse("Stale apply must be refused",accepted)
    }
    @Test fun `peer revision already present before access read is refused without a write`()=runBlocking<Unit> {
        val source=source();val dao=db.noteDao();val original=dao.getById(vm.currentNoteId)!!
        val peer=original.copy(content="Earlier peer body",updatedAt=original.updatedAt+1)
        dao.update(peer)
        assertFalse(vm.applyTransform(source,"Must not apply"))
        assertEquals(peer,dao.getById(peer.id));assertEquals("Original source",vm.contentField.text)
    }
    @Test fun `unchanged source accepts explicit offline result and preserves owner identity`()=runBlocking<Unit> {
        val source=source();val dao=db.noteDao();val before=dao.getById(vm.currentNoteId)!!
        assertTrue(vm.applyTransform(source,"Accepted offline result"))
        val after=dao.getById(before.id)!!
        assertEquals("Accepted offline result",after.content);assertEquals(before.syncId,after.syncId)
        assertEquals(before.notebookId,after.notebookId);assertEquals(before.createdAt,after.createdAt)
    }
}
