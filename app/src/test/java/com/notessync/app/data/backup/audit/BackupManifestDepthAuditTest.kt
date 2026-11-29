package com.notessync.app.data.backup.audit

import android.app.Application
import android.net.Uri
import com.notessync.app.data.backup.BackupArchive
import com.notessync.app.data.backup.BackupManager
import com.notessync.app.data.local.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Previewing a bounded untrusted archive must fail safely, not escape as an unhandled VM Error. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
class BackupManifestDepthAuditTest {
    private suspend fun preview(depth: Int) {
        val manifest = "{\"kind\":\"notels-backup\",\"format\":1,\"createdAt\":1,\"noteCount\":0,\"dbVersion\":${AppDatabase.VERSION},\"extra\":" +
            "[".repeat(depth) + "0" + "]".repeat(depth) + "}"
        assertTrue("Input is below existing64KiB manifest byte cap", manifest.toByteArray(Charsets.UTF_8).size < 64*1024)
        val app: Application = RuntimeEnvironment.getApplication()
        val file = File(app.cacheDir, "bounded-depth-$depth.zip")
        ZipOutputStream(file.outputStream()).use { z ->
            z.putNextEntry(ZipEntry(BackupArchive.MANIFEST));z.write(manifest.toByteArray(Charsets.UTF_8));z.closeEntry()
        }
        var info: BackupManager.BackupInfo? = null
        val error = runCatching { info = BackupManager.inspect(app, Uri.fromFile(file)) }.exceptionOrNull()
        println("BACKUP_MANIFEST_DEPTH depth=$depth manifestBytes=${manifest.toByteArray().size} archiveBytes=${file.length()} errorType=${error?.javaClass?.name} accepted=${info!=null}")
        file.delete()
        if (error != null) throw AssertionError("A bounded malformed or deeply nested manifest preview must return a safe result, never escape an Error", error)
        if (depth == 8) {
            assertNotNull("Ordinary supported manifest preview remains usable", info)
            assertEquals(0L, info!!.noteCount); assertEquals(AppDatabase.VERSION, info!!.dbVersion)
        }
    }
    @Test fun `deep byte bounded unknown array cannot escape backup preview error boundary`() = runBlocking { preview(20_000) }
    @Test fun `ordinary bounded unknown manifest array remains inspectable`() = runBlocking { preview(8) }
}
