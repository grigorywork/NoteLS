package com.notessync.app.reminders.audit

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import androidx.lifecycle.ViewModelStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.subtasks.SubtaskAlarms
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.reminders.*
import com.notessync.app.security.PasswordProtector
import com.notessync.app.security.ProtectionSession
import com.notessync.app.settings.*
import com.notessync.app.tasks.running.RunningTaskNotifications
import com.notessync.app.ui.notes.NotesViewModel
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

/** Real notification receiver, protection command and production foreground cleanup bodies. Not SystemUI/phone. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],application=Application::class,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class PostedReminderPrivacyAuditTest {
    private val dispatcher=UnconfinedTestDispatcher()
    private val models=ViewModelStore()
    private val app:Application get()=RuntimeEnvironment.getApplication()
    private val db get()=AppDatabase.get(app)
    private val manager get()=app.getSystemService(NotificationManager::class.java)
    @Before fun before() {
        Dispatchers.setMain(dispatcher);RunningTaskNotifications.stop()
        AppDatabase.closeInstance();app.deleteDatabase("notessync.db");ProtectionSession.lockAll()
        SettingsRepository.get(app).apply {setBackupFrequency(BackupFrequency.MANUAL);setUiLanguage(UiLanguage.RUSSIAN)}
        if(Build.VERSION.SDK_INT>=33)shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        app.createReminderChannel();manager.cancelAll();assertTrue(ReminderScheduler.canNotify(app))
    }
    @After fun after() {
        models.clear();RunningTaskNotifications.stop();manager.cancelAll()
        AppDatabase.closeInstance();ProtectionSession.lockAll();Dispatchers.resetMain()
    }
    private suspend fun scenario(kind:String) {
        val protectedAtDelivery=kind=="already-protected-control"
        val record=PasswordProtector.create("Synthetic reminder privacy password")
        var book=NotebookEntity(name="Reminder owner",isProtected=protectedAtDelivery,
            passwordHash=record.hash.takeIf {protectedAtDelivery},passwordSalt=record.salt.takeIf {protectedAtDelivery})
        book=book.copy(id=db.notebookDao().upsert(book))
        val other=NotebookEntity(name="Unrelated owner").let {it.copy(id=db.notebookDao().upsert(it))}
        val title="SYNTHETIC_POSTED_TITLE"
        val note=NoteEntity(title=title,content="Whole parent must remain unchanged",notebookId=book.id,
            reminderAt=System.currentTimeMillis()-1000).let {it.copy(id=db.noteDao().upsert(it))}
        deliverReminder(app,ReminderScheduler.deliveryIntent(app,note.id,false,note.reminderAt!!,note.syncId,title))
        val tag=ReminderScheduler.notificationTag(note.id,false)
        fun posted()=manager.activeNotifications.singleOrNull {it.tag==tag}?.notification?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        assertEquals(if(protectedAtDelivery)"Защищённая запись" else title,posted())
        if(!protectedAtDelivery) {
            val target=if(kind=="unrelated-control")other else book
            val vm=NotesViewModel(app).also {models.put("notes",it)}
            vm.protectNotebook(target,"Synthetic reminder privacy password")
            // RealMain continuations run through UnconfinedTestDispatcher; only this bounded test wait polls storage.
            withContext(Dispatchers.Default) {withTimeout(15_000) {
                while(true) {
                    val fresh=db.notebookDao().getById(target.id)
                    if(fresh?.isProtected==true && fresh.passwordHash!=null && target.id in ProtectionSession.state.value.notebookIds)break
                    delay(1)
                }
            }}
        }
        val currentBook=db.notebookDao().getById(book.id)!!
        val expectedHidden=kind!="unrelated-control"
        assertEquals(expectedHidden,currentBook.isProtected)
        assertEquals(expectedHidden,db.noteDao().getAlarmSnapshot(note.id)!!.hidden)
        // Explicitly finish both existing production refresh bodies. Never re-deliver the reminder to manufacture masking.
        if(kind=="owner-protected-disabled-counter") SettingsRepository.get(app).setRunningTaskNotifications(false)
        RunningTaskNotifications.refreshNow(app);SubtaskAlarms.reconcile(app,db)
        assertEquals("Protecting a notebook must not edit the parent note",note,db.noteDao().getById(note.id))
        val current=posted()
        println("POSTED_REMINDER_PRIVACY api=${Build.VERSION.SDK_INT} kind=$kind hiddenNow=$expectedHidden current=$current wholeNoteUnchanged=true")
        when(kind) {
            "owner-protected", "owner-protected-disabled-counter"->assertTrue("An already posted reminder must not retain its title after its owner becomes protected",current==null || current=="Защищённая запись")
            "unrelated-control"->assertEquals("Protecting another notebook must preserve this public alert",title,current)
            else->assertEquals("Already protected delivery must retain its generic title", "Защищённая запись",current)
        }
    }
    @Test fun `posted public reminder masks or clears after production owner protection`()=runBlocking<Unit> {scenario("owner-protected")}
    @Test fun `protecting unrelated notebook preserves the posted public reminder control`()=runBlocking<Unit> {scenario("unrelated-control")}
    @Test fun `already protected delivery remains generic after normal cleanup control`()=runBlocking<Unit> {scenario("already-protected-control")}
    @Test fun `owner privacy cleanup still runs when optional running counters are disabled`()=runBlocking<Unit> {scenario("owner-protected-disabled-counter")}
    @Test fun `fresh UUID replacement removes old alert while unrelated owner remains unchanged`()=runBlocking<Unit> {
        val now=System.currentTimeMillis()-1000
        val original=NoteEntity(title="Old identity",reminderAt=now).let {it.copy(id=db.noteDao().upsert(it))}
        val control=NoteEntity(title="Unrelated exact title",reminderAt=now).let {it.copy(id=db.noteDao().upsert(it))}
        for(row in listOf(original,control)) deliverReminder(app,ReminderScheduler.deliveryIntent(app,row.id,false,now,row.syncId,row.title))
        assertEquals(2,manager.activeNotifications.size)
        val replaced=original.copy(syncId="replacement-owner",title="New identity")
        db.noteDao().upsert(replaced)
        RunningTaskNotifications.refreshNow(app)
        val kept=manager.activeNotifications.single()
        assertEquals(ReminderScheduler.notificationTag(control.id,false),kept.tag)
        assertEquals(control.title,kept.notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(replaced,db.noteDao().getById(original.id));assertEquals(control,db.noteDao().getById(control.id))
    }

}
