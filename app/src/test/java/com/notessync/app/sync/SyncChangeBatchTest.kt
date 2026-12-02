package com.notessync.app.sync

import com.notessync.app.sync.core.SyncException
import com.notessync.app.sync.core.SyncSession
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.FrameTransport
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.sync.protocol.NotebookDto
import com.notessync.app.sync.protocol.SyncMessage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncChangeBatchTest {
    private val unicodeBody = "雪".repeat(165_000)
    private val book = NotebookDto("book", "Documents", deleted = false, updatedAt = 1)

    private fun note(index: Int, body: String = unicodeBody) = NoteDto(
        syncId = "note-$index", title = "Title $index", content = body, favorite = false, deleted = false,
        createdAt = 1, updatedAt = 1, notebookSyncId = book.syncId
    )

    @Test fun `negotiated frames use a UTF-8 byte budget and preserve metadata and order`() {
        val source = FakeSyncDataSource()
        val notes = List(12) { note(it) }
        source.putLocal(book)
        notes.forEach { source.putLocal(it) }

        val sent = completedSync(source, batched = true).filterIsInstance<SyncMessage.Changes>()
        assertTrue(sent.size > 1)
        assertEquals(listOf(book), sent.flatMap { it.set.notebooks })
        assertEquals(notes, sent.flatMap { it.set.notes })
        assertTrue(sent.all { SyncMessage.encode(it).size <= 4 * 1024 * 1024 })
    }

    @Test fun `a peer without batching receives one original changes frame`() {
        val source = FakeSyncDataSource()
        val notes = List(12) { note(it) }
        notes.forEach { source.putLocal(it) }
        val sent = completedSync(source, batched = false).filterIsInstance<SyncMessage.Changes>()
        assertEquals(notes, sent.single().set.notes)
    }

    @Test fun `completed batches reach the source together and an interrupted batch does not apply`() {
        val notes = List(2) { note(it, "Body $it") }
        val partial = listOf(
            SyncMessage.Hello("peer", "Other device", batchedChanges = true),
            SyncMessage.Changes(ChangeSet(notebooks = listOf(book), notes = listOf(notes.first()))),
            SyncMessage.Changes(ChangeSet(notes = listOf(notes.last())))
        )
        val disconnected = FakeSyncDataSource()
        assertThrows(SyncException::class.java) { runClient(disconnected, partial) }
        assertTrue(disconnected.notes.isEmpty())
        assertTrue(disconnected.notebooks.isEmpty())

        val completed = FakeSyncDataSource()
        runClient(completed, partial + endOfSession())
        assertEquals(listOf(book), completed.notebooks.values.toList())
        assertEquals(notes, completed.notes.values.toList())
    }

    private fun endOfSession() = listOf(SyncMessage.ChangesDone, SyncMessage.ChangesDone, SyncMessage.Done(0, 0, 0, 0))

    private fun completedSync(source: FakeSyncDataSource, batched: Boolean): List<SyncMessage> = runClient(source, listOf(
        SyncMessage.Hello("peer", "Other device", batchedChanges = batched), SyncMessage.Changes(ChangeSet())
    ) + endOfSession())

    private fun runClient(source: FakeSyncDataSource, incoming: List<SyncMessage>): List<SyncMessage> {
        val peerBytes = ByteArrayOutputStream()
        val peer = FrameTransport(ByteArrayInputStream(byteArrayOf()), peerBytes)
        incoming.forEach(peer::sendMessage)
        val sent = ByteArrayOutputStream()
        val session = SyncSession(FrameTransport(ByteArrayInputStream(peerBytes.toByteArray()), sent), source,
            "local", "This device", { Long.MIN_VALUE })
        runBlocking { session.runAsClient() }
        val observed = FrameTransport(ByteArrayInputStream(sent.toByteArray()), ByteArrayOutputStream())
        return generateSequence { (observed.readFrame() as? FrameTransport.Frame.Message)?.message }.toList()
    }
}
