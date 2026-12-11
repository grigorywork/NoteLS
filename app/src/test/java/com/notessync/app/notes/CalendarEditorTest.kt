package com.notessync.app.notes

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.notes.actions.NoteActions
import com.notessync.app.security.ProtectionSession
import com.notessync.app.settings.BackupFrequency
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.sync.android.RoomSyncDataSource
import com.notessync.app.sync.core.Hashing
import com.notessync.app.sync.protocol.CalendarTimeDto
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.ui.calendar.CalendarOccurrence
import com.notessync.app.ui.calendar.weeklyCalendarCopies
import com.notessync.app.ui.notes.NoteEditorViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File
import java.time.LocalDate
import java.time.LocalTime

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class CalendarEditorTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val db get() = AppDatabase.get(app)
    private val models = ViewModelStore()
    private val editorJobs = mutableListOf<Job>()

    @Before fun before() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        AppDatabase.closeInstance()
        app.deleteDatabase("notessync.db")
        SettingsRepository.get(app).setBackupFrequency(BackupFrequency.MANUAL)
        ProtectionSession.lockAll()
    }

    @After fun after() {
        models.clear()
        runBlocking { withTimeout(15_000) { editorJobs.joinAll() } }
        AppDatabase.closeInstance()
        ProtectionSession.lockAll()
        Dispatchers.resetMain()
    }

    @Test fun undatedNoteCanBeMovedBackAndForwardAndCopied() = runBlocking {
        val source = insert(NoteEntity(title = "Запись", content = "Текст\nПроверка"))
        val editor = open(source)
        assertNull(editor.calendarDay)
        assertTrue(editor.moveToCalendarDay(-1))
        assertEquals(-1L, editor.calendarDay)
        assertEquals(-1L, db.noteDao().getById(source.id)?.dayKey)

        val next = LocalDate.of(2026, 12, 4).toEpochDay()
        assertTrue(editor.moveToCalendarDay(next))
        val moved = requireNotNull(db.noteDao().getById(source.id))
        assertEquals(next, moved.dayKey)
        assertEquals(source.syncId, moved.syncId)
        assertEquals(source.content, moved.content)
        assertTrue(db.noteDao().getForDayRange(-1, -1).isEmpty())

        assertTrue(editor.copyToCalendar(listOf(CalendarOccurrence(next + 1))))
        val copy = db.noteDao().getForDayRange(next + 1, next + 1).single()
        assertEquals(source.content, copy.content)
        assertFalse(source.syncId == copy.syncId)
        assertEquals(moved, db.noteDao().getById(source.id))
    }

    @Test fun weeklyTaskCopiesRetainTimeAcrossSyncAndAnOlderPeerEdit() = runBlocking {
        val source = insert(NoteEntity(title = "Задача", content = "Расписание", isTask = true,
            isCompleted = true, taskCompletedAt = 1000, calendarMinute = 480, dayKey = 0))
        val editor = open(source)
        val saturday = LocalDate.of(2026, 12, 5)
        val copies = requireNotNull(weeklyCalendarCopies(saturday, saturday.plusDays(20), LocalTime.of(10, 15)))
        assertTrue(editor.copyToCalendar(copies))
        val actual = db.noteDao().getForDayRange(copies.first().day, copies.last().day).sortedBy { it.dayKey }
        assertEquals(List(3) { saturday.plusWeeks(it.toLong()).toEpochDay() }, actual.map { it.dayKey })
        assertTrue(actual.all { it.isTask && !it.isCompleted && it.taskCompletedAt == null && it.content == source.content })
        assertEquals(List(3) { 615 }, actual.map { it.calendarMinute })
        assertEquals(3, actual.map { it.syncId }.toSet().size)
        assertTrue(requireNotNull(db.noteDao().getById(source.id)).isCompleted)
        assertFalse(NoteActions(app, db).copyToCalendar(source.id, actual.first().syncId, copies) { true })

        val peer = RoomSyncDataSource(app, db)
        val exported = peer.getChangesSince(0).notes.single { it.syncId == actual.first().syncId }
        assertEquals(CalendarTimeDto(615), exported.calendarTime)
        val legacy = exported.copy(content = "Изменено на старой версии", calendarTime = null, updatedAt = exported.updatedAt + 1)
        peer.applyChanges(ChangeSet(notes = listOf(legacy)))
        val updated = requireNotNull(db.noteDao().getBySyncId(exported.syncId))
        assertEquals(legacy.content, updated.content)
        assertEquals(615, updated.calendarMinute)
    }

    @Test fun failedWeeklyCopyLeavesNoPartialSeries() = runBlocking {
        val source = insert(NoteEntity(title = "Weekly source", content = "Keep the original"))
        val start = LocalDate.of(2026, 12, 5).toEpochDay()
        val targets = listOf(CalendarOccurrence(start, 615), CalendarOccurrence(start + 7, 615))
        db.openHelper.writableDatabase.execSQL(
            """CREATE TRIGGER reject_second_calendar_copy BEFORE INSERT ON notes
               WHEN NEW.dayKey = ${start + 7}
               BEGIN SELECT RAISE(ABORT, 'Calendar copy fixture'); END"""
        )

        assertTrue(runCatching {
            NoteActions(app, db).copyToCalendar(source.id, source.syncId, targets) { true }
        }.isFailure)
        assertTrue(db.noteDao().getForDayRange(start, start + 7).isEmpty())
        assertEquals(source, db.noteDao().getById(source.id))
    }

    @Test fun calendarCopyWaitsForTheVerifiedReplacement() = runBlocking {
        val source = insert(NoteEntity(title = "Note with an attachment"))
        val oldBytes = byteArrayOf(1, 2, 3)
        val newBytes = byteArrayOf(4, 5, 6)
        val file = File(app.filesDir, "attachments/calendar-copy-fixture").apply {
            parentFile!!.mkdirs()
            writeBytes(oldBytes)
        }
        val attachment = AttachmentEntity(noteId = source.id, filePath = file.path,
            mimeType = "application/pdf", sizeBytes = oldBytes.size.toLong())
        db.attachmentDao().upsert(attachment)
        val peer = RoomSyncDataSource(app, db)
        val note = peer.getChangesSince(Long.MIN_VALUE).notes.single()
        val replacement = note.attachments.single().copy(sha256 = Hashing.sha256Hex(newBytes))
        val incoming = ChangeSet(notes = listOf(note.copy(updatedAt = note.updatedAt + 1,
            attachments = listOf(replacement))))
        val transfer = peer.applyChanges(incoming).missingAttachments.single()
        val day = LocalDate.of(2026, 12, 5).toEpochDay()
        val targets = listOf(CalendarOccurrence(day))
        val actions = NoteActions(app, db)

        assertFalse(actions.copyToCalendar(source.id, source.syncId, targets) { true })
        assertTrue(db.noteDao().getForDayRange(day, day).isEmpty())

        peer.writeAttachmentBytes(transfer, newBytes)
        assertTrue(actions.copyToCalendar(source.id, source.syncId, targets) { true })
        val copy = db.noteDao().getForDayRange(day, day).single()
        val copyAttachment = peer.getChangesSince(Long.MIN_VALUE).notes.single { it.syncId == copy.syncId }.attachments.single()
        assertTrue(copyAttachment.syncId != replacement.syncId)
        assertEquals(replacement.sha256, copyAttachment.sha256)
    }

    private suspend fun insert(note: NoteEntity): NoteEntity = note.copy(id = db.noteDao().upsert(note))

    private suspend fun open(note: NoteEntity): NoteEditorViewModel {
        val editor = NoteEditorViewModel(app, SavedStateHandle(mapOf("noteId" to note.id, "isTask" to note.isTask)))
        editorJobs += requireNotNull(editor.viewModelScope.coroutineContext[Job])
        models.put(note.syncId, editor)
        withTimeout(15_000) {
            while (!editor.isReady || editor.editorDates == null) delay(5)
        }
        return editor
    }
}
