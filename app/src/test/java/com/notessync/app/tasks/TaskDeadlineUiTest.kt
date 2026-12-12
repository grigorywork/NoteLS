package com.notessync.app.tasks

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TimePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.entity.TagEntity
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.ui.tasks.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "ru-w320dp-h700dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TaskDeadlineUiTest {
    @get:Rule val compose = createComposeRule()
    @Before fun before() { SettingsRepository.get(RuntimeEnvironment.getApplication()).setUiLanguage(UiLanguage.RUSSIAN) }
    @Test fun `deadline picker selects a separate date and time then removes the deadline explicitly`() {
        var due by mutableStateOf<Long?>(null)
        compose.setContent { MaterialTheme { TaskDeadlinePicker(due, true) { due = it } } }
        compose.onNodeWithText("Срок задачи").performClick()
        compose.onNodeWithText("Далее").performClick()
        compose.onNodeWithText("Время срока").assertIsDisplayed()
        compose.onNodeWithText("Срок не включает напоминание или таймер.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Часы 22").performClick()
        compose.onNodeWithContentDescription("Минуты 58").performClick()
        compose.onNodeWithText("Готово").performClick()
        compose.runOnIdle {
            val selected = Instant.ofEpochMilli(due!!).atZone(ZoneId.systemDefault())
            assertEquals(LocalDate.now(), selected.toLocalDate()); assertEquals(LocalTime.of(22, 58), selected.toLocalTime())
        }
        compose.onNode(hasText("Срок:", substring = true)).performClick()
        compose.onNodeWithText("Убрать срок").performClick()
        compose.runOnIdle { assertNull(due) }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test fun `compact time wheel centers the default and selects adjacent values with large text`() {
        lateinit var time: TimePickerState
        compose.setContent {
            time = rememberTimePickerState(0, 58, is24Hour = true)
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale = 1.6f)) {
                MaterialTheme {
                    Box(Modifier.size(220.dp, 176.dp)) { ScrollTimePicker(time) }
                }
            }
        }

        compose.onNodeWithContentDescription("Часы 00").assertIsSelected()
        compose.onNodeWithContentDescription("Минуты 58").assertIsSelected()
        compose.onNodeWithContentDescription("Часы 01").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Минуты 59").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Часы 01").assertIsSelected()
        compose.onNodeWithContentDescription("Минуты 59").assertIsSelected()
        compose.runOnIdle { assertEquals(1, time.hour); assertEquals(59, time.minute) }
    }

    @Test fun `custom duration starts at zero and retains wheel values after canceling the end date`() {
        var visible by mutableStateOf(true)
        var duration: Long? = null
        var end: Long? = null
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale = 1.6f)) {
                MaterialTheme {
                    if (visible) CountdownDurationDialog(0L, MAX_TASK_CUSTOM_COUNTDOWN_MINUTES,
                        onDismiss = { visible = false }, onStart = { duration = it; true },
                        onStartUntil = { end = it; true })
                }
            }
        }
        compose.onNodeWithText("Своё время").assertIsDisplayed()
        compose.onNodeWithText("Запустить").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Часы 00").assertIsSelected()
        compose.onNodeWithContentDescription("Минуты 00").assertIsSelected()
        compose.onNodeWithContentDescription("Часы 01").performClick()
        compose.onNodeWithContentDescription("Минуты 01").performClick()
        compose.onNodeWithText("Дата и время окончания…").performScrollTo().performClick()
        compose.onNodeWithText("Далее").performClick()
        compose.onNodeWithText("Время окончания").assertIsDisplayed()
        compose.onNodeWithText("Отмена").performClick()
        compose.onNodeWithContentDescription("Часы 01").assertIsSelected()
        compose.onNodeWithContentDescription("Минуты 01").assertIsSelected()
        compose.onNodeWithText("Запустить").assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(61L * 60_000L, duration)
            assertNull(end)
            assertFalse(visible)
        }
    }

    @Test fun `custom duration preserves the legacy maximum in normalized hours and minutes`() {
        val duration = ScrollDurationPickerState(99L * 60L + 59L, MAX_TASK_CUSTOM_COUNTDOWN_MINUTES, showDays = false)
        assertEquals(101, duration.hourCount)
        duration.selectHour(100)
        assertEquals(100, duration.hours)
        assertEquals(39, duration.minutes)
        assertEquals(40, duration.minuteCount)
        assertEquals(MAX_TASK_CUSTOM_COUNTDOWN_MINUTES, duration.totalMinutes)
        duration.selectHour(99)
        assertEquals(60, duration.minuteCount)
    }

    @Test fun `bounded timer rejects late times on the final day and accepts the exact limit`() {
        val zone = ZoneId.systemDefault()
        val day = LocalDate.now(zone).plusDays(7)
        val limit = day.atTime(22, 57).atZone(zone).toInstant().toEpochMilli()
        var started: Long? = null
        compose.setContent {
            MaterialTheme {
                CountdownDeadlineDialog(value = limit + 60_000L, onDismiss = {},
                    timeTitle = "Время окончания", maxEndAt = limit, onStart = { started = it; true })
            }
        }
        compose.onNodeWithText("Далее").performClick()
        compose.onNodeWithText("Запустить").assertIsNotEnabled()
        compose.onNodeWithText("До конца выбранного дня").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Окончание не позднее", substring = true).assertExists()
        compose.onNodeWithContentDescription("Минуты 57").performScrollTo().performClick()
        compose.onNodeWithText("Запустить").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(limit, started) }
    }

    @Test fun `running chip toggles the start-only filter and reset clears it`() {
        var filters by mutableStateOf(TaskFilters())
        compose.setContent { MaterialTheme { TaskFiltersBar(filters, false, emptyList(), emptyList()) { filters = it } } }
        compose.onNodeWithText("Запущенные").assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(filters.running); assertEquals(TaskDueFilter.ALL, filters.due); assertNull(filters.priority) }
        compose.onNodeWithText("Сбросить фильтры").performScrollTo().performClick()
        compose.runOnIdle { assertFalse(filters.running); assertEquals(TaskFilters(), filters) }
    }
    @Test fun `combined filters keep priority with overdue and lazily select a notebook among two thousand choices`() {
        var filters by mutableStateOf(TaskFilters(due = TaskDueFilter.OVERDUE))
        val notebooks = (1L..2_000L).map { NotebookEntity(id = it, name = "Book $it") }
        val tags = listOf(TagEntity(id = 7, name = "Удалить %1" + '$' + "s"))
        compose.setContent { MaterialTheme { TaskFiltersBar(filters, false, notebooks, tags) { filters = it } } }
        compose.onNodeWithText("Все приоритеты").performScrollTo().performClick(); compose.onNodeWithText("Высокий").performClick()
        compose.runOnIdle { assertEquals(TaskDueFilter.OVERDUE, filters.due); assertEquals(3, filters.priority) }
        compose.onNodeWithText("Все блокноты").performScrollTo().performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(2_001)
        compose.onNodeWithText("Book 2000").performClick()
        compose.runOnIdle { assertEquals(2_000L, filters.notebookId) }
        compose.onNodeWithText("Все теги").performScrollTo().performClick()
        compose.onNodeWithText("#" + tags.single().name).performClick()
        compose.runOnIdle { assertEquals(7L, filters.tagId) }
        compose.onNodeWithText("Сбросить фильтры").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(TaskFilters(), filters) }
    }
}
