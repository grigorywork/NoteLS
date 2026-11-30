package com.notessync.app.data.local.audit

import android.app.Application
import androidx.room.Room
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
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
    @Test fun `sync snapshot identity ordering remains whole when update timestamps tie`() = runBlocking<Unit>(Dispatchers.Default) {
        val a = note("A"); val b = note("B")
        assertEquals(listOf(a, b), db.noteDao().getSyncSnapshotSince(Long.MIN_VALUE).map { it.note })
    }
}
