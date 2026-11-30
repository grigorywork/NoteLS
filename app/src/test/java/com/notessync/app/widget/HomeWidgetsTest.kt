package com.notessync.app.widget

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.notessync.app.MainActivity
import com.notessync.app.R
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.model.RecentWidgetNote
import com.notessync.app.i18n.UiLanguage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "ru")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class HomeWidgetsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val db get() = AppDatabase.get(app)

    @Before fun before() {
        AppDatabase.closeInstance()
        app.deleteDatabase("notessync.db")
    }

    @After fun after() { AppDatabase.closeInstance() }

    @Test fun `calendar artwork is clickable and opens the existing calendar route`() {
        val view = calendarButtonViews(app).apply(app, FrameLayout(app)) as ImageView
        assertNotNull(view.drawable)
        assertEquals("Открыть календарь NoteLS", view.contentDescription.toString())
        assertTrue(view.performClick())
        val intent = shadowOf(app).nextStartedActivity
        assertEquals(MainActivity::class.java.name, intent.component!!.className)
        assertTrue(CalendarOpenLinks.matches(intent))
        val receiver = app.packageManager.getReceiverInfo(ComponentName(app, CalendarButtonWidgetProvider::class.java),
            android.content.pm.PackageManager.GET_META_DATA)
        assertFalse(receiver.exported)
        assertEquals(R.xml.widget_calendar_button_info,
            receiver.metaData.getInt(AppWidgetManager.META_DATA_APPWIDGET_PROVIDER))
    }

    @Test fun `notes have bounded previews and the plus opens an empty regular note`() {
        val views = recentNotesWidgetViews(app, 42, UiLanguage.ENGLISH, listAvailable = false)
        val root = views.apply(app, FrameLayout(app))
        assertEquals(View.GONE, root.findViewById<View>(R.id.recent_notes_list).visibility)
        val add = root.findViewById<View>(R.id.recent_notes_add)
        assertEquals("New note", add.contentDescription)
        assertTrue(add.performClick())
        val intent = shadowOf(app).nextStartedActivity
        assertEquals(MainActivity::class.java.name, intent.component!!.className)
        assertTrue(WidgetNoteLinks.createsNote(intent))
        assertNull(WidgetNoteLinks.read(intent, 1))

        val note = RecentWidgetNote(1, "note-1", "", "**Entry** " + "🙂".repeat(200))
        val row = recentNoteRow(app, note, UiLanguage.ENGLISH).apply(app, FrameLayout(app))
        assertEquals("Untitled", row.findViewById<TextView>(R.id.recent_note_title).text)
        val preview = row.findViewById<TextView>(R.id.recent_note_preview).text.toString()
        assertTrue(preview.startsWith("Entry "))
        assertTrue(preview.length <= 240)
        assertFalse(preview.last().isHighSurrogate())
    }

    @Test fun `collection reload excludes private owners and prevents opening a stale row`() = runBlocking {
        val allowed = db.notebookDao().upsert(NotebookEntity(name = "Public"))
        val protected = db.notebookDao().upsert(NotebookEntity(name = "Private", isProtected = true))
        val deleted = db.notebookDao().upsert(NotebookEntity(name = "Deleted", isDeleted = true))
        val diary = db.notebookDao().upsert(NotebookEntity(name = "Diary", isDiary = true))
        val dao = db.noteDao()
        for (i in 1..35) dao.upsert(NoteEntity(title = "Public $i", content = "x".repeat(500), updatedAt = i.toLong()))
        for (owner in listOf(protected, deleted, diary))
            dao.upsert(NoteEntity(title = "Hidden owner", notebookId = owner, updatedAt = 50))
        dao.upsert(NoteEntity(title = "Hidden note", isProtected = true, updatedAt = 50))
        dao.upsert(NoteEntity(title = "Trashed note", isDeleted = true, updatedAt = 50))
        dao.upsert(NoteEntity(title = "Purged note", isPurged = true, updatedAt = 50))
        dao.upsert(NoteEntity(title = "Task", isTask = true, updatedAt = 50))
        val original = NoteEntity(title = "Most recent", syncId = "most-recent", notebookId = allowed, updatedAt = 60)
        val note = original.copy(id = dao.upsert(original))
        val rows = dao.getRecentWidgetNotes()
        assertEquals(30, rows.size)
        assertEquals(note.id, rows.first().id)
        assertEquals("Public 7", rows.last().title)
        assertTrue(rows.drop(1).all { it.preview.length == 400 && it.title.startsWith("Public ") })
        val factory = RecentNotesFactory(app)
        factory.onDataSetChanged()
        assertEquals(30, factory.getCount())
        assertEquals(note.id, factory.getItemId(0))
        val open = WidgetNoteLinks.collectionTemplate(app, 42)
        open.fillIn(WidgetNoteLinks.fillIn(note.id, note.syncId), 0)
        val request = WidgetNoteLinks.read(open, 1)!!
        assertTrue(WidgetNoteLinks.canOpen(app, request))
        db.notebookDao().update(NotebookEntity(id = allowed, name = "Locked now", isProtected = true))
        assertFalse(WidgetNoteLinks.canOpen(app, request))
        factory.onDataSetChanged()
        assertNotEquals(note.id, factory.getItemId(0))
        assertNull(WidgetNoteLinks.read(Intent(Intent.ACTION_VIEW), 2))
        factory.onDestroy()
        assertEquals(0, factory.getCount())
    }
}
