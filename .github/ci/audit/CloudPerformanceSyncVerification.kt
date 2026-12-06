package com.notessync.app.audit

import android.app.AlarmManager
import android.app.Application
import android.content.ContextWrapper
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Parcel
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import android.os.Looper
import android.net.Uri
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import com.notessync.app.R
import com.notessync.app.data.backup.BackupManager
import com.notessync.app.data.backup.crypto.*
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.notes.photos.PhotoDisplaySize
import com.notessync.app.notes.tables.*
import com.notessync.app.notes.text.*
import com.notessync.app.reminders.*
import com.notessync.app.security.*
import com.notessync.app.settings.*
import com.notessync.app.sync.android.RoomSyncDataSource
import com.notessync.app.sync.core.Hashing
import com.notessync.app.sync.protocol.AttachmentDto
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.sync.protocol.SyncMessage
import com.notessync.app.sync.protocol.TaskDeadlineDto
import com.notessync.app.ui.notes.*
import com.notessync.app.ui.calendar.weeklyCalendarCopies
import com.notessync.app.ui.tasks.TaskDueFilter
import com.notessync.app.ui.tasks.TaskFilters
import com.notessync.app.ui.tasks.TaskCompletion
import com.notessync.app.ui.tasks.TaskDeadlines
import com.notessync.app.widget.CalendarWidgetViews
import com.notessync.app.widget.CompactWidgetPreferences
import com.notessync.app.widget.DayTaskActions
import com.notessync.app.widget.MonthWidgetFrame
import com.notessync.app.widget.loadWidgetDays
import com.notessync.app.widget.WidgetDayBoundary
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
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
import java.time.ZoneId
import java.time.YearMonth
import java.util.Random
import java.util.UUID

