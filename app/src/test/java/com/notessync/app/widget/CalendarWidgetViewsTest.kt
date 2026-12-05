package com.notessync.app.widget

import android.app.Application
import android.appwidget.AppWidgetManager
import android.os.Parcel
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import com.notessync.app.R
import com.notessync.app.settings.CalendarWidgetTypography
import com.notessync.app.settings.SettingsState
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class CalendarWidgetViewsTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun `dates survive a data-less IPC frame and reapply without duplicated cells`() {
        val today = LocalDate.of(2026, 12, 5)
        val frame = MonthWidgetFrame(YearMonth.from(today), today, today.toEpochDay(),
            CompactWidgetPreferences.from(SettingsState(widgetAlpha = 0.35f)), CalendarWidgetTypography(), 400)
        val month = CalendarWidgetViews.build(app, 31, frame, emptyMap())
        val parcel = Parcel.obtain()
        val restored = try {
            month.writeToParcel(parcel, 0)
            assertTrue("Calendar snapshot exceeds its IPC budget", parcel.dataSize() < 256 * 1024)
            parcel.setDataPosition(0)
            RemoteViews.CREATOR.createFromParcel(parcel)
        } finally { parcel.recycle() }
        val root = restored.apply(app, FrameLayout(app))
        assertEquals(89, root.findViewById<ImageView>(R.id.widget_bg).imageAlpha)
        val grid = root.findViewById<ViewGroup>(R.id.calendar_grid)
        assertEquals(5, grid.childCount)
        val first = (grid.getChildAt(0) as ViewGroup).getChildAt(0)
        assertEquals("30", first.findViewById<TextView>(R.id.day_number).text.toString())
        assertTrue(first.performClick())
        val launch = shadowOf(app).nextStartedActivity
        assertEquals(LocalDate.of(2026, 11, 30).toEpochDay(), launch.getLongExtra(CalendarWidgetProvider.EXTRA_DAY_KEY, -1))
        assertEquals(31, launch.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1))
        assertFalse(launch.getBooleanExtra(QuickNoteActivity.EXTRA_QUICK_ADD, true))
        val august = YearMonth.of(2026, 8)
        CalendarWidgetViews.build(app, 31, frame.copy(month = august, requestedDay = august.atDay(1).toEpochDay()), emptyMap())
            .reapply(app, root)
        assertEquals(6, grid.childCount)
        assertTrue((0 until grid.childCount).all { (grid.getChildAt(it) as ViewGroup).childCount == 7 })
        restored.reapply(app, root)
        assertEquals(5, grid.childCount)
    }
}
