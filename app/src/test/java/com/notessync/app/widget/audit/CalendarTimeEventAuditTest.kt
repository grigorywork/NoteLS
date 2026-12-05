package com.notessync.app.widget.audit

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.widget.RemoteViews
import android.widget.TextView
import com.notessync.app.R
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.widget.CalendarWidgetProvider
import com.notessync.app.widget.WeeklyWidgetUpdates
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A date/time event must replace an old launcher snapshot without periodic polling. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28], application=Application::class)
class CalendarTimeEventAuditTest {
    private val app:Application get()=RuntimeEnvironment.getApplication()
    @Before fun before() {
        SettingsRepository::class.java.getDeclaredField("instance").apply {isAccessible=true;set(null,null)}
    }
    @After fun after() {WeeklyWidgetUpdates.stop()}
    private fun checkEvent(action:String, shouldRefresh:Boolean) {
        val manager=AppWidgetManager.getInstance(app);val shadow=shadowOf(manager)
        val id=shadow.createWidget(CalendarWidgetProvider::class.java,R.layout.widget_month_calendar)
        val fresh=shadow.getViewFor(id).findViewById<TextView>(R.id.widget_month_title).text.toString()
        assertTrue(fresh.isNotBlank())
        // A launcher keeps the last RemoteViews while NoteLS is idle. No app preferences/database edit.
        val old="Previous date snapshot"
        manager.updateAppWidget(id,RemoteViews(app.packageName,R.layout.widget_month_calendar).apply {
            setTextViewText(R.id.widget_month_title,old)
        })
        assertEquals(old,shadow.getViewFor(id).findViewById<TextView>(R.id.widget_month_title).text.toString())
        CalendarWidgetProvider().onReceive(app,Intent(action).putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS,intArrayOf(id)))
        val actual=shadow.getViewFor(id).findViewById<TextView>(R.id.widget_month_title).text.toString()
        println("CALENDAR_TIME_EVENT action=$action id=$id expectedRefresh=$shouldRefresh refreshed=${actual==fresh}")
        assertEquals("Refresh only for supported events",if(shouldRefresh)fresh else old,actual)
    }
    @Test fun `calendar date event refreshes an installed idle month snapshot`() {checkEvent(Intent.ACTION_DATE_CHANGED,true)}
    @Test fun `wall clock change refreshes an installed idle month snapshot`() {checkEvent(Intent.ACTION_TIME_CHANGED,true)}
    @Test fun `time zone change refreshes an installed idle month snapshot`() {checkEvent(Intent.ACTION_TIMEZONE_CHANGED,true)}
    @Test fun `ordinary host widget update retains working render path`() {checkEvent(AppWidgetManager.ACTION_APPWIDGET_UPDATE,true)}
    @Test fun `unrelated broadcast cannot trigger widget rendering`() {checkEvent("com.notessync.audit.UNRELATED",false)}
}
