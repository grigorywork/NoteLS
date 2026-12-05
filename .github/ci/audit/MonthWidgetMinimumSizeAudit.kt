package com.notessync.app.audit

import android.app.Application
import android.content.res.Configuration
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.notessync.app.R
import com.notessync.app.settings.CalendarTextSize
import com.notessync.app.settings.CalendarWidgetFont
import com.notessync.app.settings.CalendarWidgetTypography
import com.notessync.app.settings.SettingsState
import com.notessync.app.widget.CalendarWidgetViews
import com.notessync.app.widget.CompactWidgetPreferences
import com.notessync.app.widget.MonthWidgetFrame
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MonthWidgetMinimumSizeAudit {
    @Test fun measureNativeDateLinesAtTheDeclaredMinimumSize() {
        val app = RuntimeEnvironment.getApplication()
        val preferences = CompactWidgetPreferences.from(SettingsState())
        val month = YearMonth.of(2026, 8)
        val current = LocalDate.of(2026, 8, 1)
        for (dp in listOf(160, 440, 480)) {
            for (scale in listOf(1f, 1.6f, 2f)) {
                val configuration = Configuration(app.resources.configuration).apply {
                    densityDpi = dp
                    fontScale = scale
                }
                val context = app.createConfigurationContext(configuration)
                val density = context.resources.displayMetrics.density
                for (font in CalendarWidgetFont.entries) {
                    val frame = MonthWidgetFrame(month, current, current.toEpochDay(), preferences,
                        CalendarWidgetTypography(font, CalendarTextSize.LARGE), 284, widthDp = 224)
                    val root = CalendarWidgetViews.build(context, 101, frame, emptyMap())
                        .apply(context, FrameLayout(context))
                    // A 240 x 300dp AppWidgetHost reserves 8dp of widget padding per edge.
                    val width = (224 * density).toInt()
                    val height = (284 * density).toInt()
                    root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                    root.layout(0, 0, width, height)
                    val grid = root.findViewById<ViewGroup>(R.id.calendar_grid)
                    assertEquals(6, grid.childCount)
                    var clipped = 0
                    var smallestCell = Int.MAX_VALUE
                    var largestDate = 0
                    for (row in 0 until 6) {
                        val week = grid.getChildAt(row) as ViewGroup
                        assertEquals(7, week.childCount)
                        for (column in 0 until 7) {
                            val cell = week.getChildAt(column)
                            val date = cell.findViewById<TextView>(R.id.day_number)
                            val description = "api=${Build.VERSION.SDK_INT} density=$dp scale=$scale family=$font date=${date.text}"
                            assertEquals(description, 1, date.layout.lineCount)
                            assertEquals(description, 0, date.layout.getEllipsisCount(0))
                            if (date.layout.height > minOf(cell.height, date.height)) clipped++
                            smallestCell = minOf(smallestCell, cell.height)
                            largestDate = maxOf(largestDate, date.layout.height)
                        }
                    }
                    assertEquals("api=${Build.VERSION.SDK_INT} density=$dp scale=$scale family=$font", 0, clipped)
                    val titles = listOf(
                        R.id.widget_month_title, R.id.widget_weekday_mon, R.id.widget_weekday_tue,
                        R.id.widget_weekday_wed, R.id.widget_weekday_thu, R.id.widget_weekday_fri,
                        R.id.widget_weekday_sat, R.id.widget_weekday_sun,
                    )
                    for (id in titles) {
                        val heading = root.findViewById<TextView>(id)
                        val description = "api=${Build.VERSION.SDK_INT} density=$dp scale=$scale family=$font " +
                            "caption=${heading.text} size=${heading.textSize} width=${heading.width} " +
                            "contentWidth=${heading.layout.width}"
                        assertEquals(description, 1, heading.layout.lineCount)
                        assertEquals(description, 0, heading.layout.getEllipsisCount(0))
                    }
                    println("MONTH_WIDGET_MINIMUM api=${Build.VERSION.SDK_INT} density=$dp fontScale=$scale " +
                        "font=$font rows=6 clipped=$clipped smallestCell=$smallestCell largestDate=$largestDate")
                }
            }
        }
    }
}
