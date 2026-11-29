package com.notessync.app.sync.audit

import android.app.Application
import androidx.room.Room
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.notes.actions.NoteActions
import com.notessync.app.sync.android.RoomSyncDataSource
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.NoteDto
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/** Imported metadata uses the same public apply boundary as an ordinary trusted peer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class SyncSaturatedVersionAuditTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var db: AppDatabase
    @Before fun before() { db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build() }
    @After fun after() { db.close() }

    private suspend fun scenario(version: Long, label: String) {
        val source = RoomSyncDataSource(app, db)
        val dto = NoteDto(syncId = "synthetic-version-audit", title = "Version audit", content = "Exact unchanged body 😀",
            favorite = false, deleted = false, createdAt = 1000, updatedAt = version)
        source.applyChanges(ChangeSet(notes = listOf(dto)))
        val before = db.noteDao().getBySyncId(dto.syncId)!!
        assertFalse(before.dirty); assertFalse(before.isPinned)
        assertEquals(version, before.updatedAt)
        val sent = source.getChangesSince(0)
        assertEquals(version, sent.notes.single().updatedAt)
        val changed = NoteActions(app, db).apply(setOf(before.id), NoteActions.Action.PIN,
            mapOf(before.id to before.syncId))
        assertEquals(1, changed)
        val edit = db.noteDao().getById(before.id)!!
        assertEquals(before.copy(isPinned = true, dirty = true, updatedAt = edit.updatedAt), edit)
        assertTrue(edit.dirty)
        source.markSynced(sent) // The old document was sent before the local PIN action.
        val after = db.noteDao().getById(before.id)!!
        assertEquals(edit.copy(dirty = after.dirty), after)
        println("SATURATED_VERSION api=${android.os.Build.VERSION.SDK_INT} case=$label sent=${before.updatedAt} current=${after.updatedAt} dirtyAfterOldAck=${after.dirty} pinned=${after.isPinned} wholeOtherFieldsUnchanged=true")
        assertTrue("Acknowledging an older captured document must not clear a later local edit", after.dirty)
    }

    @Test fun `accepted maximum version keeps later local pin dirty after old acknowledgement`() = runBlocking<Unit> {
        scenario(Long.MAX_VALUE, "maximum")
    }
    @Test fun `one remaining logical version distinguishes late acknowledgement`() = runBlocking<Unit> {
        scenario(Long.MAX_VALUE - 1, "one-remaining")
    }
    @Test fun `ordinary imported version distinguishes late acknowledgement`() = runBlocking<Unit> {
        scenario(1000, "ordinary")
    }
}
