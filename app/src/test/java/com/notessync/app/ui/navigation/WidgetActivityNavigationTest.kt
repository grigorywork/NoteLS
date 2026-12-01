package com.notessync.app.ui.navigation

import android.app.Application
import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.platform.app.InstrumentationRegistry
import com.notessync.app.MainActivity
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.settings.*
import com.notessync.app.security.ProtectionSession
import com.notessync.app.widget.WidgetNoteLinks
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "ru-w320dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetActivityNavigationTest {
    private val note = NoteEntity(id = 1, syncId = "widget-start-test", title = "Exact widget note", content = "Original")
    private val fixture = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            AppDatabase.closeInstance(); app.deleteDatabase("notessync.db"); ProtectionSession.lockAll()
            SettingsRepository.get(app).apply { setUiLanguage(UiLanguage.RUSSIAN); setBackupFrequency(BackupFrequency.MANUAL) }
            runBlocking { AppDatabase.get(app).noteDao().upsert(note) }
        }
        override fun after() { AppDatabase.closeInstance(); ProtectionSession.lockAll() }
    }
    // ActivityScenario follows lifecycle events only for its original Intent.filterEquals.
    // Launch with the real widget intent so setIntent(onNewIntent) remains observable at recreation.
    private val intent = WidgetNoteLinks.intent(RuntimeEnvironment.getApplication(), 21, note.id, note.syncId)
    val compose = AndroidComposeTestRule(ActivityScenarioRule<MainActivity>(intent)) { rule ->
        lateinit var activity: MainActivity
        rule.scenario.onActivity { activity = it }
        activity
    }
    @get:Rule val chain: RuleChain = RuleChain.outerRule(fixture).around(compose)
    private fun await(matcher: SemanticsMatcher) {
        compose.waitUntil(10_000) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(350)); compose.waitForIdle()
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun withDifferentWidgetIntent(incoming: Intent, checks: () -> Unit) {
        val activity = compose.activity
        try {
            compose.runOnIdle { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(activity, incoming) }
            checks()
        } finally {
            // ActivityScenario uses the original filterEquals identity to observe destruction.
            compose.runOnIdle { activity.intent = intent }
        }
    }
    @Test fun `cold widget launch and repeated intent open exact note while recreation restores just one editor`() {
        await(hasText(note.title) and hasSetTextAction())
        compose.onNodeWithContentDescription("Назад").performClick(); await(hasContentDescription("Поиск заметок"))
        compose.runOnIdle { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(compose.activity, intent) }
        await(hasText(note.title) and hasSetTextAction())
        compose.mainClock.advanceTimeBy(2_000); compose.waitForIdle()
        compose.activityRule.scenario.recreate()
        await(hasText(note.title) and hasSetTextAction())
        compose.onNodeWithContentDescription("Назад").performClick(); await(hasContentDescription("Поиск заметок"))
        compose.mainClock.advanceTimeBy(2_000); compose.waitForIdle()
        Assert.assertEquals(note, runBlocking { AppDatabase.get(RuntimeEnvironment.getApplication()).noteDao().getById(note.id) })
    }

    @Test fun `new note from the widget saves a warm editor before opening a fresh entry`() {
        await(hasText(note.title) and hasSetTextAction())
        compose.onNodeWithTag("editor-body").performTextReplacement("Unsaved widget text")
        val create = WidgetNoteLinks.createIntent(RuntimeEnvironment.getApplication())
        withDifferentWidgetIntent(create) {
            await(hasText("Заголовок") and hasSetTextAction())
            compose.onNodeWithTag("editor-title").performTextInput("New widget note")
            compose.onNodeWithContentDescription("Назад").performClick()
            await(hasText("Unsaved widget text") and hasSetTextAction())
            runBlocking {
                val dao = AppDatabase.get(RuntimeEnvironment.getApplication()).noteDao()
                Assert.assertEquals("Unsaved widget text", dao.getById(note.id)!!.content)
                val created = dao.getRecentWidgetNotes().single { it.title == "New widget note" }
                Assert.assertFalse(dao.getById(created.id)!!.isTask)
                Assert.assertNull(dao.getById(created.id)!!.notebookId)
            }
        }
    }
    @Test fun `tapping a different widget row swaps editor identity after preserving the current draft`() {
        val app = RuntimeEnvironment.getApplication()
        val second = NoteEntity(id = 2, syncId = "another-widget-note", title = "Other widget row", content = "Second body")
        runBlocking { AppDatabase.get(app).noteDao().upsert(second) }
        await(hasText(note.title) and hasSetTextAction())
        compose.onNodeWithTag("editor-body").performTextReplacement("First unsaved text")
        val request = WidgetNoteLinks.collectionTemplate(app, 42).apply {
            fillIn(WidgetNoteLinks.fillIn(second.id, second.syncId), 0)
        }
        withDifferentWidgetIntent(request) {
            await(hasText(second.title) and hasSetTextAction())
            compose.onNodeWithText("Second body").assertIsDisplayed()
            Assert.assertEquals("First unsaved text", runBlocking { AppDatabase.get(app).noteDao().getById(note.id)!!.content })
            compose.onNodeWithContentDescription("Назад").performClick()
            await(hasText("First unsaved text") and hasSetTextAction())
        }
    }


    @Test fun `validating a widget row before saving a warm editor cannot reopen a reused numeric id`() {
        val app = RuntimeEnvironment.getApplication()
        val db = AppDatabase.get(app)
        val target = NoteEntity(id = 2, syncId = "widget-row-audit", title = "Original widget destination")
        runBlocking { db.noteDao().upsert(target) }
        val contentChangedByPeer = "Replaced row after authorization"
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER replace_widget_target AFTER UPDATE OF content ON notes " +
                "WHEN NEW.id = 1 AND NEW.content != OLD.content BEGIN " +
                "UPDATE notes SET syncId='replacement-audit-id', title='$contentChangedByPeer' WHERE id=2; END"
        )
        val incoming = WidgetNoteLinks.collectionTemplate(app, 42).apply {
            fillIn(WidgetNoteLinks.fillIn(target.id, target.syncId), 0)
        }
        Assert.assertTrue(runBlocking { WidgetNoteLinks.canOpen(app, WidgetNoteLinks.read(incoming, 2)!!) })
        await(hasText(note.title) and hasSetTextAction())
        compose.onNodeWithTag("editor-body").performTextReplacement("Pending warm draft")
        Assert.assertEquals(note.content, runBlocking { db.noteDao().getById(note.id)!!.content })
        withDifferentWidgetIntent(incoming) {
            compose.waitUntil(10_000) {
                ShadowSystemClock.advanceBy(Duration.ofMillis(100)); compose.waitForIdle()
                runBlocking { db.noteDao().getById(target.id)?.syncId == "replacement-audit-id" }
            }
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            compose.onNode(hasText(contentChangedByPeer) and hasSetTextAction()).assertDoesNotExist()
            Assert.assertEquals("Pending warm draft", runBlocking { db.noteDao().getById(note.id)!!.content })
        }
    }

}