/** Stateful randomized validation of the frozen cloud artifact, never a phone/CPU/battery benchmark. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class CloudPerformanceSyncVerification {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val db get() = AppDatabase.get(app)
    private val manager get() = app.getSystemService(AlarmManager::class.java)
    private val random = Random((System.getProperty("notels.audit.seed") ?: "202611143").toLong())
    private val counts = LongArray(23)
    private var iterations = 0L
    private val password get() = "PUBLIC SYNTHETIC AUDIT PASSWORD".toCharArray()
    private val runtime = Class.forName("java.lang.management.ManagementFactory").getMethod("getRuntimeMXBean").invoke(null)
    private val uptimeMethod = Class.forName("java.lang.management.RuntimeMXBean").getMethod("getUptime")
    private fun uptime(): Long = uptimeMethod.invoke(runtime) as Long
    private var activeMillis = 0L
    private var excludedMillis = 0L
    private var operation = "startup"
    private lateinit var store: ViewModelStore
    private val editors = mutableListOf<NoteEditorViewModel>()

    @Before fun before() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        AppDatabase.closeInstance(); app.deleteDatabase("notessync.db"); ProtectionSession.lockAll()
        SettingsRepository.get(app).setBackupFrequency(BackupFrequency.MANUAL)
        app.createReminderChannel()
        BackupProtection(app).save(BackupIdentity.create(password, 100000))
    }
    @After fun after() {
        AppDatabase.closeInstance(); ProtectionSession.lockAll(); Dispatchers.resetMain()
    }
    private fun text() = "fixture $iterations " + "аб😀xy".repeat(1 + random.nextInt(600))
    private suspend fun save(note: NoteEntity) = note.copy(id = db.noteDao().upsert(note))
    private suspend fun open(note: NoteEntity): NoteEditorViewModel {
        operation += "/open"
        val vm = NoteEditorViewModel(app, SavedStateHandle(mapOf("noteId" to note.id, "isTask" to note.isTask)))
        editors.add(vm); store.put("editor-${editors.size}", vm)
        operation += "/ready"
        withContext(Dispatchers.IO) { withTimeout(15000) { while (!vm.isReady && !vm.accessDenied) delay(2) } }
        operation += "/loaded"
        return vm
    }
    private fun home() = NotesViewModel(app).also { store.put("home", it) }
    private suspend fun homeCommand(vm: NotesViewModel, action: () -> Unit) {
        val job = vm.viewModelScope.coroutineContext[Job]!!; val previous = job.children.toSet()
        action(); withTimeout(15000) { job.children.filter { it !in previous }.toList().joinAll() }
    }
    private suspend fun unlock(vm: NotesViewModel, note: NoteEntity, value: String): Boolean {
        val done = CompletableDeferred<Boolean>(); vm.unlockTask(note, value) { done.complete(it) }
        return withTimeout(15000) { done.await() }
    }
    private suspend fun freshProtection() {
        val original = save(NoteEntity(id = 1, title = "Public", content = text(), isTask = true))
        val editor = open(original); assertTrue(editor.isReady)
        val value = "fresh-fixture-$iterations"; val record = PasswordProtector.create(value)
        db.noteDao().update(original.copy(isProtected = true, passwordHash = record.hash, passwordSalt = record.salt, updatedAt = original.updatedAt + 1))
        assertTrue(unlock(home(), original, value))
        val changed = text(); editor.onContentChange(TextFieldValue(changed)); assertTrue(editor.saveNow(force = true))
        val current = db.noteDao().getById(1)!!
        assertEquals(changed, current.content); assertTrue(current.isProtected); assertEquals(record.hash, current.passwordHash)
    }
    private suspend fun stalePassword() {
        val old = PasswordProtector.create("old-fixture-$iterations")
        val note = save(NoteEntity(id = 1, title = "Private", isTask = true, isProtected = true,
            passwordHash = old.hash, passwordSalt = old.salt))
        val changed = PasswordProtector.create("new-fixture-$iterations")
        val purged = random.nextBoolean()
        db.noteDao().update(note.copy(passwordHash = changed.hash, passwordSalt = changed.salt, isPurged = purged, isDeleted = purged))
        assertFalse(unlock(home(), note, "old-fixture-$iterations"))
        assertFalse(ProtectionSession.isUnlocked(note))
    }
    private suspend fun conversion() {
        val body = text(); val record = PasswordProtector.create("owner-fixture-$iterations")
        val table = NoteTables().add("audit", 2, 2).editCell(TableCellRef("audit", 0, 1), notePreviewText(text(), 200)).encode()
        val format = TextFormatting().apply(0, body.length, FormatKind.BOLD, "1").encode()
        val note = save(NoteEntity(id = 1, title = "Protected task", content = body, tablesData = table, textFormat = format,
            isTask = true, isProtected = true, passwordHash = record.hash, passwordSalt = record.salt, isPinned = true,
            taskDueAt = System.currentTimeMillis() + 3600000))
        ProtectionSession.unlockTask(note.syncId)
        val editor = open(note); assertTrue(editor.isReady); editor.toggleTask(); assertTrue(editor.saveNow(force = true))
        val current = db.noteDao().getById(1)!!
        assertFalse(current.isTask); assertFalse(current.isProtected); assertNull(current.taskDueAt)
        assertEquals(body, current.content); assertEquals(table, current.tablesData); assertEquals(format, current.textFormat)
        assertTrue(current.isPinned); assertFalse(note.syncId in ProtectionSession.state.value.taskSyncIds)
    }
    private suspend fun peerTargets() {
        val now = System.currentTimeMillis(); val first = now + 3600000 + random.nextInt(10000)
        val note = save(NoteEntity(id = 1, title = "Peer", isTask = true, reminderAt = first, dirty = false))
        val other = save(NoteEntity(id = 2, title = "Control", reminderAt = first + 1000, dirty = false))
        assertEquals(AlarmCommandResult.APPLIED, RoomNoteAlarmCommands(app).schedule(other.id, other.syncId, other.reminderAt!!, false) { true })
        val source = RoomSyncDataSource(app, db); val before = source.getChangesSince(Long.MIN_VALUE)
        val dto = before.notes.single { it.syncId == note.syncId }
        val next = first + 3600000
        val clear = random.nextBoolean()
        source.applyChanges(before.copy(notes = listOf(dto.copy(updatedAt = dto.updatedAt + 1,
            reminderAt = if (clear) null else next, taskCountdownMillis = if (clear) 0 else 3600000,
            taskCountdownEndAt = if (clear) null else next + 1000))))
        verifyCurrentAlarms(if (clear) 1 else 3)
    }
    private suspend fun verifyCurrentAlarms(expected: Int) {
        val alarms = shadowOf(manager).scheduledAlarms
        assertEquals(expected, alarms.size)
        for (alarm in alarms) {
            val intent = shadowOf(alarm.operation).savedIntent
            val id = intent.getLongExtra(ReminderReceiver.EXTRA_NOTE_ID, -1)
            val row = db.noteDao().getAlarmSnapshot(id)!!
            val timer = intent.getBooleanExtra(ReminderReceiver.EXTRA_IS_TIMER, false)
            val target = if (timer) row.taskCountdownEndAt else row.reminderAt
            assertFalse(row.isDeleted); assertFalse(row.isPurged)
            assertEquals(row.syncId, intent.getStringExtra(ReminderReceiver.EXTRA_SYNC_ID))
            assertEquals(target, intent.getLongExtra(ReminderReceiver.EXTRA_EXPECTED_AT, -1))
        }
    }
    private class Gate(private val delegate: NoteAlarmCommands, private val before: suspend () -> Unit) : NoteAlarmCommands {
        override suspend fun schedule(id: Long, syncId: String, at: Long, timer: Boolean, current: () -> Boolean): AlarmCommandResult {
            before(); return delegate.schedule(id, syncId, at, timer, current)
        }
        override suspend fun cancel(id: Long, syncId: String, timer: Boolean, current: () -> Boolean) = delegate.cancel(id, syncId, timer, current)
    }
    private suspend fun acceptedAlarm() {
        val note = save(NoteEntity(id = 1, title = "Fixture", isTask = true))
        val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val commands = RoomNoteAlarmCommands(app)
        lateinit var timing: EditorTaskTiming
        timing = EditorTaskTiming(app, scope, { true }, { false }, { false }, { note.id },
            persist = {
                val fresh = db.noteDao().getById(note.id)!!
                db.noteDao().update(fresh.copy(reminderAt = timing.reminderAt, taskCountdownEndAt = timing.taskCountdownEndAt)); true
            }, report = {}, parentSyncId = { note.syncId }, alarms = Gate(commands) { entered.complete(Unit); release.await() })
        try {
            val first = System.currentTimeMillis() + 3600000
            val timer = random.nextBoolean()
            if (timer) assertTrue(timing.startCountdownUntil(first)) else timing.setReminder(first)
            withTimeout(15000) { entered.await() }
            val variant = random.nextInt(4)
            when (variant) {
                0 -> scope.cancel()
                1, 2 -> {
                    val current = db.noteDao().getById(1)!!; val next = first + 3600000
                    val changed = current.copy(syncId = if (variant == 1) UUID.randomUUID().toString() else current.syncId,
                        reminderAt = if (timer) null else next, taskCountdownEndAt = if (timer) next else null)
                    db.noteDao().update(changed)
                    assertEquals(AlarmCommandResult.APPLIED, commands.schedule(changed.id, changed.syncId, next, timer) { true })
                }
                else -> { if (timer) timing.cancelCountdown() else timing.clearReminder() }
            }
            release.complete(Unit); withTimeout(15000) { timing.awaitIdle() }
            verifyCurrentAlarms(if (variant == 3) 0 else 1)
            if (variant == 0) {
                val previous = db.noteDao().getById(1)!!
                timing.setReminder(first + 7200000)
                assertEquals(previous, db.noteDao().getById(1))
            }
        } finally { release.complete(Unit); scope.cancel(); timing.awaitIdle() }
    }
    private suspend fun archiveRestore() {
        val body = text(); val original = save(NoteEntity(id = 1, title = "Roundtrip", content = body, isPinned = true))
        val file = File(app.cacheDir, "cloud-audit-copy.nlsbackup")
        try {
            file.outputStream().use { BackupManager.createBackup(app, it) }
            db.noteDao().update(original.copy(content = "Changed after archive"))
            BackupManager.unlock(app, Uri.fromFile(file), password).use { access ->
                assertTrue(BackupManager.restore(app, Uri.fromFile(file), access).isSuccess)
            }
            assertEquals(body, db.noteDao().getById(1)!!.content); assertTrue(db.noteDao().getById(1)!!.isPinned)
        } finally { file.delete() }
    }
    private suspend fun staleCard() {
        val note = save(NoteEntity(id = 1, title = "Original", isTask = true, dirty = false))
        val card = db.noteDao().rawCards(NotesViewModel.buildCardQuery("", NoteFilter.All, NoteSort.BY_DATE)).first().single()
        val changed = note.copy(syncId = UUID.randomUUID().toString(), title = "Restored")
        db.noteDao().update(changed)
        val vm = home(); assertEquals(0, vm.delete(card))
        homeCommand(vm) { vm.toggleCompleted(card) }
        assertFalse(db.noteDao().getById(1)!!.isCompleted); assertFalse(db.noteDao().getById(1)!!.isDeleted)
        val next = db.noteDao().rawCards(NotesViewModel.buildCardQuery("", NoteFilter.All, NoteSort.BY_DATE)).first().single()
        db.noteDao().update(changed.copy(isCompleted = true))
        homeCommand(vm) { vm.toggleCompleted(next) }; assertTrue(db.noteDao().getById(1)!!.isCompleted)
    }
    private suspend fun editorTagCommand(vm: NoteEditorViewModel, action: () -> Unit) {
        // The editor can start its permanent autosave collector after publishing isReady.
        // As in EditorTagOwnershipRegressionTest, await only the finite command owner.
        val owner = NoteEditorViewModel::class.java.getDeclaredField("tags").apply { isAccessible = true }
            .get(vm) as EditorTags
        action()
        withTimeout(15000) { owner.awaitIdle() }
    }
    private suspend fun tags() {
        operation = "tags/fixture"
        val note = save(NoteEntity(id = 1, title = "Owner", content = text(), dirty = false))
        val editor = open(note); val replacement = random.nextBoolean()
        if (replacement) db.noteDao().update(note.copy(syncId = UUID.randomUUID().toString()))
        val name = "fixture-tag-${random.nextInt(10000)}"
        operation = "tags/add"
        editorTagCommand(editor) { editor.addTag(name) }
        operation = "tags/check-add"
        if (replacement) assertTrue(db.tagDao().getTagNamesForNote(1).isEmpty())
        else {
            val tagged = db.noteDao().getById(1)!!
            assertTrue(tagged.dirty); assertTrue(tagged.updatedAt > note.updatedAt)
            assertEquals(listOf(name), db.tagDao().getTagNamesForNote(1)); assertEquals(note.content, tagged.content)
            operation = "tags/remove"
            editorTagCommand(editor) { editor.removeTag(name) }
            operation = "tags/check-remove"
            assertTrue(db.tagDao().getTagNamesForNote(1).isEmpty())
            assertTrue(db.noteDao().getById(1)!!.updatedAt > tagged.updatedAt)
        }
    }
    private suspend fun versions() {
        val now = System.currentTimeMillis(); val previous = now + 3600000 + random.nextInt(3600000)
        val note = save(NoteEntity(id = 1, title = "Skew", content = text(), isTask = true,
            taskTimerStartedAt = now - 1000, updatedAt = previous, dirty = false))
        when (random.nextInt(3)) {
            0 -> {
                val editor = open(note); val body = "changed-" + text(); editor.onContentChange(TextFieldValue(body))
                assertTrue(editor.saveNow(force = true)); assertEquals(body, db.noteDao().getById(1)!!.content)
            }
            1 -> {
                db.noteDao().markContentChanged(1, previous)
                db.noteDao().markVersionSynced(note.syncId, previous)
                assertTrue(db.noteDao().getById(1)!!.dirty)
            }
            else -> {
                val completed = TaskCompletion.toggle(note, now)
                assertEquals(1000L, completed.taskElapsedMillis); assertEquals(now, completed.taskCompletedAt)
                db.noteDao().update(completed)
            }
        }
        assertTrue(db.noteDao().getById(1)!!.updatedAt > previous)
    }
    private suspend fun dayReopen() {
        val now = System.currentTimeMillis(); val target = now + 3600000 + random.nextInt(10000)
        val note = save(NoteEntity(id = 1, title = "Reopened", dayKey = 20000, isTask = true,
            isCompleted = true, reminderAt = target, taskCountdownMillis = 7200000, taskCountdownEndAt = target + 3600000))
        assertTrue(DayTaskActions.setCompleted(app, 1, 20000, false, expectedSyncId = note.syncId))
        verifyCurrentAlarms(2)
        assertTrue(DayTaskActions.setCompleted(app, 1, 20000, true, expectedSyncId = note.syncId))
        verifyCurrentAlarms(0)
    }
    private suspend fun blankClock() {
        val editor = NoteEditorViewModel(app, SavedStateHandle(mapOf("isTask" to true)))
        editors.add(editor); store.put("editor-${editors.size}", editor)
        withContext(Dispatchers.IO) { withTimeout(15000) { while (!editor.isReady) delay(2) } }
        val timer = random.nextBoolean()
        if (timer) assertTrue(editor.startCountdownUntil(System.currentTimeMillis() + 3600000)) else editor.toggleTaskTimer()
        assertTrue(editor.flushOnExit())
        val saved = db.noteDao().getById(editor.currentNoteId)!!
        assertFalse(saved.isDeleted)
        if (timer) assertNotNull(saved.taskCountdownEndAt) else assertNotNull(saved.taskTimerStartedAt)
    }
    private suspend fun deletedNotebook() {
        operation = "deleted-book/fixture"
        val record = PasswordProtector.create("PUBLIC BOOK FIXTURE $iterations")
        val book = com.notessync.app.data.local.entity.NotebookEntity(id = 1, name = "Container", isProtected = true,
            passwordHash = record.hash, passwordSalt = record.salt, dirty = false)
        db.notebookDao().upsert(book)
        val note = save(NoteEntity(id = 1, title = "Child", content = text(), notebookId = book.id, dirty = false))
        val source = RoomSyncDataSource(app, db); val before = source.getChangesSince(Long.MIN_VALUE)
        source.applyChanges(before.copy(notebooks = listOf(before.notebooks.single().copy(deleted = true, updatedAt = book.updatedAt + 1)), notes = emptyList()))
        val detached = db.noteDao().getById(1)!!
        assertNull(detached.notebookId); assertEquals(note.updatedAt, detached.updatedAt)
        assertEquals(note.dirty, detached.dirty); assertEquals(note.content, detached.content)
        val changed = "peer-" + text()
        source.applyChanges(before.copy(notebooks = emptyList(), notes = listOf(before.notes.single().copy(content = changed, updatedAt = note.updatedAt + 2))))
        val current = db.noteDao().getById(1)!!
        assertNull(current.notebookId); assertEquals(changed, current.content)
    }
    private suspend fun deadlineWire() {
        operation = "deadline/wire"
        val due = when (random.nextInt(4)) {
            0 -> TaskDeadlines.MIN
            1 -> TaskDeadlines.MAX
            2 -> 0L
            else -> -1L
        }
        val original = save(NoteEntity(id = 1, title = "Deadline", content = text(),
            isTask = true, taskDueAt = due, dirty = false))
        val source = RoomSyncDataSource(app, db)
        val sent = source.getChangesSince(Long.MIN_VALUE).notes.single()
        assertEquals(TaskDeadlineDto(due), sent.taskDeadline)
        val legacy = sent.copy(updatedAt = sent.updatedAt + 1, taskDeadline = null, title = "Legacy edit")
        val cleared = legacy.copy(updatedAt = legacy.updatedAt + 1, taskDeadline = TaskDeadlineDto(null))
        for ((message, expected) in listOf(legacy to due, cleared to null, legacy to null)) {
            val encoded = SyncMessage.encode(SyncMessage.Changes(ChangeSet(notes = listOf(message))))
            source.applyChanges((SyncMessage.decode(encoded) as SyncMessage.Changes).set)
            val stored = db.noteDao().getById(original.id)!!
            assertEquals(expected, stored.taskDueAt)
            assertEquals("Legacy edit", stored.title)
            assertEquals(original.content, stored.content)
        }
    }


    private suspend fun calendarEdit() {
        operation = "calendar/edit"
        val start = LocalDate.of(1901 + random.nextInt(198), 1 + random.nextInt(12), 14)
        val minute = random.nextInt(24 * 60)
        val time = LocalTime.of(minute / 60, minute % 60)
        val targets = requireNotNull(weeklyCalendarCopies(start, start.plusWeeks(2), time))
        val note = save(NoteEntity(id = 1, title = "Calendar entry", content = text(),
            isTask = random.nextBoolean(), dayKey = start.toEpochDay().takeIf { random.nextBoolean() }))
        val editor = open(note)
        val next = start.plusDays(10).toEpochDay()
        val earlier = start.minusDays(10).toEpochDay()
        assertTrue(editor.moveToCalendarDay(next))
        assertEquals(next, db.noteDao().getById(note.id)!!.dayKey)
        assertTrue(editor.moveToCalendarDay(earlier))
        val moved = requireNotNull(db.noteDao().getById(note.id))
        assertEquals(earlier, moved.dayKey)
        assertTrue(editor.copyToCalendar(targets))
        val copies = db.noteDao().getForDayRange(targets.first().day, targets.last().day).sortedBy { it.dayKey }
        assertEquals(targets.map { it.day }, copies.map { it.dayKey })
        assertEquals(targets.map { it.minute }, copies.map { it.calendarMinute })
        assertTrue(copies.all { it.content == note.content && it.isTask == note.isTask })
        assertEquals(moved, db.noteDao().getById(note.id))
    }

    private suspend fun rollbackAtMidnight() {
        operation = "deadline/midnight-rollback"
        fun epoch(value: String) = Instant.parse(value).toEpochMilli()
        val zone = ZoneId.of("America/Goose_Bay")
        val beforeMidnight = epoch("2010-11-07T02:59:59Z")
        val midnight = epoch("2010-11-07T03:00:00Z")
        val rollback = epoch("2010-11-07T03:01:00Z")
        val nextDay = epoch("2010-11-07T04:00:00Z")
        val before = save(NoteEntity(isTask = true, taskDueAt = beforeMidnight))
        save(NoteEntity(isTask = true, taskDueAt = midnight))
        val after = save(NoteEntity(isTask = true, taskDueAt = rollback))
        save(NoteEntity(isTask = true, taskDueAt = nextDay))
        val clock = if (random.nextBoolean()) beforeMidnight else rollback
        val query = NotesViewModel.buildQuery("", NoteFilter.Unfinished, NoteSort.BY_DUE,
            tasks = TaskFilters(due = TaskDueFilter.TODAY), now = clock, zone = zone)
        assertEquals(listOf(before.id, after.id), db.noteDao().rawQuery(query).first().map { it.id })
        assertEquals(rollback, WidgetDayBoundary.next(midnight, zone))
        assertEquals(nextDay, TaskDeadlines.nextRefresh(rollback, null, zone))
    }

    private suspend fun monthWidgetIpc() {
        operation = "month-widget/ipc"
        val month = YearMonth.of(1901 + random.nextInt(198), 1 + random.nextInt(12))
        val today = month.atDay(1 + random.nextInt(month.lengthOfMonth()))
        val first = month.atDay(1).minusDays(month.atDay(1).dayOfWeek.value.toLong() - 1)
        val rows = if (month.atEndOfMonth() > first.plusDays(34)) 6 else 5
        val fixture = "Public appointment $iterations"
        val hidden = "PRIVATE FIXTURE $iterations"
        save(NoteEntity(title = fixture, dayKey = today.toEpochDay(), isTask = true, isCompleted = true))
        save(NoteEntity(title = hidden, dayKey = today.toEpochDay(), isTask = true, isProtected = true))
        val days = loadWidgetDays(db, first.toEpochDay(), first.plusDays(rows * 7L - 1).toEpochDay())
        val configuration = Configuration(app.resources.configuration).apply {
            densityDpi = intArrayOf(160, 320, 440, 480)[random.nextInt(4)]
            fontScale = if (random.nextBoolean()) 1.0f else 1.6f
        }
        val context = app.createConfigurationContext(configuration)
        val widthDp = if (random.nextBoolean()) 296 else 320
        val heightDp = if (random.nextBoolean()) 520 else 600
        val font = CalendarWidgetFont.entries[random.nextInt(CalendarWidgetFont.entries.size)]
        val alpha = if (random.nextBoolean()) 0.35f else 1.0f
        val frame = MonthWidgetFrame(month, today, today.toEpochDay(),
            CompactWidgetPreferences.from(SettingsState(widgetAlpha = alpha)),
            CalendarWidgetTypography(font, CalendarTextSize.LARGE), heightDp)
        val frameWithEntries = CalendarWidgetViews.build(context, 101, frame, days)
        val parcel = Parcel.obtain()
        val inflated = try {
            frameWithEntries.writeToParcel(parcel, 0)
            assertTrue(parcel.dataSize() < 256 * 1024)
            parcel.setDataPosition(0)
            RemoteViews.CREATOR.createFromParcel(parcel).apply(context, FrameLayout(context))
        } finally {
            parcel.recycle()
        }
        val density = context.resources.displayMetrics.density
        val width = (widthDp * density).toInt()
        val height = (heightDp * density).toInt()
        inflated.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        inflated.layout(0, 0, width, height)
        val grid = inflated.findViewById<ViewGroup>(R.id.calendar_grid)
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
                assertFalse(label.text.contains(hidden))
                if (day == today) {
                    assertEquals(View.VISIBLE, label.visibility)
                    assertTrue(label.text.contains(fixture))
                    assertEquals(1, label.layout.lineCount)
                    assertTrue(label.layout.height <= label.height)
                }
            }
        }
        CalendarWidgetViews.build(context, 101, frame, emptyMap()).reapply(context, inflated)
        assertEquals(rows, grid.childCount)
        for (row in 0 until rows) for (column in 0 until 7) {
            val cell = (grid.getChildAt(row) as ViewGroup).getChildAt(column)
            assertEquals(View.GONE, cell.findViewById<TextView>(R.id.day_entries).visibility)
        }
    }

    private suspend fun photoGeometry() {
        val note = save(NoteEntity(id = 1, title = "Photo audit", content = text()))
        val file = File.createTempFile("notels-audit-", ".png", app.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(8 + random.nextInt(32), 8 + random.nextInt(32), Bitmap.Config.ARGB_8888)
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
            val original = file.readBytes()
            val attachment = AttachmentEntity(noteId = note.id, filePath = file.path, mimeType = "image/png", sizeBytes = file.length())
            val photo = attachment.copy(id = db.attachmentDao().upsert(attachment))
            val editor = open(note)
            val requested = PhotoDisplaySize(random.nextInt(900), random.nextInt(900))
            assertTrue(editor.savePhotoSize(photo, requested))
            val stored = db.attachmentDao().getBySyncId(photo.syncId)!!
            assertEquals(requested.bounded(), PhotoDisplaySize(stored.displayWidthDp, stored.displayHeightDp))
            assertEquals(stored.filePath, photo.filePath)
            assertArrayEquals(original, file.readBytes())
            db.attachmentDao().deleteById(photo.id)
            val replacement = photo.copy(syncId = UUID.randomUUID().toString())
            db.attachmentDao().upsert(replacement)
            assertFalse(editor.savePhotoSize(photo, PhotoDisplaySize(144, 144)))
            assertEquals(replacement, db.attachmentDao().getBySyncId(replacement.syncId))
        } finally {
            file.delete()
        }
    }

    private suspend fun tablePersistence() {
        val note = save(NoteEntity(id = 1, title = "Table audit", content = text()))
        val editor = open(note)
        val rows = 1 + random.nextInt(NoteTables.MAX_ROWS)
        val columns = 1 + random.nextInt(NoteTables.MAX_COLUMNS)
        val id = requireNotNull(editor.addTable(rows, columns))
        val row = random.nextInt(rows)
        val column = random.nextInt(columns)
        val ref = TableCellRef(id, row, column)
        val value = "row $row col $column " + "文字🙂".repeat(1 + random.nextInt(300))
        val width = random.nextInt(800)
        val height = random.nextInt(600)
        editor.editTableCell(ref, value)
        editor.resizeTableColumn(id, column, width)
        editor.resizeTableRow(id, row, height)
        editor.formatTableCells(ref, TableFormatScope.CELL, FormatKind.SIZE, "28")
        assertTrue(editor.saveNow(force = true))
        val saved = db.noteDao().getById(note.id)!!
        val table = NoteTables.decode(saved.tablesData)!!.find(id)!!
        assertEquals(value, table.cells[row][column])
        assertEquals(width.coerceIn(NoteTables.MIN_WIDTH, NoteTables.MAX_WIDTH), table.columnWidths[column])
        assertEquals(height.coerceIn(NoteTables.MIN_HEIGHT, NoteTables.MAX_HEIGHT), table.rowHeights[row])
        assertEquals("28", table.styleAt(row, column)[FormatKind.SIZE])
        assertEquals(note.content, saved.content)
        val reopened = open(saved)
        assertEquals(table, reopened.tables!!.find(id))
        reopened.removeTable(id)
        assertTrue(reopened.saveNow(force = true))
        assertTrue(NoteTables.decode(db.noteDao().getById(note.id)!!.tablesData)!!.blocks.isEmpty())
    }

    private suspend fun noteBackgroundProjection() {
        val note = save(NoteEntity(id = 1, title = "Background audit", content = text()))
        val other = save(NoteEntity(id = 2, title = "Other note", content = text()))
        val editor = open(note)
        val colors = listOf("mint", "pink", "violet", "blue", "yellow", "orange")
        val color = colors[random.nextInt(colors.size)]
        val query = NotesViewModel.buildCardQuery("", NoteFilter.All, NoteSort.BY_DATE, emptySet(), emptySet())
        for (key in listOf(color, "")) {
            editor.chooseTaskColor(key)
            assertTrue(editor.saveNow(force = true))
            val cards = db.noteDao().rawCards(query).first().associateBy { it.id }
            assertEquals(key, cards.getValue(note.id).noteColor)
            assertEquals(other.noteColor, cards.getValue(other.id).noteColor)
            assertEquals(key, open(db.noteDao().getById(note.id)!!).noteColor)
        }
    }

    private suspend fun literalSearch() {
        val book = NotebookEntity(name = "Search fixture")
        val owner = book.copy(id = db.notebookDao().upsert(book))
        val key = "L_${iterations}%\\"
        val title = "Search fixture $iterations"
        val note = save(NoteEntity(id = 1, title = title, notebookId = owner.id,
            content = text().repeat(3) + "\u0000" + key + " Ёж"))
        save(NoteEntity(id = 2, title = "Decoy", notebookId = owner.id,
            content = "LX${iterations}other\\"))
        save(NoteEntity(id = 3, title = "Protected", notebookId = owner.id,
            content = key, isTask = true, isProtected = true))
        for (search in listOf(key, key.lowercase(java.util.Locale.ROOT), "Ёж")) {
            val global = NotesViewModel.buildCardQuery(search, NoteFilter.All, NoteSort.BY_DATE)
            val board = buildBoardCardQuery(owner, search, NoteSort.BY_DATE, ProtectionState())
            assertEquals(listOf(note.id), db.noteDao().rawCards(global).first().map { it.id })
            assertEquals(listOf(note.id), db.noteDao().rawBoardCards(board).first().map { it.id })
        }
        val caseVariant = NotesViewModel.buildCardQuery("ёж", NoteFilter.All, NoteSort.BY_DATE)
        val legacyMatch = db.openHelper.readableDatabase.query("SELECT LOWER('Ёж') = LOWER('ёж')").use {
            assertTrue(it.moveToFirst())
            it.getInt(0) == 1
        }
        assertEquals(if (legacyMatch) listOf(note.id) else emptyList(), db.noteDao().rawCards(caseVariant).first().map { it.id })
        val compact = NotesViewModel.buildCardQuery(key, NoteFilter.All, NoteSort.BY_DATE, compact = true)
        val row = db.noteDao().rawCards(compact).first().single()
        assertEquals(note.id, row.id)
        assertEquals("", row.content)
        assertEquals("", row.textFormat)
        assertFalse(row.hasTables)
        assertEquals(note, db.noteDao().getById(note.id))
    }

    private suspend fun replayPeerConflict() {
        val source = RoomSyncDataSource(app, db)
        val original = save(NoteEntity(id = 1, title = "Sync fixture", content = text(), dirty = false))
        val previouslySent = source.getChangesSince(Long.MIN_VALUE)
        val local = original.copy(content = "Local edit " + text(), updatedAt = original.updatedAt + 1, dirty = true)
        db.noteDao().update(local)
        source.markSynced(previouslySent)
        assertTrue(db.noteDao().getById(local.id)!!.dirty)
        val peer = previouslySent.notes.single().copy(content = "Peer edit " + text(), updatedAt = local.updatedAt + 1)
        val incoming = ChangeSet(notes = listOf(peer))
        val first = source.applyChanges(incoming)
        assertEquals(1, first.conflicts)
        assertEquals(0, source.applyChanges(incoming).conflicts)
        val after = source.getChangesSince(Long.MIN_VALUE).notes
        assertEquals(2, after.size)
        assertEquals(peer.content, after.single { it.syncId == peer.syncId }.content)
        assertEquals(local.content, after.single { it.syncId != peer.syncId }.content)
    }

    private suspend fun retryPeerAttachment() {
        val folder = File(app.cacheDir, "audit-sync-$iterations").apply { check(mkdirs()) }
        try {
            val context = object : ContextWrapper(app) {
                override fun getFilesDir() = folder
                override fun getApplicationContext() = this
            }
            val source = RoomSyncDataSource(context, db)
            val noteId = UUID.randomUUID().toString()
            val bytes = ByteArray(128 + random.nextInt(8192)).also(random::nextBytes)
            val image = random.nextBoolean()
            val file = AttachmentDto(UUID.randomUUID().toString(), noteId,
                if (image) "image/jpeg" else "audio/mp4", bytes.size.toLong(), Hashing.sha256Hex(bytes),
                if (image) 216 else null, if (image) 162 else null)
            val incoming = ChangeSet(notes = listOf(NoteDto(noteId, "Peer file", text(), false, false, 1, 2,
                attachments = listOf(file))))
            assertEquals(listOf(file), source.applyChanges(incoming).missingAttachments)
            source.receiveAttachment(file).use { it.output.write(bytes, 0, bytes.size / 2) }
            assertFalse(source.hasAttachmentBytes(file.syncId))
            assertEquals(listOf(file), source.applyChanges(incoming).missingAttachments)
            source.writeAttachmentBytes(file, bytes)
            assertArrayEquals(bytes, source.readAttachmentBytes(file.syncId))
            assertTrue(source.applyChanges(incoming).missingAttachments.isEmpty())
            val projected = file.copy(displayWidthDp = file.displayWidthDp ?: PhotoDisplaySize.DEFAULT_WIDTH,
                displayHeightDp = file.displayHeightDp ?: PhotoDisplaySize.DEFAULT_HEIGHT)
            assertEquals(listOf(projected), source.getChangesSince(Long.MIN_VALUE).notes.single().attachments)
        } finally {
            check(folder.deleteRecursively())
        }
    }

    private fun report(status: String) {
        println("CLOUD_ROOM_AUDIT status=$status utc=${Instant.now()} seed=${(System.getProperty("notels.audit.seed") ?: "202611143")} iterations=$iterations cases=${counts.joinToString(",")} activeMillis=$activeMillis excludedMillis=$excludedMillis operation=$operation")
        System.out.flush()
    }
    @Test fun sustainedStatefulAudit() = runBlocking {
        val target = (System.getProperty("notels.audit.active.seconds") ?: "20").toLong() * 1000
        val stop = File((System.getProperty("notels.audit.stop.file") ?: "/workspace/tools/notels-native-audit/STOP"))
        require(target > 0)
        var printed = uptime()
        report("started")
        try {
            do {
                val started = uptime()
                // An actual Android main loop runs between interactions; the long standalone harness must drive it too.
                shadowOf(Looper.getMainLooper()).idle()
                store = ViewModelStore(); editors.clear(); ProtectionSession.lockAll()
                val choice = random.nextInt(counts.size); operation = choice.toString()
                try {
                    when (choice) {
                        0 -> freshProtection(); 1 -> stalePassword(); 2 -> conversion(); 3 -> peerTargets()
                        4 -> acceptedAlarm(); 5 -> archiveRestore(); 6 -> staleCard(); 7 -> tags()
                        8 -> versions(); 9 -> dayReopen(); 10 -> blankClock(); 11 -> deletedNotebook()
                        12 -> com.notessync.app.notes.board.BoardQueueTest()
                            .repeatedReordersContinueWhenTheFullRankSuffixNoLongerFits()
                        13 -> deadlineWire()
                        14 -> calendarEdit()
                        15 -> rollbackAtMidnight()
                        16 -> monthWidgetIpc()
                        17 -> photoGeometry()
                        18 -> tablePersistence()
                        19 -> noteBackgroundProjection()
                        20 -> literalSearch()
                        21 -> replayPeerConflict()
                        22 -> retryPeerAttachment()
                    }
                } finally {
                    for (editor in editors) editor.flushOnExit()
                    store.clear()
                    shadowOf(manager).scheduledAlarms.toList().forEach { it.operation?.let { pending -> manager.cancel(pending); pending.cancel() } }
                    withContext(Dispatchers.IO) { db.clearAllTables() }
                    ProtectionSession.lockAll()
                    shadowOf(Looper.getMainLooper()).idle()
                }
                counts[choice]++; iterations++
                val now = uptime(); val delta = now - started
                if (delta > 30000) { excludedMillis += delta; report("execution_gap_excluded") } else activeMillis += delta
                if (now - printed >= 15000) { report("running"); printed = now }
            } while ((activeMillis < target || counts.any { it == 0L }) && !stop.isFile)
            report(if (stop.isFile) "stopped" else "completed")
        } catch (error: Throwable) {
            report("FAILED")
            Thread.getAllStackTraces().entries.sortedBy { it.key.name }.forEach { (thread, frames) ->
                System.err.println("AUDIT_THREAD name=${thread.name} state=${thread.state}\n" + frames.take(24).joinToString("\n"))
            }
            throw error
        }
    }
}
