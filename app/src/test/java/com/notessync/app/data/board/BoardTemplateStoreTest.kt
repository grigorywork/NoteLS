package com.notessync.app.data.board

import android.app.Application
import androidx.room.Room
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.notes.board.BoardColumnRole
import com.notessync.app.notes.board.BoardTemplateColumn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class BoardTemplateStoreTest {
    private lateinit var db: AppDatabase
    private lateinit var store: BoardTemplateStore

    @Before fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        store = BoardTemplateStore(context, db)
    }

    @After fun tearDown() = db.close()

    @Test fun customTemplateSavesOrderedStagesAndRejectsLateEdits() = runBlocking {
        val queued = BoardTemplateColumn(UUID.randomUUID().toString(), "Запланировано", BoardColumnRole.QUEUE)
        val inspection = BoardTemplateColumn(UUID.randomUUID().toString(), "На объекте")
        val columns = listOf(queued, inspection)
        assertFalse(store.save(null, "Выезд", columns) { false })
        assertTrue(store.save(null, " Выезд ", columns) { true })
        val initial = store.observe().first().single()
        assertEquals("Выезд", initial.name)
        assertEquals(columns, initial.columns)
        val reordered = columns.reversed()
        assertTrue(store.save(initial, "Осмотр", reordered) { true })
        assertFalse(store.save(initial, "Поздняя правка", columns) { true })
        val actual = store.observe().first().single()
        assertEquals("Осмотр", actual.name)
        assertEquals(reordered, actual.columns)
        assertEquals(initial.id, actual.id)
        assertEquals(initial.revision.counter + 1, actual.revision.counter)
    }
}
