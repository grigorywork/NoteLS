package com.notessync.app.tasks

import android.app.Application
import android.app.AlarmManager
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.room.withTransaction
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.settings.*
import com.notessync.app.ui.notes.NoteEditorViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class TaskDeadlineEditorTest {
    private val dispatcher = StandardTestDispatcher()
    private val models = ViewModelStore()
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var vm: NoteEditorViewModel
    @Before fun before() {
        Dispatchers.setMain(dispatcher); AppDatabase.closeInstance(); app.deleteDatabase("notessync.db")
        SettingsRepository.get(app).setBackupFrequency(BackupFrequency.MANUAL)
        vm = NoteEditorViewModel(app, SavedStateHandle(mapOf("isTask" to true))); models.put("editor", vm); dispatcher.scheduler.runCurrent()
    }
    @After fun after() { models.clear(); dispatcher.scheduler.runCurrent(); AppDatabase.closeInstance(); Dispatchers.resetMain() }
    @Test fun `date only task persists across blank cleanup and completion without creating a reminder alarm`() = runTest(dispatcher) {
        val due = 1_900_000_000_000L
        vm.chooseTaskDeadline(due); vm.saveNow(force = true)
        val db = AppDatabase.get(app); val id = vm.currentNoteId
        assertEquals(due, db.noteDao().getById(id)!!.taskDueAt); assertNull(vm.reminderAt)
        vm.discardIfEmptyOnExit(); assertFalse(db.noteDao().getById(id)!!.isDeleted)
        assertTrue(shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.isEmpty())
        val reloaded = NoteEditorViewModel(app, SavedStateHandle(mapOf("noteId" to id))); models.put("reloaded", reloaded)
        while (!reloaded.isReady) { dispatcher.scheduler.runCurrent(); delay(1) }
        assertEquals(due, reloaded.taskDueAt)
        reloaded.toggleCompleted(); reloaded.saveNow(force = true)
        assertEquals(due, db.noteDao().getById(id)!!.taskDueAt); assertTrue(db.noteDao().getById(id)!!.isCompleted)
    }
    @Test fun `deadline removal preserves content and reminder and a newly protected row rejects a late deadline save`() = runTest(dispatcher) {
        vm.onTitleChange(androidx.compose.ui.text.input.TextFieldValue("Task")); vm.chooseTaskDeadline(1_900_000_000_000L); vm.saveNow(force = true)
        val db = AppDatabase.get(app); val id = vm.currentNoteId
        vm.chooseTaskDeadline(null); vm.saveNow(force = true)
        assertNull(db.noteDao().getById(id)!!.taskDueAt); assertEquals("Task", db.noteDao().getById(id)!!.title)
        val protected = db.noteDao().getById(id)!!.copy(isProtected = true); db.noteDao().update(protected)
        vm.chooseTaskDeadline(1_910_000_000_000L); vm.saveNow(force = true)
        assertEquals(protected, db.noteDao().getById(id))
    }
    @Test fun `database write failure keeps the chosen deadline for retry and does not escape the UI callback`() = runTest(dispatcher) {
        val db = AppDatabase.get(app)
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER deadline_fail BEFORE INSERT ON notes BEGIN SELECT RAISE(FAIL, 'disk fixture'); END")
        val due = 1_900_000_000_000L
        vm.chooseTaskDeadline(due)
        while (vm.message != com.notessync.app.ui.notes.EditorMessage.SAVE_FAILED) { runCurrent(); delay(1) }
        assertEquals(due, vm.taskDueAt); assertEquals(-1L, vm.currentNoteId)
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER deadline_fail")
        vm.saveNow(force = true)
        assertEquals(due, db.noteDao().getById(vm.currentNoteId)!!.taskDueAt)
    }

    @Test fun `countdown uses the exact saved deadline and choosing a new deadline saves both fields`() = runTest(dispatcher) {
        val original = 1_900_000_001_234L
        vm.chooseTaskDeadline(original)
        vm.saveNow(force = true)
        assertTrue(vm.startCountdownForTaskDeadline())
        vm.saveNow(force = true)
        val dao = AppDatabase.get(app).noteDao()
        assertEquals(original, dao.getById(vm.currentNoteId)!!.taskCountdownEndAt)

        val selected = original + 86_400_000L
        assertTrue(vm.setDeadlineAndStartCountdown(selected))
        vm.saveNow(force = true)
        val saved = dao.getById(vm.currentNoteId)!!
        assertEquals(selected, saved.taskDueAt)
        assertEquals(selected, saved.taskCountdownEndAt)
        assertNull(saved.reminderAt)
        assertFalse(vm.setDeadlineAndStartCountdown(System.currentTimeMillis() - 1))
        assertEquals(selected, vm.taskDueAt)
        assertEquals(selected, vm.taskCountdownEndAt)
    }

    @Test fun `open editor adopts committed changes to the deadline without a save`() = runTest(dispatcher) {
        val original = 1_900_000_001_234L
        vm.chooseTaskDeadline(original)
        vm.saveNow(force = true)
        val dao = AppDatabase.get(app).noteDao()
        val before = requireNotNull(dao.getById(vm.currentNoteId))
        val edited = before.copy(taskDueAt = original + 60_000, updatedAt = before.updatedAt + 1)
        dao.update(edited)
        awaitDeadline(edited.taskDueAt)
        dao.update(edited.copy(taskDueAt = null, updatedAt = edited.updatedAt + 1))
        awaitDeadline(null)
    }

    @Test fun `start from a stale displayed deadline cannot commit or schedule a mismatched timer`() = runTest(dispatcher) {
        val original = 1_900_000_001_234L
        vm.chooseTaskDeadline(original)
        vm.saveNow(force = true)
        val db = AppDatabase.get(app)
        val dao = db.noteDao()
        val before = requireNotNull(dao.getById(vm.currentNoteId))
        val edited = before.copy(taskDueAt = original + 60_000, updatedAt = before.updatedAt + 1)
        db.withTransaction {
            dao.update(edited)
            withContext(Dispatchers.Main.immediate) {
                assertEquals(original, vm.taskDueAt)
                assertTrue(vm.startCountdownForTaskDeadline())
            }
        }
        assertTrue(vm.flushOnExit())
        assertEquals(edited, dao.getById(before.id))
        assertNull(vm.taskCountdownEndAt)
        assertTrue(shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.isEmpty())
    }

    @Test fun `a task completed concurrently receives neither the chosen deadline nor the timer`() = runTest(dispatcher) {
        vm.onTitleChange(androidx.compose.ui.text.input.TextFieldValue("Task"))
        vm.saveNow(force = true)
        val db = AppDatabase.get(app)
        val dao = db.noteDao()
        val before = requireNotNull(dao.getById(vm.currentNoteId))
        val completed = before.copy(isCompleted = true, taskCompletedAt = before.updatedAt, updatedAt = before.updatedAt + 1)
        db.withTransaction {
            dao.update(completed)
            withContext(Dispatchers.Main.immediate) {
                assertFalse(vm.isCompleted)
                assertTrue(vm.setDeadlineAndStartCountdown(1_900_000_001_234L))
            }
        }
        assertTrue(vm.flushOnExit())
        assertEquals(completed, dao.getById(before.id))
        assertNull(vm.taskDueAt)
        assertNull(vm.taskCountdownEndAt)
        assertTrue(shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.isEmpty())
    }

    private suspend fun awaitDeadline(expected: Long?) {
        // This ViewModel test has no Compose view to dispatch global snapshot notifications.
        val observed = withContext(Dispatchers.IO) {
            withTimeoutOrNull(15_000) {
                while (vm.taskDueAt != expected) delay(10)
                true
            }
        }
        assertTrue("Expected the open editor deadline $expected, read ${vm.taskDueAt}", observed == true)
    }
}
