package com.notessync.app.widget.audit

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.ComponentName
import android.content.Intent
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

/** Stale/non-owned widget actions cannot recreate preferences for an absent widget. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class)
class CalendarIntentOwnerAuditTest {
    private val app:Application get()=RuntimeEnvironment.getApplication()
    private val prefs get()=app.getSharedPreferences("widget_calendar",Context.MODE_PRIVATE)
    @Before fun before(){
        prefs.edit().clear().commit()
        SettingsRepository::class.java.getDeclaredField("instance").apply{isAccessible=true;set(null,null)}
    }
    @After fun after(){WeeklyWidgetUpdates.stop()}
    @Test fun `month action without widget identity cannot create persistent widget state`(){
        val before=prefs.all.toMap()
        CalendarWidgetProvider().onReceive(app,Intent(CalendarWidgetProvider.ACTION_MONTH_NEXT))
        println("AUDIT_MONTH_OWNER missing_id prefsChanged=${prefs.all!=before}")
        assertEquals("No identity means no owned widget state",before,prefs.all)
    }
    @Test fun `uninstalled widget identity cannot create persistent state or throw`(){
        val id=909909
        val manager=AppWidgetManager.getInstance(app)
        assertFalse(id in manager.getAppWidgetIds(ComponentName(app,CalendarWidgetProvider::class.java)))
        val before=prefs.all.toMap()
        val failure=runCatching{CalendarWidgetProvider().onReceive(app,Intent(CalendarWidgetProvider.ACTION_MONTH_NEXT)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id))}.exceptionOrNull()
        println("AUDIT_MONTH_OWNER uninstalled_id=$id prefsChanged=${prefs.all!=before} error=${failure?.javaClass?.simpleName}")
        assertEquals("A stale action cannot create absent widget preferences",before,prefs.all)
        assertNull("Absent widget action is a bounded no-op",failure)
    }
    @Test fun `installed widget still advances one month and refreshes its visible header`(){
        val manager=AppWidgetManager.getInstance(app);val shadow=shadowOf(manager)
        val id=shadow.createWidget(CalendarWidgetProvider::class.java,R.layout.widget_month_calendar)
        val before=CalendarWidgetProvider.currentMonth(app,id)
        val title=shadow.getViewFor(id).findViewById<TextView>(R.id.widget_month_title).text.toString()
        CalendarWidgetProvider().onReceive(app,Intent(CalendarWidgetProvider.ACTION_MONTH_NEXT)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id))
        assertEquals(before.plusMonths(1),CalendarWidgetProvider.currentMonth(app,id))
        assertNotEquals(title,shadow.getViewFor(id).findViewById<TextView>(R.id.widget_month_title).text.toString())
        assertEquals(1,prefs.getInt("month_offset_$id",0))
    }
}
