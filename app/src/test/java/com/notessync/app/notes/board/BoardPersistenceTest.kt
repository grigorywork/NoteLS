package com.notessync.app.notes.board

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import com.notessync.app.data.backup.EncryptedBackupFixture
import com.notessync.app.data.board.ObjectBoardStore
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.entity.ObjectBoardEntity
import com.notessync.app.data.local.entity.SubtaskEntity
import com.notessync.app.security.ProtectionSession
import com.notessync.app.sync.android.RoomSyncDataSource
import com.notessync.app.sync.auto.AutomaticSyncRuntime
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.SyncMessage
import com.notessync.app.ui.tasks.TaskCompletion
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
        seedLegacyNotebook(21)
        assertEquals("Existing notebook", db.notebookDao().getById(7)?.name)
        assertEquals(AppDatabase.VERSION, db.openHelper.readableDatabase.version)
        assertNull(db.objectBoardDao().get(7))
        assertNull(db.notebookObjectDao().mode(7))
    }

    @Test
    fun version22BoardIsPreservedAndObjectModeIsOptIn() = runBlocking {
        val payload = BoardPayloads.encode(addColumn("На подписи"))
        seedLegacyNotebook(22, payload)
        assertEquals(payload, db.objectBoardDao().get(7)?.payload)
        assertEquals("Existing notebook", db.notebookDao().getById(7)?.name)
        assertNull(db.notebookObjectDao().mode(7))
        val book = requireNotNull(db.notebookDao().getById(8))
        val legacy = requireNotNull(db.noteDao().getById(9))
        assertTrue(isBoardUuid(book.syncId))
        assertTrue(isBoardUuid(legacy.syncId))
        assertEquals("Старое тело 🚀", legacy.content)
        assertEquals(book.id, legacy.notebookId)
        val objects = com.notessync.app.data.board.NotebookObjectStore(app, db)
        assertTrue(objects.setMode(book, true) { true })
        val objectId = requireNotNull(objects.create(book, "Объект") { true }).id
        assertTrue(objects.move(book, legacy.id, legacy.syncId, objectId) { true })
    }

    private fun seedLegacyNotebook(version: Int, boardPayload: String? = null) {
        val path = app.getDatabasePath("notessync.db")
        path.parentFile!!.mkdirs()
        val schemaPath = "schemas/com.notessync.app.data.local.AppDatabase/$version.json"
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
            if (boardPayload != null) {
                old.execSQL(
                    "INSERT INTO notebooks (id,syncId,name,isDeleted,isProtected,createdAt,updatedAt,dirty,isDiary) " +
                        "VALUES (8,'','No sync yet',0,0,1,1,0,0)"
                )
                old.execSQL(
                    "INSERT INTO notes (id,syncId,notebookId,title,content,isFavorite,isDeleted,createdAt,isTask,isCompleted," +
                        "taskColor,taskElapsedMillis,taskCountdownMillis,isProtected,updatedAt,dirty) " +
                        "VALUES (9,'',8,'Existing task',?,0,0,1,1,0,'blue',0,0,0,1,0)",
                    arrayOf("Старое тело 🚀")
                )
                old.execSQL("INSERT INTO object_boards (notebookId, payload) VALUES (7, ?)", arrayOf(boardPayload))
            }
            old.version = version
        }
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
        val edit: suspend () -> Boolean = {
            store.edit(book, active = { true }) { board, _ -> board }
        }
        ProtectionSession.unlockNotebook(book.id)
        assertTrue(edit())
        assertNull(db.objectBoardDao().get(book.id))
        ProtectionSession.lockNotebook(book.id)
        assertFalse(edit())
        ProtectionSession.unlockNotebook(book.id)
        db.notebookDao().update(book.copy(syncId = UUID.randomUUID().toString()))
        assertFalse(edit())
    }

    @Test
    fun boardOnlyCommitWakesForegroundAutomaticSync() = runBlocking {
        val book = notebook()
        db.invalidationTracker.refreshVersionsSync()
        val runtime = AutomaticSyncRuntime(app)
        val events = Channel<Unit>(Channel.UNLIMITED)
        val observer = launch { runtime.changes(db).collect { events.send(Unit) } }
        try {
            withTimeout(3_000) { events.receive() }
            val store = ObjectBoardStore(app, db)
            assertTrue(store.edit(book, { true }) { board, revision ->
                board.putColumn(BoardColumn(UUID.randomUUID().toString(), "На подписи", 0, revision))
            })
            withTimeout(3_000) { events.receive() }
        } finally {
            observer.cancel()
            runtime.close()
        }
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

    @Test
    fun duplicateCopiesContentAndPlacementWithIndependentAttachmentsAndClocks() = runBlocking {
        val book = notebook()
        val original = NoteEntity(notebookId = book.id, title = "Задача", content = "Исходный текст \u0000 🚀",
            textFormat = "{\"version\":17,\"future\":true}", tablesData = "{\"version\":18,\"future\":true}",
            isTask = true, taskDueAt = 2_000, dayKey = 20_788, isFavorite = true, isPinned = true, taskPriority = 2,
            taskElapsedMillis = 3_600_000, taskTimerStartedAt = 7, taskCountdownMillis = 30, taskCountdownEndAt = 37,
            reminderAt = 100, taskColor = "mint", noteColor = "blue", createdAt = 1, updatedAt = 2, dirty = false)
        val source = original.copy(id = db.noteDao().upsert(original))
        val attachment = AttachmentEntity(noteId = source.id, filePath = "attachment.pdf",
            mimeType = "application/pdf", sizeBytes = 10)
        db.attachmentDao().upsert(attachment)
        val column = addColumn("На подписи")
        val target = column.visibleColumns().single().id
        val placed = column.putPlacement(BoardPlacement(source.syncId, target, 0, column.nextRevision(UUID.randomUUID().toString())))
        db.objectBoardDao().put(ObjectBoardEntity(book.id, BoardPayloads.encode(placed)))
        val store = ObjectBoardStore(app, db)
        val card = NoteCardEntry(id = source.id, syncId = source.syncId, isTask = true)

        assertTrue(store.duplicate(book, { true }, card))

        val saved = (BoardPayloads.decode(db.objectBoardDao().get(book.id)!!.payload) as BoardPayload.Editable).board
        val ids = saved.orderedNoteIds(saved.placements.keys, target)
        assertEquals(source.syncId, ids.first())
        val copy = db.noteDao().getBySyncId(ids.last())!!
        assertTrue(copy.createdAt > source.createdAt)
        assertEquals(source.copy(id = copy.id, syncId = copy.syncId, createdAt = copy.createdAt, updatedAt = copy.createdAt,
            dirty = true, isCompleted = false, taskCompletedAt = null, reminderAt = null, taskElapsedMillis = 0,
            taskTimerStartedAt = null, taskCountdownMillis = 0, taskCountdownEndAt = null), copy)
        val attached = db.attachmentDao().getByNoteId(copy.id).single()
        assertEquals(attachment.filePath, attached.filePath)
        assertFalse(attachment.syncId == attached.syncId)
        assertEquals(source, db.noteDao().getById(source.id))
    }

    @Test
    fun reopeningIntoAnotherColumnIsAtomicAndRejectsStaleCards() = runBlocking {
        val book = notebook()
        val now = System.currentTimeMillis()
        val task = NoteEntity(notebookId = book.id, title = "Задача", content = "Длинная заметка 🚀",
            textFormat = "{\"version\":17}", tablesData = "{\"version\":18}", isTask = true,
            taskElapsedMillis = 2_000, taskTimerStartedAt = now - 60_000,
            taskCountdownMillis = 600_000, taskCountdownEndAt = now + 600_000, taskDueAt = now + 900_000)
        val id = db.noteDao().upsert(task)
        val child = SubtaskEntity(id, UUID.randomUUID().toString(), 0, "Проверить", false,
            1_000, now - 60_000, 600_000, now + 600_000, null)
        db.subtaskDao().put(listOf(child))
        val board = addColumn("На подписи")
        val target = board.visibleColumns().single().id
        db.objectBoardDao().put(ObjectBoardEntity(book.id, BoardPayloads.encode(board)))
        val activeCard = NoteCardEntry(id = id, syncId = task.syncId, isTask = true)
        val store = ObjectBoardStore(app, db)

        assertTrue(store.toggleCompletion(book, { true }, activeCard))
        val completed = db.noteDao().getById(id)!!
        val completedAt = requireNotNull(completed.taskCompletedAt)
        assertEquals(TaskCompletion.toggle(task.copy(id = id), completedAt), completed)
        val pausedChild = db.subtaskDao().get(id).single()
        assertEquals(child.copy(startedAt = null, elapsedMillis = child.elapsedMillis + completedAt - requireNotNull(child.startedAt),
            countdownEndAt = null, countdownMillis = (requireNotNull(child.countdownEndAt) - completedAt).coerceAtLeast(0)), pausedChild)
        assertFalse(store.toggleCompletion(book, { true }, activeCard))
        val card = activeCard.copy(isCompleted = true)

        assertFalse(store.toggleCompletion(book, { true }, card, true, UUID.randomUUID().toString()))
        assertTrue(db.noteDao().getById(id)!!.isCompleted)
        assertTrue(store.toggleCompletion(book, { true }, card, true, target))
        val reopened = db.noteDao().getById(id)!!
        assertEquals(completed.copy(isCompleted = false, taskCompletedAt = null, updatedAt = reopened.updatedAt), reopened)
        assertEquals(pausedChild, db.subtaskDao().get(id).single())
        assertFalse(store.toggleCompletion(book, { true }, card, true, null))
        val saved = (BoardPayloads.decode(db.objectBoardDao().get(book.id)!!.payload) as BoardPayload.Editable).board
        assertEquals(target, saved.visibleColumnId(card.syncId))
    }

    private suspend fun notebook(): NotebookEntity =
        NotebookEntity(name = "Школа · Юбилейная, 3", dirty = false, updatedAt = 100)
            .let { it.copy(id = db.notebookDao().upsert(it)) }

    private fun addColumn(name: String): ObjectBoard =
        ObjectBoard().putColumn(
            BoardColumn(UUID.randomUUID().toString(), name, 0, BoardRevision(1, UUID.randomUUID().toString()))
        )
}
