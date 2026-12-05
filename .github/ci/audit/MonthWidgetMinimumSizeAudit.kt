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
                for (font in listOf(CalendarWidgetFont.DEFAULT, CalendarWidgetFont.MONO)) {
                    val frame = MonthWidgetFrame(month, current, current.toEpochDay(), preferences,
                        CalendarWidgetTypography(font, CalendarTextSize.LARGE), 300)
                    val root = CalendarWidgetViews.build(context, 101, frame, emptyMap())
                        .apply(context, FrameLayout(context))
                    val width = (240 * density).toInt()
                    val height = (300 * density).toInt()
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
                            assertEquals(1, date.layout.lineCount)
                            if (date.layout.height > minOf(cell.height, date.height)) clipped++
                            smallestCell = minOf(smallestCell, cell.height)
                            largestDate = maxOf(largestDate, date.layout.height)
                        }
                    }
                    println("MONTH_WIDGET_MINIMUM api=${Build.VERSION.SDK_INT} density=$dp fontScale=$scale " +
                        "font=$font rows=6 clipped=$clipped smallestCell=$smallestCell largestDate=$largestDate")
                }
            }
        }
    }
}
