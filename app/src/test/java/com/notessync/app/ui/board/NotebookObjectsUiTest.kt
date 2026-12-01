package com.notessync.app.ui.board

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.settings.BackupFrequency
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.ui.notes.NoteFilter
import com.notessync.app.ui.notes.NotesViewModel
import com.notessync.app.ui.screens.NotesListScreen
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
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
class NotebookObjectsUiTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = RuntimeEnvironment.getApplication()
    private val models = ViewModelStore()

    @Before fun setUp() {
        AppDatabase.closeInstance()
        context.deleteDatabase("notessync.db")
        SettingsRepository.get(context).apply {
            setUiLanguage(UiLanguage.RUSSIAN)
            setBackupFrequency(BackupFrequency.MANUAL)
        }
    }

    @After fun tearDown() {
        models.clear()
        AppDatabase.closeInstance()
    }

    @Test fun `enable objects and assign an existing task from the notebook list`() {
        val db = AppDatabase.get(context)
        val id = runBlocking {
            db.notebookDao().upsert(NotebookEntity(name = "Работа"))
                .also { db.noteDao().upsert(NoteEntity(notebookId = it, title = "Старый акт", isTask = true)) }
        }
        val model = NotesViewModel(context).also {
            models.put("home", it)
            it.selectFilter(NoteFilter.Notebook(id, "Работа"))
        }
        compose.setContent {
            MaterialTheme { NotesListScreen({}, {}, {}, {}, {}, { _, _ -> }, viewModel = model) }
        }

        await("Старый акт")
        compose.onNodeWithContentDescription("Действия со списком").performClick()
        compose.onNode(hasText("Режим «Объекты»") and hasAnyAncestor(isPopup())).performClick()
        await("Все задачи блокнота")
        compose.onNodeWithText("Объект").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Школа")
        compose.onNodeWithText("Добавить").performClick()
        await("Список")
        compose.onNodeWithText("Объекты").performClick()
        compose.onNodeWithText("Все задачи блокнота").performClick()
        await("Старый акт")
        compose.onNodeWithContentDescription("Переместить в объект").performClick()
        compose.onNodeWithText("Школа").performClick()
        await("Старый акт")
        compose.onNodeWithText("Объекты").performClick()
        compose.onNodeWithText("Школа").performClick()
        compose.onNodeWithText("Список").performClick()
        await("Старый акт")
        compose.onNodeWithText("Старый акт").assertIsDisplayed()
    }

    private fun await(label: String) = compose.waitUntil(10_000) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(350))
        compose.waitForIdle()
        compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
    }
}
