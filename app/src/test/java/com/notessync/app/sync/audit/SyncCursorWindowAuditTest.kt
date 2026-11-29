package com.notessync.app.sync.audit

import android.app.Application
import android.os.Build
import android.content.res.Resources
import androidx.room.Room
import androidx.room.withTransaction
import com.notessync.app.data.drawing.replaceDrawing
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.notes.drawing.*
import com.notessync.app.sync.android.RoomSyncDataSource
import com.notessync.app.sync.core.Hashing
import com.notessync.app.sync.core.SyncLimits
import com.notessync.app.sync.protocol.*
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/** Audit regression: exercise Room's ordinary platform cursor, without changing its window size. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class SyncCursorWindowAuditTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var db: AppDatabase
    private data class Fixture(val note: NoteEntity, val ink: String, val book: String)

    @Before fun before() {
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
    }
    @After fun after() { db.close() }

    private fun hash(text: String) = Hashing.sha256Hex(text.toByteArray(Charsets.UTF_8))
    private fun supportedInk(): String {
        val strokes = (0 until Drawings.MAX_STROKES).map { index ->
            val count = if (index == Drawings.MAX_STROKES - 1) 95 else 31
            InkStroke("row-${index.toString().padStart(3, '0')}-" + "x".repeat(72),
                List(count) { InkPoint(9_999, Drawings.MAX_HEIGHT - 1) })
        }
        val state = DrawingState(InkDocument(height = Drawings.MAX_HEIGHT, strokes = strokes))
        assertEquals(Drawings.MAX_POINTS, strokes.sumOf { it.points.size })
        val raw = Drawings.encode(state)
        assertTrue(raw.toByteArray().size in 128 * 1024..Drawings.MAX_BYTES)
        assertEquals(state, Drawings.decode(raw))
        return raw
    }

    private suspend fun fixture(withDrawing: Boolean): Fixture {
        val notebook = NotebookEntity(name = "Cursor audit", createdAt = 100, updatedAt = 200)
        val ink = if (withDrawing) supportedInk() else ""
        val body = "n".repeat(2 * 1024 * 1024 - 64 * 1024)
        val note = db.withTransaction {
            val bookId = db.notebookDao().upsert(notebook)
            val parent = NoteEntity(title = "Readable large note", content = body, notebookId = bookId,
                createdAt = 100, updatedAt = 200)
            parent.copy(id = db.noteDao().upsert(parent)).also {
                if (withDrawing) replaceDrawing(db, it.id, ink)
            }
        }
        val dto = NoteDto(syncId = note.syncId, title = note.title, content = body, favorite = false,
            deleted = false, createdAt = note.createdAt, updatedAt = note.updatedAt,
            notebookSyncId = notebook.syncId, drawingData = ink)
        val changes = ChangeSet(notes = listOf(dto))
        SyncLimits.changes(changes)
        val frameBytes = SyncMessage.encode(SyncMessage.Changes(changes)).size
        assertTrue("Valid metadata must remain below the unchanged transport limit", frameBytes < FrameTransport.MAX_FRAME_BYTES)
        val resources = Resources.getSystem()
        val resource = resources.getIdentifier("config_cursorWindowSize", "integer", "android")
        val configuredKb = if (resource == 0) -1 else resources.getInteger(resource)
        println("AUDIT_CURSOR_ROW sdk=${Build.VERSION.SDK_INT} configuredWindowKb=$configuredKb " +
            "bodyUtf8=${body.toByteArray().size} inkUtf8=${ink.toByteArray().size} frameBytes=$frameBytes")
        return Fixture(note, ink, notebook.syncId)
    }

    @Test fun `supported parent and ink remain individually readable without enlarging cursor windows`() = runBlocking<Unit> {
        val fixture = fixture(withDrawing = true)
        val parent = db.noteDao().getById(fixture.note.id)!!
        assertEquals(fixture.note.syncId, parent.syncId)
        assertEquals(fixture.note.content.length, parent.content.length)
        assertEquals(hash(fixture.note.content), hash(parent.content))
        val drawing = db.drawingDao().get(parent.id)!!
        assertEquals(hash(fixture.ink), hash(drawing.data))
        assertEquals(fixture.ink.toByteArray().size, drawing.byteCount)
        assertEquals(Drawings.MAX_POINTS, Drawings.decode(drawing.data).document!!.strokes.sumOf { it.points.size })
    }

    @Test fun `large parent without ink remains syncable using the ordinary snapshot path`() = runBlocking<Unit> {
        val fixture = fixture(withDrawing = false)
        val changes = RoomSyncDataSource(app, db).getChangesSince(Long.MIN_VALUE)
        val received = changes.notes.single()
        assertEquals(fixture.note.syncId, received.syncId)
        assertEquals(fixture.book, received.notebookSyncId)
        assertEquals(hash(fixture.note.content), hash(received.content))
        assertEquals("", received.drawingData)
    }

    @Test fun `supported ink must not make an individually readable large note unsyncable`() = runBlocking<Unit> {
        val fixture = fixture(withDrawing = true)
        // This ordinary read is a positive control: neither field is independently oversized.
        assertEquals(hash(fixture.note.content), hash(db.noteDao().getById(fixture.note.id)!!.content))
        assertEquals(hash(fixture.ink), hash(db.drawingDao().get(fixture.note.id)!!.data))
        val changes = RoomSyncDataSource(app, db).getChangesSince(Long.MIN_VALUE)
        val received = changes.notes.single()
        assertEquals(fixture.note.syncId, received.syncId)
        assertEquals(fixture.book, received.notebookSyncId)
        assertEquals(hash(fixture.note.content), hash(received.content))
        assertEquals(hash(fixture.ink), hash(received.drawingData!!))
        assertEquals(fixture.note.createdAt, received.createdAt)
        assertEquals(fixture.note.updatedAt, received.updatedAt)
    }
}
