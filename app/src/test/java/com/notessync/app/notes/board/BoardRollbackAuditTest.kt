package com.notessync.app.notes.board

import android.app.Application
import androidx.room.withTransaction
import com.notessync.app.data.board.ObjectBoardStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.entity.ObjectBoardEntity
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.data.subtasks.replaceSubtasks
import com.notessync.app.notes.subtasks.Subtask
import com.notessync.app.security.ProtectionSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
class BoardRollbackAuditTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val db get() = AppDatabase.get(app)

    @Before fun create() {
        AppDatabase.closeInstance()
        app.deleteDatabase("notessync.db")
        ProtectionSession.lockAll()
    }

    @After fun close() {
        ProtectionSession.lockAll()
        AppDatabase.closeInstance()
    }

    @Test fun failedBoardPlacementRollsBackTheDuplicateAndItsChildren() = runBlocking {
        val owner = NotebookEntity(name = "Rollback site").let { it.copy(id = db.notebookDao().upsert(it)) }
        val source = NoteEntity(notebookId = owner.id, title = "Original task", content = "Original text", isTask = true)
            .let { it.copy(id = db.noteDao().upsert(it)) }
        val rawBytes = "Existing document bytes".encodeToByteArray()
        val photo = File(app.filesDir, "attachments/rollback-test").apply { parentFile!!.mkdirs(); writeBytes(rawBytes) }
        db.attachmentDao().upsert(AttachmentEntity(noteId = source.id, filePath = photo.absolutePath,
            mimeType = "application/pdf", sizeBytes = rawBytes.size.toLong()))
        val sourceAttachments = db.attachmentDao().getByNoteId(source.id)
        db.withTransaction { replaceSubtasks(db, source.id, listOf(Subtask("existing-child", "Open subtask"))) }
        val sourceSubtasks = db.subtaskDao().get(source.id)
        val board = ObjectBoardEntity(owner.id, BoardPayloads.encode(ObjectBoard()))
        db.objectBoardDao().put(board)
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER reject_board_move BEFORE UPDATE ON object_boards " +
            "BEGIN SELECT RAISE(ABORT, 'board-placement-audit'); END")

        val store = ObjectBoardStore(app, db)
        val entry = NoteCardEntry(id = source.id, syncId = source.syncId, isTask = true)
        assertTrue(runCatching { store.duplicate(owner, { true }, entry) }.isFailure)
        assertEquals(listOf(source), db.noteDao().observeAll().first())
        assertEquals(sourceAttachments, db.attachmentDao().getByNoteId(source.id))
        assertEquals(listOf(photo.absolutePath), db.attachmentDao().getFilePaths())
        assertEquals(sourceSubtasks, db.subtaskDao().get(source.id))
        assertEquals(1L, db.subtaskDao().countAll())
        assertEquals(board, db.objectBoardDao().get(owner.id))
        assertArrayEquals(rawBytes, photo.readBytes())
    }
}
