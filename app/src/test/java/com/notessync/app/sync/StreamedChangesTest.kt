package com.notessync.app.sync

import com.notessync.app.sync.core.ApplyStats
import com.notessync.app.sync.core.Hashing
import com.notessync.app.sync.core.StreamedChangesDataSource
import com.notessync.app.sync.core.SyncAcknowledgements
import com.notessync.app.sync.core.SyncDataSource
import com.notessync.app.sync.core.SyncSession
import com.notessync.app.sync.crypto.PairingHandshake
import com.notessync.app.sync.protocol.AttachmentDto
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.FrameTransport
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.sync.protocol.NotebookDto
import com.notessync.app.sync.protocol.SyncMessage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StreamedChangesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun `encrypted peers exchange more than 64 MiB with attachments and late tombstones`() = runBlocking {
        val body = "ё".repeat(512 * 1024)
        val bytes = byteArrayOf(2, 4, 6)
        val file = AttachmentDto(UUID.randomUUID().toString(), "note-0", "image/png", bytes.size.toLong(),
            Hashing.sha256Hex(bytes))
        val senderStore = FakeSyncDataSource().also { it.files[file.syncId] = bytes }
        val sender = Endpoint(folder.newFolder(), senderStore) { emit ->
            emit(ChangeSet(notebooks = listOf(NotebookDto("book", "Work", false, 1))))
            repeat(68) { index ->
                val items = if (index == 0) listOf(file) else emptyList()
                emit(ChangeSet(notes = listOf(note("note-$index", body).copy(attachments = items))))
            }
            emit(ChangeSet(notes = listOf(note("tombstone", "").copy(purged = true, deleted = true))))
        }
        val receiverStore = FakeSyncDataSource()
        var applyingIncoming = false
        val receiver = Endpoint(folder.newFolder(), receiverStore) { emit ->
            assertFalse("A reply must not echo incoming notes before their files arrive", applyingIncoming)
            emit(ChangeSet())
            emit(ChangeSet(notes = listOf(note("back", "B"))))
        }
        sender.onPage = { changes, _ ->
            assertEquals("back", changes.notes.singleOrNull()?.syncId ?: "back")
            ApplyStats(appliedNotes = changes.notes.size)
        }
        receiver.onPage = { changes, purges ->
            applyingIncoming = true
            assertEquals(setOf("tombstone"), purges)
            if (changes.notes.isEmpty()) assertEquals("book", changes.notebooks.single().syncId)
            assertTrue(changes.notes.all { it.purged == true || it.content == body })
            assertTrue(changes.notes.size <= 4)
            ApplyStats(changes.notes.size, changes.notebooks.size,
                missingAttachments = changes.notes.flatMap { it.attachments })
        }

        ServerSocket(0).use { listener ->
            val server = async(Dispatchers.IO) {
                listener.accept().use { socket -> encryptedSession(socket, sender, client = false).runAsServer() }
            }
            val completed = async(Dispatchers.IO) {
                Socket("127.0.0.1", listener.localPort).use { socket ->
                    encryptedSession(socket, receiver, client = true).runAsClient()
                }
            }.await()
            val sent = server.await()
            assertTrue(completed.bytesReceived > 64L * 1024 * 1024)
            assertEquals(69, sent.sentNotes)
            assertEquals(69, completed.receivedNotes)
            assertEquals(1, sent.receivedNotes)
            assertEquals(1, completed.receivedAttachments)
            assertArrayEquals(bytes, receiverStore.files[file.syncId])
            assertEquals(69, sender.acknowledged.notes.size)
            assertEquals(listOf("book"), sender.acknowledged.notebooks.map { it.syncId })
            assertEquals(listOf("back"), receiver.acknowledged.notes.map { it.syncId })
            assertTrue(sender.changeStagingDirectory.listFiles().orEmpty().isEmpty())
            assertTrue(receiver.changeStagingDirectory.listFiles().orEmpty().isEmpty())
        }
    }

    @Test fun `duplicate files across pages and interrupted sessions never apply the staged snapshot`() = runBlocking {
        val id = UUID.randomUUID().toString()
        val first = note("first", "private data").copy(attachments = listOf(
            AttachmentDto(id, "first", "image/png", 0, Hashing.sha256Hex(byteArrayOf()))))
        val second = note("second", "more").copy(attachments = first.attachments.map { it.copy(noteSyncId = "second") })
        for (lateFrames in listOf(emptyList(), listOf(SyncMessage.Changes(ChangeSet(notes = listOf(second))), SyncMessage.ChangesDone))) {
            val output = ByteArrayOutputStream()
            val missing = ByteArrayInputStream(byteArrayOf())
            val scripted = FrameTransport(missing, output)
            scripted.sendMessage(SyncMessage.Hello("remote", "Remote", batchedChanges = true, streamedChanges = true))
            scripted.sendMessage(SyncMessage.Changes(ChangeSet()))
            scripted.sendMessage(SyncMessage.Changes(ChangeSet(notes = listOf(first))))
            lateFrames.forEach(scripted::sendMessage)
            val peer = Endpoint(folder.newFolder(), FakeSyncDataSource()) { error("Never send after an invalid snapshot") }
            peer.onPage = { _, _ -> error("Never publish an invalid snapshot") }
            val session = SyncSession(FrameTransport(ByteArrayInputStream(output.toByteArray()), ByteArrayOutputStream()),
                peer, "local", "Local", { Long.MIN_VALUE })
            assertTrue(runCatching { session.runAsClient() }.isFailure)
            assertEquals(0, peer.appliedPages)
            assertTrue(peer.acknowledged.notes.isEmpty())
            assertTrue(peer.changeStagingDirectory.listFiles().orEmpty().isEmpty())
        }
    }

    @Test fun `legacy peers still use the original changes exchange`() = runBlocking {
        val backing = FakeSyncDataSource().also { it.putLocal(note("new", "A")) }
        val newer = Endpoint(folder.newFolder(), backing) { error("Legacy peer must not paginate") }
        val older = FakeSyncDataSource().also { it.putLocal(note("old", "B")) }
        ServerSocket(0).use { listener ->
            val server = async(Dispatchers.IO) {
                listener.accept().use { encryptedSession(it, newer, client = false).runAsServer() }
            }
            Socket("127.0.0.1", listener.localPort).use { encryptedSession(it, older, client = true).runAsClient() }
            server.await()
        }
        assertEquals("A", older.notes["new"]?.content)
        assertEquals("B", backing.notes["old"]?.content)
        assertEquals(0, newer.appliedPages)
    }

    private fun note(id: String, body: String) = NoteDto(id, id, body, false, false, 1, 2)

    private fun encryptedSession(socket: Socket, source: SyncDataSource, client: Boolean): SyncSession {
        socket.soTimeout = 45_000
        val input = socket.getInputStream()
        val output = socket.getOutputStream()
        val crypto = PairingHandshake.establish(input, output, "a1".repeat(32), client)
        val identity = if (client) "client" else "server"
        return SyncSession(FrameTransport(input, output, crypto), source, identity, identity, { Long.MIN_VALUE })
    }

    private class Endpoint(
        override val changeStagingDirectory: File,
        private val backing: FakeSyncDataSource,
        private val outgoing: suspend (suspend (ChangeSet) -> Unit) -> Unit
    ) : StreamedChangesDataSource, SyncDataSource by backing {
        var appliedPages = 0
        var acknowledged = SyncAcknowledgements()
        lateinit var onPage: (ChangeSet, Set<String>) -> ApplyStats

        override suspend fun visitChangesSince(since: Long, emit: suspend (ChangeSet) -> Unit) = outgoing(emit)

        override suspend fun applyChangePage(changes: ChangeSet, snapshotPurges: Set<String>): ApplyStats {
            appliedPages++
            return onPage(changes, snapshotPurges)
        }

        override suspend fun markAcknowledged(versions: SyncAcknowledgements) {
            acknowledged = versions
            backing.markAcknowledged(versions)
        }
    }
}
