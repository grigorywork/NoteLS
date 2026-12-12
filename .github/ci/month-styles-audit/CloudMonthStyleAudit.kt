package com.notessync.app.audit

import android.app.AlarmManager
import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.Parcel
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import androidx.room.withTransaction
import com.notessync.app.R
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.settings.BackupFrequency
import com.notessync.app.settings.CalendarTextSize
import com.notessync.app.settings.CalendarWidgetFont
import com.notessync.app.settings.CalendarWidgetTypography
import com.notessync.app.settings.MonthCalendarStyle
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.widget.CalendarWidgetProvider
import com.notessync.app.widget.CalendarWidgetViews
import com.notessync.app.widget.CompactWidgetPreferences
import com.notessync.app.widget.MonthWidgetFrame
import com.notessync.app.widget.WeeklyWidgetUpdates
import com.notessync.app.widget.WidgetDayBoundary
import com.notessync.app.widget.loadWidgetDays
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.Random
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class CloudMonthStyleAudit : MonthStyleScenarios() {
    @Test fun monthStylesSegment() = runSegment(repairs = false)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class CloudMonthFixVerification : MonthStyleScenarios() {
    @Test fun monthFixSegment() = runSegment(repairs = true)
}

/** Host-state and real Android raster checks. Native launcher and energy results are separate. */
abstract class MonthStyleScenarios {
    private enum class Family(val settings: Boolean, val repairs: Boolean) {
        APP_STYLE(true, false), WIDGET_STYLE(true, false), STYLE_REMOTE_VIEWS(true, false),
        NAV_RESIZE(false, false), CACHE_REFRESH(false, false), CLOCK_BOUNDARY(false, false), VISIBLE_DAY_QUERY(false, false),
        FIX_APP_STATE(true, true), FIX_WIDGET_STATE(true, true), FIX_PARCEL_REPLAY(true, true),
        FIX_STYLE_IN_FLIGHT(false, true), FIX_SAME_CACHE(false, true), FIX_CLOCK_RESTORE(false, true), FIX_RESIZE_BOUNDS(false, true)
    }

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val settings get() = SettingsRepository.get(app)
    private val prefs get() = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val db get() = AppDatabase.get(app)
    private val widgets get() = AppWidgetManager.getInstance(app)
    private val alarms get() = app.getSystemService(AlarmManager::class.java)
    private val styles = MonthCalendarStyle.entries
    private val testedAppStyles = mutableSetOf<MonthCalendarStyle>()
    private val testedWidgetStyles = mutableSetOf<MonthCalendarStyle>()
    private val testedRenderPairs = mutableSetOf<Pair<MonthCalendarStyle, MonthCalendarStyle>>()
    private lateinit var fixtureDay: LocalDate
    private var widget = 0
    private var peer = 0
    private var observedInFlight = false
    private val loadedFixtureDays = mutableSetOf<Long>()

    private val hostClock = Class.forName("java.lang.management.ManagementFactory")
        .getMethod("getRuntimeMXBean").invoke(null)
    private val uptimeMethod = Class.forName("java.lang.management.RuntimeMXBean").getMethod("getUptime")
    private fun uptime() = uptimeMethod.invoke(hostClock) as Long

    @Before fun init() {
        AppDatabase.closeInstance()
        app.deleteDatabase("notessync.db")
        settings.setBackupFrequency(BackupFrequency.MANUAL)
        assertEquals(listOf("TEAL", "GLASS", "LINEN", "WEEKS", "AGENDA"), styles.map { it.name })
        assertEquals(MonthCalendarStyle.TEAL, settings.state.value.calendarMonthStyle)
        assertEquals(MonthCalendarStyle.TEAL, settings.state.value.monthWidgetStyle)
        fixtureDay = LocalDate.of(2032, 4, 15)
        runBlocking {
            db.noteDao().upsert(NoteEntity(title = "PUBLIC MONTH APPT", dayKey = fixtureDay.toEpochDay(),
                isTask = true, isCompleted = true))
            db.noteDao().upsert(NoteEntity(title = "PRIVATE MONTH APPT", dayKey = fixtureDay.toEpochDay(),
                isTask = true, isProtected = true))
            for (index in 1..8) db.noteDao().upsert(NoteEntity(title = "Visible 42-day range $index",
                dayKey = fixtureDay.plusDays(index.toLong()).toEpochDay(), content = "Long body is outside widget projection\n".repeat(128)))
            for (day in listOf(LocalDate.of(2026, 8, 15), LocalDate.of(2026, 9, 15))) {
                db.noteDao().upsert(NoteEntity(title = "PUBLIC RENDER APPT", dayKey = day.toEpochDay(), isTask = true))
                db.noteDao().upsert(NoteEntity(title = "PRIVATE RENDER APPT", dayKey = day.toEpochDay(), isProtected = true))
            }
        }
        widget = shadowOf(widgets).createWidget(CalendarWidgetProvider::class.java, R.layout.widget_month_calendar)
        peer = shadowOf(widgets).createWidget(CalendarWidgetProvider::class.java, R.layout.widget_month_calendar)
        assertNotEquals(widget, peer)
    }

    @After fun close() {
        WeeklyWidgetUpdates.stop()
        shadowOf(alarms).scheduledAlarms.toList().forEach { alarm ->
            alarm.operation?.let { alarms.cancel(it); it.cancel() }
        }
        AppDatabase.closeInstance()
    }

    protected fun runSegment(repairs: Boolean): Unit = runBlocking {
        val seconds = System.getProperty("notels.audit.active.seconds").toLong()
        require(seconds == 30L || seconds == 3600L)
        val perGroup = seconds * 500
        val seed = System.getProperty("notels.audit.seed").toLong() + if (repairs) 100 else 0
        val lane = if (repairs) "fix_verification" else "audit"
        val ledger = File(requireNotNull(System.getProperty("notels.audit.ledger.dir")), "$lane/operations.tsv")
        ledger.parentFile?.mkdirs()
        check(ledger.createNewFile())
        val stop = System.getProperty("notels.audit.stop.file")?.let(::File)
        val random = Random(seed)
        val workload = Family.entries.filter { it.repairs == repairs }
        val counts = IntArray(Family.entries.size)
        val active = LongArray(2)
        val covered = mutableSetOf<Family>()
        val boot = uptime()
        val epoch = Instant.now().toEpochMilli()
        val worker = Class.forName("java.lang.management.RuntimeMXBean").getMethod("getName").invoke(hostClock) as String
        check(worker.matches(Regex("[1-9][0-9]*@[A-Za-z0-9_.-]+")))
        val timing = File(ledger.parentFile, "timing.json")
        check(timing.createNewFile())
        timing.writeText("""{"host_uptime_ms":$boot,"epoch_ms":$epoch,"worker":"$worker"}""")
        var heartbeat = boot
        var sequence = 0
        ledger.bufferedWriter().use { out ->
            out.appendLine("# started utc=${Instant.now()} seed=$seed target_ms=${seconds * 1000}")
            out.appendLine("outcome\tsequence\tfamily\tcase_seed\tfile_bytes\tstart_host_ms\tend_host_ms\tactive_ms")
            out.flush()
            while (active.any { it < perGroup }) {
                check(sequence < 250_000 && uptime() - boot <= seconds * 3000 + 60_000)
                check(stop?.isFile != true)
                val group = if ((active[0] <= active[1] && active[0] < perGroup) || active[1] >= perGroup) 0 else 1
                val choices = workload.filter { it.settings == (group == 0) }
                val family = choices[choices.indices.minBy { counts[choices[it].ordinal] }]
                val occurrence = counts[family.ordinal]++
                val caseSeed = random.nextLong()
                val start = uptime()
                val result = runCatching { withTimeout(15_000) { verify(family, occurrence, Random(caseSeed)) } }
                val end = uptime()
                val maxCredit = end - start
                val duration = if (result.isSuccess && maxCredit in 1..3000) maxCredit else 0L
                val outcome = when {
                    result.isFailure -> "failed"
                    duration == 0L -> "excluded"
                    else -> "passed"
                }
                out.appendLine("$outcome\t${++sequence}\t$family\t$caseSeed\t0\t$start\t$end\t$duration")
                if (result.isFailure) out.flush()
                result.getOrThrow()
                if (duration > 0) covered += family
                active[group] += duration
                if (end - heartbeat >= 60_000) {
                    heartbeat = end
                    out.flush()
                    println("MONTH_STYLE_AUDIT lane=$lane settings_ms=${active[0]} runtime_ms=${active[1]} checks=$sequence")
                }
            }
            check(covered == workload.toSet())
            check(testedAppStyles == styles.toSet() && testedWidgetStyles == styles.toSet())
            check(testedRenderPairs.size == styles.size * (styles.size - 1))
            if (repairs) check(observedInFlight) { "No genuine in-flight widget load was observed" }
            out.appendLine("# completed utc=${Instant.now()} active_ms=${active.sum()} cases=$sequence coverage=${covered.size}/${workload.size}")
            out.flush()
        }
        println("MONTH_STYLE_AUDIT completed lane=$lane settings_ms=${active[0]} runtime_ms=${active[1]} checks=$sequence")
    }

    private suspend fun verify(family: Family, occurrence: Int, random: Random) = when (family) {
        Family.APP_STYLE, Family.FIX_APP_STATE -> testedAppStyles.add(changeStyle(occurrence, forWidget = false))
        Family.WIDGET_STYLE, Family.FIX_WIDGET_STATE -> testedWidgetStyles.add(changeStyle(occurrence, forWidget = true))
        Family.STYLE_REMOTE_VIEWS -> renderModes(occurrence, random)
        Family.FIX_PARCEL_REPLAY -> renderModes(occurrence, random, reapply = true)
        Family.NAV_RESIZE -> navResize(random, checkBounds = false)
        Family.FIX_RESIZE_BOUNDS -> navResize(random, checkBounds = true)
        Family.CACHE_REFRESH, Family.FIX_SAME_CACHE -> cacheRefresh(occurrence)
        Family.CLOCK_BOUNDARY -> clockBoundary(random)
        Family.VISIBLE_DAY_QUERY -> visibleDayQuery()
        Family.FIX_STYLE_IN_FLIGHT -> styleWhileLoading(occurrence)
        Family.FIX_CLOCK_RESTORE -> clockRestore(occurrence, random)
    }

    private suspend fun changeStyle(occurrence: Int, forWidget: Boolean, onRequested: (() -> Unit)? = null): MonthCalendarStyle {
        val before = settings.state.value
        val current = if (forWidget) before.monthWidgetStyle else before.calendarMonthStyle
        val target = styles[occurrence % styles.size].let { if (it != current) it else styles[(occurrence + 1) % styles.size] }
        val key = if (forWidget) "calendar_widget_month_style" else "calendar_month_style"
        val previous = prefs.all
        if (forWidget) settings.updateMonthWidgetStyle(target) else settings.updateCalendarMonthStyle(target)
        onRequested?.invoke()
        val expected = if (forWidget) before.copy(monthWidgetStyle = target) else before.copy(calendarMonthStyle = target)
        assertEquals(expected, settings.state.value)
        assertEquals(target.name, prefs.getString(key, null))
        assertEquals(previous - key, prefs.all - key)
        val saved = prefs.all
        if (forWidget) settings.updateMonthWidgetStyle(target) else settings.updateCalendarMonthStyle(target)
        assertEquals(saved, prefs.all)
        assertEquals(expected, settings.state.value)
        if (forWidget) {
            awaitStyle(widget, target)
            awaitStyle(peer, target)
        }
        return target
    }

    private suspend fun awaitStyle(id: Int, target: MonthCalendarStyle) = withContext(Dispatchers.IO) {
        // A live condition from the actual asynchronous provider update bounds this wait.
        while (shadowOf(widgets).getViewFor(id).findViewById<TextView>(R.id.widget_weekday_mon)?.currentTextColor != target.palette.muted) {
            delay(2)
        }
    }

    private suspend fun renderModes(occurrence: Int, random: Random, reapply: Boolean = false) {
        val style = styles[occurrence % styles.size]
        val comparison = styles[(occurrence + 1 + (occurrence / styles.size % (styles.size - 1))) % styles.size]
        val anchor = if (occurrence % 2 == 0) LocalDate.of(2026, 8, 15) else LocalDate.of(2026, 9, 15)
        val cfg = Configuration(app.resources.configuration).apply {
            densityDpi = listOf(160, 320, 440)[random.nextInt(3)]
            fontScale = if (random.nextBoolean()) 1.0f else 1.6f
        }
        val context = app.createConfigurationContext(cfg)
        val typography = CalendarWidgetTypography(CalendarWidgetFont.entries[random.nextInt(CalendarWidgetFont.entries.size)],
            CalendarTextSize.LARGE)
        val width = listOf(240, 296, 320)[random.nextInt(3)]
        val height = if (width == 240) 360 else 520
        val state = settings.state.value.copy(widgetAlpha = if (random.nextBoolean()) .35f else 1f)
        val frame = MonthWidgetFrame(YearMonth.from(anchor), anchor, anchor.toEpochDay(), CompactWidgetPreferences.from(state),
            typography, height, widthDp = width, style = style)
        val days = loadWidgetDays(db, frame.firstDay, frame.lastDay)
        assertEquals(listOf("PUBLIC RENDER APPT"), days.getValue(anchor.toEpochDay()).entries.map { it.title })
        val first = render(context, frame, days, width, height)
        val second = render(context, frame.copy(style = comparison), days, width, height)
        assertNotEquals("Visible styles $style and $comparison must differ", first, second)
        assertEquals(first, render(context, frame, days, width, height, prior = comparison.takeIf { reapply }))
        testedRenderPairs.add(style to comparison)
    }

    private fun render(context: Context, frame: MonthWidgetFrame,
        days: Map<Long, com.notessync.app.widget.WidgetDaySnapshot>, widthDp: Int, heightDp: Int,
        prior: MonthCalendarStyle? = null): Long {
        val parcel = Parcel.obtain()
        val parent = FrameLayout(context)
        try {
            CalendarWidgetViews.build(context, widget, frame, days).writeToParcel(parcel, 0)
            assertTrue("Month RemoteViews payload exceeds 256 KiB", parcel.dataSize() < 256 * 1024)
            parcel.setDataPosition(0)
            val after = RemoteViews.CREATOR.createFromParcel(parcel)
            if (prior == null) parent.addView(after.apply(context, parent))
            else {
                val reused = CalendarWidgetViews.build(context, widget, frame.copy(style = prior), days).apply(context, parent)
                parent.addView(reused)
                after.reapply(context, reused)
            }
        } finally { parcel.recycle() }
        val density = context.resources.displayMetrics.density
        val width = (widthDp * density).roundToInt()
        val height = (heightDp * density).roundToInt()
        parent.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        parent.layout(0, 0, width, height)
        assertTrue(parent.findViewById<TextView>(R.id.widget_month_title).text.isNotBlank())
        assertNotNull(parent.findViewById<ImageView>(R.id.widget_bg).drawable)
        val grid = parent.findViewById<ViewGroup>(R.id.calendar_grid)
        assertEquals(frame.weeks.size, grid.childCount)
        for (row in 0 until grid.childCount) assertEquals(7, (grid.getChildAt(row) as ViewGroup).childCount)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(0xff323140.toInt())
            parent.draw(Canvas(bitmap))
            val stride = (width / 32).coerceAtLeast(1)
            var fold = 1L
            for (y in stride until height step stride) for (x in stride until width step stride) {
                fold = 31 * fold + bitmap.getPixel(x, y)
            }
            return fold
        } finally { bitmap.recycle() }
    }

    private suspend fun navResize(random: Random, checkBounds: Boolean) {
        val selected = CalendarWidgetProvider.currentMonth(app, widget)
        val unchanged = CalendarWidgetProvider.currentMonth(app, peer)
        val step = if (random.nextBoolean()) 1L else -1L
        val next = if (step > 0) CalendarWidgetProvider.ACTION_MONTH_NEXT else CalendarWidgetProvider.ACTION_MONTH_PREV
        val back = if (step > 0) CalendarWidgetProvider.ACTION_MONTH_PREV else CalendarWidgetProvider.ACTION_MONTH_NEXT
        fun send(action: String) = CalendarWidgetProvider().onReceive(app, Intent(action)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget))
        val widthDp = if (random.nextBoolean()) 240 else 320
        val heightDp = if (random.nextBoolean()) 360 else 520
        val options = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, widthDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, heightDp)
        }
        widgets.updateAppWidgetOptions(widget, options)
        send(next)
        CalendarWidgetProvider.updateWidget(app, widgets, widget).join()
        assertEquals(selected.plusMonths(step), CalendarWidgetProvider.currentMonth(app, widget))
        assertEquals(unchanged, CalendarWidgetProvider.currentMonth(app, peer))
        val mounted = shadowOf(widgets).getViewFor(widget)
        assertTrue(mounted.findViewById<TextView>(R.id.widget_month_title).text.isNotBlank())
        if (checkBounds) {
            val density = app.resources.displayMetrics.density
            val width = (widthDp * density).roundToInt()
            val height = (heightDp * density).roundToInt()
            mounted.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            mounted.layout(0, 0, width, height)
            val grid = mounted.findViewById<ViewGroup>(R.id.calendar_grid)
            assertEquals(CalendarWidgetViews.rows(selected.plusMonths(step)).size, grid.childCount)
            for (row in 0 until grid.childCount) {
                val week = grid.getChildAt(row) as ViewGroup
                assertTrue(week.height > 0 && week.bottom <= grid.height)
                assertEquals(7, week.childCount)
                for (column in 0 until week.childCount) assertTrue(week.getChildAt(column).width > 0)
            }
        }
        send(back)
        CalendarWidgetProvider.updateWidget(app, widgets, widget).join()
        assertEquals(selected, CalendarWidgetProvider.currentMonth(app, widget))
    }

    private suspend fun cacheRefresh(occurrence: Int) {
        val month = CalendarWidgetProvider.currentMonth(app, widget)
        CalendarWidgetProvider.updateWidget(app, widgets, widget).join()
        fun title() = shadowOf(widgets).getViewFor(widget).findViewById<TextView>(R.id.widget_month_title).text.toString()
        val before = title()
        assertTrue(before.isNotBlank())
        seedStaleHostView()
        assertEquals(STALE, title())
        CalendarWidgetProvider.updateWidget(app, widgets, widget).join()
        assertEquals("An identical request must not republish RemoteViews", STALE, title())
        changeStyle(occurrence, forWidget = true)
        assertEquals("Settings change must publish without a second caller", before, title())
        val provider = ComponentName(app, CalendarWidgetProvider::class.java)
        assertEquals(setOf(widget, peer), widgets.getAppWidgetIds(provider).toSet())
        assertEquals(month, CalendarWidgetProvider.currentMonth(app, widget))
    }

    private suspend fun styleWhileLoading(occurrence: Int) = coroutineScope {
        val fixture = "Retain entries across a style operation"
        val today = LocalDate.now().toEpochDay()
        if (loadedFixtureDays.add(today)) db.noteDao().upsert(NoteEntity(title = fixture, dayKey = today, isTask = true))
        val transactionEntered = CompletableDeferred<Unit>()
        val styleRequested = CompletableDeferred<Unit>()
        val writer = launch(Dispatchers.IO) {
            db.withTransaction {
                transactionEntered.complete(Unit)
                styleRequested.await()
            }
        }
        try {
            transactionEntered.await()
            val load = CalendarWidgetProvider.updateWidget(app, widgets, widget)
            val target = changeStyle(occurrence, forWidget = true, onRequested = {
                assertFalse("The real Room load must still be in flight when the style request returns", load.isCompleted)
                observedInFlight = true
                styleRequested.complete(Unit)
            })
            writer.join()
            load.join()
            awaitStyle(widget, target)
            assertTrue(loadWidgetDays(db, today, today).getValue(today).entries.any { it.title == fixture })
        } finally {
            styleRequested.complete(Unit)
        }
    }

    private suspend fun clockRestore(occurrence: Int, random: Random) {
        val title = shadowOf(widgets).getViewFor(widget).findViewById<TextView>(R.id.widget_month_title)
        assertTrue(title.text.isNotBlank())
        seedStaleHostView()
        val actions = listOf(Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)
        CalendarWidgetProvider().onReceive(app, Intent(actions[occurrence % actions.size]))
        clockBoundary(random)
        assertNotEquals(STALE, shadowOf(widgets).getViewFor(widget).findViewById<TextView>(R.id.widget_month_title).text.toString())
    }

    private fun seedStaleHostView() {
        widgets.updateAppWidget(widget, RemoteViews(app.packageName, R.layout.widget_month_calendar).apply {
            setTextViewText(R.id.widget_month_title, STALE)
        })
    }

    private fun clockBoundary(random: Random) {
        val zone = ZoneId.of(listOf("UTC", "Asia/Kathmandu", "America/Goose_Bay", "America/New_York")[random.nextInt(4)])
        val now = Instant.ofEpochSecond(1_750_000_000L + random.nextInt(62_000_000)).toEpochMilli()
        val first = WidgetDayBoundary.next(now, zone)
        val before = Instant.ofEpochMilli(first - 1).atZone(zone).toLocalDate()
        val after = Instant.ofEpochMilli(first).atZone(zone).toLocalDate()
        assertTrue(first > now && before != after)
        assertTrue(WidgetDayBoundary.schedule(app)); assertTrue(WidgetDayBoundary.schedule(app))
        val alarm = shadowOf(alarms).scheduledAlarms.single { scheduled -> scheduled.operation?.let {
            shadowOf(it).savedIntent.action == WidgetDayBoundary.ACTION
        } == true }
        assertEquals(AlarmManager.RTC, alarm.type)
        val armed = Instant.ofEpochMilli(alarm.triggerAtTime).atZone(ZoneId.systemDefault())
        assertEquals(LocalTime.MIDNIGHT, armed.toLocalTime())
        assertEquals(LocalDate.now().plusDays(1), armed.toLocalDate())
    }

    private suspend fun visibleDayQuery() {
        val key = fixtureDay.toEpochDay()
        val days = loadWidgetDays(db, key - 10, key + 31)
        assertEquals("PUBLIC MONTH APPT", days.getValue(key).entries.single().title)
        assertEquals(1L, days.getValue(key).total)
        assertTrue((0..8).all { key + it in days })
        assertFalse(loadWidgetDays(db, key + 9, key + 50).containsKey(key))
    }

    private companion object {
        const val STALE = "Local harness snapshot, not an actual NoteLS value"
    }
}
