package com.notessync.app.ui.notes

import android.app.Application
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.dao.NoteDao
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.notes.text.*
import com.notessync.app.security.ProtectionSession
import com.notessync.app.settings.*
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

/** Actual parent writes, peer snapshots and rollback; no production test hooks or network. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class EditorPeerSaveSafetyTest {
    private val dispatcher=StandardTestDispatcher()
    private val models=ViewModelStore()
    private val app: Application get()=RuntimeEnvironment.getApplication()
    private val db get()=AppDatabase.get(app)
    @Before fun before() {
        Dispatchers.setMain(dispatcher);AppDatabase.closeInstance();app.deleteDatabase("notessync.db");ProtectionSession.lockAll()
        SettingsRepository.get(app).apply {setBackupFrequency(BackupFrequency.MANUAL);setEditorHistory(true);setAiEnabled(true)}
    }
    @After fun after() {
        models.clear();dispatcher.scheduler.runCurrent();SettingsRepository.get(app).setAiEnabled(false)
        AppDatabase.closeInstance();ProtectionSession.lockAll();Dispatchers.resetMain()
    }
    private suspend fun load(row:NoteEntity):Pair<NoteEditorViewModel,NoteEntity> {
        val saved=row.copy(id=db.noteDao().upsert(row))
        val vm=NoteEditorViewModel(app,SavedStateHandle(mapOf("noteId" to saved.id)))
        models.put("editor",vm)
        withTimeout(15_000) {while(!vm.isReady && !vm.accessDenied) {dispatcher.scheduler.runCurrent();delay(1)}}
        assertTrue(vm.isReady);assertFalse(vm.accessDenied)
        return vm to saved
    }
    @Test fun `favorite adopts peer body and preserves exact raw styles tables whitespace and no-op date`()=runTest(dispatcher) {
        val format=""" { "version": 1, "marks": [{"start":0,"end":1,"kind":"BOLD","value":"1"}] } """
        val (vm,row)=load(NoteEntity(title="  Literal title  ",content="Before",textFormat=format,tablesData="{\"version\":2,\"future\":\"before\"}",updatedAt=1000,dirty=false))
        val peer=row.copy(content="Peer 😀",tablesData="{\"version\":2,\"future\":\"after\"}",updatedAt=2000)
        db.noteDao().update(peer);vm.toggleFavorite();assertTrue(vm.saveNow(true))
        val committed=db.noteDao().getById(row.id)!!
        assertEquals(peer.copy(isFavorite=true,updatedAt=committed.updatedAt,dirty=true),committed)
        assertEquals(peer.content,vm.contentField.text);assertEquals(peer.title,vm.title)
        assertEquals(TextFormatting.decode(format,peer.content.length),vm.formatting);assertNull(vm.tables)
        assertTrue(vm.saveNow(true));assertEquals("No extra version for a fully adopted no-op",committed,db.noteDao().getById(row.id))
    }
    @Test fun `conflicting body retains complete local draft and history and prevents exit`()=runTest(dispatcher) {
        val (vm,row)=load(NoteEntity(title="Title",content="Before",updatedAt=1000))
        vm.onContentChange(TextFieldValue("Local draft 😀"));assertTrue(vm.canUndo)
        val peer=row.copy(content="Peer committed",updatedAt=2000);db.noteDao().update(peer)
        assertTrue(runCatching {vm.saveNow(true)}.exceptionOrNull() is EditorSaveConflict)
        assertEquals(peer,db.noteDao().getById(row.id));assertEquals("Local draft 😀",vm.contentField.text);assertTrue(vm.canUndo)
        assertFalse(vm.flushOnExit());assertFalse(vm.isClosing);assertEquals(EditorMessage.SAVE_CONFLICT,vm.message)
        assertEquals(peer,db.noteDao().getById(row.id));vm.undo();assertEquals("Before",vm.contentField.text)
    }
    @Test fun `adopted peer body does not invalidate independent local title undo or restore old formatting`()=runTest(dispatcher) {
        val (vm,row)=load(NoteEntity(title="Before title",content="Before",updatedAt=1000))
        vm.onTitleChange(TextFieldValue("Local title"));assertTrue(vm.canUndo)
        val format=TextFormatting().apply(0,4,FormatKind.ITALIC,"1")
        val peer=row.copy(content="Peer body",textFormat=format.encode(),updatedAt=2000);db.noteDao().update(peer)
        assertTrue(vm.saveNow(true));assertEquals(peer.content,vm.contentField.text);assertEquals(format,vm.formatting)
        assertTrue(vm.canUndo);vm.undo();assertEquals(row.title,vm.title)
        assertEquals(peer.content,vm.contentField.text);assertEquals(format,vm.formatting)
        assertTrue(vm.saveNow(true));assertEquals(format.encode(),db.noteDao().getById(row.id)!!.textFormat)
    }
    private class ReadBarrier(private val actual:NoteDao):NoteDao by actual {
        val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();private val first=AtomicBoolean(true)
        override suspend fun getById(id:Long):NoteEntity? {
            val row=actual.getById(id)
            if(first.compareAndSet(true,false)) {entered.complete(Unit);release.await()}
            return row
        }
    }
    @Test fun `new local input during metadata transaction remains draft and cannot overwrite adopted peer on retry`()=runTest(dispatcher) {
        val (vm,row)=load(NoteEntity(title="Title",content="Before",updatedAt=1000))
        val peer=row.copy(content="Peer committed",updatedAt=2000);db.noteDao().update(peer)
        val barrier=ReadBarrier(db.noteDao())
        NoteEditorViewModel::class.java.getDeclaredField("noteDao").apply {isAccessible=true;set(vm,barrier)}
        vm.toggleFavorite();val saving=async(Dispatchers.Default) {vm.saveNow(true)}
        try {
            withContext(Dispatchers.Default) {withTimeout(15_000) {barrier.entered.await()}}
            vm.onContentChange(TextFieldValue("New input during write"));barrier.release.complete(Unit)
            assertTrue(withContext(Dispatchers.Default) {withTimeout(15_000) {saving.await()}})
        } finally {barrier.release.complete(Unit);saving.cancelAndJoin()}
        val committed=db.noteDao().getById(row.id)!!
        assertEquals(peer.content,committed.content);assertTrue(committed.isFavorite)
        assertEquals("New input during write",vm.contentField.text)
        assertTrue(runCatching {vm.saveNow(true)}.exceptionOrNull() is EditorSaveConflict)
        assertEquals(committed,db.noteDao().getById(row.id))
    }
    @Test fun `failed transform SQL commit leaves source and undo state unchanged`()=runTest(dispatcher) {
        val (vm,row)=load(NoteEntity(title="Title",content="Original source",updatedAt=1000))
        val source=vm.captureTransformSource();val before=db.noteDao().getById(row.id)!!;val undo=vm.canUndo;val redo=vm.canRedo
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER reject_transform BEFORE UPDATE ON notes BEGIN SELECT RAISE(ABORT,'fixture rollback'); END")
        try {
            assertFalse(vm.applyTransform(source,"Generated result"))
            assertEquals(before,db.noteDao().getById(row.id));assertEquals(source.body,vm.contentField.text)
            assertEquals(source.formatting,vm.formatting);assertEquals(undo,vm.canUndo);assertEquals(redo,vm.canRedo)
        } finally {db.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_transform")}
    }
}
