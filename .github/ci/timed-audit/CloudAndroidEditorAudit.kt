package com.notessync.app.audit

import android.app.AlarmManager
import android.app.Application
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Looper
import android.os.Parcel
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.notessync.app.R
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.notes.photos.PhotoDisplaySize
import com.notessync.app.notes.tables.NoteTables
import com.notessync.app.notes.tables.TableCellRef
import com.notessync.app.notes.tables.TableFormatScope
import com.notessync.app.notes.text.FormatKind
import com.notessync.app.reminders.createReminderChannel
import com.notessync.app.security.ProtectionSession
import com.notessync.app.settings.BackupFrequency
import com.notessync.app.settings.CalendarTextSize
import com.notessync.app.settings.CalendarWidgetFont
import com.notessync.app.settings.CalendarWidgetTypography
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.settings.SettingsState
import com.notessync.app.ui.calendar.weeklyCalendarCopies
import com.notessync.app.ui.notes.NoteEditorViewModel
import com.notessync.app.ui.notes.NoteFilter
import com.notessync.app.ui.notes.NoteSort
import com.notessync.app.ui.notes.NotesViewModel
import com.notessync.app.ui.notes.noteBackground
import com.notessync.app.ui.notes.notePresetForeground
import com.notessync.app.ui.tasks.TaskDeadlines
import com.notessync.app.ui.tasks.TaskDueFilter
import com.notessync.app.ui.tasks.TaskFilters
import com.notessync.app.widget.CalendarWidgetViews
import com.notessync.app.widget.CompactWidgetPreferences
import com.notessync.app.widget.MonthWidgetFrame
import com.notessync.app.widget.WidgetDayBoundary
import com.notessync.app.widget.loadWidgetDays
import com.notessync.appearance.NoteBackgroundPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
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
import java.util.UUID

