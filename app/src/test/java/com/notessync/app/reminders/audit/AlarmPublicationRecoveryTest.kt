package com.notessync.app.reminders.audit

import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.reminders.*
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowAlarmManager

/** OS rejection is injected at the public AlarmManager boundary; no production hook or quota override. */
@Implements(AlarmManager::class)
class RejectingPublicationAlarmManager : ShadowAlarmManager() {
    companion object { var rejectedId:Long?=null;var rejections=0 }
    private fun requireAccepted(operation:PendingIntent) {
        if(shadowOf(operation).savedIntent.getLongExtra(ReminderReceiver.EXTRA_NOTE_ID,-1)==rejectedId) {
            rejections++;throw IllegalStateException("Synthetic OS publication rejection")
        }
    }
    @Implementation(minSdk=23)
    protected override fun setExactAndAllowWhileIdle(type:Int,triggerAtMs:Long,operation:PendingIntent) {
        requireAccepted(operation);super.setExactAndAllowWhileIdle(type,triggerAtMs,operation)
    }
    @Implementation(minSdk=23)
    protected override fun setAndAllowWhileIdle(type:Int,triggerAtMs:Long,operation:PendingIntent) {
        requireAccepted(operation);super.setAndAllowWhileIdle(type,triggerAtMs,operation)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],application=Application::class,manifest=Config.NONE,shadows=[RejectingPublicationAlarmManager::class])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class AlarmPublicationRecoveryTest {
    private val app:Application get()=RuntimeEnvironment.getApplication()
    private val db get()=AppDatabase.get(app)
    private val alarms get()=app.getSystemService(AlarmManager::class.java)
    private val recovery get()=app.getSharedPreferences("alarm_recovery",0)
    @Before fun before() {
        RejectingPublicationAlarmManager.rejectedId=null;RejectingPublicationAlarmManager.rejections=0
        AppDatabase.closeInstance();app.deleteDatabase("notessync.db");recovery.edit().clear().commit()
    }
    @After fun after() {
        RejectingPublicationAlarmManager.rejectedId=null
        shadowOf(alarms).scheduledAlarms.toList().forEach {it.operation?.let(alarms::cancel)}
        AppDatabase.closeInstance()
    }
    private suspend fun rows():List<NoteEntity> = (1..3).map {index ->
        NoteEntity(title="Future $index",content="Exact parent 😀",reminderAt=System.currentTimeMillis()+3600000+index)
            .let {it.copy(id=db.noteDao().upsert(it))}
    }
    private fun targetIds()=shadowOf(alarms).scheduledAlarms.map {shadowOf(it.operation).savedIntent.getLongExtra(ReminderReceiver.EXTRA_NOTE_ID,-1)}.toSet()
    @Test fun `partial recovery never acknowledges a rejected publication and later real retry is idempotent`()=runBlocking<Unit> {
        val rows=rows();RejectingPublicationAlarmManager.rejectedId=rows[1].id
        assertTrue(runCatching {AlarmReconciler.reschedule(app)}.isFailure)
        assertTrue(RejectingPublicationAlarmManager.rejections>0)
        assertEquals(setOf(rows[0].id),targetIds());assertTrue(recovery.getBoolean("pending",false));assertEquals(0L,recovery.getLong("cursor",-1))
        for(row in rows)assertEquals(row,db.noteDao().getById(row.id))
        RejectingPublicationAlarmManager.rejectedId=null;AlarmReconciler.reschedule(app,reset=false)
        assertEquals(rows.map {it.id}.toSet(),targetIds());assertFalse(recovery.getBoolean("pending",true))
        AlarmReconciler.reschedule(app,reset=false);assertEquals(3,shadowOf(alarms).scheduledAlarms.size)
    }
    @Test fun `targeted publication rejection durably requests recovery without changing another alarm`()=runBlocking<Unit> {
        val rows=rows();assertTrue(ReminderScheduler.schedule(app,rows[0].id,rows[0].title,rows[0].reminderAt!!,rows[0].syncId))
        RejectingPublicationAlarmManager.rejectedId=rows[1].id
        assertTrue(runCatching {AlarmReconciler.refreshNotes(app,db,setOf(rows[1].id))}.isFailure)
        assertEquals(setOf(rows[0].id),targetIds());assertTrue(recovery.getBoolean("pending",false));assertEquals(0L,recovery.getLong("cursor",-1))
        for(row in rows)assertEquals(row,db.noteDao().getById(row.id))
    }

    @Test fun `only an accepted current timer can still publish after its target passes`() = runBlocking<Unit> {
        val target = System.currentTimeMillis() - 1
        val task = NoteEntity(title = "Deadline already reached", isTask = true, taskDueAt = target,
            taskCountdownEndAt = target, taskCountdownMillis = 50).let { it.copy(id = db.noteDao().upsert(it)) }
        val ids = setOf(task.id)
        val accepted = AlarmReconciler.AcceptedTimer(task.id, task.syncId, target)

        AlarmReconciler.refreshNotes(app, db, ids)
        AlarmReconciler.refreshNotes(app, db, ids, accepted.copy(target = target + 1))
        assertTrue(targetIds().isEmpty())

        AlarmReconciler.refreshNotes(app, db, ids, accepted)
        val intent = shadowOf(shadowOf(alarms).scheduledAlarms.single().operation).savedIntent
        assertEquals(target, intent.getLongExtra(ReminderReceiver.EXTRA_EXPECTED_AT, -1))
        assertTrue(intent.getBooleanExtra(ReminderReceiver.EXTRA_IS_TIMER, false))
    }
}
