package com.notessync.app.sync

import com.notessync.app.sync.core.MAX_BATCHED_CHANGES_BYTES
import com.notessync.app.sync.core.SyncException
import com.notessync.app.sync.core.SyncSession
import com.notessync.app.sync.core.sendBatchedChanges
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.FrameTransport
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.sync.protocol.SyncMessage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream
import java.util.Enumeration
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SyncTransferBudgetAuditTest {
    private val unicodeBody = "雪".repeat(165_000)
    private val notes = List(144) { index ->
        NoteDto("large-audit-$index", "Note $index", unicodeBody, false, false, 1, 2)
    }

    @Test fun `large snapshot is rejected while all already sent frames fit the original budget`() = runBlocking<Unit> {
        val output = CountingOutput()
        val transport = FrameTransport(ByteArrayInputStream(byteArrayOf()), output)
        val result = runCatching { sendBatchedChanges(transport, ChangeSet(notes = notes)) }
        val failure = result.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertEquals("Sync changes are too large", failure!!.message)
        assertEquals(output.bytes, transport.bytesSent.get())
        assertTrue(transport.bytesSent.get() in 1L..MAX_BATCHED_CHANGES_BYTES)
        println("SYNC_BUDGET outgoing_wire_bytes=${output.bytes} attempted_text_bytes=${notes.size * unicodeBody.encodeToByteArray().size}")
    }

    @Test fun `receiver keeps a full metadata snapshot from being applied when the peer breaches the phase budget`() = runBlocking<Unit> {
        val source = FakeSyncDataSource()
        val messages = sequence {
            yield(SyncMessage.Hello("peer", "Other device", batchedChanges = true))
            for (batch in notes.chunked(8)) yield(SyncMessage.Changes(ChangeSet(notes = batch)))
            yield(SyncMessage.ChangesDone)
        }
        val inputs = messages.map { message ->
            val bytes = ByteArrayOutputStream()
            FrameTransport(ByteArrayInputStream(byteArrayOf()), bytes).sendMessage(message)
            ByteArrayInputStream(bytes.toByteArray()) as InputStream
        }.iterator()
        val sourceFrames = object : Enumeration<InputStream> {
            override fun hasMoreElements() = inputs.hasNext()
            override fun nextElement() = inputs.next()
        }
        SequenceInputStream(sourceFrames).use { peer ->
            val output = CountingOutput()
            val session = SyncSession(FrameTransport(peer, output), source, "local", "Audit", { Long.MIN_VALUE })
            val failure = runCatching { session.runAsClient() }.exceptionOrNull()
            assertTrue(failure is SyncException)
        }
        assertTrue(source.notes.isEmpty())
    }

    private class CountingOutput : OutputStream() {
        var bytes = 0L
            private set

        override fun write(b: Int) { bytes++ }
        override fun write(b: ByteArray, off: Int, len: Int) { bytes += len }
    }
}
