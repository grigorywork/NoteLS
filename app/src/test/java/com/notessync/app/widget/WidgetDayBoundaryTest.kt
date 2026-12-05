package com.notessync.app.widget

import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Intent
import com.notessync.app.R
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class WidgetDayBoundaryTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val manager get() = app.getSystemService(AlarmManager::class.java)
    private fun boundaries() = shadowOf(manager).scheduledAlarms.filter { alarm ->
        alarm.operation?.let { shadowOf(it).savedIntent.action == WidgetDayBoundary.ACTION } == true
    }
    @After fun after() {
        WeeklyWidgetUpdates.stop()
        shadowOf(manager).scheduledAlarms.toList().forEach { it.operation?.let { pending -> manager.cancel(pending); pending.cancel() } }
    }
    @Test fun `no installed widget creates no boundary and preserves unrelated alarm`() {
        val unrelated = PendingIntent.getBroadcast(app, 313, Intent("com.notessync.fixture.UNRELATED").setPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE)
        manager.set(AlarmManager.RTC, System.currentTimeMillis() + 60000, unrelated)
        assertTrue(WidgetDayBoundary.schedule(app))
        assertTrue(boundaries().isEmpty())
        assertTrue(shadowOf(manager).scheduledAlarms.any { it.operation == unrelated })
    }
    @Test fun `installed month uses one inexact nonwakeup next local midnight boundary`() {
        shadowOf(AppWidgetManager.getInstance(app)).createWidget(CalendarWidgetProvider::class.java, R.layout.widget_month_calendar)
        assertTrue(WidgetDayBoundary.schedule(app)); assertTrue(WidgetDayBoundary.schedule(app))
        val alarm = boundaries().single()
        assertEquals(AlarmManager.RTC, alarm.type)
        val at = Instant.ofEpochMilli(alarm.triggerAtTime).atZone(ZoneId.systemDefault())
        assertEquals(LocalTime.MIDNIGHT, at.toLocalTime())
        assertEquals(LocalDate.now().plusDays(1), at.toLocalDate())
    }
    @Test fun nextBoundaryTracksBothLocalDateChangesAtMidnightRollback() {
        val zone = ZoneId.of("America/Goose_Bay")
        fun millis(value: String) = Instant.parse(value).toEpochMilli()
        val midnight = millis("2010-11-07T03:00:00Z")
        val rollback = millis("2010-11-07T03:01:00Z")
        assertEquals(rollback, WidgetDayBoundary.next(midnight, zone))
        assertEquals(millis("2010-11-07T04:00:00Z"), WidgetDayBoundary.next(rollback, zone))
    }

    @Test fun `local calendar boundaries follow short and long daylight saving days rather than fixed24hours`() {
        val zone = ZoneId.of("America/New_York")
        assertEquals(Instant.parse("2027-03-15T04:00:00Z").toEpochMilli(),
            WidgetDayBoundary.next(Instant.parse("2027-03-14T05:30:00Z").toEpochMilli(), zone))
        assertEquals(Instant.parse("2027-11-08T05:00:00Z").toEpochMilli(),
            WidgetDayBoundary.next(Instant.parse("2027-11-07T04:30:00Z").toEpochMilli(), zone))
    }
}
