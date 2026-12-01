package com.notessync.app.sync

import android.app.Application
import androidx.room.Room
import com.notessync.app.data.board.ObjectBoardStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.entity.ObjectBoardEntity
import com.notessync.app.notes.board.BoardColumn
import com.notessync.app.notes.board.BoardPayload
import com.notessync.app.notes.board.BoardPayloads
import com.notessync.app.sync.android.RoomSyncDataSource
import com.notessync.app.sync.auto.AutoNetwork
import com.notessync.app.sync.auto.AutoPhase
import com.notessync.app.sync.auto.AutomaticEngine
import com.notessync.app.sync.auto.AutomaticSyncRuntime
import com.notessync.app.sync.auto.PeerEndpoint
import com.notessync.app.sync.core.SyncTransferGate
import com.notessync.app.sync.trust.TrustedPeer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.Closeable
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class BoardAutomaticRoomIntegrationTest {
    private val a = "00000000-0000-0000-0000-000000000001"
    private val b = "00000000-0000-0000-0000-000000000002"
    private val notebookSyncId = "00000000-0000-0000-0000-000000000003"
    private val entrySyncId = "00000000-0000-0000-0000-000000000004"
    private val columnA = "00000000-0000-0000-0000-00000000000a"
    private val columnB = "00000000-0000-0000-0000-00000000000b"
    private val secret = "ab".repeat(32)

    @Test
    fun boardOnlyChangesConvergeThroughTwoRoomBackedEnginesAndThenStopSyncing() = runBlocking {
        val app: Application = RuntimeEnvironment.getApplication()
        val leftDb = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        val rightDb = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        val runtime = AutomaticSyncRuntime(app)
        val parent = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sockets = AtomicInteger()
        val completed = AtomicInteger()
        val local = InetAddress.getLoopbackAddress()
        val leftPort = ServerSocket(0, 4, local)
        val rightPort = ServerSocket(0, 4, local)
        val leftNetwork = LocalPeer("192.168.3.2", leftPort, rightPort, PeerEndpoint(b, "192.168.3.3"), sockets)
        val rightNetwork = LocalPeer("192.168.3.3", rightPort, leftPort, PeerEndpoint(a, "192.168.3.2"), sockets)
        val leftEngine = AutomaticEngine(parent, leftNetwork, peer(b), RoomSyncDataSource(app, leftDb), a, "Left",
            runtime.changes(leftDb), { if (it.phase == AutoPhase.SUCCESS) completed.incrementAndGet() }, workGate = SyncTransferGate())
        val rightEngine = AutomaticEngine(parent, rightNetwork, peer(a), RoomSyncDataSource(app, rightDb), b, "Right",
            runtime.changes(rightDb), { if (it.phase == AutoPhase.SUCCESS) completed.incrementAndGet() }, workGate = SyncTransferGate())
        try {
            val left = seed(leftDb, 11, 51)
            val right = seed(rightDb, 22, 52)
            leftEngine.start()
            rightEngine.start()
            await { completed.get() >= 2 }
            assertEquals(null, rightDb.objectBoardDao().get(right.id))
            val afterInitialSync = afterQuietInterval(sockets)

            assertTrue(ObjectBoardStore(app, leftDb).edit(left, { true }) { board, revision ->
                board.putColumn(BoardColumn(columnA, "First column", 0, revision)).placeAtEnd(entrySyncId, columnA, revision)
            })
            await { rightDb.objectBoardDao().get(right.id)?.payload?.contains("First column") == true }
            assertTrue(sockets.get() > afterInitialSync)
            val afterLeftEdit = afterQuietInterval(sockets)
            val rightPayload = rightDb.objectBoardDao().get(right.id)!!.payload
            val rightBoard = (BoardPayloads.decode(rightPayload) as BoardPayload.Editable).board
            assertEquals(columnA, rightBoard.visibleColumnId(entrySyncId))
            val revision = rightBoard.nextRevision(b)
            val second = rightBoard.putColumn(BoardColumn(columnB, "Second column", 1, revision))
            rightDb.objectBoardDao().put(ObjectBoardEntity(right.id, BoardPayloads.encode(second)))
            await { leftDb.objectBoardDao().get(left.id)?.payload == rightDb.objectBoardDao().get(right.id)?.payload }
            assertTrue(sockets.get() > afterLeftEdit)
            assertEquals(second, (BoardPayloads.decode(leftDb.objectBoardDao().get(left.id)!!.payload) as BoardPayload.Editable).board)
            assertEquals("Document body", leftDb.noteDao().getBySyncId(entrySyncId)?.content)
            assertEquals("Document body", rightDb.noteDao().getBySyncId(entrySyncId)?.content)
            assertFalse(leftDb.noteDao().getBySyncId(entrySyncId)!!.dirty)
            assertFalse(rightDb.noteDao().getBySyncId(entrySyncId)!!.dirty)

            val settled = afterQuietInterval(sockets)
            delay(3_200)
            assertEquals("Unchanged data must not start another sync", settled, sockets.get())
        } finally {
            leftEngine.close(); rightEngine.close()
            leftPort.close(); rightPort.close()
            leftEngine.awaitStopped(); rightEngine.awaitStopped()
            parent.cancel(); runtime.close()
            leftDb.close(); rightDb.close()
        }
    }

    private suspend fun seed(db: AppDatabase, bookId: Long, noteId: Long): NotebookEntity {
        val book = NotebookEntity(id = bookId, syncId = notebookSyncId, name = "Site", createdAt = 100, updatedAt = 100, dirty = false)
        db.notebookDao().upsert(book)
        db.noteDao().upsert(NoteEntity(id = noteId, syncId = entrySyncId, notebookId = book.id, title = "Task",
            content = "Document body", isTask = true, createdAt = 100, updatedAt = 100, dirty = false))
        return book
    }

    private fun peer(id: String) = MemoryPeers(listOf(TrustedPeer(id, "Site", secret, revision = UUID.randomUUID().toString())))

    private suspend fun await(predicate: suspend () -> Boolean) {
        withTimeout(12_000) { while (!predicate()) delay(20) }
    }

    private suspend fun afterQuietInterval(sockets: AtomicInteger): Int {
        return withTimeout(12_000) {
            var latest: Int
            do {
                latest = sockets.get()
                delay(3_200)
            } while (sockets.get() != latest)
            latest
        }
    }

    private class LocalPeer(override val address: String, private val listener: ServerSocket, private val target: ServerSocket,
        private val peer: PeerEndpoint, private val sockets: AtomicInteger) : AutoNetwork {
        override fun listen(): ServerSocket = listener
        override fun socket(): Socket = object : Socket() {
            override fun connect(endpoint: SocketAddress, timeout: Int) {
                require((endpoint as InetSocketAddress).hostString == peer.host)
                sockets.incrementAndGet()
                super.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), target.localPort), timeout)
            }
        }
        override fun discover(ownId: String, allowed: Set<String>, found: (PeerEndpoint) -> Unit, lost: (String) -> Unit): Closeable {
            if (peer.id in allowed) found(peer)
            return Closeable { lost(peer.id) }
        }
    }
}
