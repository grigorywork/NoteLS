package com.notessync.app.sync

import android.app.Application
import android.content.ContextWrapper
import androidx.room.Room
import androidx.room.withTransaction
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.*
import com.notessync.app.sync.android.RoomSyncDataSource
import com.notessync.app.sync.core.Hashing
import com.notessync.app.sync.core.SyncLimits
import com.notessync.app.sync.protocol.AttachmentDto
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.NoteDto
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class StreamingRoomTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var db: AppDatabase
    private lateinit var files: File
    private lateinit var context: ContextWrapper
    private val queries = ConcurrentLinkedQueue<String>()
    @Before fun before() {
        files = File(app.cacheDir, "stream-room-${UUID.randomUUID()}").apply { mkdirs() }
        context = object : ContextWrapper(app) { override fun getFilesDir() = files; override fun getApplicationContext() = this }
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .setQueryCallback({ sql, _ -> queries.add(sql) }, Executor { it.run() }).build()
    }
    @After fun after() { db.close(); files.deleteRecursively() }
    private suspend fun parent(): NoteEntity = NoteEntity().let { it.copy(id = db.noteDao().upsert(it)) }
    private fun meta(note: NoteEntity, bytes: ByteArray, id: String = UUID.randomUUID().toString()) =
        AttachmentDto(id, note.syncId, "audio/mp4", bytes.size.toLong(), Hashing.sha256Hex(bytes))
    private fun incoming() = File(files, "attachments/.sync-incoming")

    @Test fun `paged snapshot preserves metadata without acknowledging a late edit`() = runBlocking {
        val dao = db.noteDao()
        val book = db.notebookDao().upsert(NotebookEntity(syncId = "book", name = "Work", updatedAt = 1))
        val modified = NoteEntity(syncId = "edited", content = "Original", notebookId = book, updatedAt = 2L)
        val modifiedId = dao.upsert(modified)
        val body = "Длинная заметка ".repeat(5_000)
        repeat(40) { index -> dao.upsert(NoteEntity(syncId = "note-$index", content = body, notebookId = book, updatedAt = 2L)) }
        val source = RoomSyncDataSource(context, db)
        val titles = mutableListOf<String>()
        var batches = 0
        source.visitChangesSince(Long.MIN_VALUE) { page ->
            if (batches++ == 0) {
                assertEquals("book", page.notebooks.single().syncId)
                assertTrue(page.notes.isEmpty())
                dao.update(modified.copy(id = modifiedId, content = "Changed locally", updatedAt = 3L))
            } else {
                assertTrue(page.notes.size <= 32)
                assertTrue(page.notes.all { it.content == body && it.notebookSyncId == "book" })
                titles.addAll(page.notes.map { it.syncId })
            }
        }
        assertTrue(batches >= 3)
        assertEquals((0 until 40).map { "note-$it" }, titles)
        assertEquals("Changed locally", dao.getById(modifiedId)!!.content)
    }

    @Test fun `disk receiver stages bytes privately and atomically publishes only verified content`() = runBlocking {
        val note = parent(); val block = ByteArray(64 * 1024) { (it % 251).toByte() }; val blocks = 65
        val digest = MessageDigest.getInstance("SHA-256"); repeat(blocks) { digest.update(block) }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        val meta = meta(note, byteArrayOf()).copy(sizeBytes = blocks.toLong() * block.size, sha256 = sha)
        val target = File(files, "attachments/${meta.syncId}").apply { parentFile!!.mkdirs(); writeText("old") }
        val rowId = db.attachmentDao().upsert(AttachmentEntity(noteId = note.id, syncId = meta.syncId,
            filePath = target.path, mimeType = meta.mimeType, sizeBytes = 3))
        val stale = File(incoming().apply { mkdirs() }, "receive-abandoned.tmp").apply { writeText("stale"); setLastModified(1L) }
        val recent = File(incoming(), "receive-recent.tmp").apply { writeText("recent"); setLastModified(System.currentTimeMillis()) }
        val source = RoomSyncDataSource(context, db)
        source.receiveAttachment(meta).use { sink ->
            repeat(blocks) { sink.output.write(block) }
            assertEquals("old", target.readText()); assertEquals(3L, db.attachmentDao().getBySyncId(meta.syncId)!!.sizeBytes)
            assertFalse(stale.exists()); assertTrue(recent.exists())
            sink.commit()
        }
        val row = db.attachmentDao().getBySyncId(meta.syncId)!!
        val published = File(row.filePath)
        assertNotEquals(target, published)
        assertFalse(target.exists())
        assertEquals(meta.sizeBytes, published.length())
        assertEquals(meta.sha256, published.inputStream().use { Hashing.sha256Hex(it) })
        assertEquals(rowId, row.id); assertEquals(meta.sizeBytes, row.sizeBytes); assertEquals(1L, row.previewRevision)
        assertEquals(listOf(recent.name), incoming().listFiles()!!.map { it.name })
        source.openAttachment(meta.syncId)!!.use { assertEquals(meta.sizeBytes, it.sizeBytes); assertEquals(meta.sha256, Hashing.sha256Hex(it.input)) }
    }

    @Test fun `interrupted attachment retry keeps a newer local title and never exports an accidental deletion`() = runBlocking {
        val bytes = byteArrayOf(2, 4, 6)
        val note = NoteEntity(syncId = UUID.randomUUID().toString())
        val attachment = meta(note, bytes).copy(mimeType = "application/pdf", displayName = "Fixture.pdf")
        val remote = NoteDto(note.syncId, "Original title", "Body", false, false, 1, 100, attachments = listOf(attachment))
        val snapshot = ChangeSet(notes = listOf(remote))
        val source = RoomSyncDataSource(context, db)
        assertEquals(listOf(attachment), source.applyChanges(snapshot).missingAttachments)
        source.receiveAttachment(attachment).use { it.output.write(bytes[0].toInt()) }
        val local = requireNotNull(db.noteDao().getBySyncId(note.syncId)).copy(title = "Local title", updatedAt = 200, dirty = true)
        db.noteDao().update(local)
        assertTrue(source.getChangesSince(Long.MIN_VALUE).notes.isEmpty())
        source.visitChangesSince(Long.MIN_VALUE) { assertTrue(it.notes.isEmpty()) }

        val different = attachment.copy(sha256 = Hashing.sha256Hex(byteArrayOf(1, 3, 5)))
        assertTrue(source.applyChanges(ChangeSet(notes = listOf(remote.copy(attachments = listOf(different))))).missingAttachments.isEmpty())
        val retry = source.applyChanges(snapshot)
        assertEquals(0, retry.appliedNotes)
        assertEquals(listOf(attachment), retry.missingAttachments)
        source.receiveAttachment(retry.missingAttachments.single()).use { it.output.write(bytes); it.commit() }
        assertEquals(local, db.noteDao().getById(local.id))
        val exported = source.getChangesSince(Long.MIN_VALUE).notes.single()
        assertEquals(local.title, exported.title)
        assertEquals(attachment.sha256, exported.attachments.single().sha256)
        val row = db.attachmentDao().getByNoteId(local.id).single()
        assertArrayEquals(bytes, File(row.filePath).readBytes())

        db.attachmentDao().deleteById(row.id)
        assertTrue(source.applyChanges(snapshot).missingAttachments.isEmpty())
        assertTrue(source.getChangesSince(Long.MIN_VALUE).notes.single().attachments.isEmpty())
    }

    @Test fun `failed attachment row commit preserves the previous file and cleans its sibling`() = runBlocking {
        val note = parent()
        val bytes = byteArrayOf(1, 2, 3)
        val attachment = meta(note, bytes)
        val prior = File(files, "attachments/${attachment.syncId}").apply { parentFile!!.mkdirs(); writeText("old") }
        val row = AttachmentEntity(noteId = note.id, syncId = attachment.syncId, filePath = prior.absolutePath,
            mimeType = attachment.mimeType, sizeBytes = 3).let { it.copy(id = db.attachmentDao().upsert(it)) }
        db.openHelper.writableDatabase.execSQL("""CREATE TRIGGER reject_receive BEFORE UPDATE OF filePath ON attachments
            BEGIN SELECT RAISE(ABORT, 'fixture rejects attachment publication'); END""")
        val source = RoomSyncDataSource(context, db)
        assertTrue(runCatching { source.receiveAttachment(attachment).use { it.output.write(bytes); it.commit() } }.isFailure)
        assertEquals(row, db.attachmentDao().getBySyncId(row.syncId))
        assertEquals("old", prior.readText())
        assertEquals(listOf(prior.name), prior.parentFile!!.listFiles()!!.filter(File::isFile).map(File::getName))
        assertTrue(incoming().listFiles().orEmpty().isEmpty())
    }

    @Test fun `interrupted same size replacement exports only the checksum accepted in note metadata`() = runBlocking {
        val before = NoteEntity(title = "Before", updatedAt = 50, dirty = false)
        val note = before.copy(id = db.noteDao().upsert(before))
        val oldBytes = byteArrayOf(1, 3, 5)
        val newBytes = byteArrayOf(2, 4, 6)
        val oldAttachment = meta(note, oldBytes).copy(mimeType = "application/pdf", displayName = "Fixture.pdf")
        val replacement = oldAttachment.copy(sha256 = Hashing.sha256Hex(newBytes))
        val prior = File(files, "attachments/${oldAttachment.syncId}").apply { parentFile!!.mkdirs(); writeBytes(oldBytes) }
        val row = AttachmentEntity(noteId = note.id, syncId = oldAttachment.syncId, filePath = prior.path,
            mimeType = oldAttachment.mimeType, sizeBytes = oldAttachment.sizeBytes, displayName = oldAttachment.displayName)
        db.attachmentDao().upsert(row)

        val source = RoomSyncDataSource(context, db)
        val offered = source.getChangesSince(Long.MIN_VALUE).notes.single()
        assertEquals(oldAttachment.sha256, offered.attachments.single().sha256)
        val remote = offered.copy(title = "Replacement", updatedAt = 100, attachments = listOf(replacement))
        val snapshot = ChangeSet(notes = listOf(remote))
        val firstRequest = source.applyChanges(snapshot).missingAttachments.single()
        source.receiveAttachment(firstRequest).use { it.output.write(newBytes[0].toInt()) }

        val awaiting = requireNotNull(db.attachmentDao().getBySyncId(row.syncId))
        assertEquals(prior.path, awaiting.filePath)
        assertEquals(replacement.sha256, awaiting.expectedSyncSha256)
        assertArrayEquals(oldBytes, prior.readBytes())
        assertFalse(source.hasAttachmentBytes(row.syncId))
        assertNull(source.readAttachmentBytes(row.syncId))
        assertNull(source.openAttachment(row.syncId))

        val resumed = RoomSyncDataSource(context, db)
        val wrongReplay = remote.copy(attachments = listOf(oldAttachment))
        assertTrue(resumed.applyChanges(ChangeSet(notes = listOf(wrongReplay))).missingAttachments.isEmpty())
        assertTrue(resumed.getChangesSince(Long.MIN_VALUE).notes.isEmpty())
        resumed.visitChangesSince(Long.MIN_VALUE) { assertTrue(it.notes.isEmpty()) }

        val localEdit = requireNotNull(db.noteDao().getById(note.id))
            .copy(title = "Local edit", updatedAt = 200, dirty = true)
        db.noteDao().update(localEdit)
        assertTrue(resumed.applyChanges(ChangeSet(notes = listOf(wrongReplay))).missingAttachments.isEmpty())
        val retry = resumed.applyChanges(snapshot)
        assertEquals(0, retry.appliedNotes)
        assertEquals(listOf(replacement), retry.missingAttachments)
        resumed.receiveAttachment(retry.missingAttachments.single()).use { it.output.write(newBytes); it.commit() }

        val published = requireNotNull(db.attachmentDao().getBySyncId(row.syncId))
        assertEquals(replacement.sha256, published.expectedSyncSha256)
        assertNotEquals(awaiting.filePath, published.filePath)
        assertFalse(prior.exists())
        assertEquals(localEdit, db.noteDao().getById(note.id))
        assertTrue(resumed.hasAttachmentBytes(row.syncId))
        assertArrayEquals(newBytes, resumed.readAttachmentBytes(row.syncId))
        resumed.openAttachment(row.syncId)!!.use { assertArrayEquals(newBytes, it.input.readBytes()) }
        val exported = resumed.getChangesSince(Long.MIN_VALUE).notes.single()
        assertEquals(localEdit.title, exported.title)
        assertEquals(replacement.sha256, exported.attachments.single().sha256)
        assertTrue(resumed.applyChanges(snapshot).missingAttachments.isEmpty())
    }

    @Test fun `older placeholder recovers after migration even with a newer local note`() = runBlocking {
        val before = NoteEntity(title = "Newer local title", updatedAt = 200, dirty = true)
        val note = before.copy(id = db.noteDao().upsert(before))
        val bytes = byteArrayOf(2, 4, 6)
        val attachment = meta(note, bytes)
        val placeholder = File(files, "attachments/await-${attachment.syncId}-${attachment.sha256}")
        db.attachmentDao().upsert(AttachmentEntity(noteId = note.id, syncId = attachment.syncId,
            filePath = placeholder.absolutePath, mimeType = attachment.mimeType, sizeBytes = attachment.sizeBytes))
        val old = NoteDto(note.syncId, "Original", "", false, false, 1, 100, attachments = listOf(attachment))

        val resumed = RoomSyncDataSource(context, db)
        val request = resumed.applyChanges(ChangeSet(notes = listOf(old))).missingAttachments.single()
        resumed.receiveAttachment(request).use { it.output.write(bytes); it.commit() }

        assertEquals(note, db.noteDao().getById(note.id))
        assertEquals(attachment.sha256, db.attachmentDao().getBySyncId(attachment.syncId)!!.expectedSyncSha256)
        assertArrayEquals(bytes, resumed.readAttachmentBytes(attachment.syncId))
    }

    @Test fun `queued retry cannot adopt a same-sized replacement before the stream opens`() = runBlocking {
        val bytes = byteArrayOf(2, 4, 6)
        val attachment = meta(NoteEntity(), bytes)
        val remote = NoteDto(attachment.noteSyncId, "Original", "", false, false, 1, 100, attachments = listOf(attachment))
        val snapshot = ChangeSet(notes = listOf(remote))
        val source = RoomSyncDataSource(context, db)
        source.applyChanges(snapshot)
        val note = requireNotNull(db.noteDao().getBySyncId(remote.syncId))
        db.noteDao().update(note.copy(title = "Local edit", updatedAt = 200))
        val request = source.applyChanges(snapshot).missingAttachments.single()
        val original = requireNotNull(db.attachmentDao().getBySyncId(attachment.syncId))
        val newer = byteArrayOf(1, 3, 5)
        val path = File(files, "attachments/${attachment.syncId}").apply { parentFile!!.mkdirs(); writeBytes(newer) }
        val current = original.copy(filePath = path.absolutePath, previewRevision = 1)
        db.attachmentDao().upsert(current)

        source.receiveAttachment(request).use { it.output.write(bytes); it.commit() }
        assertEquals(current, db.attachmentDao().getBySyncId(attachment.syncId))
        assertArrayEquals(newer, path.readBytes())
        assertTrue(incoming().listFiles().orEmpty().isEmpty())
    }

    @Test fun `an unnamed legacy attachment is offered even when its stored size is only a hint`() = runBlocking {
        val note = parent()
        val bytes = byteArrayOf(1, 3, 5)
        val id = UUID.randomUUID().toString()
        val file = File(files, "attachments/$id").apply { parentFile!!.mkdirs(); writeBytes(bytes) }
        db.attachmentDao().upsert(AttachmentEntity(syncId = id, noteId = note.id, filePath = file.absolutePath,
            mimeType = "image/jpeg", sizeBytes = 1))

        val sent = RoomSyncDataSource(context, db).getChangesSince(Long.MIN_VALUE).notes.single().attachments.single()
        assertEquals(bytes.size.toLong(), sent.sizeBytes)
        assertEquals(Hashing.sha256Hex(bytes), sent.sha256)
        assertNull(sent.displayName)
    }
    @Test fun `bad aborted oversized and purged stream writes preserve the previous file and clean staging`() = runBlocking {
        val note = parent(); val bytes = byteArrayOf(1, 2, 3); val meta = meta(note, bytes)
        val target = File(files, "attachments/${meta.syncId}").apply { parentFile!!.mkdirs(); writeText("old") }
        db.attachmentDao().upsert(AttachmentEntity(noteId = note.id, syncId = meta.syncId, filePath = target.path, mimeType = meta.mimeType, sizeBytes = 3))
        val source = RoomSyncDataSource(context, db)
        for (bad in listOf(byteArrayOf(1), byteArrayOf(9, 9, 9), byteArrayOf(1, 2, 3, 4))) {
            assertTrue(runCatching { source.receiveAttachment(meta).use { it.output.write(bad); it.commit() } }.isFailure)
            assertEquals("old", target.readText()); assertTrue(incoming().listFiles().orEmpty().isEmpty())
        }
        source.receiveAttachment(meta).use { it.output.write(1) } // Session cancellation/EOF closes without commit.
        assertEquals("old", target.readText()); assertTrue(incoming().listFiles().orEmpty().isEmpty())
        assertTrue(runCatching { source.receiveAttachment(meta.copy(sizeBytes = SyncLimits.ATTACHMENT_BYTES + 1)) }.isFailure)
        val other = parent()
        source.receiveAttachment(meta.copy(noteSyncId = other.syncId)).use { sink -> sink.output.write(bytes); sink.commit() }
        assertEquals("old", target.readText()); assertTrue(incoming().listFiles().orEmpty().isEmpty())
        source.receiveAttachment(meta).use { sink ->
            sink.output.write(bytes)
            db.noteDao().update(note.copy(isPurged = true))
            sink.commit()
        }
        assertEquals("old", target.readText()); assertTrue(incoming().listFiles().orEmpty().isEmpty())
        assertEquals(0L, db.attachmentDao().getBySyncId(meta.syncId)!!.previewRevision)
    }
    @Test fun `SQL metadata snapshot batches relations and hashes after releasing its transaction`() = runBlocking {
        val count = 451; val special = setOf(0, 199, 200, 450)
        val expected = mutableMapOf<String, Pair<String, String?>>()
        val expectedInk = mutableMapOf<String,String>()
        val ink = com.notessync.app.notes.drawing.Drawings.encode(com.notessync.app.notes.drawing.DrawingState(
            com.notessync.app.notes.drawing.InkDocument(strokes=listOf(com.notessync.app.notes.drawing.InkStroke("snapshot",listOf(
                com.notessync.app.notes.drawing.InkPoint(100,200),com.notessync.app.notes.drawing.InkPoint(900,1000)))))))
        val bytes = byteArrayOf(4, 5, 6); val hash = Hashing.sha256Hex(bytes)
        db.withTransaction {
            val book = db.notebookDao().upsert(NotebookEntity(name = "Stable book", syncId = "book", dirty = false, updatedAt = 1))
            val tag = db.tagDao().insert(TagEntity(name = "Tag"))
            repeat(count) { i ->
                val note = NoteEntity(syncId = "note-$i", title = "Title $i", content = "Body $i", notebookId = if (i % 2 == 0) book else null,
                    dirty = true, updatedAt = 100)
                val id = db.noteDao().upsert(note); expected[note.syncId] = note.content to if (note.notebookId == null) null else "book"
                if (i in special) {
                    com.notessync.app.data.drawing.replaceDrawing(db,id,ink);expectedInk[note.syncId]=ink
                    db.tagDao().attachToNote(NoteTagCrossRef(id, tag))
                    val attachmentId = UUID.randomUUID().toString()
                    val file = File(files, "attachments/$attachmentId").apply { parentFile!!.mkdirs(); writeBytes(bytes) }
                    db.attachmentDao().upsert(AttachmentEntity(noteId = id, syncId = attachmentId, filePath = file.path, mimeType = "image/png", sizeBytes = bytes.size.toLong()))
                }
            }
        }
        queries.clear(); val digests = AtomicInteger()
        val peerInk="{\"version\":2,\"peer\":true}"
        val writers = Executors.newSingleThreadExecutor()
        val source = RoomSyncDataSource(context, db) { file ->
            assertFalse("Hash ran inside the SQL transaction", db.inTransaction())
            if (digests.getAndIncrement() == 0) {
                // A competing transaction must finish while hashing is paused. Checking only
                // inTransaction() on a different IO thread would miss a held Room transaction.
                writers.submit { db.runInTransaction(Runnable {
                    db.openHelper.writableDatabase.execSQL("UPDATE notes SET content = 'Concurrent', updatedAt = 200 WHERE syncId = 'note-0'")
                    db.openHelper.writableDatabase.execSQL("UPDATE note_drawings SET data = ?, byteCount = ? WHERE noteId = (SELECT id FROM notes WHERE syncId = 'note-0')",
                        arrayOf(peerInk,peerInk.toByteArray().size))
                }) }.get(5, TimeUnit.SECONDS)
            }
            file.inputStream().use { Hashing.sha256Hex(it, SyncLimits.ATTACHMENT_BYTES) }
        }
        val result = try { source.getChangesSince(10_000) } finally {
            writers.shutdownNow(); assertTrue(writers.awaitTermination(5, TimeUnit.SECONDS))
        }
        assertEquals("Concurrent", db.noteDao().getBySyncId("note-0")!!.content)
        assertTrue(result.notebooks.isEmpty()); assertEquals(count, result.notes.size); assertEquals(special.size, digests.get())
        for (note in result.notes) {
            val (body, book) = expected.getValue(note.syncId); assertEquals(body, note.content); assertEquals(book, note.notebookSyncId)
            assertEquals(expectedInk[note.syncId].orEmpty(),note.drawingData)
            if (note.syncId.removePrefix("note-").toInt() in special) {
                assertEquals(listOf("Tag"), note.tagNames); assertEquals(hash, note.attachments.single().sha256)
            } else { assertTrue(note.tagNames.isEmpty()); assertTrue(note.attachments.isEmpty()) }
        }
        val selects = queries.filter { sql ->
            val read = sql.trimStart()
            (read.startsWith("SELECT", true) || read.startsWith("WITH", true)) && !sql.contains("room_", true)
        }
        assertTrue("Per-note SQL queries: ${selects.size}", selects.size <= 12)
        val drawingSelects=selects.filter { it.contains("note_drawings",true) }
        assertEquals("Drawing must share the parent SQL snapshot, not create per-batch queries",1,drawingSelects.size)
        assertTrue(drawingSelects.single().contains("LEFT JOIN note_drawings",true))
    }
    @Test fun `older metadata never requests replacement bytes for a newer local attachment`() = runBlocking {
        val note = NoteEntity(title = "Newer", updatedAt = 200, dirty = false).let { it.copy(id = db.noteDao().upsert(it)) }
        val current = byteArrayOf(9, 9, 9); val stale = byteArrayOf(1)
        val meta = meta(note, current)
        val target = File(files, "attachments/${meta.syncId}").apply { parentFile!!.mkdirs(); writeBytes(current) }
        db.attachmentDao().upsert(AttachmentEntity(noteId = note.id, syncId = meta.syncId, filePath = target.path,
            mimeType = meta.mimeType, sizeBytes = current.size.toLong()))
        val source = RoomSyncDataSource(context, db)
        val latest = source.getChangesSince(Long.MIN_VALUE).notes.single()
        val incoming = latest.copy(title = "Older", updatedAt = 100,
            attachments = listOf(meta.copy(sizeBytes = stale.size.toLong(), sha256 = Hashing.sha256Hex(stale))))
        val result = source.applyChanges(com.notessync.app.sync.protocol.ChangeSet(notes = listOf(incoming)))
        for (missing in result.missingAttachments) source.receiveAttachment(missing).use { sink -> sink.output.write(stale); sink.commit() }
        assertEquals("Newer", db.noteDao().getById(note.id)!!.title)
        assertArrayEquals("Transfer must preserve the newer bytes", current, target.readBytes())
        assertTrue("Ignored older note must not schedule overwriting its newer file", result.missingAttachments.isEmpty())
        assertArrayEquals(current, target.readBytes())
    }

    @Test fun `a replay reads attachment ownership without decoding the local document`() = runBlocking<Unit> {
        val note = NoteEntity(content = "Большая заметка 👩🏽‍💻 ".repeat(2_000), updatedAt = 200, dirty = false)
            .let { it.copy(id = db.noteDao().upsert(it)) }
        val other = parent()
        val staleBytes = byteArrayOf(1, 2, 3)
        val neededBytes = byteArrayOf(4, 5, 6)
        val needed = meta(note, neededBytes)
        val wrongOwner = meta(note, neededBytes)
        val matches = meta(note, staleBytes)
        val byId = listOf(needed to note.id, wrongOwner to other.id, matches to note.id)
        for ((file, owner) in byId) {
            val stored = File(files, "attachments/${file.syncId}").apply { parentFile!!.mkdirs(); writeBytes(staleBytes) }
            db.attachmentDao().upsert(AttachmentEntity(noteId = owner, syncId = file.syncId,
                filePath = stored.path, mimeType = file.mimeType, sizeBytes = file.sizeBytes))
        }
        val digestReads = AtomicInteger()
        val source = RoomSyncDataSource(context, db) { file ->
            assertFalse("File hashing must stay outside the Room transaction", db.inTransaction())
            digestReads.incrementAndGet()
            file.inputStream().use { Hashing.sha256Hex(it) }
        }
        val sent = source.getChangesSince(Long.MIN_VALUE).notes.single { it.syncId == note.syncId }
        val replay = ChangeSet(notes = listOf(sent.copy(attachments = listOf(needed, wrongOwner, matches))))
        queries.clear()
        digestReads.set(0)
        val applied = source.applyChanges(replay)
        assertEquals(0, applied.appliedNotes)
        assertEquals(listOf(needed), applied.missingAttachments)
        assertEquals(2, digestReads.get())
        assertTrue("The replay decoded a full note", queries.none { it.contains("fragmentIndex", ignoreCase = true) })
        assertEquals(note, db.noteDao().getById(note.id))
    }

}
