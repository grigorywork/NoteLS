package com.notessync.app.notes.board

import android.app.Application
import android.net.Uri
import com.notessync.app.data.backup.EncryptedBackupFixture
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.entity.ObjectBoardEntity
import java.io.ByteArrayOutputStream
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class BoardBackupAuditTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val db get() = AppDatabase.get(app)

    @Before fun createLibrary() {
        AppDatabase.closeInstance()
        app.deleteDatabase("notessync.db")
    }

    @After fun closeLibrary() {
        AppDatabase.closeInstance()
    }

    @Test fun anInvalidBoardInAnAuthenticatedCopyCannotReplaceTheLiveNotebook() = runBlocking {
        val owner = db.notebookDao().upsert(NotebookEntity(syncId = id(1), name = "Before live changes"))
        val note = db.noteDao().upsert(NoteEntity(syncId = id(2), title = "Before live changes", notebookId = owner))
        val column = BoardColumn(id(3), "Hold", 0, BoardRevision(1, id(4)))
        val invalid = """{"version":1,"board":{"columns":{"${id(4)}":${
            columnJson(column)
        }},"placements":{}}}"""
        db.objectBoardDao().put(ObjectBoardEntity(owner, invalid))
        val copy = ByteArrayOutputStream().use { output ->
            EncryptedBackupFixture.createBackup(app, output)
            app.cacheDir.resolve("invalid-board-synthetic.nls").apply { writeBytes(output.toByteArray()) }
        }
        try {
            val current = ObjectBoard().putColumn(column).placeAtEnd(id(2), column.id, BoardRevision(2, id(4)))
            val encoded = BoardPayloads.encode(current)
            db.objectBoardDao().put(ObjectBoardEntity(owner, encoded))
            val parent = db.notebookDao().getById(owner)!!
            db.notebookDao().update(parent.copy(name = "Current live notebook"))
            val original = db.noteDao().getById(note)!!
            db.noteDao().update(original.copy(title = "Current live note"))
            val result = EncryptedBackupFixture.restore(app, Uri.fromFile(copy))
            assertTrue(result.isFailure)
            assertEquals("Current live notebook", db.notebookDao().getById(owner)!!.name)
            assertEquals("Current live note", db.noteDao().getById(note)!!.title)
            assertEquals(encoded, db.objectBoardDao().get(owner)!!.payload)
        } finally {
            copy.delete()
        }
    }

    private fun columnJson(value: BoardColumn): String = """{"id":"${value.id}","name":"${value.name}",
        "position":${value.position},"revision":{"counter":${value.revision.counter},"replicaId":"${value.revision.replicaId}"},"deleted":false}"""

    private fun id(number: Int) = "00000000-0000-0000-0000-${number.toString().padStart(12, '0')}"
}
