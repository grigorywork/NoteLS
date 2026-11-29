package com.notessync.app.data.local.audit

import android.app.Application
import android.content.res.Resources
import androidx.room.Room
import com.notessync.app.data.backup.BackupTableCopy
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NoteDrawingEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.security.MessageDigest

/** Actual default-window SQLite, including old accepted rows and non-ASCII byte boundaries. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class LargeRowRecoveryTest {
    private lateinit var db: AppDatabase
    private val app: Application get() = RuntimeEnvironment.getApplication()
    @Before fun before() {
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        val resource = Resources.getSystem().getIdentifier("config_cursorWindowSize", "integer", "android")
        assertTrue(resource != 0)
        assertEquals(2048, Resources.getSystem().getInteger(resource))
    }
    @After fun after() { db.close() }

    @Test fun `normal identity readers preserve aggregate large fields embedded NUL and a split supplementary code point`() = runBlocking<Unit> {
        val input = NoteEntity(title = "Я".repeat(400000) + "\u0000title suffix",
            content = "x".repeat(16383) + "😀\u0000" + "body".repeat(240000),
            textFormat = "future-format\u0000".repeat(18000), tablesData = "future-tables字\u0000".repeat(18000),
            noteColor = "color\u0000suffix", taskColor = "violet\u0000suffix", passwordHash = null, passwordSalt = "salt\u0000suffix",
            createdAt = 1234, updatedAt = 5678, taskElapsedMillis = Long.MAX_VALUE)
        val bytes = listOf(input.title, input.content, input.textFormat, input.tablesData).sumOf { it.toByteArray().size }
        assertTrue(bytes > 2 * 1024 * 1024)
        val expected = input.copy(id = db.noteDao().upsert(input))
        assertEquals(expected, db.noteDao().getById(expected.id))
        assertEquals(expected, db.noteDao().getBySyncId(expected.syncId))
        assertEquals(listOf(expected), db.noteDao().getByIds(listOf(expected.id)))
        assertTrue(db.noteDao().getByIds(emptyList()).isEmpty())
        println("LARGE_ROW_RECOVERY api=${android.os.Build.VERSION.SDK_INT} aggregateBytes=$bytes all30FieldsExact=true NUL=true supplementaryBoundary=true")
    }

    @Test fun `one joined sync snapshot preserves a large existing parent and bounded unknown drawing bytes`() = runBlocking<Unit> {
        val input = NoteEntity(content = "K".repeat(2 * 1024 * 1024 + 8192), title = "Old accepted row", createdAt = 1234, updatedAt = 5678)
        val expected = input.copy(id = db.noteDao().upsert(input))
        val raw = "{\"version\":2,\"future\":\"" + "F".repeat(200000) + "\"}"
        assertTrue(raw.toByteArray().size < 256 * 1024)
        db.drawingDao().put(NoteDrawingEntity(expected.id, raw.toByteArray().size, raw))
        val row = db.noteDao().getSyncSnapshotSince(Long.MIN_VALUE).single()
        assertEquals(expected, row.note)
        assertEquals(raw, row.linkedDrawingData)
        assertNull(row.linkedNotebookSyncId)
        assertFalse(row.linkedNotebookDiary)
        println("LARGE_ROW_SYNC api=${android.os.Build.VERSION.SDK_INT} bodyBytes=${input.content.length} unknownDrawingExact=true allParentFieldsExact=true")
    }

    @Test fun `bounded backup transfer preserves SQL text blob real integer and null types`() = runBlocking<Unit>(Dispatchers.IO) {
        val other = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        try {
            val source = db.openHelper.writableDatabase
            val target = other.openHelper.writableDatabase
            val sql = "CREATE TABLE fragment_copy_fixture(id INTEGER PRIMARY KEY,value TEXT,data BLOB,amount REAL,optional TEXT)"
            source.execSQL(sql); target.execSQL(sql)
            val value = "😀\u0000Я".repeat(310000)
            val blob = ByteArray(40000) { (it % 251).toByte() }
            source.execSQL("INSERT INTO fragment_copy_fixture VALUES(?,?,?,?,?)", arrayOf(7L, value, blob, Math.PI, null))
            other.runInTransaction { BackupTableCopy.copy(source, target, "fragment_copy_fixture") {} }
            target.query("SELECT id,data,amount,optional,typeof(value),typeof(data),typeof(amount),typeof(optional),LENGTH(CAST(value AS BLOB)) FROM fragment_copy_fixture").use { rows ->
                assertTrue(rows.moveToFirst())
                assertEquals(7L, rows.getLong(0)); assertArrayEquals(blob, rows.getBlob(1)); assertEquals(Math.PI, rows.getDouble(2), 0.0)
                assertTrue(rows.isNull(3)); assertEquals("text", rows.getString(4)); assertEquals("blob", rows.getString(5))
                assertEquals("real", rows.getString(6)); assertEquals("null", rows.getString(7))
                assertEquals(value.toByteArray().size, rows.getInt(8)); assertFalse(rows.moveToNext())
            }
            val hash = MessageDigest.getInstance("SHA-256")
            val bytes = value.toByteArray()
            for (offset in bytes.indices step 65536) {
                target.query("SELECT SUBSTR(CAST(value AS BLOB),?,65536) FROM fragment_copy_fixture WHERE id=7", arrayOf(offset + 1)).use { rows ->
                    assertTrue(rows.moveToFirst()); hash.update(rows.getBlob(0))
                }
            }
            assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(bytes), hash.digest())
            println("LARGE_ROW_BACKUP api=${android.os.Build.VERSION.SDK_INT} bytes=${bytes.size} SQLtypesExact=true wholeTextHashExact=true NUL=true")
        } finally { other.close() }
    }
}
