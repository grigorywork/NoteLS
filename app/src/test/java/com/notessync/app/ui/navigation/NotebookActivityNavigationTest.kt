package com.notessync.app.ui.navigation

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.test.ext.junit.rules.ActivityScenarioRule
import com.notessync.app.MainActivity
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.*
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.security.ProtectionSession
import com.notessync.app.settings.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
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
import org.robolectric.shadows.ShadowToast
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "ru-w320dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NotebookActivityNavigationTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val work = NotebookEntity(id = 1, name = "Работа")
    private val personal = NotebookEntity(id = 2, name = "Личное")
    private val fixture = object : ExternalResource() {
        override fun before() {
            AppDatabase.closeInstance(); app.deleteDatabase("notessync.db"); ProtectionSession.lockAll()
            SettingsRepository.get(app).apply { setUiLanguage(UiLanguage.RUSSIAN); setBackupFrequency(BackupFrequency.MANUAL); setArchiveCompletedTasks(false) }
            runBlocking { AppDatabase.get(app).apply { notebookDao().upsert(work); notebookDao().upsert(personal); noteDao().upsert(NoteEntity(title = "Общая запись")) } }
        }
        override fun after() { AppDatabase.closeInstance(); ProtectionSession.lockAll() }
    }

    @Test fun `notebook search stays behind the magnifier next to Add and clears when closed`() {
        awaitNode(hasContentDescription("Меню"))
        compose.onNodeWithContentDescription("Меню").performClick()
        awaitNode(hasText(work.name))
        compose.onNodeWithTag("notebook-search-input").assertDoesNotExist()
        val search = compose.onNodeWithContentDescription("Поиск блокнотов")
        val add = compose.onNodeWithContentDescription("Новый блокнот")
        search.performScrollTo()
        assertTrue(search.fetchSemanticsNode().boundsInRoot.right <= add.fetchSemanticsNode().boundsInRoot.left + 1)
        search.performClick()
        compose.onNodeWithTag("notebook-search-input").performTextInput("лич")
        compose.onNodeWithText(work.name).assertDoesNotExist()
        compose.onNodeWithText(personal.name).assertExists()
        compose.onNodeWithContentDescription("Закрыть поиск").performClick()
        compose.onNodeWithText(work.name).assertExists()
        compose.onNodeWithTag("notebook-search-input").assertDoesNotExist()
    }
    val compose = AndroidComposeTestRule(ActivityScenarioRule(MainActivity::class.java)) { rule ->
        lateinit var activity: MainActivity; rule.scenario.onActivity { activity = it }; activity
    }
    @get:Rule val chain: RuleChain = RuleChain.outerRule(fixture).around(compose)
    private fun await(check: () -> Boolean) { compose.waitUntil(15_000) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(100)); compose.waitForIdle(); check()
    } }
    private fun awaitNode(matcher: SemanticsMatcher) = await { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    private fun selectBook(name: String) {
        awaitNode(hasContentDescription("Меню")); compose.onNodeWithContentDescription("Меню").performClick()
        awaitNode(hasText(name)); compose.onNodeWithText(name).performScrollTo().performClick()
        awaitNode(hasContentDescription("Новая задача")); compose.waitForIdle()
    }
    private fun create(task: Boolean, title: String, body: String) {
        selectBook(work.name)
        compose.onNodeWithContentDescription(if (task) "Новая задача" else "Новая заметка").performClick()
        await { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size == 2 }
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput(title)
        compose.onAllNodes(hasSetTextAction()).onLast().performTextInput(body)
        compose.onNodeWithContentDescription("Назад").performClick(); awaitNode(hasContentDescription("Меню"))
        awaitNode(hasText(title))
    }
    @Test fun `back closes the drawer and two fresh presses are needed to exit`() {
        val activity = compose.activity
        awaitNode(hasContentDescription("Меню"))
        compose.onNodeWithContentDescription("Меню").performClick()
        awaitNode(hasText(work.name))
        compose.runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertFalse(activity.isFinishing)

        compose.runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
        assertFalse(activity.isFinishing)
        assertEquals("Нажмите «Назад» ещё раз для выхода", ShadowToast.getTextOfLatestToast())

        ShadowSystemClock.advanceBy(Duration.ofSeconds(3))
        compose.runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
        assertFalse(activity.isFinishing)
        compose.runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
        assertTrue(activity.isFinishing)
    }

    @Test fun `creation from a notebook survives Activity recreation and remains absent from other notebooks`() {
        create(false, "Внутри Работы", "Текст из блокнота")
        val saved = runBlocking { AppDatabase.get(app).noteDao().observeAll().first().single { it.title == "Внутри Работы" } }
        assertEquals(work.id, saved.notebookId)
        compose.mainClock.advanceTimeBy(2_000); compose.waitForIdle(); compose.activityRule.scenario.recreate()
        selectBook(personal.name); compose.onNodeWithText(saved.title).assertDoesNotExist()
        selectBook(work.name); awaitNode(hasText(saved.title)); compose.onNodeWithText(saved.title).performClick()
        awaitNode(hasText(saved.content) and hasSetTextAction())
        compose.onNodeWithContentDescription("Назад").performClick(); awaitNode(hasContentDescription("Меню"))
        assertEquals(saved, runBlocking { AppDatabase.get(app).noteDao().getById(saved.id) })
        assertNull(runBlocking { AppDatabase.get(app).noteDao().observeAll().first().single { it.title == "Общая запись" }.notebookId })
    }
    @Test fun `task creation and checking completion keep the original notebook and document`() {
        create(true, "Рабочая задача", "Содержимое задачи")
        val saved = runBlocking { AppDatabase.get(app).noteDao().observeAll().first().single { it.title == "Рабочая задача" } }
        assertEquals(work.id, saved.notebookId); assertTrue(saved.isTask)
        compose.onNodeWithContentDescription("Выполнить задачу: ${saved.title}").performClick()
        await { runBlocking { AppDatabase.get(app).noteDao().getById(saved.id)?.isCompleted == true } }
        val after = runBlocking { AppDatabase.get(app).noteDao().getById(saved.id)!! }
        assertEquals(saved.notebookId, after.notebookId); assertEquals(saved.createdAt, after.createdAt)
        assertEquals(saved.syncId, after.syncId); assertEquals(saved.content, after.content)
        selectBook(personal.name); compose.onNodeWithText(saved.title).assertDoesNotExist()
        selectBook(work.name); awaitNode(hasText(saved.title))
    }

    @Test fun `main board opens an editable card above the same notebook board`() {
        runBlocking {
            AppDatabase.get(app).noteDao().upsert(NoteEntity(notebookId = work.id, title = "Карточка доски",
                content = "Исходный текст"))
        }
        awaitNode(hasContentDescription("Доска"))
        compose.onNodeWithContentDescription("Доска").performClick()
        compose.onNodeWithText("Выбрать блокнот").performClick()
        compose.onNodeWithTag("board-notebook-${work.id}").performClick()
        awaitNode(hasText("Карточка доски"))
        compose.onNodeWithText("Карточка доски").performClick()
        awaitNode(hasTestTag("board-editor-card") and hasAnyDescendant(hasTestTag("editor-body")))
        compose.onNodeWithTag("board-editor-extra-tools").assertDoesNotExist()
        compose.onNodeWithTag("board-editor-tools-toggle").performClick()
        compose.onNodeWithTag("board-editor-extra-tools").assertIsDisplayed()
        compose.onNodeWithTag("board-editor-tools-toggle").performClick()
        compose.onNodeWithTag("editor-title").performTextReplacement("Правка на доске")
        compose.onNodeWithContentDescription("Закрыть карточку").performClick()
        await { compose.onAllNodesWithTag("board-editor-card").fetchSemanticsNodes().isEmpty() }
        awaitNode(hasText("Правка на доске"))
        compose.onNodeWithTag("board-editor-card").assertDoesNotExist()
        compose.onNodeWithContentDescription("Список").assertIsDisplayed()
        val saved = runBlocking { AppDatabase.get(app).noteDao().observeAll().first().single { it.title == "Правка на доске" } }
        assertEquals(work.id, saved.notebookId)
        assertEquals("Исходный текст", saved.content)
    }

    @Test fun `board task panel edits metadata and expands the same task without losing its document`() {
        val dao = AppDatabase.get(app).noteDao()
        val task = NoteEntity(notebookId = work.id, title = "Задача на доске", content = "Подробности задачи",
            isTask = true, taskDueAt = 1_780_110_000_000L)
        val id = runBlocking { dao.upsert(task) }
        awaitNode(hasContentDescription("Доска"))
        compose.onNodeWithContentDescription("Доска").performClick()
        compose.onNodeWithText("Выбрать блокнот").performClick()
        compose.onNodeWithTag("board-notebook-${work.id}").performClick()
        awaitNode(hasText(task.title))
        compose.onNodeWithText(task.title).performClick()

        awaitNode(hasTestTag("board-task-title"))
        compose.onNodeWithTag("board-task-panel").assertIsDisplayed()
        compose.onNodeWithTag("editor-body").assertDoesNotExist()
        compose.onNodeWithTag("board-task-title").performTextReplacement("Готовая задача на доске")
        compose.onNode(hasText("Срок:", substring = true) and hasAnyAncestor(hasTestTag("board-task-panel"))).performClick()
        compose.onNodeWithText("Убрать срок").performClick()
        compose.onNodeWithTag("board-task-completion").performClick().assertIsSelected()
        compose.onNodeWithTag("board-task-open-editor").performClick()

        awaitNode(hasTestTag("board-editor-card") and hasAnyDescendant(hasTestTag("editor-body")))
        compose.onNodeWithTag("board-task-panel").assertDoesNotExist()
        compose.onNodeWithTag("editor-title").assertTextContains("Готовая задача на доске")
        compose.onNodeWithContentDescription("Закрыть карточку").performClick()
        await { compose.onAllNodesWithTag("board-editor-card").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithContentDescription("Список").assertIsDisplayed()
        val saved = runBlocking { requireNotNull(dao.getById(id)) }
        assertEquals(task.syncId, saved.syncId)
        assertEquals(task.notebookId, saved.notebookId)
        assertEquals(task.content, saved.content)
        assertEquals("Готовая задача на доске", saved.title)
        assertTrue(saved.isCompleted)
        assertNull(saved.taskDueAt)
    }
}
