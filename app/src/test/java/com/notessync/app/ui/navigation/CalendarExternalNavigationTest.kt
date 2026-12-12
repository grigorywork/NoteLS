package com.notessync.app.ui.navigation

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.platform.app.InstrumentationRegistry
import com.notessync.app.MainActivity
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.widget.CalendarOpenLinks
import com.notessync.app.settings.*
import com.notessync.app.security.ProtectionSession
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "ru-w320dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalendarExternalNavigationTest {
    private val note = NoteEntity(id = 1, title = "Calendar draft", content = "Original")
    private val fixture = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication(); AppDatabase.closeInstance(); app.deleteDatabase("notessync.db"); ProtectionSession.lockAll()
            SettingsRepository.get(app).apply { setUiLanguage(UiLanguage.RUSSIAN); setBackupFrequency(BackupFrequency.MANUAL) }
            runBlocking { AppDatabase.get(app).noteDao().upsert(note) }
        }
        override fun after() { AppDatabase.closeInstance(); ProtectionSession.lockAll() }
    }
    private val intent = CalendarOpenLinks.intent(RuntimeEnvironment.getApplication())
    val compose = AndroidComposeTestRule(ActivityScenarioRule<MainActivity>(intent)) { rule ->
        lateinit var activity: MainActivity; rule.scenario.onActivity { activity = it }; activity
    }
    @get:Rule val chain: RuleChain = RuleChain.outerRule(fixture).around(compose)
    private fun await(matcher: SemanticsMatcher) { compose.waitUntil(15_000) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(100)); compose.waitForIdle(); compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    } }
    private fun launchAgain() { compose.runOnIdle {
        InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(compose.activity, intent)
    } }

    @Test fun calendarOpensTheDateMenuForNotesAndTasks() {
        val db = AppDatabase.get(RuntimeEnvironment.getApplication())
        val day = LocalDate.now().toEpochDay()
        val scheduledNote = NoteEntity(title = "Note from the calendar", content = "Original note", dayKey = day)
        val scheduledTask = NoteEntity(title = "Task from the calendar", content = "Original task", dayKey = day, isTask = true)
        val ids = runBlocking {
            listOf(db.noteDao().upsert(scheduledNote), db.noteDao().upsert(scheduledTask))
        }

        val monthView = hasContentDescription("Показать дела дня")
        val dayView = hasContentDescription("Показать месяц")
        for ((entry, id) in listOf(scheduledNote, scheduledTask).zip(ids)) {
            await(monthView or dayView)
            if (compose.onAllNodes(monthView).fetchSemanticsNodes().isNotEmpty()) {
                compose.onNode(monthView).performClick()
            }
            val row = hasText(entry.title) and hasClickAction()
            await(row)
            compose.onNode(row).performClick()
            await(hasTestTag("editor-calendar-day"))
            compose.onNodeWithTag("editor-calendar-day").performClick()
            compose.onNodeWithText("Перенести на другой день").assertIsEnabled()
            val last = if (entry.isTask) day + 21 else day
            if (entry.isTask) {
                compose.onNodeWithText("Еженедельный повтор").performClick()
                compose.onNodeWithText("Время · 09:00").assertIsDisplayed().performClick()
                compose.onNodeWithTag("time-wheel-hours").assertIsDisplayed()
                compose.onNodeWithTag("time-wheel-minutes").assertIsDisplayed()
                compose.onNodeWithContentDescription("Минуты 01").performClick()
                compose.onNodeWithText("Готово").performClick()
                compose.onNodeWithText("Время · 09:01").assertIsDisplayed()
                compose.onNodeWithText("Создать копии").performClick()
                await(hasText("Создано копий: 4"))
            } else {
                compose.onNodeWithText("Дублировать на день").performClick()
                compose.onNodeWithText("Дублировать").performClick()
                await(hasText("Копия создана"))
            }
            val saved = runBlocking { db.noteDao().getForDayRange(day, last).filter { it.title == entry.title } }
            assertEquals(id, saved.single { it.syncId == entry.syncId }.id)
            assertTrue(saved.all { it.isTask == entry.isTask && it.content == entry.content })
            val copies = saved.filter { it.id != id }.sortedBy { it.dayKey }
            assertEquals(if (entry.isTask) List(4) { day + it * 7 } else listOf(day), copies.map { it.dayKey })
            assertTrue(copies.all { it.calendarMinute == if (entry.isTask) 541 else null })

            compose.onNodeWithContentDescription("Назад").performClick()
            await(monthView or dayView)
        }
    }

    @Test fun `cold repeated and restored calendar launches retain a single calendar with normal Back navigation`() {
        await(hasContentDescription("Предыдущий месяц")); compose.onNodeWithText("Календарь").assertIsDisplayed()
        launchAgain(); await(hasContentDescription("Предыдущий месяц"))
        compose.mainClock.advanceTimeBy(2_000); compose.waitForIdle(); compose.activityRule.scenario.recreate()
        await(hasContentDescription("Предыдущий месяц"))
        compose.onNodeWithContentDescription("Назад").performClick(); await(hasContentDescription("Поиск заметок"))
    }
    @Test fun `warm calendar launch saves pending editor text before navigating and Back restores the editor`() {
        await(hasContentDescription("Предыдущий месяц")); compose.onNodeWithContentDescription("Назад").performClick()
        await(hasText(note.title)); compose.onNodeWithText(note.title).performClick(); await(hasText("Original") and hasSetTextAction())
        compose.onNode(hasText("Original") and hasSetTextAction()).performTextReplacement("Unsaved before calendar")
        launchAgain(); await(hasContentDescription("Предыдущий месяц"))
        assertEquals("Unsaved before calendar", runBlocking { AppDatabase.get(RuntimeEnvironment.getApplication()).noteDao().getById(note.id)!!.content })
        compose.onNodeWithContentDescription("Назад").performClick(); await(hasText("Unsaved before calendar") and hasSetTextAction())
        compose.onNodeWithContentDescription("Назад").performClick(); await(hasContentDescription("Поиск заметок"))
    }
}
