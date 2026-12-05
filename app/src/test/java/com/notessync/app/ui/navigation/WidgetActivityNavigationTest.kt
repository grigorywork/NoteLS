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

    @Test fun `shared text opens a separate saved note and preserves the existing editor`() {
        val text = "Выбранный текст\nhttps://example.test/страница"
        val title = "Shared article"
        await(hasText(note.title) and hasSetTextAction())
        compose.onNodeWithTag("editor-body").performTextReplacement("Keep this edit")
        val share = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)
            .putExtra(Intent.EXTRA_SUBJECT, title)
            .putExtra("noteId", note.id)
        withDifferentWidgetIntent(share) {
            await(hasText(text) and hasSetTextAction())
            compose.onNodeWithTag("editor-title").assertTextEquals(title)
            compose.onNodeWithContentDescription("Назад").performClick()
            await(hasText("Keep this edit") and hasSetTextAction())
            runBlocking {
                val dao = AppDatabase.get(RuntimeEnvironment.getApplication()).noteDao()
                val received = dao.getRecentWidgetNotes().single { it.title == title }
                val saved = requireNotNull(dao.getById(received.id))
                Assert.assertNotEquals(note.id, saved.id)
                Assert.assertEquals(text, saved.content)
                Assert.assertFalse(saved.isTask)
                Assert.assertNull(saved.notebookId)
            }
        }
    }

}
