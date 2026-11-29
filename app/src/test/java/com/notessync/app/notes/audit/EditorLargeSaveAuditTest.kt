package com.notessync.app.notes.audit

import android.app.Application
import android.content.res.Resources
import android.os.Build
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.security.ProtectionSession
import com.notessync.app.settings.BackupFrequency
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.ui.notes.NoteEditorViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.security.MessageDigest

/** Accepted editor writes must remain readable through the normal DAO, without a window override. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class EditorLargeSaveAuditTest {
    private val dispatcher = StandardTestDispatcher()
    private val models = ViewModelStore()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var db: AppDatabase
    @Before fun before() {
        Dispatchers.setMain(dispatcher)
        AppDatabase.closeInstance(); app.deleteDatabase("notessync.db")
        db = AppDatabase.get(app); ProtectionSession.lockAll()
        SettingsRepository.get(app).setBackupFrequency(BackupFrequency.MANUAL)
    }
    @After fun after() {
        models.clear(); dispatcher.scheduler.runCurrent()
        AppDatabase.closeInstance(); ProtectionSession.lockAll(); Dispatchers.resetMain()
    }
    private fun hash(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
    private suspend fun checkRoundTrip(bytes: Int, mustAccept: Boolean) {
        val vm = NoteEditorViewModel(app, SavedStateHandle(mapOf("noteId" to -1L, "isTask" to false)))
        models.put("editor", vm)
        withTimeout(15_000) {
            while (!vm.isReady && !vm.accessDenied) { dispatcher.scheduler.runCurrent(); delay(1) }
        }
        assertTrue(vm.isReady); assertFalse(vm.accessDenied)
        val resources = Resources.getSystem()
        val resource = resources.getIdentifier("config_cursorWindowSize", "integer", "android")
        assertTrue(resource != 0); assertEquals(2048, resources.getInteger(resource))
        val content = "L".repeat(bytes)
        vm.onContentChange(TextFieldValue(content))
        assertEquals("Draft must keep exact input", hash(content), hash(vm.contentField.text))
        val accepted = vm.saveNow(force = true)
        println("LARGE_EDITOR_SAVE api=${Build.VERSION.SDK_INT} windowKiB=${resources.getInteger(resource)} bytes=$bytes accepted=$accepted id=${vm.currentNoteId} message=${vm.message}")
        if (mustAccept) assertTrue("Ordinary supported-size control must save", accepted)
        if (accepted) {
            assertTrue(vm.currentNoteId > 0)
            // Ordinary production read, rather than SQL substr() or a larger CursorWindow.
            val restored = db.noteDao().getById(vm.currentNoteId)
            assertNotNull("An accepted editor write must remain readable", restored)
            assertEquals("Accepted body must round-trip byte-exact", hash(content), hash(restored!!.content))
            assertEquals(bytes, restored.content.toByteArray().size)
        } else {
            assertEquals("Rejected draft keeps all input", hash(content), hash(vm.contentField.text))
            assertEquals(-1L, vm.currentNoteId)
            assertNotNull("A rejection must be reported", vm.message)
            db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM notes").use {
                assertTrue(it.moveToFirst()); assertEquals("No unreadable partial row on rejection", 0, it.getInt(0))
            }
        }
    }
    @Test fun `accepted body above default cursor capacity must remain readable or be safely rejected`() = runTest(dispatcher) {
        checkRoundTrip(2 * 1024 * 1024 + 8192, mustAccept = false)
    }
    @Test fun `ordinary half MiB body remains accepted and readable`() = runTest(dispatcher) {
        checkRoundTrip(512 * 1024, mustAccept = true)
    }
}
