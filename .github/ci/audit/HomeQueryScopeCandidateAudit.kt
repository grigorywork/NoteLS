package com.notessync.app.notes.audit

import android.app.Application
import androidx.room.withTransaction
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.ui.notes.NotesViewModel
import kotlinx.coroutines.flow.first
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
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class HomeQueryScopeCandidateAudit {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val database get() = AppDatabase.get(app)

    @Before fun resetBefore() {
        AppDatabase.closeInstance()
        app.deleteDatabase("notessync.db")
    }

    @After fun resetAfter() {
        AppDatabase.closeInstance()
    }

    @Test fun notebookTargetsOnlyReturnEligibleRowsFromTheSelectedNotebook() = runBlocking {
        val notes = database.noteDao()
        val notebooks = database.notebookDao()
        val notebookIds = database.withTransaction {
            (1..24).associateWith { book ->
                val notebook = notebooks.upsert(NotebookEntity(
                    name = "Synthetic notebook $book", isProtected = book == 7 || book == 23, isDiary = book == 24,
                ))
                repeat(240) { index ->
                    notes.upsert(NoteEntity(
                        syncId = "fixture-$book-$index", title = "Protected fixture", content = "Fixture body",
                        notebookId = notebook, isTask = index != 61, isProtected = true, isCompleted = index % 3 == 0,
                        isDeleted = index % 20 == 0, isPurged = index == 29, updatedAt = ((24 - book) * 240 + index).toLong(),
                    ))
                }
                notebook
            }
        }
        val selected = notebookIds.getValue(7)
        val unlocked = setOf(selected)
        val unlockedTask = setOf("fixture-7-70")
        val broad = notes.rawLockedTaskTargets(
            NotesViewModel.buildLockedTaskTargetsQuery(unlocked, unlockedTask, completed = false)
        ).first()
        val scopedQuery = NotesViewModel.buildLockedTaskTargetsQuery(unlocked, unlockedTask, completed = false, notebookId = selected)
        val scoped = notes.rawLockedTaskTargets(scopedQuery).first()

        assertEquals(3299, broad.size)
        assertEquals(149, scoped.size)
        assertEquals(broad.filter { it.notebookId == selected }, scoped)
        assertTrue(scoped.none { it.syncId in unlockedTask || it.isDeleted })
        database.openHelper.readableDatabase.query(scopedQuery).use {
            assertEquals(setOf("id", "syncId", "notebookId", "isDeleted"), it.columnNames.toSet())
        }
        assertTrue(notes.rawLockedTaskTargets(
            NotesViewModel.buildLockedTaskTargetsQuery(notebookId = selected)
        ).first().isEmpty())
        val diary = notebookIds.getValue(24)
        assertTrue(notes.rawLockedTaskTargets(
            NotesViewModel.buildLockedTaskTargetsQuery(setOf(diary), notebookId = diary)
        ).first().isEmpty())
        println("NOTELS_LOCKED_METADATA broadRows=${broad.size} notebookRows=${scoped.size} selectedTargetsPreserved=true")
    }
}
