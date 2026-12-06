package com.notessync.app.notes.audit

import android.app.Application
import android.os.Build
import androidx.room.Room
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.ui.notes.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/** Global UI accepts unbounded pasted query. Exercise its actual Room SQL, not a hand-written LIKE. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],application=Application::class,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class GlobalSearchPatternAuditTest {
    private val app:Application get()=RuntimeEnvironment.getApplication()
    private lateinit var db:AppDatabase
    @Before fun before(){db=Room.inMemoryDatabaseBuilder(app,AppDatabase::class.java).build()}
    @After fun after(){db.close()}
    private suspend fun fixture()=NoteEntity(title="Ordinary global search",content="100% literal_ and slash\\value",
        createdAt=100,updatedAt=200).let{it.copy(id=db.noteDao().upsert(it))}
    private suspend fun ids(query:String)=db.noteDao().rawCards(NotesViewModel.buildCardQuery(query,NoteFilter.All,NoteSort.BY_DATE)).first().map{it.id}
    @Test fun `a pasted unmatched query above SQLite LIKE capacity must not produce a database exception`()=runBlocking<Unit>{
        val note=fixture()
        val query="q".repeat(50_001)
        val options=db.openHelper.readableDatabase.query("PRAGMA compile_options").use{c->buildList{while(c.moveToNext())add(c.getString(0))}}
        println("AUDIT_GLOBAL_PATTERN api=${Build.VERSION.SDK_INT} queryChars=${query.length} options=${options.filter{it.contains("LIKE")}}")
        try {assertTrue("Unmatched literal query should have no results",ids(query).isEmpty())}
        finally {assertEquals("A failed search cannot mutate parent fields/dates",note,db.noteDao().getById(note.id))}
    }
    @Test fun `ordinary literal punctuation and unmatched search keep current results and dates`()=runBlocking<Unit>{
        val note=fixture();val other=NoteEntity(title="Other",content="100x literalX",createdAt=100,updatedAt=200)
            .let{it.copy(id=db.noteDao().upsert(it))}
        assertEquals(listOf(note.id),ids("100%"));assertEquals(listOf(note.id),ids("literal_"))
        assertEquals(listOf(note.id),ids("slash\\value"));assertTrue(ids("absent literal").isEmpty())
        assertEquals(note,db.noteDao().getById(note.id));assertEquals(other,db.noteDao().getById(other.id))
    }
    @Test fun `matching long literal query is searched fully rather than silently discarded`()=runBlocking<Unit>{
        val query="Q".repeat(50_001)
        val note=NoteEntity(title="Long matching control",content="prefix "+query+" suffix",createdAt=100,updatedAt=200)
            .let{it.copy(id=db.noteDao().upsert(it))}
        assertEquals(listOf(note.id),ids(query.lowercase(java.util.Locale.ROOT)))
        assertEquals(note,db.noteDao().getById(note.id))
    }

    @Test fun `search preserves matches behind a null character and the original case rules`() = runBlocking<Unit> {
        val note = NoteEntity(title = "Prefix\u0000TitleTail", content = "Body\u0000NeedleTail 1234 and Ёж", createdAt = 100, updatedAt = 200)
            .let { it.copy(id = db.noteDao().upsert(it)) }
        assertEquals(listOf(note.id), ids("titletail"))
        assertEquals(listOf(note.id), ids("needletail"))
        assertEquals(listOf(note.id), ids("prefix\u0000titletail"))
        assertEquals(listOf(note.id), ids("Ёж"))
        val unicode = NoteEntity(title = "Ελληνικά ΟΣ 5678", content = "Étage Ёж İ Kelvin", createdAt = 100, updatedAt = 300)
            .let { it.copy(id = db.noteDao().upsert(it)) }
        for (query in listOf("ёж", "Ёж", "σ", "ς", "étage", "kelvin", "i", "İ", "needletail 1234", "ος 5678", "é1234")) {
            val legacy = db.openHelper.readableDatabase.query(
                "SELECT id FROM notes WHERE INSTR(LOWER(title), LOWER(?)) > 0 OR INSTR(LOWER(content), LOWER(?)) > 0",
                arrayOf(query, query),
            ).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getLong(0)) } }
            assertEquals("Preserve this engine's results for $query", legacy, ids(query).toSet())
        }
        assertEquals(note, db.noteDao().getById(note.id))
        assertEquals(unicode, db.noteDao().getById(unicode.id))
    }

    @Test fun `compact search keeps the same visible results without loading previews`() = runBlocking<Unit> {
        val needle = "Текст контрольной заметки"
        val body = "Длинная заметка ".repeat(1_500) + needle
        val regular = NoteEntity(title = "Visible", content = body, textFormat = "format", tablesData = "table", updatedAt = 200)
        val stored = regular.copy(id = db.noteDao().upsert(regular))
        db.noteDao().upsert(NoteEntity(title = "Private", content = body, isProtected = true, updatedAt = 300))
        val full = db.noteDao().rawCards(NotesViewModel.buildCardQuery(needle, NoteFilter.All, NoteSort.BY_DATE)).first().single()
        val compact = db.noteDao().rawCards(NotesViewModel.buildCardQuery(
            needle, NoteFilter.All, NoteSort.BY_DATE, compact = true)).first().single()
        assertEquals(stored.id, full.id)
        assertTrue(full.content.isNotEmpty())
        assertTrue(full.hasTables)
        assertEquals(full.copy(content = "", textFormat = "", hasTables = false), compact)
        assertEquals(stored, db.noteDao().getById(stored.id))
    }

}
