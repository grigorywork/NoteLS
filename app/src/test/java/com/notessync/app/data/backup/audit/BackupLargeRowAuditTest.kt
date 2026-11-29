package com.notessync.app.data.backup.audit

import android.app.Application
import android.content.res.Resources
import android.net.Uri
import android.os.Build
import com.notessync.app.data.backup.BackupManager
import com.notessync.app.data.backup.crypto.BackupEnvelopeCodec
import com.notessync.app.data.backup.crypto.BackupProtection
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.settings.BackupFrequency
import com.notessync.app.settings.SettingsRepository
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File
import java.security.MessageDigest

/** An archive produced by this app must restore previously accepted data without loss. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class BackupLargeRowAuditTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val password get() = "synthetic backup audit password".toCharArray()
    @Before fun before() {
        AppDatabase.closeInstance(); app.deleteDatabase("notessync.db")
        app.getSharedPreferences(BackupProtection.PREFS, 0).edit().clear().commit()
        SettingsRepository.get(app).setBackupFrequency(BackupFrequency.MANUAL)
    }
    @After fun after() { AppDatabase.closeInstance() }
    private fun hash(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    private suspend fun roundTrip(bytes: Int) {
        val resources = Resources.getSystem()
        val resource = resources.getIdentifier("config_cursorWindowSize", "integer", "android")
        assertTrue(resource != 0); assertEquals(2048, resources.getInteger(resource))
        val db = AppDatabase.get(app)
        val body = "B".repeat(bytes)
        val original = NoteEntity(title = "Archived synthetic large note", content = body,
            createdAt = 1234L, updatedAt = 5678L)
        db.noteDao().upsert(original)
        BackupManager.configureProtection(app, null, password)
        val archive = File(app.cacheDir, "large-row-${Build.VERSION.SDK_INT}.nlsbackup")
        archive.outputStream().use { BackupManager.createBackup(app, it) }
        assertTrue(archive.length() > 0)
        assertArrayEquals(BackupEnvelopeCodec.MAGIC, archive.inputStream().use { it.readBytes().copyOf(8) })
        assertTrue(BackupManager.inspect(app, Uri.fromFile(archive))!!.encrypted)
        // Remove archived data from live DB. A failed import must roll back this exact sentinel.
        db.openHelper.writableDatabase.execSQL("DELETE FROM notes")
        val sentinelId = db.noteDao().upsert(NoteEntity(title = "Current live sentinel", content = "Must survive failed restore"))
        val sentinel = db.noteDao().getById(sentinelId)!!
        val result = BackupManager.unlock(app, Uri.fromFile(archive), password).use { access ->
            BackupManager.restore(app, Uri.fromFile(archive), access)
        }
        println("BACKUP_LARGE_ROW api=${Build.VERSION.SDK_INT} bodyBytes=$bytes windowKiB=${resources.getInteger(resource)} encrypted=true restored=${result.isSuccess} error=${result.exceptionOrNull()}")
        if (result.isFailure) {
            assertEquals("Restore failure must preserve the whole current note", sentinel, db.noteDao().getById(sentinelId))
            db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM notes").use {
                assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0))
            }
            assertFalse(app.cacheDir.listFiles().orEmpty().any { it.name.startsWith("restore-") })
            println("BACKUP_LARGE_ROW rollback_preserved_exact_live_row=true")
            throw AssertionError("An encrypted archive created by NoteLS must restore its accepted note data", result.exceptionOrNull())
        }
        // Bounded independent reads isolate restore from the already known full-row DAO defect.
        val restored = StringBuilder(bytes)
        var offset = 1
        while (offset <= bytes) {
            db.openHelper.readableDatabase.query("SELECT substr(content, ?, 65536) FROM notes WHERE syncId = ?",
                arrayOf(offset, original.syncId)).use {
                assertTrue(it.moveToFirst()); val chunk = it.getString(0)
                assertTrue(chunk.isNotEmpty()); restored.append(chunk); offset += chunk.length
            }
        }
        assertEquals(bytes, restored.length)
        assertEquals("Restore must preserve the exact full archived body", hash(body), hash(restored.toString()))
        db.openHelper.readableDatabase.query("SELECT title, createdAt, updatedAt FROM notes WHERE syncId = ?", arrayOf(original.syncId)).use {
            assertTrue(it.moveToFirst()); assertEquals(original.title, it.getString(0))
            assertEquals(original.createdAt, it.getLong(1)); assertEquals(original.updatedAt, it.getLong(2))
        }
    }
    @Test fun `own encrypted archive restores previously accepted parent above cursor capacity`() = runBlocking {
        roundTrip(2 * 1024 * 1024 + 8192)
    }
    @Test fun `ordinary half MiB encrypted backup roundtrip remains exact`() = runBlocking {
        roundTrip(512 * 1024)
    }
}
