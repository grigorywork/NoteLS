package com.notessync.app.sync.android

import android.app.Application
import androidx.room.Room
import androidx.room.withTransaction
import com.notessync.app.data.board.BoardStageFactPayload
import com.notessync.app.data.board.BoardTemplateStore
import com.notessync.app.data.board.ObjectBoardStore
import com.notessync.app.data.board.NotebookObjectStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.notes.actions.NoteActions
import com.notessync.app.notes.board.BoardColumn
import com.notessync.app.notes.board.BoardColumnRole
import com.notessync.app.notes.board.BoardRevision
import com.notessync.app.notes.board.BoardStageFact
import com.notessync.app.notes.board.BoardTemplateColumn
import com.notessync.app.sync.core.SyncSession
import com.notessync.app.sync.crypto.PairingHandshake
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.FrameTransport
import com.notessync.app.security.ProtectionState
import com.notessync.app.sync.protocol.SyncMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class WorkspaceSyncTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var left: AppDatabase
    private lateinit var right: AppDatabase

    @Before fun setUp() {
        left = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        right = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    }

    @After fun tearDown() {
        left.close()
        right.close()
    }

    @Test fun objectAssignmentsAndTemplatesSyncWhileLegacyMetadataOmissionPreservesThem() = runBlocking {
        val originalBook = NotebookEntity(name = "Работа", updatedAt = 10L)
        val book = originalBook.copy(id = left.notebookDao().upsert(originalBook))
        val task = NoteEntity(notebookId = book.id, title = "Акт", isTask = true)
        val noteId = left.noteDao().upsert(task)
        val objects = NotebookObjectStore(context, left)
        assertTrue(objects.setMode(book, true) { true })
        val objectSummary = requireNotNull(objects.create(book, "Школа") { true })
        assertTrue(objects.move(book, noteId, task.syncId, objectSummary.id) { true })
        val templateStore = BoardTemplateStore(context, left)
        val columns = listOf(BoardTemplateColumn(UUID.randomUUID().toString(), "Очередь", BoardColumnRole.QUEUE))
        assertTrue(templateStore.save(null, "Мой порядок", columns) { true })

        val sender = RoomSyncDataSource(context, left)
        val receiver = RoomSyncDataSource(context, right)
        val encoded = SyncMessage.encode(SyncMessage.Changes(sender.getChangesSince(0)))
        val changeSet = (SyncMessage.decode(encoded) as SyncMessage.Changes).set
        receiver.applyChanges(changeSet)
        val rightBook = requireNotNull(right.notebookDao().getBySyncId(book.syncId))
        assertTrue(right.notebookObjectDao().mode(rightBook.id)?.enabled == true)
        assertTrue(right.notebookObjectDao().isMember(rightBook.id, task.syncId, objectSummary.id))
        assertEquals(rightBook.id, right.noteDao().getBySyncId(task.syncId)?.notebookId)
        val snapshot = sender.getChangesSince(Long.MAX_VALUE)
        assertNotNull(snapshot.workspace)
        val legacy = snapshot.notebooks.single().copy(name = "Работа (переименована)", updatedAt = 20L)
        receiver.applyChanges(ChangeSet(notebooks = listOf(legacy)))
        assertEquals(legacy.name, right.notebookDao().getBySyncId(book.syncId)?.name)
        assertTrue(right.notebookObjectDao().isMember(rightBook.id, task.syncId, objectSummary.id))
        assertEquals(columns, BoardTemplateStore(context, right).observe().first().single().columns)

        assertTrue(objects.move(book, noteId, task.syncId, null) { true })
        receiver.applyChanges(sender.getChangesSince(Long.MAX_VALUE))
        assertNull(requireNotNull(right.notebookObjectDao().assignment(task.syncId)).objectId)
    }

    @Test fun disjointFactsConvergeAndPurgedTasksCannotRecoverThemFromAnOlderPacket() = runBlocking {
        val seed = NotebookEntity(name = "Работа")
        val owner = seed.copy(id = left.notebookDao().upsert(seed))
        val objects = NotebookObjectStore(context, left)
        assertTrue(objects.setMode(owner, true) { true })
        val project = requireNotNull(objects.create(owner, "Школа") { true }).id
        val stage = UUID.randomUUID().toString()
        val leftBoard = ObjectBoardStore(context, left)
        assertTrue(leftBoard.edit(owner, { true }, objectId = project) { board, revision ->
            board.putColumn(BoardColumn(stage, "Сдано", 0, revision, role = BoardColumnRole.HANDOVER))
        })
        val tasks = List(750) { item -> NoteEntity(notebookId = owner.id, title = "Task ${item + 1}", isTask = true) }
        left.withTransaction {
            for (note in tasks) {
                val id = left.noteDao().upsert(note)
                check(objects.move(owner, id, note.syncId, project) { true })
            }
        }
        val sender = RoomSyncDataSource(context, left)
        val receiver = RoomSyncDataSource(context, right)
        receiver.applyChanges(sender.getChangesSince(0))
        val other = requireNotNull(right.notebookDao().getBySyncId(owner.syncId))
        val revisions = List(2) { BoardRevision(1, UUID.randomUUID().toString()) }
        val expected = tasks.mapIndexed { item, task ->
            BoardStageFact(task.syncId, stage, 20_797L, "Recipient ${item + 1}", "x".repeat(500), revisions[item / 375])
        }
        left.boardStageFactDao().put(expected.take(375).map { BoardStageFactPayload.row(owner.id, project, it) })
        right.boardStageFactDao().put(expected.drop(375).map { BoardStageFactPayload.row(other.id, project, it) })

        suspend fun packet(source: RoomSyncDataSource): ChangeSet {
            val encoded = SyncMessage.encode(SyncMessage.Changes(source.getChangesSince(Long.MAX_VALUE)))
            return (SyncMessage.decode(encoded) as SyncMessage.Changes).set
        }

        val leftPacket = packet(sender)
        val rightPacket = packet(receiver)
        assertEquals(375, leftPacket.workspace?.notebooks?.single()?.facts?.size)
        assertEquals(375, rightPacket.workspace?.notebooks?.single()?.facts?.size)
        exchangeEncrypted(sender, receiver)
        assertEquals(expected.toSet(), leftBoard.observeFacts(owner, project, ProtectionState()).first().toSet())
        assertEquals(expected.toSet(), ObjectBoardStore(context, right).observeFacts(other, project, ProtectionState()).first().toSet())

        val old = packet(sender)
        val purged = requireNotNull(left.noteDao().getBySyncId(tasks.first().syncId))
        val actions = NoteActions(context, left)
        assertEquals(1, actions.apply(setOf(purged.id), NoteActions.Action.TRASH))
        assertEquals(1, actions.apply(setOf(purged.id), NoteActions.Action.PURGE))
        assertNull(left.boardStageFactDao().get(owner.id, project, purged.syncId, stage))
        receiver.applyChanges(packet(sender))
        assertNull(right.boardStageFactDao().get(other.id, project, purged.syncId, stage))
        sender.applyChanges(old)
        receiver.applyChanges(old)
        assertNull(left.boardStageFactDao().get(owner.id, project, purged.syncId, stage))
        assertNull(right.boardStageFactDao().get(other.id, project, purged.syncId, stage))
        assertEquals(749, leftBoard.observeFacts(owner, project, ProtectionState()).first().size)
    }

    private suspend fun exchangeEncrypted(sender: RoomSyncDataSource, receiver: RoomSyncDataSource) = coroutineScope {
        val loopback = InetAddress.getLoopbackAddress()
        ServerSocket(0, 1, loopback).use { listener ->
            listener.soTimeout = 12_000
            val leftSession = async(Dispatchers.IO) {
                listener.accept().use { socket -> encryptedSession(socket, sender, client = false).runAsServer() }
            }
            val rightSession = async(Dispatchers.IO) {
                Socket(loopback, listener.localPort).use { socket ->
                    encryptedSession(socket, receiver, client = true).runAsClient()
                }
            }
            leftSession.await()
            rightSession.await()
        }
        Unit
    }

    private fun encryptedSession(socket: Socket, source: RoomSyncDataSource, client: Boolean): SyncSession {
        socket.soTimeout = 12_000
        val input = socket.getInputStream()
        val output = socket.getOutputStream()
        val crypto = PairingHandshake.establish(input, output, "a1".repeat(32), client)
        val device = if (client) "Right" else "Left"
        return SyncSession(FrameTransport(input, output, crypto), source, device, device, { Long.MAX_VALUE })
    }
}
