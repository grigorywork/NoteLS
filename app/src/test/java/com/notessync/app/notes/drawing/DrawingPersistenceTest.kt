package com.notessync.app.notes.drawing

import android.app.Application
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.room.withTransaction
import com.notessync.app.data.backup.EncryptedBackupFixture
import com.notessync.app.data.drawing.*
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.settings.*
import com.notessync.app.sync.android.RoomSyncDataSource
import com.notessync.app.sync.protocol.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class DrawingPersistenceTest {
    private val app get()=RuntimeEnvironment.getApplication()
    private val db get()=AppDatabase.get(app)
    private val raw=Drawings.encode(DrawingState(InkDocument(strokes=listOf(InkStroke("finger",listOf(InkPoint(100,100),InkPoint(900,1000)))))))
    @Before fun before(){AppDatabase.closeInstance();app.deleteDatabase("notessync.db");SettingsRepository.get(app).setBackupFrequency(BackupFrequency.MANUAL)}
    @After fun after(){AppDatabase.closeInstance()}
    private suspend fun parent()=NoteEntity(syncId="drawing-owner",title="Original",createdAt=7,updatedAt=10,dirty=false)
        .let{it.copy(id=db.noteDao().upsert(it))}
    @Test fun `schema20 migration preserves note and creates an empty separate drawing store`()=runBlocking {
        val name="schemas/com.notessync.app.data.local.AppDatabase/20.json"
        val schema=JSONObject(listOf(File(name),File("app/$name")).first{it.isFile}.readText()).getJSONObject("database")
        val path=app.getDatabasePath("notessync.db");path.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(path,null).use{old ->
            val entities=schema.getJSONArray("entities")
            for(i in 0 until entities.length()){
                val entity=entities.getJSONObject(i);val table=entity.getString("tableName")
                old.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}",table))
                val indices=entity.getJSONArray("indices")
                for(j in 0 until indices.length())old.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}",table))
            }
            val setup=schema.getJSONArray("setupQueries");for(i in 0 until setup.length())old.execSQL(setup.getString(i))
            val values=ContentValues()
            old.rawQuery("PRAGMA table_info(notes)",null).use{cursor -> while(cursor.moveToNext())if(cursor.getInt(3)!=0||cursor.getInt(5)!=0){
                val key=cursor.getString(1)
                if(cursor.getString(2)=="TEXT")values.put(key,when(key){"syncId"->"legacy";"content"->"Unchanged 😀";"tablesData"->"future tables";else->""})
                else values.put(key,if(key=="id")7L else 0L)
            }}
            values.put("createdAt",123L);old.insertOrThrow("notes",null,values);old.version=20
        }
        val note=db.noteDao().getById(7)!!
        assertEquals(AppDatabase.VERSION,db.openHelper.readableDatabase.version);assertEquals("Unchanged 😀",note.content)
        assertEquals("future tables",note.tablesData);assertEquals(123L,note.createdAt);assertEquals(0L,db.drawingDao().count())
    }
    @Test fun `encrypted backup restores vectors and rejects malformed archive before changing live rows`()=runBlocking{
        val note=parent();db.withTransaction{replaceDrawing(db,note.id,raw)}
        suspend fun archive(name:String):File {val bytes=ByteArrayOutputStream();EncryptedBackupFixture.createBackup(app,bytes);return File(app.cacheDir,name).apply{writeBytes(bytes.toByteArray())}}
        val good=archive("drawing-good.nls");db.drawingDao().clear(note.id)
        assertTrue(EncryptedBackupFixture.restore(app,Uri.fromFile(good)).isSuccess);assertEquals(raw,db.drawingDao().get(note.id)!!.data)
        db.openHelper.writableDatabase.execSQL("UPDATE note_drawings SET byteCount=1")
        val bad=archive("drawing-bad.nls")
        db.openHelper.writableDatabase.execSQL("UPDATE note_drawings SET byteCount=?",arrayOf(raw.toByteArray().size))
        db.noteDao().update(note.copy(content="Live body"))
        assertTrue(EncryptedBackupFixture.restore(app,Uri.fromFile(bad)).isFailure)
        assertEquals("Live body",db.noteDao().getById(note.id)!!.content);assertEquals(raw,db.drawingDao().get(note.id)!!.data)
    }
    @Test fun `wire omission preserves vectors explicit empty clears and conflict copies keep their owner data`()=runBlocking{
        val note=parent();db.withTransaction{replaceDrawing(db,note.id,raw)}
        val peer=RoomSyncDataSource(app,db);val dto=peer.getChangesSince(0).notes.single()
        val wire=SyncMessage.decode(SyncMessage.encode(SyncMessage.Changes(ChangeSet(notes=listOf(dto.copy(syncId="copy")))))) as SyncMessage.Changes
        peer.applyChanges(wire.set);assertEquals(raw,db.drawingDao().get(db.noteDao().getBySyncId("copy")!!.id)!!.data)
        peer.applyChanges(ChangeSet(notes=listOf(dto.copy(updatedAt=20,title="Legacy",drawingData=null))))
        assertEquals(raw,db.drawingDao().get(note.id)!!.data)
        db.noteDao().update(db.noteDao().getById(note.id)!!.copy(dirty=true))
        val result=peer.applyChanges(ChangeSet(notes=listOf(dto.copy(updatedAt=30,drawingData=""))))
        assertEquals(1,result.conflicts);assertNull(db.drawingDao().get(note.id))
        val conflict=db.noteDao().getChangedSince(0).single{it.syncId!=note.syncId&&it.syncId!="copy"}
        assertEquals(raw,db.drawingDao().get(conflict.id)!!.data)
    }
    @Test fun `invalid batch is atomic and trash retains ink while purge and physical deletion remove it`()=runBlocking{
        val note=parent();db.withTransaction{replaceDrawing(db,note.id,raw)}
        val peer=RoomSyncDataSource(app,db);val dto=peer.getChangesSince(0).notes.single()
        assertTrue(runCatching{peer.applyChanges(ChangeSet(notes=listOf(dto.copy(syncId="valid"),dto.copy(syncId="bad",drawingData="not-json"))))}.isFailure)
        assertNull(db.noteDao().getBySyncId("valid"))
        db.noteDao().update(note.copy(isDeleted=true));assertEquals(raw,db.drawingDao().get(note.id)!!.data)
        db.noteDao().update(note.copy(isDeleted=true,isPurged=true));assertNull(db.drawingDao().get(note.id))
        val second=db.noteDao().upsert(note.copy(id=0,syncId="second"));db.withTransaction{replaceDrawing(db,second,raw)}
        db.openHelper.writableDatabase.execSQL("DELETE FROM notes WHERE id=?",arrayOf(second));assertNull(db.drawingDao().get(second))
    }
    @Test fun `drawing insert failure during backup restore rolls back parent and old vectors together`()=runBlocking{
        val note=parent();db.withTransaction{replaceDrawing(db,note.id,raw)}
        val bytes=ByteArrayOutputStream();EncryptedBackupFixture.createBackup(app,bytes)
        val file=File(app.cacheDir,"drawing-restore-rollback.nls").apply{writeBytes(bytes.toByteArray())}
        val live=note.copy(content="Live content")
        val liveRaw=Drawings.encode(DrawingState(InkDocument(height=10_000)))
        db.withTransaction{db.noteDao().update(live);replaceDrawing(db,note.id,liveRaw)}
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER reject_drawing_restore BEFORE INSERT ON note_drawings BEGIN SELECT RAISE(ABORT,'drawing-restore-fixture'); END")
        assertTrue(EncryptedBackupFixture.restore(app,Uri.fromFile(file)).isFailure)
        assertEquals(live,db.noteDao().getById(note.id));assertEquals(liveRaw,db.drawingDao().get(note.id)!!.data)
    }
}
