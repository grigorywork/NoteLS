package com.notessync.app.notes.board

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import com.notessync.app.data.backup.EncryptedBackupFixture
import com.notessync.app.data.board.ObjectBoardStore
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.entity.ObjectBoardEntity
import com.notessync.app.security.ProtectionSession
import com.notessync.app.sync.android.RoomSyncDataSource
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.SyncMessage
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class BoardPersistenceTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val db get() = AppDatabase.get(app)

    @Before
    fun before() {
        AppDatabase.closeInstance()
        app.deleteDatabase("notessync.db")
        ProtectionSession.lockAll()
    }

    @After
    fun after() {
        ProtectionSession.lockAll()
        AppDatabase.closeInstance()
    }

    @Test
    fun version21NotebooksRemainOrdinaryAfterMigration() = runBlocking {
        val path = app.getDatabasePath("notessync.db")
        path.parentFile!!.mkdirs()
        val schemaPath = "schemas/com.notessync.app.data.local.AppDatabase/21.json"
        val file = listOf(File(schemaPath), File("app/$schemaPath")).first { it.isFile }
        val schema = JSONObject(file.readText()).getJSONObject("database")
        SQLiteDatabase.openOrCreateDatabase(path, null).use { old ->
            val entities = schema.getJSONArray("entities")
            for (index in 0 until entities.length()) {
                val entity = entities.getJSONObject(index)
                val table = entity.getString("tableName")
                old.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indexes = entity.getJSONArray("indices")
                for (i in 0 until indexes.length()) {
                    old.execSQL(indexes.getJSONObject(i).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (index in 0 until setup.length()) old.execSQL(setup.getString(index))
            old.execSQL(
                "INSERT INTO notebooks (id,syncId,name,isDeleted,isProtected,createdAt,updatedAt,dirty,isDiary) " +
                    "VALUES (7,?,'Existing notebook',0,0,1,1,0,0)",
                arrayOf(UUID.randomUUID().toString())
            )
            old.version = 21
        }
        assertEquals("Existing notebook", db.notebookDao().getById(7)?.name)
        assertEquals(22, db.openHelper.readableDatabase.version)
        assertNull(db.objectBoardDao().get(7))
    }

    @Test
    fun boardSyncMergesOlderNotebookEnvelopeAndPreservesLegacyOmission() = runBlocking {
        val book = notebook()
        val peer = RoomSyncDataSource(app, db)
        val local = addColumn("В работе")
        val incoming = addColumn("На подписи")
        db.objectBoardDao().put(ObjectBoardEntity(book.id, BoardPayloads.encode(local)))
        val envelope = peer.getChangesSince(Long.MAX_VALUE).notebooks.single()
        val update = envelope.copy(name = "Stale name", updatedAt = 1, boardPayload = BoardPayloads.encode(incoming))
        val wire = SyncMessage.decode(SyncMessage.encode(SyncMessage.Changes(ChangeSet(notebooks = listOf(update)))))
                as SyncMessage.Changes
        peer.applyChanges(wire.set)
        val expected = BoardPayloads.encode(local.merge(incoming))
        assertEquals(expected, db.objectBoardDao().get(book.id)?.payload)
        assertEquals(book.name, db.notebookDao().getById(book.id)?.name)

        peer.applyChanges(ChangeSet(notebooks = listOf(envelope.copy(name = "Renamed", updatedAt = 101, boardPayload = null))))
        assertEquals("Renamed", db.notebookDao().getById(book.id)?.name)
        assertEquals(expected, db.objectBoardDao().get(book.id)?.payload)
    }

    @Test
    fun backupRestoresUnsupportedPayloadVerbatim() = runBlocking {
        val book = notebook()
        val raw = "{ \"version\": 3, \"info\": \"Школа 🏫\" }"
        db.objectBoardDao().put(ObjectBoardEntity(book.id, raw))
        val bytes = ByteArrayOutputStream()
        EncryptedBackupFixture.createBackup(app, bytes)
        val file = File(app.cacheDir, "board-restore.nls").apply { writeBytes(bytes.toByteArray()) }
        db.objectBoardDao().delete(book.id)

        assertTrue(EncryptedBackupFixture.restore(app, Uri.fromFile(file)).isSuccess)
        assertEquals(raw, db.objectBoardDao().get(book.id)?.payload)
    }

    @Test
    fun revokedOrReplacedNotebookRejectsRetainedCommand() = runBlocking {
        val book = notebook().copy(isProtected = true)
        db.notebookDao().update(book)
        val store = ObjectBoardStore(app, db)
        val enable: suspend () -> Boolean = {
            store.edit(book, active = { true }, enable = true) { board, _ -> board }
        }
        ProtectionSession.unlockNotebook(book.id)
        assertTrue(enable())
        ProtectionSession.lockNotebook(book.id)
        assertFalse(enable())
        ProtectionSession.unlockNotebook(book.id)
        db.notebookDao().update(book.copy(syncId = UUID.randomUUID().toString()))
        assertFalse(enable())
    }

    @Test
    fun movesBothKindsOfCardWithoutWritingTaskClocks() = runBlocking {
        val book = notebook()
        val task = NoteEntity(notebookId = book.id, title = "Task", isTask = true,
            taskTimerStartedAt = 7, taskElapsedMillis = 2, taskCountdownMillis = 30, taskCountdownEndAt = 37)
        val note = NoteEntity(notebookId = book.id, title = "Note")
        val taskId = db.noteDao().upsert(task)
        val noteId = db.noteDao().upsert(note)
        val board = addColumn("На подписи")
        val target = board.visibleColumns().single().id
        db.objectBoardDao().put(ObjectBoardEntity(book.id, BoardPayloads.encode(board)))
        val store = ObjectBoardStore(app, db)

        for ((id, source) in listOf(taskId to task, noteId to note)) {
            val card = NoteCardEntry(id = id, syncId = source.syncId, isTask = source.isTask)
            assertTrue(store.edit(book, { true }, card) { fresh, revision ->
                fresh.putPlacement(BoardPlacement(card.syncId, target, 0, revision))
            })
            assertEquals(source.copy(id = id), db.noteDao().getById(id))
        }
        val saved = BoardPayloads.decode(db.objectBoardDao().get(book.id)!!.payload) as BoardPayload.Editable
        assertEquals(target, saved.board.visibleColumnId(task.syncId))
        assertEquals(target, saved.board.visibleColumnId(note.syncId))
    }

    private suspend fun notebook(): NotebookEntity =
        NotebookEntity(name = "Школа · Юбилейная, 3", dirty = false, updatedAt = 100)
            .let { it.copy(id = db.notebookDao().upsert(it)) }

    private fun addColumn(name: String): ObjectBoard =
        ObjectBoard().putColumn(
            BoardColumn(UUID.randomUUID().toString(), name, 0, BoardRevision(1, UUID.randomUUID().toString()))
        )
}
