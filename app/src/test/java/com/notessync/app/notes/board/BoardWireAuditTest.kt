package com.notessync.app.notes.board

import android.app.Application
import com.notessync.app.data.board.ObjectBoardStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.entity.ObjectBoardEntity
import com.notessync.app.sync.android.RoomSyncDataSource
import com.notessync.app.sync.auto.AutomaticSyncRuntime
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.SyncMessage
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class BoardWireAuditTest {
    @get:Rule val files = TemporaryFolder()
    private val bookId = id(1)
    private val firstNote = id(2)
    private val secondNote = id(3)
    private val signoff = id(4)
    private val review = id(5)
    private val replicaA = id(6)
    private val replicaB = id(7)

    @Test fun boardWireConvergesAcrossDifferentLocalRowNumbers() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val first = AppDatabase.openForRestore(app, files.newFolder("first").resolve("notes.db").absolutePath)
        try {
            val second = AppDatabase.openForRestore(app, files.newFolder("second").resolve("notes.db").absolutePath)
            try {
                val localA = seed(first, 9L, 30L)
                val localB = seed(second, 94L, 300L)
                val peerA = RoomSyncDataSource(app, first)
                val peerB = RoomSyncDataSource(app, second)
                val base = ObjectBoard()
                    .putColumn(BoardColumn(signoff, "Signoff", 0, BoardRevision(1, replicaA)))
                    .putColumn(BoardColumn(review, "Review", 1, BoardRevision(2, replicaA)))
                val movedOnA = base.placeAtEnd(firstNote, signoff, base.nextRevision(replicaA))
                val movedOnB = base.placeAtEnd(secondNote, review, base.nextRevision(replicaB))
                put(first, localA, movedOnA)
                put(second, localB, movedOnB)
                val fromA = wire(peerA)
                val fromB = wire(peerB)
                peerA.applyChanges(fromB.set)
                peerB.applyChanges(fromA.set)
                val reconciled = movedOnA.merge(movedOnB)
                assertEquals(BoardPayloads.encode(reconciled), wire(peerA).set.notebooks.single().boardPayload)
                assertEquals(BoardPayloads.encode(reconciled), wire(peerB).set.notebooks.single().boardPayload)
                assertEquals(localA, first.noteDao().getBySyncId(firstNote)!!.notebookId)
                assertEquals(localB, second.noteDao().getBySyncId(firstNote)!!.notebookId)
                assertEquals(30L, first.noteDao().getBySyncId(firstNote)!!.id)
                assertEquals(300L, second.noteDao().getBySyncId(firstNote)!!.id)

                val original = reconciled.columns.getValue(signoff)
                val removedOnA = reconciled.putColumn(original.copy(deleted = true, revision = reconciled.nextRevision(replicaA)))
                val renamedOnB = reconciled.putColumn(original.copy(name = "Late offline name", color = "mint",
                    revision = BoardRevision(40, replicaB)))
                put(first, localA, removedOnA)
                put(second, localB, renamedOnB)
                val removal = wire(peerA)
                val rename = wire(peerB)
                peerA.applyChanges(rename.set)
                peerB.applyChanges(removal.set)
                val left = wire(peerA).set.notebooks.single().boardPayload!!
                val right = wire(peerB).set.notebooks.single().boardPayload!!
                assertEquals(left, right)
                val final = (BoardPayloads.decode(left) as BoardPayload.Editable).board
                assertNull(final.visibleColumnId(firstNote))
                assertEquals(review, final.visibleColumnId(secondNote))
                assertEquals(listOf(review), final.visibleColumns().map(BoardColumn::id))
                assertEquals("Unchanged content", first.noteDao().getBySyncId(firstNote)!!.content)
                assertEquals("Unchanged content", second.noteDao().getBySyncId(firstNote)!!.content)
            } finally {
                second.close()
            }
        } finally {
            first.close()
        }
    }

    @Test fun oversizedMergedBoardCannotPartiallyRewriteExistingOwner() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val local = AppDatabase.openForRestore(app, files.newFolder("bounded").resolve("notes.db").absolutePath)
        try {
            val book = seed(local, 99L, 400L)
            val peer = RoomSyncDataSource(app, local)
            val withColumn = ObjectBoard().putColumn(BoardColumn(signoff, "Signoff", 0, BoardRevision(1, replicaA)))
            fun movedRange(start: Int, replica: String): ObjectBoard {
                val placements = (start until start + 650).associate { count ->
                    val uid = id(count)
                    uid to BoardPlacement(uid, signoff, count.toLong(), BoardRevision(count.toLong(), replica))
                }
                return withColumn.copy(placements = placements)
            }
            val isolatedLocal = movedRange(100, replicaA)
            val isolatedRemote = movedRange(1000, replicaB)
            val previous = BoardPayloads.encode(isolatedLocal)
            put(local, book, isolatedLocal)
            val envelope = wire(peer).set.notebooks.single()
            val remote = envelope.copy(name = "Concurrent remote notebook rename", updatedAt = 101,
                boardPayload = BoardPayloads.encode(isolatedRemote))
            val encoded = SyncMessage.encode(SyncMessage.Changes(ChangeSet(notebooks = listOf(remote))))
            val roundTrip = (SyncMessage.decode(encoded) as SyncMessage.Changes).set
            val error = runCatching { peer.applyChanges(roundTrip) }.exceptionOrNull()
            assertTrue("Expected the aggregate bound after both inputs individually validate", error is IllegalArgumentException)
            assertEquals(previous, local.objectBoardDao().get(book)!!.payload)
            assertEquals("Same site", local.notebookDao().getById(book)!!.name)
            assertEquals("Unchanged content", local.noteDao().getBySyncId(firstNote)!!.content)
        } finally {
            local.close()
        }
    }

    @Test fun boardOnlyCommitReachesTheForegroundAutomaticSyncObserver() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val db = AppDatabase.openForRestore(app, files.newFolder("observed").resolve("notes.db").absolutePath)
        val runtime = AutomaticSyncRuntime(app)
        try {
            val bookId = seed(db, 101L, 500L)
            val book = db.notebookDao().getById(bookId)!!
            db.invalidationTracker.refreshVersionsSync()
            // Collect the exact producer the runtime passes to its network engine, without using Wi-Fi.
            val produce = AutomaticSyncRuntime::class.java.getDeclaredMethod("changes", AppDatabase::class.java)
            produce.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val flow = produce.invoke(runtime, db) as Flow<Unit>
            val events = Channel<Unit>(Channel.UNLIMITED)
            val observer = launch { flow.collect { events.send(Unit) } }
            try {
                withTimeout(3_000) { events.receive() }
                val store = ObjectBoardStore(app, db)
                assertTrue(store.edit(book, active = { true }, enable = true) { board, rev ->
                    board.putColumn(BoardColumn(signoff, "Signoff", 0, rev))
                })
                assertTrue(db.objectBoardDao().get(bookId)!!.payload.contains("Signoff"))
                val boardEvent = withTimeoutOrNull(1_500) { events.receive(); true } ?: false
                val existing = db.noteDao().getBySyncId(firstNote)!!
                db.noteDao().update(existing.copy(title = "Normal note write"))
                withTimeout(3_000) { events.receive() }
                assertTrue("Only changing board placement must wake an open automatic sync session", boardEvent)
            } finally {
                observer.cancel()
            }
        } finally {
            runtime.close()
            db.close()
        }
    }

    private suspend fun seed(db: AppDatabase, localBook: Long, localNote: Long): Long {
        db.notebookDao().upsert(NotebookEntity(id = localBook, syncId = bookId, name = "Same site", updatedAt = 100L, dirty = false))
        db.noteDao().upsert(NoteEntity(id = localNote, syncId = firstNote, notebookId = localBook,
            title = "First row", content = "Unchanged content", updatedAt = 100L, dirty = false))
        db.noteDao().upsert(NoteEntity(id = localNote + 1, syncId = secondNote, notebookId = localBook,
            title = "Second row", updatedAt = 100L, dirty = false))
        return localBook
    }

    private suspend fun wire(peer: RoomSyncDataSource): SyncMessage.Changes {
        val value = SyncMessage.Changes(peer.getChangesSince(Long.MAX_VALUE))
        assertEquals(1, value.set.notebooks.size)
        assertTrue(value.set.notes.isEmpty())
        return SyncMessage.decode(SyncMessage.encode(value)) as SyncMessage.Changes
    }

    private suspend fun put(db: AppDatabase, owner: Long, board: ObjectBoard) {
        db.objectBoardDao().put(ObjectBoardEntity(owner, BoardPayloads.encode(board)))
    }

    private fun id(number: Int) = "00000000-0000-0000-0000-${number.toString().padStart(12, '0')}"
}
