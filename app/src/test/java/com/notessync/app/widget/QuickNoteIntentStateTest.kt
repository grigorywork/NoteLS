package com.notessync.app.widget

import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.lifecycle.ViewModelProvider
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.settings.BackupFrequency
import com.notessync.app.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.time.LocalDate

/** Actual exported Activity/default SavedStateHandle wiring, not a manually sanitized test handle. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class QuickNoteIntentStateTest {
    private val dispatcher = StandardTestDispatcher()
    private val owners = mutableListOf<ActivityController<QuickNoteActivity>>()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    @Before fun before() {
        Dispatchers.setMain(dispatcher)
        AppDatabase.closeInstance(); app.deleteDatabase("notessync.db")
        SettingsRepository.get(app).setBackupFrequency(BackupFrequency.MANUAL)
    }
    @After fun after() {
        owners.forEach { it.get().viewModelStore.clear(); it.destroy() }
        dispatcher.scheduler.runCurrent()
        AppDatabase.closeInstance(); Dispatchers.resetMain()
    }
    private fun owner(intent: Intent, state: Bundle? = null): Pair<ActivityController<QuickNoteActivity>, QuickTaskViewModel> {
        val controller = Robolectric.buildActivity(QuickNoteActivity::class.java, intent).create(state)
        owners.add(controller)
        val vm = ViewModelProvider(controller.get())[QuickTaskViewModel::class.java]
        dispatcher.scheduler.runCurrent()
        return controller to vm
    }
    @Test fun `public Intent internal draft defaults cannot select or overwrite an existing ordinary note`() = runBlocking<Unit> {
        val db = AppDatabase.get(app)
        val original = NoteEntity(title = "Victim public", content = "Exact original body", createdAt = 100, updatedAt = 200)
            .let { it.copy(id = db.noteDao().upsert(it)) }
        val day = LocalDate.now().plusDays(3).toEpochDay()
        val intent = QuickNoteActivity.intent(app, day, false).putExtra("quickIdentity", original.syncId)
            .putExtra("quickId", original.id).putExtra("quickText", "Untrusted replacement")
            .putExtra("quickDay", day + 1).putExtra("quickReminder", System.currentTimeMillis() + 3600000)
            .putExtra(QuickNoteActivity.EXTRA_WIDGET_ENTRY, true)
        val (controller, vm) = owner(intent)
        assertFalse(controller.get().intent.getBooleanExtra(QuickNoteActivity.EXTRA_WIDGET_ENTRY, true))
        assertEquals("", vm.text); assertEquals(0L, vm.currentId); assertEquals(day, vm.dayKey); assertNull(vm.reminderAt)
        assertTrue(vm.persist())
        assertEquals(original, db.noteDao().getById(original.id))
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM notes").use { row -> assertTrue(row.moveToFirst()); assertEquals(1, row.getInt(0)) }
    }
    @Test fun `genuine saved registry state restores its own existing draft despite hostile new Intent defaults`() = runBlocking<Unit> {
        val day = LocalDate.now().plusDays(5).toEpochDay()
        val (first, vm) = owner(QuickNoteActivity.intent(app, day, false))
        vm.changeText("Genuine locally typed draft"); assertTrue(vm.persist())
        val id = vm.currentId
        val original = AppDatabase.get(app).noteDao().getById(id)!!
        val saved = Bundle(); first.saveInstanceState(saved)
        first.get().viewModelStore.clear(); first.destroy(); owners.remove(first); dispatcher.scheduler.runCurrent()
        val hostile = QuickNoteActivity.intent(app, day + 2, false).putExtra("quickIdentity", "different-public-id")
            .putExtra("quickText", "External replacement").putExtra("quickId", id + 100)
        val (_, restored) = owner(hostile, saved)
        assertEquals(original.content, restored.text); assertEquals(day, restored.dayKey); assertEquals(id, restored.currentId)
        assertTrue(restored.persist())
        assertEquals(original, AppDatabase.get(app).noteDao().getById(id))
        AppDatabase.get(app).openHelper.readableDatabase.query("SELECT COUNT(*) FROM notes").use { row -> assertTrue(row.moveToFirst()); assertEquals(1, row.getInt(0)) }
    }
    @Test fun `wrongly typed public day option cannot become malformed internal saved state`() {
        val (_,vm)=owner(Intent(app,QuickNoteActivity::class.java).putExtra("dayKey","not a Long")
            .putExtra("quickIdentity","untrusted").putExtra("quickText","Not a restored draft"))
        assertEquals(LocalDate.now().toEpochDay(),vm.dayKey)
        assertEquals("",vm.text);assertEquals(0L,vm.currentId);assertNull(vm.reminderAt)
    }

}
