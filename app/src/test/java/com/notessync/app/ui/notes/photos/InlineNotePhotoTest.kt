package com.notessync.app.ui.notes.photos

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.settings.BackupFrequency
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.security.ProtectionSession
import com.notessync.app.ui.notes.NoteEditorViewModel
import com.notessync.app.ui.screens.NoteEditorScreen
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "ru-w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InlineNotePhotoTest {
    @get:Rule val compose = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()
    private val models = ViewModelStore()

    @Before fun reset() {
        AppDatabase.closeInstance()
        app.deleteDatabase("notessync.db")
        ProtectionSession.lockAll()
        SettingsRepository.get(app).apply {
            setUiLanguage(UiLanguage.RUSSIAN)
            setPhotoResize(true)
            setBackupFrequency(BackupFrequency.MANUAL)
        }
    }

    @After fun close() {
        models.clear()
        ProtectionSession.lockAll()
        AppDatabase.closeInstance()
    }

    private fun showEditor(noteId: Long): NoteEditorViewModel {
        val model = NoteEditorViewModel(app, SavedStateHandle(mapOf("noteId" to noteId))).also {
            models.put("editor", it)
        }
        compose.setContent {
            MaterialTheme {
                Box(Modifier.requiredSize(360.dp, 720.dp)) {
                    NoteEditorScreen({}, {}, model)
                }
            }
        }
        return model
    }

    private fun awaitPhotos(model: NoteEditorViewModel, count: Int) {
        compose.waitUntil(10_000) {
            compose.waitForIdle()
            model.attachments.value.size == count &&
                compose.onAllNodesWithTag("inline-photo").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun `existing photo appears above title and resize stores metadata without changing file`() {
        val file = File.createTempFile("inline-legacy", ".png", app.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(320, 200, Bitmap.Config.ARGB_8888)
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
            val originalBytes = file.readBytes()
            val db = AppDatabase.get(app)
            val photo = runBlocking {
                val noteId = db.noteDao().upsert(NoteEntity(title = "Старая заметка", content = "Текст с фото"))
                AttachmentEntity(noteId = noteId, filePath = file.path, mimeType = "image/png", sizeBytes = file.length())
                    .also { db.attachmentDao().upsert(it) }
            }
            val model = showEditor(photo.noteId)
            compose.waitUntil(10_000) {
                compose.waitForIdle()
                compose.onAllNodesWithContentDescription("Фото заметки").fetchSemanticsNodes().isNotEmpty()
            }
            val photoNode = compose.onNodeWithTag("inline-photo").assertIsDisplayed()
            val before = photoNode.fetchSemanticsNode().boundsInRoot
            val title = compose.onNodeWithText("Старая заметка").fetchSemanticsNode().boundsInRoot
            assertTrue(before.bottom <= title.top)
            assertEquals(1.6f, before.width / before.height, .03f)

            compose.onNodeWithContentDescription("Размеры фото").performClick()
            compose.onNodeWithContentDescription("Уменьшить ширину").performClick()
            compose.onNodeWithText("Ширина 90%").assertIsDisplayed()
            compose.onNodeWithText("Готово").performClick()
            compose.waitUntil(10_000) {
                compose.waitForIdle()
                runBlocking { db.attachmentDao().getBySyncId(photo.syncId)?.displayWidthDp == 216 } &&
                    model.attachments.value.firstOrNull()?.displayWidthDp == 216
            }
            compose.waitForIdle()
            val resized = photoNode.fetchSemanticsNode().boundsInRoot
            assertEquals(.9f, resized.width / before.width, .02f)
            assertEquals(1.6f, resized.width / resized.height, .03f)
            assertArrayEquals(originalBytes, file.readBytes())
        } finally {
            file.delete()
        }
    }

    @Test fun `a long photo list composes only the viewport before and after scrolling`() {
        val db = AppDatabase.get(app)
        val noteId = runBlocking {
            val id = db.noteDao().upsert(NoteEntity(title = "Заметка с вложениями"))
            repeat(40) { index ->
                db.attachmentDao().upsert(AttachmentEntity(
                    noteId = id, filePath = "missing-inline-$index", mimeType = "image/png", sizeBytes = 1
                ))
            }
            id
        }
        awaitPhotos(showEditor(noteId), 40)
        fun visiblePhotos() = compose.onAllNodesWithTag("inline-photo").fetchSemanticsNodes().size
        assertTrue(visiblePhotos() in 1..6)
        compose.onNodeWithTag("note-editor-content").performScrollToIndex(40)
        assertTrue(visiblePhotos() in 1..6)
    }

    @Test fun `locking the notebook hides the inline photo and text`() {
        val db = AppDatabase.get(app)
        val title = "Частная запись с фото"
        val (notebook, note) = runBlocking {
            val notebook = db.notebookDao().upsert(NotebookEntity(name = "Частный", isProtected = true))
            val note = db.noteDao().upsert(NoteEntity(title = title, notebookId = notebook))
            db.attachmentDao().upsert(AttachmentEntity(
                noteId = note, filePath = "missing-protected-photo", mimeType = "image/png", sizeBytes = 1
            ))
            notebook to note
        }
        ProtectionSession.unlockNotebook(notebook)
        awaitPhotos(showEditor(note), 1)
        compose.onNodeWithText(title).assertIsDisplayed()
        compose.runOnIdle { ProtectionSession.lockNotebook(notebook) }
        compose.onNodeWithTag("inline-photo").assertDoesNotExist()
        compose.onNodeWithText(title).assertDoesNotExist()
    }
}
