package com.notessync.app.ui.editor.audit

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.settings.BackupFrequency
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.ui.editor.EditorDialogs
import com.notessync.app.ui.editor.EditorUiState
import com.notessync.app.ui.notes.NoteEditorViewModel
import com.notessync.app.ui.tasks.TaskDeadlineDialog
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import java.time.*
import java.util.TimeZone

/** Actual production dialogs, no copied picker initialization expression. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28], application=Application::class, qualifiers="ru-w400dp-h900dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ReminderPickerTimezoneAuditTest {
    @get:Rule val compose=createComposeRule()
    private val app get()=RuntimeEnvironment.getApplication()
    private val models=ViewModelStore()
    private lateinit var original:TimeZone
    @Before fun before() {
        original=TimeZone.getDefault()
        AppDatabase.closeInstance();app.deleteDatabase("notessync.db")
        SettingsRepository.get(app).apply {setBackupFrequency(BackupFrequency.MANUAL);setUiLanguage(UiLanguage.RUSSIAN)}
    }
    @After fun after() {
        models.clear();AppDatabase.closeInstance();TimeZone.setDefault(original)
    }
    private fun reminder(zone:String,hour:Int) {
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        val day=LocalDate.of(2027,1,1)
        val at=day.atTime(hour,30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val id=runBlocking {AppDatabase.get(app).noteDao().upsert(NoteEntity(title="Timezone fixture",content="Preserved reminder body",reminderAt=at))}
        val vm=NoteEditorViewModel(app,SavedStateHandle(mapOf("noteId" to id))).also {models.put("editor",it)}
        val ui=EditorUiState()
        compose.setContent {
            val scope=rememberCoroutineScope()
            val settings=SettingsRepository.get(app).state.collectAsState()
            MaterialTheme {EditorDialogs(vm,ui,settings.value,emptyList(),SnackbarHostState(),scope,{})}
        }
        compose.waitUntil(15_000) {compose.waitForIdle();vm.isReady}
        compose.runOnIdle {assertEquals(at,vm.reminderAt)}
        val before=runBlocking {AppDatabase.get(app).noteDao().getById(id)!!}
        compose.runOnIdle {ui.showDatePicker=true}
        compose.onNodeWithText("Далее").assertIsDisplayed().performClick()
        assertEquals("Date navigation alone must not write the existing note",before,runBlocking {AppDatabase.get(app).noteDao().getById(id)!!})
        compose.runOnIdle {
            val selected=ui.showTimePickerFor
            assertNotNull("Production Next must pass its selected UTC day",selected)
            val actual=Instant.ofEpochMilli(selected!!).atZone(ZoneOffset.UTC).toLocalDate()
            println("REMINDER_PICKER zone=$zone localDay=$day actualSelectedDay=$actual at=$at vmExact=true")
            assertEquals("Opening an existing reminder and pressing Next must retain its local calendar day",day,actual)
        }
    }
    private fun deadline(zone:String,hour:Int) {
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        val at=LocalDate.of(2027,1,1).atTime(hour,30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        var selected:Long?=null
        compose.setContent {MaterialTheme {TaskDeadlineDialog(at,true,{selected=it},{})}}
        compose.onNodeWithText("Далее").assertIsDisplayed().performClick()
        compose.onNodeWithText("Время срока").assertIsDisplayed()
        compose.onNodeWithText("Готово").performClick()
        compose.runOnIdle {assertEquals("Separate production deadline picker is a positive zone roundtrip control",at,selected)}
    }
    @Test fun `Moscow reminder just after midnight retains selected local day`() {reminder("GMT+03:00",0)}
    @Test fun `east UTC plus fourteen reminder retains selected local day`() {reminder("GMT+14:00",0)}
    @Test fun `west UTC minus eleven late reminder retains selected local day`() {reminder("GMT-11:00",23)}
    @Test fun `UTC reminder retains selected local day control`() {reminder("UTC",12)}
    @Test fun `separate deadline east date normalization control`() {deadline("GMT+14:00",0)}
    @Test fun `separate deadline west date normalization control`() {deadline("GMT-11:00",23)}
}
