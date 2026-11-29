package com.notessync.app.ui.editor.audit

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.security.PasswordProtector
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

/** Production editor and navigation-close callback, without changing authorization or source. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28], application=Application::class, qualifiers="ru-w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class EditorLiveAccessAuditTest {
    @get:Rule val compose=createComposeRule()
    private val app: Application get()=RuntimeEnvironment.getApplication()
    private val db get()=AppDatabase.get(app)
    private val store=ViewModelStore()
    private lateinit var view: View
    private var present by mutableStateOf(true)
    @Before fun before() {
        AppDatabase.closeInstance();app.deleteDatabase("notessync.db");ProtectionSession.lockAll()
        SettingsRepository.get(app).apply {
            setUiLanguage(UiLanguage.RUSSIAN);setBackupFrequency(BackupFrequency.MANUAL);setEditorHistory(true)
        }
    }
    @After fun after() {store.clear();ProtectionSession.lockAll();AppDatabase.closeInstance()}
    private fun screenshot(name:String) {
        val bounds=compose.onNodeWithTag("audit-access-viewport").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle {
            val image=Bitmap.createBitmap(bounds.width.toInt(),bounds.height.toInt(),Bitmap.Config.ARGB_8888)
            val canvas=Canvas(image);canvas.translate(-bounds.left,-bounds.top);view.draw(canvas)
            File("build/reports/editor-find-preview/$name.png").apply{parentFile.mkdirs()}.outputStream().use {
                image.compress(Bitmap.CompressFormat.PNG,100,it)
            };image.recycle()
        }
    }
    private fun scenario(kind:String) {
        val title="Audit $kind title"
        val body="Audit $kind body visible only with access"
        val note=runBlocking {
            val record=PasswordProtector.create("audit fixture password")
            val book=if(kind=="book") {
                val value=NotebookEntity(name="Audit private book",isProtected=true,passwordHash=record.hash,passwordSalt=record.salt)
                db.notebookDao().upsert(value).also{ProtectionSession.unlockNotebook(it)}
            } else null
            NoteEntity(title=title,content=body,notebookId=book,isTask=kind=="note",isProtected=kind=="note",
                passwordHash=if(kind=="note")record.hash else null,passwordSalt=if(kind=="note")record.salt else null,
                createdAt=1_700_000_000_000L,updatedAt=1_700_000_000_123L)
                .let{it.copy(id=db.noteDao().upsert(it))}
        }
        if(kind=="note")ProtectionSession.unlockTask(note.syncId)
        // The public control must also receive a real changed-session event.
        ProtectionSession.unlockTask("unrelated-audit-control")
        val vm=NoteEditorViewModel(app,SavedStateHandle(mapOf("noteId" to note.id))).also{store.put("editor",it)}
        compose.setContent {
            view=LocalView.current
            NoteSyncTheme(darkTheme=false,dynamicColor=false) {
                Box(Modifier.requiredSize(320.dp,720.dp).testTag("audit-access-viewport")) {
                    if(present)NoteEditorScreen(onBack={present=false},onDeleted={},viewModel=vm,imeInsets=WindowInsets(0))
                }
            }
        }
        compose.waitUntil(15_000){compose.waitForIdle();vm.isReady&&vm.editorReadable(ProtectionSession.state.value)}
        compose.onNodeWithTag("editor-body").assertTextContains(body)
        compose.onNodeWithTag("editor-title").assertTextContains(title)
        val before=runBlocking{db.noteDao().getById(note.id)!!}
        screenshot("audit-access-$kind-before")
        compose.runOnIdle {
            ProtectionSession.lockAll()
            if (kind != "public") {
                // A queued callback can run in the lock's own UI turn, before any close effect.
                vm.onContentChange(androidx.compose.ui.text.input.TextFieldValue("Late revoked edit"))
                vm.insertVoiceText("Late revoked voice", VoiceStructure.RAW)
                assertEquals(body, vm.contentField.text)
            }
        }
        compose.waitForIdle()
        val readable=vm.editorReadable(ProtectionSession.state.value)
        val bodyCount=compose.onAllNodesWithText(body,substring=true,useUnmergedTree=true).fetchSemanticsNodes().size
        val titleCount=compose.onAllNodesWithText(title,substring=true,useUnmergedTree=true).fetchSemanticsNodes().size
        screenshot("audit-access-$kind-after")
        assertEquals("Revocation must not erase or rewrite the committed document",before,runBlocking{db.noteDao().getById(note.id)})
        println("AUDIT_LIVE_ACCESS kind=$kind readable=$readable bodyNodes=$bodyCount titleNodes=$titleCount editorPresent=$present accessDenied=${vm.accessDenied}")
        if(kind=="public") {
            assertTrue(readable);assertTrue(present)
            compose.onNodeWithTag("editor-body").assertTextContains(body)
            compose.onNodeWithTag("editor-title").assertTextContains(title)
        } else {
            assertFalse("Positive access control must report revoked",readable)
            assertEquals("Revoked body must no longer be rendered",0,bodyCount)
            assertEquals("Revoked title must no longer be rendered",0,titleCount)
        }
    }
    @Test fun `ordinary protected note hides existing body and title after its session is revoked`() {scenario("note")}
    @Test fun `ordinary protected notebook hides existing body and title after its session is revoked`() {scenario("book")}
    @Test fun `revoking unrelated sessions keeps the public editor visible and committed data unchanged`() {scenario("public")}
}
