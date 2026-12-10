package com.notessync.app.data.attachments

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.notes.SharedNoteDraft
import com.notessync.app.security.ProtectionSession
import com.notessync.app.settings.BackupFrequency
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.sync.core.SyncLimits
import com.notessync.app.ui.notes.EditorMessage
import com.notessync.app.ui.notes.NoteEditorViewModel
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@OptIn(ExperimentalCoroutinesApi::class)
class FileAttachmentStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val app get() = RuntimeEnvironment.getApplication()
    private val authority = "example.notels.fixture"
    private val uri = Uri.parse("content://$authority/paper")
    private val fileId get() = UUID.randomUUID().toString()
    private val dispatcher = StandardTestDispatcher()
    private val models = ViewModelStore()
    private lateinit var provider: FixtureProvider
    private lateinit var store: FileAttachmentStore

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        ProtectionSession.lockAll()
        AppDatabase.closeInstance()
        app.deleteDatabase("notessync.db")
        SettingsRepository.get(app).setBackupFrequency(BackupFrequency.MANUAL)
        provider = FixtureProvider().apply { file = folder.newFile() }
        provider.attachInfo(app, ProviderInfo().apply { authority = this@FileAttachmentStoreTest.authority })
        ShadowContentResolver.registerProviderInternal(authority, provider)
        store = FileAttachmentStore(app)
    }

    @After fun tearDown() {
        models.clear()
        dispatcher.scheduler.runCurrent()
        AppDatabase.closeInstance()
        ProtectionSession.lockAll()
        Dispatchers.resetMain()
    }

    @Test fun `preserves a document name and its exact bytes in a private uuid path`() {
        val bytes = byteArrayOf(0, 7, 42, -1)
        provider.file.writeBytes(bytes)
        val id = fileId

        val saved = store.import(uri, id)

        assertEquals("Смета.pdf", saved.displayName)
        assertEquals("application/pdf", saved.mimeType)
        assertEquals(bytes.size.toLong(), saved.sizeBytes)
        assertEquals(id, saved.file.name)
        assertEquals(File(app.filesDir, "attachments").canonicalFile, saved.file.parentFile?.canonicalFile)
        assertArrayEquals(bytes, saved.file.readBytes())
    }

    @Test fun `accepts a file at 99999999 bytes and rejects exactly 100 MB`() {
        RandomAccessFile(provider.file, "rw").use { it.setLength(SyncLimits.ATTACHMENT_BYTES) }
        val saved = store.import(uri, fileId)
        assertEquals(99_999_999L, saved.file.length())
        store.deleteUncommitted(saved.file.name)

        RandomAccessFile(provider.file, "rw").use { it.setLength(100_000_000L) }
        val rejected = fileId
        assertThrows(PhotoTooLargeException::class.java) { store.import(uri, rejected) }
        assertFalse(File(app.filesDir, "attachments/$rejected").exists())
        assertFalse(File(app.filesDir, "attachments/$rejected.pending").exists())
    }

    @Test fun `an empty unknown document is supported and private source uris are rejected`() {
        provider.name = "Пустой.xyzunknown"
        provider.type = null
        val saved = store.import(uri, fileId)
        assertEquals(0L, saved.sizeBytes)
        assertEquals("application/octet-stream", saved.mimeType)
        assertEquals("Пустой.xyzunknown", saved.displayName)

        assertThrows(IllegalArgumentException::class.java) {
            store.import(Uri.parse("content://${app.packageName}.fileprovider/attachments/${saved.file.name}"), fileId)
        }
    }

    @Test fun `sharing only a document creates a single named note with its bytes`() = runTest(dispatcher) {
        val bytes = byteArrayOf(3, 10, 4, -1)
        provider.file.writeBytes(bytes)
        val editor = NoteEditorViewModel(app, SavedStateHandle()).also { models.put("editor", it) }
        editor.acceptSharedNote(SharedNoteDraft("", files = listOf(uri)))
        awaitImport(editor)

        val db = AppDatabase.get(app)
        val note = db.noteDao().observeAll().first().single()
        val attachment = db.attachmentDao().getByNoteId(note.id).single()
        assertEquals("Смета.pdf", note.title)
        assertEquals("Смета.pdf", attachment.displayName)
        assertTrue(note.dirty)
        assertArrayEquals(bytes, File(attachment.filePath).readBytes())
        assertTrue(editor.flushOnExit())
        assertFalse(requireNotNull(db.noteDao().getById(note.id)).isDeleted)
    }

    @Test fun `an oversize shared file with no body does not save a placeholder note`() = runTest(dispatcher) {
        RandomAccessFile(provider.file, "rw").use { it.setLength(100_000_000L) }
        val editor = NoteEditorViewModel(app, SavedStateHandle()).also { models.put("editor", it) }
        editor.acceptSharedNote(SharedNoteDraft("", "Oversize", listOf(uri)))
        awaitImport(editor)

        assertEquals(EditorMessage.FILE_TOO_LARGE, editor.message)
        assertTrue(AppDatabase.get(app).noteDao().observeAll().first().isEmpty())
    }

    @Test fun `cancelling a slow provider immediately releases the editor without creating a note`() = runTest(dispatcher) {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        provider.beforeOpen = {
            entered.countDown()
            check(release.await(10, TimeUnit.SECONDS))
        }
        val editor = NoteEditorViewModel(app, SavedStateHandle()).also { models.put("editor", it) }
        try {
            editor.acceptSharedNote(SharedNoteDraft("", files = listOf(uri)))
            assertTrue(withContext(Dispatchers.IO) { entered.await(10, TimeUnit.SECONDS) })
            assertTrue(editor.isFileImportBusy)
            editor.cancelFileImport()
            assertFalse(editor.isPhotoBusy)
            assertTrue(editor.flushOnExit())
            assertTrue(AppDatabase.get(app).noteDao().observeAll().first().isEmpty())
        } finally {
            release.countDown()
        }
    }

    private suspend fun awaitImport(editor: NoteEditorViewModel) = withContext(Dispatchers.Default) {
        withTimeout(15_000) { while (editor.isPhotoBusy) delay(5) }
    }

    private class FixtureProvider : ContentProvider() {
        lateinit var file: File
        var name = "Папка/Смета.pdf"
        var type: String? = "application/pdf"
        var beforeOpen: (() -> Unit)? = null

        override fun onCreate() = true
        override fun getType(uri: Uri): String? = type
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            beforeOpen?.invoke()
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor =
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf(name)) }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }
}
