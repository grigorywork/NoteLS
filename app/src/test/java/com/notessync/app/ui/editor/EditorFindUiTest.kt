package com.notessync.app.ui.editor

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.security.ProtectionSession
import com.notessync.app.settings.*
import com.notessync.app.ui.notes.NoteEditorViewModel
import com.notessync.app.ui.screens.NoteEditorScreen
import com.notessync.app.ui.theme.NoteSyncTheme
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "ru-w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class EditorFindUiTest {
    @get:Rule val compose = createComposeRule()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val store = ViewModelStore()
    private var density = 1f
    private lateinit var view: View
    private var ime by mutableIntStateOf(0)
    private var exited = 0
    private val db get() = AppDatabase.get(app)
    @Before fun before() {
        AppDatabase.closeInstance(); app.deleteDatabase("notessync.db"); ProtectionSession.lockAll()
        SettingsRepository.get(app).apply {
            setUiLanguage(UiLanguage.RUSSIAN); setBackupFrequency(BackupFrequency.MANUAL); setEditorHistory(true)
            setCompletedStyle(CompletedStyle.HIDE)
        }
    }
    @After fun after() { store.clear(); ProtectionSession.lockAll(); AppDatabase.closeInstance() }
    private fun editor(body: String, english: Boolean = false, protected: Boolean = false): NoteEditorViewModel {
        SettingsRepository.get(app).setUiLanguage(if (english) UiLanguage.ENGLISH else UiLanguage.RUSSIAN)
        val note = NoteEntity(title = "Search fixture", content = body, isTask = protected, isProtected = protected,
            createdAt = 1_700_000_000_000L, updatedAt = 1_700_000_000_123L)
        val id = runBlocking { db.noteDao().upsert(note) }
        if (protected) ProtectionSession.unlockTask(note.syncId)
        val vm = NoteEditorViewModel(app, SavedStateHandle(mapOf("noteId" to id))).also { store.put("editor", it) }
        compose.setContent {
            density = LocalDensity.current.density; view = LocalView.current
            NoteSyncTheme(darkTheme = false, dynamicColor = false, fontScale = if (english) 1.6f else 1f) {
                Box(Modifier.requiredSize(320.dp, 720.dp).testTag("find-viewport")) {
                    NoteEditorScreen({ exited++ }, {}, vm, imeInsets = WindowInsets(bottom = ime))
                }
            }
        }
        compose.waitUntil(15_000) { compose.waitForIdle(); vm.isReady && vm.drawingAllowed(ProtectionSession.state.value) }
        return vm
    }
    private fun open(english: Boolean = false) {
        compose.onNodeWithContentDescription(if (english) "Actions" else "Действия").performClick()
        compose.onNodeWithText(if (english) "Find in body text" else "Найти в тексте").performClick()
        compose.onNodeWithTag("editor-find-query").assertIsFocused()
    }
    private fun count(value: String) {
        compose.waitUntil(15_000) { compose.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("editor-find-count").assertTextEquals(value)
    }
    private fun screenshot(name: String) {
        val bounds = compose.onNodeWithTag("find-viewport").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle {
            val image = Bitmap.createBitmap(bounds.width.toInt(), bounds.height.toInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image); canvas.translate(-bounds.left, -bounds.top); view.draw(canvas)
            File("build/reports/editor-find-preview/$name.png").apply { parentFile.mkdirs() }.outputStream().use {
                image.compress(Bitmap.CompressFormat.PNG, 100, it)
            }; image.recycle()
        }
    }
    private fun selectedGlyphVisible(occurrence: Int) {
        val node = compose.onNodeWithTag("editor-body").fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        val layout = layouts.single()
        var index = -1
        repeat(occurrence + 1) { index = layout.layoutInput.text.text.indexOf("needle", index + 1) }
        assertTrue(index >= 0)
        val glyph = layout.getBoundingBox(index)
        val top = node.positionInRoot.y + 16 * density + glyph.top
        val bottom = node.positionInRoot.y + 16 * density + glyph.bottom
        val bar = compose.onNodeWithTag("editor-find").fetchSemanticsNode().boundsInRoot
        val footer = compose.onNodeWithTag("editor-dates").fetchSemanticsNode().boundsInRoot
        assertTrue("selected glyph top=$top below search=${bar.bottom}", top >= bar.bottom - 2)
        assertTrue("selected glyph bottom=$bottom above footer=${footer.top}", bottom <= footer.top + 2)
        compose.onNodeWithTag("editor-find-query").assertIsFocused()
    }
    @Test fun `RU320 next previous wrap scroll with IME while exact note dates selection and history stay unchanged`() {
        val body = "needle first\n" + (1..120).joinToString("\n") { "Строка $it 😀" } + "\nneedle last"
        val vm = editor(body)
        val before = runBlocking { db.noteDao().getById(vm.currentNoteId)!! }
        val field = vm.contentField; val formatting = vm.formatting; val undo = vm.canUndo; val redo = vm.canRedo
        compose.runOnIdle { ime = (220 * density).toInt() }
        open(); compose.onNodeWithTag("editor-find-query").performTextInput("needle"); count("1 / 2")
        selectedGlyphVisible(0)
        compose.onNodeWithContentDescription("Следующее совпадение").performClick(); count("2 / 2"); selectedGlyphVisible(1)
        screenshot("find-ru-320-ime")
        compose.onNodeWithContentDescription("Следующее совпадение").performClick(); count("1 / 2")
        compose.onNodeWithContentDescription("Предыдущее совпадение").performClick(); count("2 / 2")
        compose.onNodeWithContentDescription("Закрыть поиск").performClick()
        compose.onNodeWithTag("editor-find").assertDoesNotExist()
        compose.runOnIdle { assertEquals(field, vm.contentField); assertEquals(formatting, vm.formatting)
            assertEquals(undo, vm.canUndo); assertEquals(redo, vm.canRedo); assertEquals(0L, vm.historyRestoreVersion) }
        assertEquals(before, runBlocking { db.noteDao().getById(vm.currentNoteId) })
    }
    @Test fun `English large320 case toggle is reachable and query never changes body`() {
        val vm = editor("needle lower\nNEEDLE upper\n😀 needle", english = true)
        open(true); compose.onNodeWithTag("editor-find-query").performTextInput("needle"); count("1 / 3")
        compose.onNodeWithTag("editor-find-case").assertIsDisplayed().performClick(); count("1 / 2")
        compose.onNodeWithContentDescription("Next match").assertIsDisplayed().performClick(); count("2 / 2")
        compose.onNodeWithContentDescription("Close search").assertIsDisplayed()
        screenshot("find-en-large-320")
        compose.onNodeWithTag("editor-find-query").performTextReplacement("NEEDLE"); count("1 / 1")
        compose.onNodeWithTag("editor-find-query").assertIsFocused()
        compose.runOnIdle { assertEquals("needle lower\nNEEDLE upper\n😀 needle", vm.contentField.text) }
    }
    @Test fun `preview searches only visible formatted body and checkbox annotations still target original line`() {
        val vm = editor("- [x] hidden needle\n- [ ] visible needle")
        compose.runOnIdle { vm.previewMode = true }
        open(); compose.onNodeWithTag("editor-find-query").performTextInput("needle"); count("1 / 1")
        compose.onNodeWithTag("editor-preview").assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть поиск").performClick()
        compose.onNodeWithTag("editor-preview").performTouchInput { click(androidx.compose.ui.geometry.Offset(24 * density, 24 * density)) }
        compose.waitUntil(15_000) { vm.contentField.text.lines()[1].startsWith("- [x]") }
        assertEquals("- [x] hidden needle", vm.contentField.text.lines()[0])
    }
    @Test fun `live protected session revocation removes search query and result controls`() {
        editor("private needle", protected = true)
        open(); compose.onNodeWithTag("editor-find-query").performTextInput("private"); count("1 / 1")
        compose.runOnIdle { ProtectionSession.lockAll() }
        compose.waitForIdle()
        compose.onNodeWithTag("editor-find").assertDoesNotExist()
        compose.onNodeWithTag("editor-find-query").assertDoesNotExist()
    }
    @Test fun `query keyboard waits for host focus and input frame and closing cancels pending show`() {
        val window = object : WindowInfo {
            var focused by mutableStateOf(false)
            override val isWindowFocused get() = focused
        }
        var shows = 0
        val keyboard = object : SoftwareKeyboardController {
            override fun show() { shows++ }
            override fun hide() = Unit
        }
        val state = EditorFindState().apply { start("keyboard-fixture") }
        var present by mutableStateOf(true)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalWindowInfo provides window, LocalSoftwareKeyboardController provides keyboard) {
                NoteSyncTheme(darkTheme = false, dynamicColor = false) {
                    if (present) EditorFindBar(state, EditorFindPresentation(null, 0, 0))
                }
            }
        }
        compose.mainClock.advanceTimeByFrame(); compose.waitForIdle()
        compose.onNodeWithTag("editor-find-query").assertIsFocused()
        compose.runOnIdle { assertEquals("Popup-owned window must not receive an early IME request", 0, shows) }
        compose.runOnIdle { window.focused = true }
        compose.mainClock.advanceTimeByFrame(); compose.waitForIdle()
        compose.runOnIdle { assertEquals("Input-session frame has not completed", 0, shows) }
        // Android focus/layout delivery is outside the test clock. Advancing two frames is not
        // proof that the focused-field effect has started. Await the observable request with the
        // suite's existing15s bound; all early-show, exact-once and close-cancellation checks stay.
        val readyStart = compose.mainClock.currentTime
        compose.mainClock.advanceTimeUntil(15_000) { shows == 1 }
        compose.waitForIdle()
        println("IME_TEST_READY virtualElapsed=${compose.mainClock.currentTime - readyStart}ms shows=$shows")
        compose.runOnIdle { assertEquals(1, shows); window.focused = false }
        compose.mainClock.advanceTimeByFrame(); compose.waitForIdle()
        compose.runOnIdle { window.focused = true }
        compose.mainClock.advanceTimeByFrame(); compose.waitForIdle()
        compose.runOnIdle { assertEquals(1, shows); state.close(); present = false }
        compose.mainClock.advanceTimeByFrame(); compose.waitForIdle()
        compose.onNodeWithTag("editor-find-query").assertDoesNotExist()
        compose.runOnIdle { assertEquals("Closed search must cancel the pending frame request", 1, shows) }
        compose.mainClock.autoAdvance = true
    }
}
