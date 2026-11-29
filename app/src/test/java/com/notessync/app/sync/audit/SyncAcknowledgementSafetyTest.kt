package com.notessync.app.sync.audit

import android.app.Application
import androidx.room.Room
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.sync.android.RoomSyncDataSource
import com.notessync.app.sync.core.SyncAcknowledgements
import com.notessync.app.sync.core.SyncVersion
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],application=Application::class,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class SyncAcknowledgementSafetyTest {
    private lateinit var db: AppDatabase
    @Before fun before() { db=Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(),AppDatabase::class.java).build() }
    @After fun after() { db.close() }
    @Test fun `ordinary unchanged note acknowledgement clears only its exact version`()=runBlocking<Unit> {
        val row=NoteEntity(title="Ordinary",content="Complete exact body 😀",updatedAt=1000).let {it.copy(id=db.noteDao().upsert(it))}
        RoomSyncDataSource(RuntimeEnvironment.getApplication(),db).markAcknowledged(SyncAcknowledgements(listOf(SyncVersion(row.syncId,1000)),emptyList()))
        assertEquals(row.copy(dirty=false),db.noteDao().getById(row.id))
    }
    @Test fun `ordinary unchanged notebook acknowledgement clears only its exact version`()=runBlocking<Unit> {
        val row=NotebookEntity(name="Ordinary",updatedAt=1000).let {it.copy(id=db.notebookDao().upsert(it))}
        RoomSyncDataSource(RuntimeEnvironment.getApplication(),db).markAcknowledged(SyncAcknowledgements(emptyList(),listOf(SyncVersion(row.syncId,1000))))
        assertEquals(row.copy(dirty=false),db.notebookDao().getById(row.id))
    }
    @Test fun `saturated notebook old acknowledgement cannot clear a later rename`()=runBlocking<Unit> {
        val row=NotebookEntity(name="Before",updatedAt=Long.MAX_VALUE,dirty=false).let {it.copy(id=db.notebookDao().upsert(it))}
        val sent=SyncAcknowledgements(emptyList(),listOf(SyncVersion(row.syncId,Long.MAX_VALUE)))
        val edited=row.copy(name="After",dirty=true)
        db.notebookDao().upsert(edited)
        RoomSyncDataSource(RuntimeEnvironment.getApplication(),db).markAcknowledged(sent)
        assertEquals(edited,db.notebookDao().getById(row.id))
    }
}
