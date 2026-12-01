package com.notessync.app.sync.android

import android.app.Application
import androidx.room.Room
import com.notessync.app.data.board.BoardTemplateStore
import com.notessync.app.data.board.NotebookObjectStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.notes.board.BoardColumnRole
import com.notessync.app.notes.board.BoardTemplateColumn
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.SyncMessage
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
}
