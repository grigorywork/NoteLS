package com.notessync.app.ui.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.view.View
import java.io.File
import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.notes.text.FormatKind
import com.notessync.app.notes.text.TextFormatting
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

/** Actual production screen/layout/VM/Room; no mocked layout or larger Constraints limits. */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class, qualifiers = "ru-w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class LargeEditorLayoutTest {
    @get:Rule val compose = createComposeRule()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val store = ViewModelStore()
    private val db get() = AppDatabase.get(app)
    private lateinit var clipboard: ClipboardManager
    private var rejectedClipboardAttempts = 0
    private var density = 1f
    private lateinit var view: View
    @Before fun before() {
        AppDatabase.closeInstance(); app.deleteDatabase("notessync.db"); ProtectionSession.lockAll()
        SettingsRepository.get(app).apply {
            setUiLanguage(UiLanguage.RUSSIAN); setBackupFrequency(BackupFrequency.MANUAL); setEditorHistory(true)
        }
    }
    @After fun after() { store.clear(); ProtectionSession.lockAll(); AppDatabase.closeInstance() }
    private fun editor(body: String, title: String = "Large layout", protected: Boolean = false,
        formatting: TextFormatting = TextFormatting(), largeFont: Boolean = false, english: Boolean = false, rejectClipboard: Boolean = false): NoteEditorViewModel {
        if (english) SettingsRepository.get(app).setUiLanguage(UiLanguage.ENGLISH)
        val note = NoteEntity(title = title, content = body, isTask = protected, isProtected = protected,
            textFormat = formatting.encode(), createdAt = 1000000, updatedAt = 2000000)
        val id = runBlocking { db.noteDao().upsert(note) }
        if (protected) ProtectionSession.unlockTask(note.syncId)
        val vm = NoteEditorViewModel(app, SavedStateHandle(mapOf("noteId" to id))).also { store.put("large", it) }
        compose.setContent {
            clipboard = LocalClipboardManager.current; density = LocalDensity.current.density; view = LocalView.current
            val platformClipboard = clipboard
            val documentClipboard = remember(platformClipboard, rejectClipboard) {
                if (!rejectClipboard) platformClipboard else object : ClipboardManager by platformClipboard {
                    override fun setText(annotatedString: androidx.compose.ui.text.AnnotatedString) {
                        rejectedClipboardAttempts++
                        throw IllegalStateException("Disposable fixture rejected platform clipboard transaction")
                    }
                }
            }
            CompositionLocalProvider(LocalClipboardManager provides documentClipboard) {
            NoteSyncTheme(darkTheme = false, dynamicColor = false, fontScale = if (largeFont) 1.6f else 1f) {
                Box(Modifier.requiredSize(320.dp, 720.dp).testTag("large-viewport")) {
                    NoteEditorScreen({}, {}, vm, imeInsets = WindowInsets(bottom = (180 * density).toInt()))
                }
            }
            }
        }
        compose.waitUntil(15_000) { compose.waitForIdle(); vm.isReady && vm.editorReadable(ProtectionSession.state.value) }
        return vm
    }
    private fun screenshot(name: String) {
        val bounds = compose.onNodeWithTag("large-viewport").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle {
            val bitmap = Bitmap.createBitmap(bounds.width.toInt(), bounds.height.toInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap); canvas.translate(-bounds.left, -bounds.top); view.draw(canvas)
            File("build/reports/editor-preview/large-${name}-api${Build.VERSION.SDK_INT}.png").apply { parentFile.mkdirs() }
                .outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }
    private fun bodyLayout(): TextLayoutResult {
        val result = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("editor-body").fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(result)
        return result.single()
    }
    private fun lastBodySection() {
        compose.onNode(hasText("В конец текста") and hasAnyAncestor(hasTestTag("editor-body-navigation")))
            .performScrollTo().performClick()
        compose.waitForIdle()
    }
    @Test fun `actual 2MiB plus accepted document opens navigates copies completely and leaves whole row and editor history unchanged`() {
        val text = "B".repeat(2 * 1024 * 1024 + 8192)
        val vm = editor(text)
        val before = runBlocking { db.noteDao().getById(vm.currentNoteId)!! }
        val field = vm.contentField; val undo = vm.canUndo; val redo = vm.canRedo
        assertTrue(bodyLayout().layoutInput.text.length <= 2048)
        assertTrue(bodyLayout().size.height < 16001)
        compose.onNodeWithTag("editor-body-section").assertTextEquals("Часть текста: 1–2048 из 2105344")
        screenshot("open")
        lastBodySection()
        screenshot("last")
        assertEquals(text, vm.contentField.text)
        compose.onNode(hasText("Копировать весь текст") and hasAnyAncestor(hasTestTag("editor-body-navigation")))
            .performScrollTo().performClick()
        compose.runOnIdle { assertEquals(text, clipboard.getText()?.text); assertEquals(field, vm.contentField)
            assertEquals(undo, vm.canUndo); assertEquals(redo, vm.canRedo) }
        assertEquals(before, runBlocking { db.noteDao().getById(vm.currentNoteId)!! })
    }
    @Test fun `last section edits compose into original formatted Unicode document and undo restores exact full input`() {
        val text = "begin\u0000😀\n" + "B".repeat(50000) + "\n**last**"
        val formatting = TextFormatting().apply(0, text.length, FormatKind.BOLD, "1")
        val vm = editor(text, formatting = formatting, largeFont = true)
        lastBodySection()
        assertTrue(bodyLayout().layoutInput.text.spanStyles.any { it.item.fontWeight == androidx.compose.ui.text.font.FontWeight.Bold })
        val shown = compose.onNodeWithTag("editor-body").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text
        compose.onNodeWithTag("editor-body").performSemanticsAction(SemanticsActions.SetSelection) { it(shown.length, shown.length, false) }
        compose.onNodeWithTag("editor-body").performTextInput("尾😀")
        compose.waitUntil(15_000) { vm.contentField.text.endsWith("尾😀") }
        compose.runOnIdle { assertEquals(text + "尾😀", vm.contentField.text); assertTrue(vm.canUndo); vm.undo() }
        compose.waitForIdle()
        assertEquals(text, vm.contentField.text); assertEquals(formatting, vm.formatting)
        compose.runOnIdle { vm.previewMode = true }
        compose.onNodeWithTag("editor-preview").assertExists()
        screenshot("preview-styled")
        compose.onNodeWithText("Копировать весь текст").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(text, clipboard.getText()?.text) }
    }
    @Test fun `whole document find reaches final glyph with query focus and revocation removes all large private content`() {
        val body = "B".repeat(2 * 1024 * 1024 + 8192) + "\nneedle last"
        val vm = editor(body, protected = true)
        val before = runBlocking { db.noteDao().getById(vm.currentNoteId)!! }; val field = vm.contentField
        compose.onNodeWithContentDescription("Действия").performClick()
        compose.onNodeWithText("Найти в тексте").performClick()
        compose.onNodeWithTag("editor-find-query").performTextInput("needle")
        compose.waitUntil(15_000) { compose.onAllNodesWithText("1 / 1").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(15_000) { bodyLayout().layoutInput.text.text.contains("needle") }
        compose.onNodeWithTag("editor-find-query").assertIsFocused()
        val layout = bodyLayout(); val index = layout.layoutInput.text.text.indexOf("needle")
        val glyph = layout.getBoundingBox(index)
        val node = compose.onNodeWithTag("editor-body").fetchSemanticsNode()
        val top = node.positionInRoot.y + 4 * density + glyph.top
        assertTrue(top >= compose.onNodeWithTag("editor-find").fetchSemanticsNode().boundsInRoot.bottom - 2)
        compose.onNodeWithTag("editor-dates").assertDoesNotExist()
        val viewport = compose.onNodeWithTag("large-viewport").fetchSemanticsNode().boundsInRoot
        assertTrue(top + glyph.height <= viewport.bottom - (180 * density).toInt() + 2)
        screenshot("find-final")
        assertEquals(field, vm.contentField); assertEquals(before, runBlocking { db.noteDao().getById(vm.currentNoteId)!! })
        compose.runOnIdle { ProtectionSession.lockAll() }
        compose.onNodeWithTag("editor-body").assertDoesNotExist()
        compose.onNodeWithTag("editor-body-navigation").assertDoesNotExist()
        compose.onNodeWithTag("editor-find").assertDoesNotExist()
    }
    @Test fun `large multiline title and preview use bounded styled layouts without changing either original field`() {
        val title = ("Huge title 😀\n").repeat(5000)
        val body = "- [x] hidden\n" + "B".repeat(50000) + "\n- [ ] visible"
        val vm = editor(body, title, largeFont = true, english = true)
        val before = runBlocking { db.noteDao().getById(vm.currentNoteId)!! }
        compose.onNodeWithTag("editor-title-navigation").assertExists()
        screenshot("english-title-160")
        compose.runOnIdle { vm.previewMode = true }
        compose.onNodeWithTag("editor-preview-navigation").assertExists()
        compose.onNodeWithText("Last section").performScrollTo().performClick()
        val result = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("editor-preview").fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(result)
        assertTrue(result.single().layoutInput.text.text.contains("visible"))
        assertEquals(title, vm.titleField.text); assertEquals(body, vm.contentField.text)
        assertEquals(before, runBlocking { db.noteDao().getById(vm.currentNoteId)!! })
    }
    @Test fun `platform clipboard rejection reports failure and never deletes a whole selected large document`() {
        val text = "B".repeat(50000) + "😀tail"
        val vm = editor(text, rejectClipboard = true)
        val before = runBlocking { db.noteDao().getById(vm.currentNoteId)!! }
        compose.onNodeWithTag("editor-body").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithTag("editor-body").performKeyInput {
            keyDown(androidx.compose.ui.input.key.Key.CtrlLeft)
            pressKey(androidx.compose.ui.input.key.Key.A)
            keyUp(androidx.compose.ui.input.key.Key.CtrlLeft)
        }
        compose.runOnIdle { assertEquals(TextRange(0, text.length), vm.contentField.selection) }
        compose.onNodeWithTag("editor-body").performKeyInput {
            keyDown(androidx.compose.ui.input.key.Key.CtrlLeft)
            pressKey(androidx.compose.ui.input.key.Key.X)
            keyUp(androidx.compose.ui.input.key.Key.CtrlLeft)
        }
        compose.runOnIdle { assertEquals(1, rejectedClipboardAttempts); assertEquals(text, vm.contentField.text); assertFalse(vm.canUndo) }
        compose.onNode(hasText("Копировать весь текст") and hasAnyAncestor(hasTestTag("editor-body-navigation")))
            .performScrollTo().performClick()
        compose.runOnIdle { assertEquals(2, rejectedClipboardAttempts); assertEquals(text, vm.contentField.text) }
        compose.onNodeWithTag("editor-body-copy-error")
            .assertTextEquals("Не удалось скопировать текст. Выделите меньший фрагмент.")
            .assertIsDisplayed()
        screenshot("clipboard-rejected")
        assertEquals(before, runBlocking { db.noteDao().getById(vm.currentNoteId)!! })
    }

    @Test fun `queued whole document copy checks fresh protection in the lock turn before UI effects`() {
        val text = "private fixture " + "B".repeat(50000)
        val vm = editor(text, protected = true)
        val before = runBlocking { db.noteDao().getById(vm.currentNoteId)!! }
        val sentinel = androidx.compose.ui.text.AnnotatedString("public clipboard sentinel")
        compose.runOnIdle { clipboard.setText(sentinel) }
        val queuedCopy = compose.onNodeWithTag("editor-body-copy-all").fetchSemanticsNode()
            .config[SemanticsActions.OnClick].action!!
        compose.runOnIdle {
            queuedCopy.invoke()
            assertEquals("A legitimate current private grant must allow the full explicit copy", text, clipboard.getText()?.text)
            clipboard.setText(sentinel)
            ProtectionSession.lockAll()
            queuedCopy.invoke()
            assertEquals("A previously captured UI callback must not emit revoked private text", sentinel, clipboard.getText())
            assertEquals(text, vm.contentField.text)
        }
        compose.onNodeWithTag("editor-body").assertDoesNotExist()
        compose.onNodeWithTag("editor-body-copy-all").assertDoesNotExist()
        assertEquals(before, runBlocking { db.noteDao().getById(vm.currentNoteId)!! })
    }

}
