package com.notessync.app.data.board

import android.app.Application
import android.net.Uri
import com.notessync.app.data.backup.EncryptedBackupFixture
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.notes.board.BoardColumn
import com.notessync.app.notes.board.BoardColumnRole
import com.notessync.app.notes.board.BoardTemplateColumn
import com.notessync.app.data.local.model.NoteCardEntry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
class WorkspaceBackupTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Before fun setUp() {
        AppDatabase.closeInstance()
        app.deleteDatabase("notessync.db")
    }

    @After fun tearDown() = AppDatabase.closeInstance()

    @Test fun encryptedBackupRestoresObjectsAssignmentsTemplatesAndStageFacts() = runBlocking {
        val db = AppDatabase.get(app)
        val seed = NotebookEntity(name = "Работа")
        val notebook = seed.copy(id = db.notebookDao().upsert(seed))
        val task = NoteEntity(notebookId = notebook.id, title = "Комплект документов", isTask = true)
        val noteId = db.noteDao().upsert(task)
        val objects = NotebookObjectStore(app, db)
        assertTrue(objects.setMode(notebook, true) { true })
        val item = requireNotNull(objects.create(notebook, "Школа") { true })
        assertTrue(objects.move(notebook, noteId, task.syncId, item.id) { true })

        val stage = UUID.randomUUID().toString()
        val boardStore = ObjectBoardStore(app, db)
        assertTrue(boardStore.edit(notebook, { true }, objectId = item.id) { board, revision ->
            board.putColumn(BoardColumn(stage, "Сдано", 0, revision, role = BoardColumnRole.HANDOVER))
                .placeAtEnd(task.syncId, stage, revision)
        })
        val card = NoteCardEntry(id = noteId, syncId = task.syncId, isTask = true)
        assertTrue(boardStore.saveFact(notebook, { true }, card, item.id, stage, null, 20791, "Технадзор", "№ 17 🏫"))
        val fact = requireNotNull(db.boardStageFactDao().get(notebook.id, item.id, task.syncId, stage))
        val templates = BoardTemplateStore(app, db)
        val columns = listOf(BoardTemplateColumn(UUID.randomUUID().toString(), "Очередь", BoardColumnRole.QUEUE))
        assertTrue(templates.save(null, "Мой порядок", columns) { true })
        val savedBoard = requireNotNull(db.notebookObjectDao().get(notebook.id, item.id)?.boardPayload)

        val bytes = ByteArrayOutputStream()
        EncryptedBackupFixture.createBackup(app, bytes)
        val file = File(app.cacheDir, "workspace-restore.nls").apply { writeBytes(bytes.toByteArray()) }
        db.boardStageFactDao().deleteForNote(task.syncId)
        assertTrue(objects.move(notebook, noteId, task.syncId, null) { true })
        assertTrue(objects.setMode(notebook, false) { true })

        assertTrue(EncryptedBackupFixture.restore(app, Uri.fromFile(file)).isSuccess)
        val restored = AppDatabase.get(app)
        assertTrue(restored.notebookObjectDao().isMember(notebook.id, task.syncId, item.id))
        assertEquals(savedBoard, restored.notebookObjectDao().get(notebook.id, item.id)?.boardPayload)
        assertEquals(fact, restored.boardStageFactDao().get(notebook.id, item.id, task.syncId, stage))
        assertEquals(columns, BoardTemplateStore(app, restored).observe().first().single().columns)
    }
}
