package com.notessync.app.sync.audit

import android.app.Application
import androidx.room.Room
import androidx.room.withTransaction
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.sync.android.RoomSyncDataSource
import com.notessync.app.sync.core.Hashing
import com.notessync.app.sync.protocol.AttachmentDto
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class AttachmentOrphanAuditTest {
    private val app:Application get()=RuntimeEnvironment.getApplication()
    private lateinit var db:AppDatabase
    private val folder get()=File(app.filesDir,"attachments")
    private val bytes="Synthetic pending attachment".toByteArray()
    private data class Fixture(val note:NoteEntity,val row:AttachmentEntity,val meta:AttachmentDto)
    @Before fun before() {folder.deleteRecursively();db=Room.inMemoryDatabaseBuilder(app,AppDatabase::class.java).build()}
    @After fun after() {db.close();folder.deleteRecursively()}
    private suspend fun fixture():Fixture {
        val note=NoteEntity(title="Audit owner",content="Unchanged parent",createdAt=7,updatedAt=100,dirty=false)
            .let{it.copy(id=db.noteDao().upsert(it))}
        val id=UUID.randomUUID().toString()
        val row=AttachmentEntity(noteId=note.id,syncId=id,filePath=File(folder,id).absolutePath,mimeType="image/jpeg",sizeBytes=bytes.size.toLong())
            .let{it.copy(id=db.attachmentDao().upsert(it))}
        val meta=AttachmentDto(id,note.syncId,row.mimeType,row.sizeBytes,Hashing.sha256Hex(bytes))
        return Fixture(note,row,meta)
    }
    private fun staging()=File(folder,".sync-incoming").listFiles().orEmpty().filter{it.name.startsWith("receive-")}
    @Test fun `removing an attachment while its verified stream is pending must not recreate an unreferenced file`()=runBlocking<Unit> {
        val f=fixture();val source=RoomSyncDataSource(app,db);val target=File(f.row.filePath)
        assertFalse(target.exists())
        source.receiveAttachment(f.meta).use {sink ->
            sink.output.write(bytes)
            db.withTransaction{db.attachmentDao().deleteById(f.row.id);db.noteDao().markContentChanged(f.note.id,200)}
            val afterDeletion=db.noteDao().getById(f.note.id)!!
            sink.commit()
            assertNull(db.attachmentDao().getBySyncId(f.row.syncId))
            assertEquals(afterDeletion,db.noteDao().getById(f.note.id))
        }
        println("AUDIT_ATTACHMENT_OWNER rowExists=false finalExists=${target.exists()} pendingFiles=${staging().size}")
        assertTrue("Closing must clean the staged temporary file",staging().isEmpty())
        assertFalse("A removed attachment must not leave newly published orphan bytes",target.exists())
    }
    @Test fun `a replaced global parent identity cannot receive the old pending stream`()=runBlocking<Unit> {
        val f=fixture();val source=RoomSyncDataSource(app,db)
        val replacement=f.note.copy(syncId=UUID.randomUUID().toString(),content="Replacement parent")
        source.receiveAttachment(f.meta).use {sink ->
            sink.output.write(bytes);db.noteDao().update(replacement);sink.commit()
        }
        assertEquals(replacement,db.noteDao().getById(f.note.id))
        assertFalse(File(f.row.filePath).exists());assertTrue(staging().isEmpty())
    }
    @Test fun `new bytes with the same attachment identity survive an older pending stream`() = runBlocking<Unit> {
        val f = fixture()
        val source = RoomSyncDataSource(app, db)
        val newer = "New verified content".toByteArray()
        source.receiveAttachment(f.meta).use { sink ->
            sink.output.write(bytes)
            val path = File(folder, "newer-${f.row.syncId}").apply { writeBytes(newer) }
            val row = f.row.copy(filePath = path.absolutePath, sizeBytes = newer.size.toLong(), previewRevision = 1)
            db.attachmentDao().upsert(row)
            sink.commit()
            assertEquals(row, db.attachmentDao().getBySyncId(f.row.syncId))
            assertArrayEquals(newer, path.readBytes())
        }
        assertTrue(staging().isEmpty())
    }
    @Test fun `unchanged live ownership publishes the exact verified payload and keeps the parent intact`()=runBlocking<Unit> {
        val f=fixture();val source=RoomSyncDataSource(app,db)
        source.receiveAttachment(f.meta).use {sink ->sink.output.write(bytes);sink.commit()}
        val row=db.attachmentDao().getBySyncId(f.row.syncId)!!
        assertArrayEquals(bytes,File(row.filePath).readBytes())
        assertEquals(f.note.id,row.noteId);assertEquals(bytes.size.toLong(),row.sizeBytes)
        assertEquals(f.note,db.noteDao().getById(f.note.id));assertTrue(staging().isEmpty())
    }
}
