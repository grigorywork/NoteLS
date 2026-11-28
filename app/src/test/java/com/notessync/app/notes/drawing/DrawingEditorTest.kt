package com.notessync.app.notes.drawing

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.room.withTransaction
import com.notessync.app.data.drawing.replaceDrawing
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.security.ProtectionSession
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class DrawingEditorTest {
    private val app get()=RuntimeEnvironment.getApplication()
    private val db get()=AppDatabase.get(app)
    private val models=ViewModelStore()
    private fun stroke(id:String)=InkStroke(id,listOf(InkPoint(200,300),InkPoint(8000,6000)))
    @Before fun before(){Dispatchers.setMain(UnconfinedTestDispatcher());AppDatabase.closeInstance();app.deleteDatabase("notessync.db");ProtectionSession.lockAll();SettingsRepository.get(app).setBackupFrequency(BackupFrequency.MANUAL)}
    @After fun after(){models.clear();ProtectionSession.lockAll();AppDatabase.closeInstance();Dispatchers.resetMain()}
    private suspend fun waitFor(test:()->Boolean){withTimeout(15_000){while(!test())delay(5)}}
    private suspend fun editor(id:Long = -1)=NoteEditorViewModel(app,SavedStateHandle(mapOf("noteId" to id))).also{models.put("editor",it);waitFor{it.isReady};if(id>0)waitFor{it.editorDates!=null}}
    @Test fun `drawing-only new draft rollback leaves identity retryable and commit survives exit and reopen`()=runBlocking{
        val vm=editor();vm.addDrawing();vm.appendStroke(stroke("finger"))
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER reject_drawing BEFORE INSERT ON note_drawings BEGIN SELECT RAISE(ABORT,'drawing-fixture'); END")
        assertTrue(runCatching{vm.saveNow(true)}.isFailure);assertEquals(-1L,vm.currentNoteId);assertNull(vm.editorDates)
        assertEquals(0,db.noteDao().getChangedSince(0).size)
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_drawing")
        assertTrue(vm.saveNow(true));val id=vm.currentNoteId;assertTrue(id>0)
        assertEquals(listOf(stroke("finger")),Drawings.decode(db.drawingDao().get(id)!!.data).document!!.strokes)
        val saved=db.noteDao().getById(id)!!;assertTrue(vm.flushOnExit());assertFalse(db.noteDao().getById(id)!!.isDeleted)
        val reopened=editor(id);assertEquals(vm.drawing,reopened.drawing);assertTrue(reopened.saveNow(true))
        assertEquals(saved.updatedAt,db.noteDao().getById(id)!!.updatedAt)
    }
    @Test fun `existing save rolls back vector and date together then retry preserves creation and undo`()=runBlocking{
        val original=NoteEntity(content="Body",createdAt=123,updatedAt=456).let{it.copy(id=db.noteDao().upsert(it))}
        val vm=editor(original.id);vm.addDrawing();vm.appendStroke(stroke("a"))
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER reject_drawing BEFORE INSERT ON note_drawings BEGIN SELECT RAISE(ABORT,'drawing-fixture'); END")
        assertTrue(runCatching{vm.saveNow(true)}.isFailure);assertEquals(original,db.noteDao().getById(original.id));assertNull(db.drawingDao().get(original.id))
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_drawing")
        assertTrue(vm.saveNow(true));assertEquals(123L,db.noteDao().getById(original.id)!!.createdAt)
        vm.undo();assertTrue(vm.drawing.document!!.strokes.isEmpty());vm.redo();assertEquals(listOf(stroke("a")),vm.drawing.document!!.strokes)
    }
    @Test fun `fresh peer stroke is preserved and lock or replaced identity cannot write vectors`()=runBlocking{
        val note=NoteEntity(content="Protected",isProtected=true).let{it.copy(id=db.noteDao().upsert(it))}
        val initial=DrawingState(InkDocument(strokes=listOf(stroke("a"))))
        db.withTransaction{replaceDrawing(db,note.id,Drawings.encode(initial))}
        ProtectionSession.unlockTask(note.syncId);val vm=editor(note.id)
        val peer=DrawingState(InkDocument(strokes=listOf(stroke("a"),stroke("peer"))))
        db.withTransaction{replaceDrawing(db,note.id,Drawings.encode(peer))};waitFor{vm.drawing==peer}
        vm.appendStroke(stroke("local"));ProtectionSession.lockTask(note.syncId)
        assertFalse(vm.drawingAllowed(ProtectionSession.state.value))
        val beforeRejected=vm.drawing
        vm.appendStroke(stroke("forbidden"));assertEquals(beforeRejected,vm.drawing)
        assertFalse(vm.saveNow(true));assertEquals(peer,Drawings.decode(db.drawingDao().get(note.id)!!.data))
        ProtectionSession.unlockTask(note.syncId)
        val replacementEditor=editor(note.id)
        replacementEditor.appendStroke(stroke("replacement-attempt"))
        db.noteDao().update(note.copy(syncId="replacement",isProtected=false))
        assertFalse(replacementEditor.saveNow(true));assertEquals(peer,Drawings.decode(db.drawingDao().get(note.id)!!.data))
    }
    @Test fun `future opaque drawing is not canonicalized by unrelated text save or empty exit guard`()=runBlocking{
        val note=NoteEntity(createdAt=123,updatedAt=456).let{it.copy(id=db.noteDao().upsert(it))}
        val raw=" {\"version\":2,\"opaque\":\"preserve\"} "
        db.withTransaction{replaceDrawing(db,note.id,raw)}
        val vm=editor(note.id);assertNull(vm.drawing.document);assertTrue(vm.hasDrawing)
        assertTrue(vm.saveNow(true));assertEquals(raw,db.drawingDao().get(note.id)!!.data);assertEquals(456L,db.noteDao().getById(note.id)!!.updatedAt)
    }
    @Test fun `deleted notebook prevents stale ink save without detaching the drawing owner`()=runBlocking{
        val book=com.notessync.app.data.local.entity.NotebookEntity(name="Work").let{it.copy(id=db.notebookDao().upsert(it))}
        val note=NoteEntity(notebookId=book.id,content="Owner").let{it.copy(id=db.noteDao().upsert(it))}
        val initial=DrawingState(InkDocument(strokes=listOf(stroke("a"))))
        db.withTransaction{replaceDrawing(db,note.id,Drawings.encode(initial))}
        val vm=editor(note.id);vm.appendStroke(stroke("pending"))
        db.notebookDao().softDelete(book.id)
        assertEquals(book.id,db.noteDao().getById(note.id)!!.notebookId)
        assertFalse(vm.saveNow(true));assertEquals(initial,Drawings.decode(db.drawingDao().get(note.id)!!.data))
        assertEquals(note,db.noteDao().getById(note.id))
    }
}
