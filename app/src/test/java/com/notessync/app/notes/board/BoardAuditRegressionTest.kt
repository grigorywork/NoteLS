package com.notessync.app.notes.board

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import com.notessync.app.data.board.ObjectBoardStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.entity.ObjectBoardEntity
import com.notessync.app.data.local.entity.SubtaskEntity
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.notes.subtasks.Subtask
import com.notessync.app.security.ProtectionSession
import com.notessync.app.sync.android.RoomSyncDataSource
import com.notessync.app.sync.core.Hashing
import com.notessync.app.sync.protocol.AttachmentDto
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class BoardAuditRegressionTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val db get() = AppDatabase.get(app)

    @Before fun before() {
        AppDatabase.closeInstance()
        app.deleteDatabase("notessync.db")
        ProtectionSession.lockAll()
    }

    @After fun after() {
        ProtectionSession.lockAll()
        AppDatabase.closeInstance()
    }

    @Test fun boardCompletionFreezesChildClocksAcrossReopening() = runBlocking {
        val (owner, note) = taskOnBoard()
        val now = System.currentTimeMillis()
        val child = Subtask("child", "Live child", elapsedMillis = 1_000,
            startedAt = now - 60_000, countdownMillis = 180_000, countdownEndAt = now + 120_000)
        db.subtaskDao().put(listOf(SubtaskEntity.of(note.id, 0, child)))
        val store = ObjectBoardStore(app, db)
        val active = NoteCardEntry(id = note.id, syncId = note.syncId, isTask = true)
        assertTrue(store.toggleCompletion(owner, { true }, active))
        assertTrue(store.toggleCompletion(owner, { true }, active.copy(isCompleted = true), moveToColumn = true))
        val saved = db.subtaskDao().get(note.id).single().item()
        assertNull("Reopening must not revive the stopwatch", saved.startedAt)
        assertNull("Reopening must not revive the countdown", saved.countdownEndAt)
        assertTrue("Preserve time accrued before completion", saved.elapsedMillis >= 61_000)
        assertTrue("Preserve the timer remainder", saved.countdownMillis in 1..120_000)
        assertEquals(child.text, saved.text)
    }

    @Test fun receivingUpdatedCopyAttachmentCannotReplaceOriginalFile() = runBlocking {
        val (owner, source) = taskOnBoard()
        val originalBytes = "Original bytes".encodeToByteArray()
        val receivedBytes = "Updated attachment on the peer".encodeToByteArray()
        val attachment = AttachmentEntity(noteId = source.id,
            filePath = File(app.filesDir, "attachments/original").apply {
                parentFile!!.mkdirs()
                writeBytes(originalBytes)
            }.absolutePath, mimeType = "application/pdf", sizeBytes = originalBytes.size.toLong())
        db.attachmentDao().upsert(attachment)
        val store = ObjectBoardStore(app, db)
        assertTrue(store.duplicate(owner, { true }, NoteCardEntry(id = source.id, syncId = source.syncId, isTask = true)))
        val peer = RoomSyncDataSource(app, db)
        val copiedDto = peer.getChangesSince(0).notes.single { it.syncId != source.syncId }
        val copied = copiedDto.attachments.single()
        assertNotEquals(attachment.syncId, copied.syncId)
        val update = AttachmentDto(copied.syncId, copiedDto.syncId, copied.mimeType,
            receivedBytes.size.toLong(), Hashing.sha256Hex(receivedBytes))
        peer.writeAttachmentBytes(update, receivedBytes)
        assertArrayEquals(receivedBytes, peer.readAttachmentBytes(copied.syncId))
        assertArrayEquals("The source attachment has its own identity and bytes", originalBytes,
            peer.readAttachmentBytes(attachment.syncId))
        Unit
    }

    @Test fun restoredLegacyNotesAndNotebookCanUseTheirBoardBeforeFirstSync() = runBlocking {
        val path = app.getDatabasePath("notessync.db")
        path.parentFile!!.mkdirs()
        val schemaPath = "schemas/com.notessync.app.data.local.AppDatabase/21.json"
        val schema = listOf(File(schemaPath), File("app/$schemaPath")).first(File::isFile)
            .let { JSONObject(it.readText()).getJSONObject("database") }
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
            old.execSQL("INSERT INTO notebooks (id,syncId,name,isDeleted,isProtected,createdAt,updatedAt,dirty,isDiary) VALUES (7,'','Legacy notebook',0,0,1,1,0,0)")
            old.execSQL("INSERT INTO notes (id,syncId,title,content,notebookId,isFavorite,isDeleted,createdAt,isTask,isCompleted,taskColor,taskElapsedMillis,taskCountdownMillis,isProtected,updatedAt,dirty) VALUES (11,'','Legacy note','original',7,0,0,1,0,0,'violet',0,0,0,1,0)")
            old.version = 21
        }
        val book = requireNotNull(db.notebookDao().getById(7))
        val note = requireNotNull(db.noteDao().getById(11))
        val store = ObjectBoardStore(app, db)
        val card = NoteCardEntry(id = note.id, syncId = note.syncId, isTask = false)
        assertTrue("An ordinary notebook must open without a sync connection", store.edit(book, { true }, enable = true) { board, _ -> board })
        assertTrue(store.canOpen(book, card))
        assertTrue(store.edit(book, { true }, card) { board, revision -> board.placeAtEnd(note.syncId, null, revision) })
        assertNotNull(db.objectBoardDao().get(book.id))
        assertEquals("original", db.noteDao().getById(11)?.content)
    }

    private suspend fun taskOnBoard(): Pair<NotebookEntity, NoteEntity> {
        val owner = NotebookEntity(name = "Audit board").let { it.copy(id = db.notebookDao().upsert(it)) }
        val note = NoteEntity(notebookId = owner.id, title = "Audit task", isTask = true)
            .let { it.copy(id = db.noteDao().upsert(it)) }
        db.objectBoardDao().put(ObjectBoardEntity(owner.id, BoardPayloads.encode(ObjectBoard())))
        return owner to note
    }
}
