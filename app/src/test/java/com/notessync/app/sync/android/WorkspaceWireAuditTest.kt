package com.notessync.app.sync.android

import android.app.Application
import androidx.room.Room
import com.notessync.app.data.board.NotebookObjectStore
import com.notessync.app.data.board.ObjectBoardStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.notes.board.BoardColumn
import com.notessync.app.notes.board.BoardColumnRole
import com.notessync.app.notes.board.BoardPayload
import com.notessync.app.notes.board.BoardPayloads
import com.notessync.app.notes.board.BoardStageFact
import com.notessync.app.notes.board.QueueTarget
import com.notessync.app.notes.board.moveInQueue
import com.notessync.app.notes.board.putFact
import com.notessync.app.sync.core.SyncSession
import com.notessync.app.sync.crypto.PairingHandshake
import com.notessync.app.sync.protocol.FrameTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class WorkspaceWireAuditTest {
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

    @Test fun encryptedSessionConvergesIndependentQueueAndAnalyticsChanges() = runBlocking {
        val candidate = NotebookEntity(name = "Работа")
        val owner = candidate.copy(id = left.notebookDao().upsert(candidate))
        val objects = NotebookObjectStore(context, left)
        check(objects.setMode(owner, true) { true })
        val selected = requireNotNull(objects.create(owner, "Школа") { true }).id
        val secondObject = requireNotNull(objects.create(owner, "Склад") { true }).id
        val queueId = UUID.randomUUID().toString()
        val leftStore = ObjectBoardStore(context, left)
        check(leftStore.edit(owner, { true }, objectId = selected) { board, revision ->
            board.putColumn(BoardColumn(queueId, "В очереди", 0, revision, role = BoardColumnRole.QUEUE))
        })
        val tasks = List(3) { index ->
            val seed = NoteEntity(notebookId = owner.id, title = "Synthetic task ${index + 1}", isTask = true)
            val note = seed.copy(id = left.noteDao().upsert(seed))
            check(objects.move(owner, note.id, note.syncId, selected) { true })
            note
        }
        exchange()
        val rightOwner = requireNotNull(right.notebookDao().getBySyncId(owner.syncId))
        val note = tasks.last()
        val oldStage = tasks.first()
        val move = tasks[1]
        val entry = NoteCardEntry(id = note.id, syncId = note.syncId, isTask = true)
        assertTrue(leftStore.edit(owner, { true }, entry, selected) { board, revision ->
            board.moveInQueue(note.syncId, queueId, QueueTarget.First, revision)
        })
        val rightStore = ObjectBoardStore(context, right)
        assertTrue(rightStore.edit(rightOwner, { true }, objectId = selected) { board, revision ->
            board.putFact(BoardStageFact(oldStage.syncId, queueId, 20_797, "Audit recipient", "Audit comment", revision))
        })
        val rightMoveId = requireNotNull(right.noteDao().getBySyncId(move.syncId)).id
        assertTrue(NotebookObjectStore(context, right).move(rightOwner, rightMoveId, move.syncId, secondObject, selected) { true })
        exchange()
        val bodyLeft = requireNotNull(left.notebookObjectDao().get(owner.id, selected)?.boardPayload)
        val bodyRight = requireNotNull(right.notebookObjectDao().get(rightOwner.id, selected)?.boardPayload)
        assertEquals(bodyLeft, bodyRight)
        val board = (BoardPayloads.decode(bodyLeft) as BoardPayload.Editable).board
        assertEquals(listOf(note.syncId, oldStage.syncId), board.orderedNoteIds(listOf(note.syncId, oldStage.syncId), queueId))
        assertEquals("Audit recipient", board.facts.values.single().recipient)
        assertTrue(left.notebookObjectDao().isMember(owner.id, move.syncId, secondObject))
        assertTrue(right.notebookObjectDao().isMember(rightOwner.id, move.syncId, secondObject))
        exchange()
        assertEquals(bodyLeft, left.notebookObjectDao().get(owner.id, selected)?.boardPayload)
        assertEquals(bodyRight, right.notebookObjectDao().get(rightOwner.id, selected)?.boardPayload)
    }

    private suspend fun exchange() = coroutineScope {
        val peer = InetAddress.getLoopbackAddress()
        ServerSocket(0, 1, peer).use { server ->
            server.soTimeout = 12_000
            val leftJob = async(Dispatchers.IO) {
                server.accept().use { socket -> session(socket, left, client = false).runAsServer() }
            }
            val rightJob = async(Dispatchers.IO) {
                Socket(peer, server.localPort).use { socket -> session(socket, right, client = true).runAsClient() }
            }
            rightJob.await()
            leftJob.await()
        }
        Unit
    }

    private fun session(socket: Socket, database: AppDatabase, client: Boolean): SyncSession {
        socket.soTimeout = 12_000
        val incoming = socket.getInputStream()
        val outgoing = socket.getOutputStream()
        val crypto = PairingHandshake.establish(incoming, outgoing, "a1".repeat(32), client)
        val id = if (client) "Right" else "Left"
        return SyncSession(FrameTransport(incoming, outgoing, crypto), RoomSyncDataSource(context, database),
            id, id, { Long.MIN_VALUE })
    }
}
