package com.notessync.app.notes.board

import android.app.Application
import com.notessync.app.data.board.ObjectBoardStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.entity.ObjectBoardEntity
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.security.ProtectionSession
import com.notessync.app.sync.android.RoomSyncDataSource
import com.notessync.app.sync.core.Hashing
import com.notessync.app.sync.protocol.AttachmentDto
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
class BoardAttachmentIsolationAuditTest {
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

    private suspend fun duplicatedFile(): Triple<NoteEntity, AttachmentEntity, String> {
        val (owner, source) = taskOnBoard()
        val file = File(app.filesDir, "attachments/${java.util.UUID.randomUUID()}")
        file.parentFile?.mkdirs()
        file.writeBytes(originalBytes)
        // A synchronized attachment's canonical filename is its original UUID.
        val attachment = AttachmentEntity(syncId = file.name, noteId = source.id,
            filePath = file.absolutePath, mimeType = "application/pdf", sizeBytes = originalBytes.size.toLong())
        db.attachmentDao().upsert(attachment)
        assertTrue(ObjectBoardStore(app, db).duplicate(owner, { true },
            NoteCardEntry(id = source.id, syncId = source.syncId, isTask = true)))
        val peer = RoomSyncDataSource(app, db)
        val copied = peer.getChangesSince(0).notes.single { it.syncId != source.syncId }.attachments.single()
        assertNotEquals(attachment.syncId, copied.syncId)
        assertEquals(file.absolutePath, db.attachmentDao().getBySyncId(copied.syncId)!!.filePath)
        return Triple(source, attachment, copied.syncId)
    }

    private val originalBytes = "Original board attachment".encodeToByteArray()
    private val incoming = "Updated attachment on the paired device".encodeToByteArray()

    @Test fun updatingTheOriginalUuidNamedFileKeepsTheDuplicateIndependent() = runBlocking {
        val (source, original, copyId) = duplicatedFile()
        val peer = RoomSyncDataSource(app, db)
        val update = AttachmentDto(original.syncId, source.syncId, original.mimeType,
            incoming.size.toLong(), Hashing.sha256Hex(incoming))
        peer.writeAttachmentBytes(update, incoming)
        assertArrayEquals(incoming, peer.readAttachmentBytes(original.syncId))
        assertArrayEquals(originalBytes, peer.readAttachmentBytes(copyId))
        assertNotEquals(db.attachmentDao().getBySyncId(original.syncId)!!.filePath,
            db.attachmentDao().getBySyncId(copyId)!!.filePath)
    }

    @Test fun failedPathCommitLeavesBothAttachmentFilesAndMetadataIntact() = runBlocking {
        val (source, original, copyId) = duplicatedFile()
        val previous = db.attachmentDao().getBySyncId(original.syncId)!!
        val duplicate = db.attachmentDao().getBySyncId(copyId)!!
        val directory = File(app.filesDir, "attachments")
        val initialFiles = directory.listFiles().orEmpty().filter(File::isFile).map { it.name }.sorted()
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER reject_attachment_file_update BEFORE UPDATE OF filePath ON attachments BEGIN SELECT RAISE(ABORT, 'fixture cannot commit attachment'); END")
        val peer = RoomSyncDataSource(app, db)
        val update = AttachmentDto(original.syncId, source.syncId, original.mimeType,
            incoming.size.toLong(), Hashing.sha256Hex(incoming))
        val outcome = runCatching { peer.writeAttachmentBytes(update, incoming) }
        assertTrue(outcome.isFailure)
        assertEquals(previous, db.attachmentDao().getBySyncId(original.syncId))
        assertEquals(duplicate, db.attachmentDao().getBySyncId(copyId))
        assertArrayEquals(originalBytes, peer.readAttachmentBytes(original.syncId))
        assertArrayEquals(originalBytes, peer.readAttachmentBytes(copyId))
        assertEquals(initialFiles, directory.listFiles().orEmpty().filter(File::isFile).map { it.name }.sorted())
        assertTrue(File(directory, ".sync-incoming").listFiles().orEmpty().isEmpty())
    }

    private suspend fun taskOnBoard(): Pair<NotebookEntity, NoteEntity> {
        val owner = NotebookEntity(name = "Audit board").let { it.copy(id = db.notebookDao().upsert(it)) }
        val note = NoteEntity(notebookId = owner.id, title = "Audit task", isTask = true)
            .let { it.copy(id = db.noteDao().upsert(it)) }
        db.objectBoardDao().put(ObjectBoardEntity(owner.id, BoardPayloads.encode(ObjectBoard())))
        return owner to note
    }
}
