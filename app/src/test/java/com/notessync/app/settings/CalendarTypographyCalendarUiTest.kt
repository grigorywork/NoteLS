package com.notessync.app.settings

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import java.io.File
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.ui.calendar.CalendarViewModel
import com.notessync.app.ui.screens.CalendarScreen
import com.notessync.app.ui.theme.NoteSyncTheme
import com.notessync.app.ui.theme.appFontFamily
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class,qualifiers="ru-w320dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class CalendarTypographyCalendarUiTest {
    @get:Rule val compose=createComposeRule()
    private val app get()=RuntimeEnvironment.getApplication()
    private val models=ViewModelStore()
    private lateinit var view:View
    @Before fun before() {
        AppDatabase.closeInstance();app.deleteDatabase("notessync.db")
        SettingsRepository::class.java.getDeclaredField("instance").apply{isAccessible=true;set(null,null)}
        SettingsRepository.get(app).apply { setUiLanguage(UiLanguage.RUSSIAN);setAppFont(AppFont.MONO);setCalendarTypography(AppFont.SERIF,CalendarTextSize.LARGE) }
    }
    @After fun after() { models.clear();AppDatabase.closeInstance() }
    private fun layout(text:String):TextLayoutResult {
        val results=mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }
    @Test fun `real calendar applies font to weekdays and dense entry preview then observes reset`() {
        val date=LocalDate.now()
        runBlocking { AppDatabase.get(app).noteDao().upsert(NoteEntity(title="Calendar text sample",dayKey=date.toEpochDay())) }
        val vm=CalendarViewModel(app).also { models.put("calendar",it) }
        compose.setContent { view=LocalView.current;NoteSyncTheme { Box(Modifier.requiredSize(320.dp,640.dp).testTag("calendar-viewport")) { CalendarScreen({}, {_,_->},{_,_->},vm) } } }
        compose.waitUntil(15_000) { compose.waitForIdle();compose.onAllNodesWithText("Calendar text sample").fetchSemanticsNodes().size>=2 }
        compose.onAllNodesWithText("Calendar text sample",useUnmergedTree=true)[0].performScrollTo().assertIsDisplayed()
        screenshot()
        val weekday=layout("Пн")
        assertEquals(appFontFamily(AppFont.SERIF),weekday.layoutInput.style.fontFamily)
        assertEquals((9*1.15f).sp,layoutPreview().layoutInput.style.fontSize)
        compose.runOnIdle { SettingsRepository.get(app).setCalendarTypography(null,CalendarTextSize.NORMAL) }
        compose.waitForIdle()
        assertEquals(9.sp,layoutPreview().layoutInput.style.fontSize)
        assertEquals(appFontFamily(AppFont.MONO),layout("Пн").layoutInput.style.fontFamily)
    }

    @Test fun `real calendar switches all five month styles and shows the selected day agenda`() {
        val settings = SettingsRepository.get(app).apply {
            setCalendarTypography(null, CalendarTextSize.NORMAL)
            updateCalendarMonthStyle(MonthCalendarStyle.TEAL)
        }
        val title = "Поездка"
        val body = "Длинное описание поездки"
        runBlocking {
            AppDatabase.get(app).noteDao().upsert(NoteEntity(title = title, content = body, isTask = true,
                dayKey = LocalDate.now().toEpochDay(), calendarMinute = 630))
        }
        val vm = CalendarViewModel(app).also { models.put("calendar", it) }
        compose.setContent {
            NoteSyncTheme {
                Box(Modifier.requiredSize(320.dp, 640.dp)) { CalendarScreen({}, { _, _ -> }, { _, _ -> }, vm) }
            }
        }
        val grid = "calendar-month-grid"
        val preview = hasText("□ $title") and hasAnyAncestor(hasTestTag(grid))
        compose.waitUntil(15_000) { compose.onAllNodes(preview, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(preview, useUnmergedTree = true).assertIsDisplayed()
        compose.waitUntil(15_000) { compose.onAllNodesWithText(body).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(body).assertIsDisplayed()

        val menu = compose.onNodeWithContentDescription("Оформление календаря")
        var selected = MonthCalendarStyle.TEAL
        for (style in MonthCalendarStyle.entries) {
            menu.performClick()
            compose.onNodeWithTag("calendar-month-style-${selected.name}").assertIsSelected()
            compose.onNodeWithTag("calendar-month-style-${style.name}").assertIsDisplayed().performClick()
            compose.runOnIdle { assertEquals(style, settings.state.value.calendarMonthStyle) }
            compose.onNodeWithTag(grid).assertIsDisplayed()
            selected = style
        }
        menu.performClick()
        compose.onNodeWithTag("calendar-month-style-AGENDA").assertIsSelected().performClick()
        compose.onNode(preview, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText(title).assertIsDisplayed()
        compose.onNodeWithText("10:30").assertIsDisplayed()
        compose.onNodeWithText(body).assertDoesNotExist()
        compose.onNodeWithContentDescription("Показать дела дня").performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithText(body).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(body).assertIsDisplayed()
    }

    @Test fun `compact month header shows long title and actions at large font scale`() {
        val vm = CalendarViewModel(app).also { models.put("calendar", it) }
        vm.selectAgendaDate(LocalDate.of(2026, 9, 15))
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale = 1.6f)) {
                NoteSyncTheme {
                    Box(Modifier.requiredSize(320.dp, 640.dp)) { CalendarScreen({}, { _, _ -> }, { _, _ -> }, vm) }
                }
            }
        }
        val month = "Сентябрь 2026"
        compose.waitUntil(15_000) { compose.onAllNodesWithText(month).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(month).assertIsDisplayed()
        assertFalse(layout(month).hasVisualOverflow)
        listOf("Предыдущий месяц", "Следующий месяц", "Быстрая задача на выбранный день", "Оформление календаря")
            .forEach { label -> compose.onNodeWithContentDescription(label).assertIsDisplayed().assertHasClickAction() }
    }

    private fun screenshot() {
        val bounds=compose.onNodeWithTag("calendar-viewport").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle {
            val bitmap=Bitmap.createBitmap(bounds.width.toInt(),bounds.height.toInt(),Bitmap.Config.ARGB_8888)
            val canvas=Canvas(bitmap);canvas.translate(-bounds.left,-bounds.top);view.draw(canvas)
            val path=File("build/reports/calendar-typography-preview/calendar-screen-serif-large-320.png").apply{parentFile?.mkdirs()}
            path.outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle()
        }
    }
    private fun layoutPreview():TextLayoutResult {
        // The other occurrence is the agenda title; the dense cell uses labelSmall.
        val results=mutableListOf<TextLayoutResult>()
        compose.onAllNodesWithText("Calendar text sample",useUnmergedTree=true)[0].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }
}