/** Synthetic stateful UI-model and RemoteViews scenarios. Host runtime is not a phone benchmark. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class CloudAndroidEditorAudit {
    private enum class Family {
        STOPWATCH, DEADLINE_COUNTDOWN, CALENDAR_RECURRENCE, OVERDUE_BOUNDARY,
        INLINE_TABLE, INLINE_PHOTO, NOTE_BACKGROUND, MONTH_WIDGET,
    }

    private data class Work(val fileBytes: Long = 0L, val verify: suspend () -> Unit)

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val db get() = AppDatabase.get(app)
    private val alarms get() = app.getSystemService(AlarmManager::class.java)
    private lateinit var models: ViewModelStore
    private var openedEditors = 0

    // Robolectric virtual time must not be used for the CI ledger.
    private val hostClock = Class.forName("java.lang.management.ManagementFactory")
        .getMethod("getRuntimeMXBean").invoke(null)
    private val uptimeMethod = Class.forName("java.lang.management.RuntimeMXBean").getMethod("getUptime")
    private fun uptime(): Long = uptimeMethod.invoke(hostClock) as Long

    @Before fun before() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        AppDatabase.closeInstance()
        app.deleteDatabase("notessync.db")
        ProtectionSession.lockAll()
        SettingsRepository.get(app).setBackupFrequency(BackupFrequency.MANUAL)
        app.createReminderChannel()
    }

    @After fun after() {
        AppDatabase.closeInstance()
        ProtectionSession.lockAll()
        Dispatchers.resetMain()
    }

    @Test fun editorAndCalendarSegment() = runBlocking {
        val target = requireNotNull(System.getProperty("notels.audit.active.seconds")).toLong()
            .also { require(it in 1..3600) } * 1000
        val seed = (System.getProperty("notels.audit.seed") ?: "2026121102").toLong()
        require(seed >= 0)
        val random = Random(seed)
        val ledger = File(requireNotNull(System.getProperty("notels.audit.ledger")))
        ledger.parentFile?.mkdirs()
        check(ledger.createNewFile()) { "The audit requires a fresh ledger" }
        val stop = System.getProperty("notels.audit.stop.file")?.let(::File)
        val fixtures = File(app.filesDir, "attachments/editor-audit-${UUID.randomUUID()}")
        val covered = mutableSetOf<Family>()
        var completed = 0
        var active = 0L
        val boot = uptime()
        var heartbeat = boot
        ledger.bufferedWriter().use { log ->
            log.appendLine("# started utc=${Instant.now()} seed=$seed target_ms=$target")
            log.appendLine("outcome\tsequence\tfamily\tcase_seed\tfile_bytes\tstart_host_ms\tend_host_ms\tactive_ms")
            log.flush()
            try {
                while (active < target || covered.size < Family.entries.size) {
                    check(completed < 500_000 && uptime() - boot <= 3 * target + 60_000) { "Editor audit budget exhausted" }
                    check(stop?.isFile != true) { "Editor audit stopped" }
                    val family = Family.entries[completed % Family.entries.size]
                    val caseSeed = random.nextLong()
                    models = ViewModelStore()
                    openedEditors = 0
                    shadowOf(Looper.getMainLooper()).idle()
                    var started = uptime()
                    var ended = started
                    var bytes = 0L
                    val checked = runCatching {
                        try {
                            val work = withTimeout(15_000) { prepare(family, Random(caseSeed), fixtures) }
                            bytes = work.fileBytes
                            check(stop?.isFile != true) { "Editor audit stopped before operation" }
                            started = uptime()
                            try {
                                withTimeout(15_000) { work.verify() }
                            } finally {
                                ended = uptime()
                            }
                        } finally {
                            models.clear()
                            shadowOf(alarms).scheduledAlarms.toList().forEach { alarm ->
                                alarm.operation?.let { pending -> alarms.cancel(pending); pending.cancel() }
                            }
                            withContext(Dispatchers.IO) { db.clearAllTables() }
                            check(fixtures.deleteRecursively()) { "Cannot clear disposable attachment fixtures" }
                            ProtectionSession.lockAll()
                            shadowOf(Looper.getMainLooper()).idle()
                        }
                    }
                    val delta = ended - started
                    val credit = if (checked.isSuccess && delta in 1..3_000) delta else 0L
                    val status = if (checked.isFailure) "failed" else if (credit > 0) "passed" else "excluded"
                    log.appendLine("$status\t${completed + 1}\t$family\t$caseSeed\t$bytes\t$started\t$ended\t$credit")
                    if (checked.isFailure) log.flush()
                    checked.getOrThrow()
                    completed++
                    if (credit > 0) covered.add(family)
                    active += credit
                    if (uptime() - heartbeat >= 60_000) {
                        log.flush()
                        println("CLOUD_ANDROID_EDITOR_AUDIT status=running active_ms=$active cases=$completed coverage=${covered.size}/${Family.entries.size}")
                        heartbeat = uptime()
                    }
                }
            } finally {
                check(fixtures.deleteRecursively())
            }
            log.appendLine("# completed utc=${Instant.now()} active_ms=$active cases=$completed coverage=${covered.size}/${Family.entries.size}")
            log.flush()
            println("CLOUD_ANDROID_EDITOR_AUDIT status=completed active_ms=$active cases=$completed coverage=${covered.size}/${Family.entries.size}")
        }
    }

    private suspend fun prepare(family: Family, random: Random, fixtures: File): Work = when (family) {
        Family.STOPWATCH -> stopwatch()
        Family.DEADLINE_COUNTDOWN -> deadlineCountdown(random)
        Family.CALENDAR_RECURRENCE -> calendarRecurrence(random)
        Family.OVERDUE_BOUNDARY -> overdueBoundary()
        Family.INLINE_TABLE -> inlineTable(random)
        Family.INLINE_PHOTO -> inlinePhoto(random, fixtures)
        Family.NOTE_BACKGROUND -> backgroundProjection(random)
        Family.MONTH_WIDGET -> monthWidget(random)
    }

    private fun fixtureText(random: Random) = "Synthetic note\n" + "аб😀xy".repeat(1 + random.nextInt(600))

    private suspend fun save(note: NoteEntity): NoteEntity = note.copy(id = db.noteDao().upsert(note))

    private suspend fun open(note: NoteEntity? = null): NoteEditorViewModel {
        val args: Map<String, Any?> = if (note == null) mapOf("isTask" to true)
            else mapOf("noteId" to note.id, "isTask" to note.isTask)
        val vm = NoteEditorViewModel(app, SavedStateHandle(args))
        models.put("editor-${++openedEditors}", vm)
        withContext(Dispatchers.IO) {
            withTimeout(15_000) { while (!vm.isReady && !vm.accessDenied) delay(2) }
        }
        assertTrue(vm.isReady && !vm.accessDenied)
        return vm
    }

    private suspend fun stopwatch(): Work {
        val editor = open()
        return Work {
            editor.toggleTaskTimer()
            assertTrue(editor.flushOnExit())
            val saved = requireNotNull(db.noteDao().getById(editor.currentNoteId))
            assertFalse(saved.isDeleted)
            assertNotNull(saved.taskTimerStartedAt)
            assertNull(saved.taskCountdownEndAt)
            assertEquals(saved.taskTimerStartedAt, open(saved).taskTimerStartedAt)
        }
    }

    private suspend fun deadlineCountdown(random: Random): Work {
        val zone = ZoneId.of(if (random.nextBoolean()) "America/New_York" else "Asia/Kolkata")
        val futureDay = Instant.ofEpochMilli(System.currentTimeMillis()).atZone(zone).toLocalDate().plusDays(3)
        val exact = requireNotNull(TaskDeadlines.localTimeMillis(futureDay, LocalTime.of(14, 35), zone)) + 1_234
        val note = save(NoteEntity(title = "Timed task", isTask = true, taskDueAt = exact))
        val editor = open(note)
        return Work {
            assertTrue(editor.startCountdownForTaskDeadline())
            assertTrue(editor.saveNow(force = true))
            assertEquals(exact, db.noteDao().getById(note.id)!!.taskCountdownEndAt)
            val selectedDay = futureDay.plusDays(1)
            val dayEnd = requireNotNull(TaskDeadlines.endOfDay(selectedDay, zone))
            assertEquals(selectedDay, Instant.ofEpochMilli(dayEnd).atZone(zone).toLocalDate())
            assertEquals(selectedDay.plusDays(1), Instant.ofEpochMilli(dayEnd + 1).atZone(zone).toLocalDate())
            assertTrue(editor.setDeadlineAndStartCountdown(dayEnd))
            assertTrue(editor.saveNow(force = true))
            val stored = requireNotNull(db.noteDao().getById(note.id))
            assertEquals(dayEnd, stored.taskDueAt)
            assertEquals(dayEnd, stored.taskCountdownEndAt)
            assertNull(stored.reminderAt)
            val reopened = open(stored)
            assertEquals(dayEnd, reopened.taskCountdownEndAt)
            assertFalse(reopened.setDeadlineAndStartCountdown(System.currentTimeMillis() - 1))
        }
    }

    private suspend fun calendarRecurrence(random: Random): Work {
        val first = LocalDate.of(1901 + random.nextInt(198), 1 + random.nextInt(12), 14)
        val time = LocalTime.of(random.nextInt(24), random.nextInt(60))
        val note = save(NoteEntity(title = "Calendar entry", content = fixtureText(random), isTask = random.nextBoolean(),
            dayKey = first.toEpochDay().takeIf { random.nextBoolean() }))
        val editor = open(note)
        return Work {
            val targets = requireNotNull(weeklyCalendarCopies(first, first.plusWeeks(2), time))
            assertEquals((0L..2L).map { first.plusWeeks(it).toEpochDay() }, targets.map { it.day })
            assertTrue(editor.moveToCalendarDay(first.plusDays(10).toEpochDay()))
            assertEquals(first.plusDays(10).toEpochDay(), db.noteDao().getById(note.id)!!.dayKey)
            assertTrue(editor.moveToCalendarDay(first.minusDays(10).toEpochDay()))
            val moved = requireNotNull(db.noteDao().getById(note.id))
            assertEquals(first.minusDays(10).toEpochDay(), moved.dayKey)
            assertTrue(editor.copyToCalendar(targets))
            val copies = db.noteDao().getForDayRange(targets.first().day, targets.last().day).sortedBy { it.dayKey }
            assertEquals(targets.map { it.day }, copies.map { it.dayKey })
            assertEquals(targets.map { it.minute }, copies.map { it.calendarMinute })
            assertTrue(copies.all { it.content == note.content && it.isTask == note.isTask && it.syncId != note.syncId })
            assertEquals(moved, db.noteDao().getById(note.id))
        }
    }

    private suspend fun overdueBoundary(): Work {
        val zone = ZoneId.of("America/Goose_Bay")
        val beforeMidnight = Instant.parse("2010-11-07T02:59:59Z").toEpochMilli()
        val midnight = Instant.parse("2010-11-07T03:00:00Z").toEpochMilli()
        val rollback = Instant.parse("2010-11-07T03:01:00Z").toEpochMilli()
        val nextDay = Instant.parse("2010-11-07T04:00:00Z").toEpochMilli()
        val before = save(NoteEntity(isTask = true, taskDueAt = beforeMidnight))
        val boundary = save(NoteEntity(isTask = true, taskDueAt = midnight))
        val after = save(NoteEntity(isTask = true, taskDueAt = rollback))
        save(NoteEntity(isTask = true, taskDueAt = nextDay))
        save(NoteEntity(isTask = true, taskDueAt = beforeMidnight, isCompleted = true))
        save(NoteEntity(isTask = true))
        return Work {
            suspend fun overdue(now: Long): Set<Long> {
                val query = NotesViewModel.buildQuery("", NoteFilter.Overdue, NoteSort.BY_DUE, now = now, zone = zone)
                return db.noteDao().rawQuery(query).first().map { it.id }.toSet()
            }
            assertEquals(setOf(before.id, boundary.id), overdue(rollback))
            assertEquals(setOf(before.id, boundary.id, after.id), overdue(rollback + 1))
            val today = NotesViewModel.buildQuery("", NoteFilter.Unfinished, NoteSort.BY_DUE,
                tasks = TaskFilters(due = TaskDueFilter.TODAY), now = rollback, zone = zone)
            assertEquals(listOf(before.id, after.id), db.noteDao().rawQuery(today).first().map { it.id })
            assertEquals(rollback, WidgetDayBoundary.next(midnight, zone))
            assertEquals(nextDay, TaskDeadlines.nextRefresh(rollback, null, zone))
        }
    }

    private suspend fun inlineTable(random: Random): Work {
        val note = save(NoteEntity(title = "Table fixture", content = fixtureText(random)))
        val editor = open(note)
        val rows = 1 + random.nextInt(NoteTables.MAX_ROWS)
        val columns = 1 + random.nextInt(NoteTables.MAX_COLUMNS)
        val row = random.nextInt(rows)
        val column = random.nextInt(columns)
        val width = random.nextInt(800)
        val height = random.nextInt(600)
        val value = "row $row col $column " + "文字🙂".repeat(1 + random.nextInt(300))
        return Work {
            val id = requireNotNull(editor.addTable(rows, columns))
            val cell = TableCellRef(id, row, column)
            editor.editTableCell(cell, value)
            editor.resizeTableColumn(id, column, width)
            editor.resizeTableRow(id, row, height)
            editor.formatTableCells(cell, TableFormatScope.CELL, FormatKind.SIZE, "28")
            assertTrue(editor.saveNow(force = true))
            val saved = requireNotNull(db.noteDao().getById(note.id))
            val table = requireNotNull(NoteTables.decode(saved.tablesData)?.find(id))
            assertEquals(value, table.cells[row][column])
            assertEquals(width.coerceIn(NoteTables.MIN_WIDTH, NoteTables.MAX_WIDTH), table.columnWidths[column])
            assertEquals(height.coerceIn(NoteTables.MIN_HEIGHT, NoteTables.MAX_HEIGHT), table.rowHeights[row])
            assertEquals("28", table.styleAt(row, column)[FormatKind.SIZE])
            assertEquals(note.content, saved.content)
            val reopened = open(saved)
            assertEquals(table, reopened.tables?.find(id))
            reopened.removeTable(id)
            assertTrue(reopened.saveNow(force = true))
            val stored = requireNotNull(db.noteDao().getById(note.id))
            assertTrue(NoteTables.decode(stored.tablesData)?.blocks.orEmpty().isEmpty())
            assertEquals(note.content, stored.content)
        }
    }

    private suspend fun inlinePhoto(random: Random, fixtures: File): Work {
        val note = save(NoteEntity(title = "Photo fixture", content = fixtureText(random)))
        check(fixtures.mkdirs())
        val file = File(fixtures, "photo.png")
        val bitmap = Bitmap.createBitmap(8 + random.nextInt(32), 8 + random.nextInt(32), Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(random.nextInt())
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
        val original = file.readBytes()
        val photo = AttachmentEntity(noteId = note.id, filePath = file.absolutePath, mimeType = "image/png",
            sizeBytes = original.size.toLong()).let { it.copy(id = db.attachmentDao().upsert(it)) }
        val editor = open(note)
        val requested = PhotoDisplaySize(random.nextInt(900), random.nextInt(900))
        val replacement = photo.copy(syncId = UUID(random.nextLong(), random.nextLong()).toString())
        return Work(fileBytes = original.size.toLong()) {
            assertTrue(editor.savePhotoSize(photo, requested))
            val stored = requireNotNull(db.attachmentDao().getBySyncId(photo.syncId))
            assertEquals(requested.bounded(), PhotoDisplaySize(stored.displayWidthDp, stored.displayHeightDp))
            assertEquals(photo.filePath, stored.filePath)
            assertArrayEquals(original, file.readBytes())
            db.attachmentDao().deleteById(photo.id)
            db.attachmentDao().upsert(replacement)
            assertFalse(editor.savePhotoSize(photo, PhotoDisplaySize(144, 144)))
            assertEquals(replacement, db.attachmentDao().getBySyncId(replacement.syncId))
        }
    }

    private suspend fun backgroundProjection(random: Random): Work {
        val note = save(NoteEntity(title = "Background fixture", content = fixtureText(random)))
        val other = save(NoteEntity(title = "Independent note", noteColor = "mint"))
        val editor = open(note)
        val preset = NoteBackgroundPreset.entries[random.nextInt(NoteBackgroundPreset.entries.size)]
        val query = NotesViewModel.buildCardQuery("", NoteFilter.All, NoteSort.BY_DATE)
        return Work {
            for (key in listOf(preset.key, "blue", "")) {
                editor.chooseTaskColor(key)
                assertTrue(editor.saveNow(force = true))
                val cards = db.noteDao().rawCards(query).first().associateBy { it.id }
                assertEquals(key, cards.getValue(note.id).noteColor)
                assertEquals(other.noteColor, cards.getValue(other.id).noteColor)
                assertEquals(key, open(requireNotNull(db.noteDao().getById(note.id))).noteColor)
            }
            for (scheme in NoteBackgroundPreset.entries) for (dark in listOf(false, true)) {
                val base = if (dark) Color(0xFF10151D) else Color.White
                val background = noteBackground(scheme.key, base, dark)
                val ink = notePresetForeground(dark)
                assertEquals(Color(if (dark) scheme.dark else scheme.light), background)
                val luminances = listOf(background.luminance(), ink.luminance())
                assertTrue((luminances.max() + .05f) / (luminances.min() + .05f) >= 4.5f)
                assertEquals(base, noteBackground("", base, dark))
            }
        }
    }

    private suspend fun monthWidget(random: Random): Work {
        val month = YearMonth.of(1901 + random.nextInt(198), 1 + random.nextInt(12))
        val today = month.atDay(1 + random.nextInt(month.lengthOfMonth()))
        val first = month.atDay(1).minusDays(month.atDay(1).dayOfWeek.value.toLong() - 1)
        val rows = if (month.atEndOfMonth() > first.plusDays(34)) 6 else 5
        val appointment = "Public appointment " + random.nextInt(10_000)
        val protectedTitle = "Protected fixture " + random.nextInt(10_000)
        save(NoteEntity(title = appointment, dayKey = today.toEpochDay(), isTask = true, isCompleted = true))
        save(NoteEntity(title = protectedTitle, dayKey = today.toEpochDay(), isTask = true, isProtected = true))
        val config = Configuration(app.resources.configuration).apply {
            densityDpi = intArrayOf(160, 320, 440, 480)[random.nextInt(4)]
            fontScale = if (random.nextBoolean()) 1.0f else 1.6f
        }
        val context = app.createConfigurationContext(config)
        val widthDp = if (random.nextBoolean()) 296 else 320
        val heightDp = if (random.nextBoolean()) 520 else 600
        val font = CalendarWidgetFont.entries[random.nextInt(CalendarWidgetFont.entries.size)]
        val alpha = if (random.nextBoolean()) .35f else 1f
        val frame = MonthWidgetFrame(month, today, today.toEpochDay(),
            CompactWidgetPreferences.from(SettingsState(widgetAlpha = alpha)),
            CalendarWidgetTypography(font, CalendarTextSize.LARGE), heightDp, widthDp = widthDp)
        return Work {
            val days = loadWidgetDays(db, first.toEpochDay(), first.plusDays(rows * 7L - 1).toEpochDay())
            val populated = CalendarWidgetViews.build(context, 101, frame, days)
            val parcel = Parcel.obtain()
            val result = try {
                populated.writeToParcel(parcel, 0)
                assertTrue(parcel.dataSize() < 256 * 1024)
                parcel.setDataPosition(0)
                RemoteViews.CREATOR.createFromParcel(parcel).apply(context, FrameLayout(context))
            } finally { parcel.recycle() }
            val density = context.resources.displayMetrics.density
            val width = (widthDp * density).toInt()
            val height = (heightDp * density).toInt()
            result.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            result.layout(0, 0, width, height)
            val grid = result.findViewById<ViewGroup>(R.id.calendar_grid)
            val previewIds = listOf(R.id.day_entries, R.id.day_entries_second,
                R.id.day_entries_third, R.id.day_entries_more)
            assertEquals(rows, grid.childCount)
            for (row in 0 until rows) {
                val week = grid.getChildAt(row) as ViewGroup
                assertEquals(7, week.childCount)
                for (column in 0 until 7) {
                    val day = first.plusDays(row * 7L + column)
                    val cell = week.getChildAt(column)
                    val date = cell.findViewById<TextView>(R.id.day_number)
                    val label = cell.findViewById<TextView>(R.id.day_entries)
                    assertEquals(day.dayOfMonth.toString(), date.text.toString())
                    assertTrue(date.layout.height <= date.height)
                    assertTrue(previewIds.none { id -> cell.findViewById<TextView>(id).text.contains(protectedTitle) })
                    if (day == today) {
                        assertEquals(View.VISIBLE, label.visibility)
                        assertTrue(label.text.contains(appointment))
                        assertEquals(1, label.layout.lineCount)
                        assertTrue(label.layout.height <= label.height)
                    }
                }
            }
            CalendarWidgetViews.build(context, 101, frame, emptyMap()).reapply(context, result)
            assertEquals(rows, grid.childCount)
            for (row in 0 until rows) for (column in 0 until 7) {
                val cell = (grid.getChildAt(row) as ViewGroup).getChildAt(column)
                assertTrue(previewIds.all { id -> cell.findViewById<TextView>(id).visibility == View.GONE })
            }
        }
    }
}
