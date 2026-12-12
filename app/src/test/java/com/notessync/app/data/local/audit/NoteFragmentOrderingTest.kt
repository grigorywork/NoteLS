package com.notessync.app.data.local.audit

import android.app.Application
import androidx.room.Room
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/** Equal business-sort keys must not interleave parts of different complete notes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class NoteFragmentOrderingTest {
    private lateinit var db: AppDatabase
    @Before fun before() { db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java).build() }
    @After fun after() { db.close() }
    private suspend fun note(label: String, task: Boolean = false, day: Long? = 1234L, updated: Long = 100L,
        protected: Boolean = false): NoteEntity {
        val input = NoteEntity(title = label, content = label.repeat(17000) + "\u0000😀tail",
            createdAt = 10L, updatedAt = updated, isTask = task, dayKey = day, isProtected = protected)
        assertTrue(input.content.toByteArray().size > 16384)
        return input.copy(id = db.noteDao().upsert(input))
    }
    @Test fun `all notes with equal update timestamps retain whole fields and descending business order`() = runBlocking<Unit>(Dispatchers.Default) {
        val a = note("A"); val b = note("B"); val newest = note("C", updated = 101L)
        assertEquals(listOf(newest, a, b), withTimeout(15000) { db.noteDao().observeAll().first() })
    }
    @Test fun `analytics task stream with equal timestamps retains both whole bodies and private exclusion`() = runBlocking<Unit>(Dispatchers.Default) {
        val a = note("A", task = true); val b = note("B", task = true)
        note("PRIVATE", task = true, protected = true); note("ORDINARY")
        assertEquals(listOf(a, b), withTimeout(15000) { db.noteDao().observeTasksForAnalytics().first() })
    }
    @Test fun `same-day stream with equal creation timestamps preserves both complete notes and day filter`() = runBlocking<Unit>(Dispatchers.Default) {
        val a = note("A"); val b = note("B"); note("OTHERDAY", day = 1235L)
        assertEquals(listOf(a, b), withTimeout(15000) { db.noteDao().observeByDay(1234L).first() })
    }
    @Test fun `day range snapshot keeps complete tied task rows ahead of ordinary rows`() = runBlocking<Unit>(Dispatchers.Default) {
        val a = note("A", task = true); val b = note("B", task = true); val ordinary = note("C")
        note("OTHERDAY", day = 1235L)
        assertEquals(listOf(a, b, ordinary), db.noteDao().getForDayRange(1234L, 1234L))
    }
    @Test fun `day range stream retains complete tied task rows and existing business order`() = runBlocking<Unit>(Dispatchers.Default) {
        val a = note("A", task = true); val b = note("B", task = true); val ordinary = note("C")
        assertEquals(listOf(a, b, ordinary), withTimeout(15000) { db.noteDao().observeForDayRange(1234L, 1234L).first() })
    }
    @Test fun `calendar month uses bounded metadata with exact day order and live notebook privacy`() = runBlocking<Unit>(Dispatchers.Default) {
        val dao = db.noteDao()
        val day = 1234L
        val notebook = NotebookEntity(name = "Public")
        val parent = notebook.copy(id = db.notebookDao().upsert(notebook))
        val diary = db.notebookDao().upsert(NotebookEntity(name = "Diary", isDiary = true))
        val removed = db.notebookDao().upsert(NotebookEntity(name = "Legacy deleted parent", isDeleted = true))
        val rich = "тело😀".repeat(5000)
        val timed = NoteEntity(title = "😀".repeat(300), content = rich, textFormat = "format", tablesData = "tables",
            dayKey = day, isTask = true, calendarMinute = 300, createdAt = 10L, notebookId = parent.id)
        val timedId = dao.upsert(timed)
        val tiedId = dao.upsert(timed.copy(syncId = "same-minute", title = "Same minute"))
        val preserved = dao.upsert(NoteEntity(title = "Legacy parent", dayKey = day, notebookId = removed))
        val spillover = dao.upsert(NoteEntity(title = "Spillover day", dayKey = day - 1))
        listOf(NoteEntity(isProtected = true), NoteEntity(isDeleted = true), NoteEntity(isPurged = true),
            NoteEntity(notebookId = diary)).forEach { dao.upsert(it.copy(title = "Hidden", dayKey = day)) }

        val exact = dao.getForDayRange(day, day).sortedBy { it.calendarMinute ?: -1 }
        assertEquals(listOf(preserved, timedId, tiedId), exact.map { it.id })
        assertEquals(rich, exact[1].content)
        assertEquals("format", exact[1].textFormat)
        var locked = false
        withTimeout(15000) {
            dao.observeCalendarMonth(day - 1, day + 40).first { month ->
                if (!locked) {
                    assertEquals(listOf(spillover) + exact.map { it.id }, month.map { it.id })
                    assertEquals("😀".repeat(256), month.first { it.id == timedId }.title)
                    assertTrue(month.all { it.content.isEmpty() && it.textFormat.isEmpty() })
                    db.notebookDao().update(parent.copy(isProtected = true))
                    locked = true
                    false
                } else {
                    month.map { it.id } == listOf(spillover, preserved)
                }
            }
        }
    }
    @Test fun `sync snapshot identity ordering remains whole when update timestamps tie`() = runBlocking<Unit>(Dispatchers.Default) {
        val a = note("A"); val b = note("B")
        assertEquals(listOf(a, b), db.noteDao().getSyncSnapshotSince(Long.MIN_VALUE).map { it.note })
    }
}
