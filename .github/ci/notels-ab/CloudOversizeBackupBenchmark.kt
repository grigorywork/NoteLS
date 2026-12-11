package com.notessync.app.audit

import android.app.Application
import android.content.ContextWrapper
import com.notessync.app.data.backup.BackupArchive
import com.notessync.app.data.backup.BackupManager
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.i18n.uiText
import com.notessync.app.settings.BackupFrequency
import com.notessync.app.settings.SettingsRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID

/** The same synthetic backup workload runs against both source pins. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class CloudOversizeBackupBenchmark {
    private val management = Class.forName("java.lang.management.ManagementFactory")
    private val runtime = management.getMethod("getRuntimeMXBean").invoke(null)
    private val uptime = Class.forName("java.lang.management.RuntimeMXBean").getMethod("getUptime")
    private val cpuClock = runCatching {
        val bean = management.getMethod("getOperatingSystemMXBean").invoke(null)
        val read = Class.forName("com.sun.management.OperatingSystemMXBean").getMethod("getProcessCpuTime")
        bean to read
    }.getOrNull()

    @Test fun oversizedAuthoritativeAttachmentsUseTheNormalBackupApi() = runBlocking {
        val variant = requireNotNull(System.getProperty("notels.bench.backup.variant"))
        require(variant.matches(Regex("[a-zA-Z0-9._-]{1,32}")))
        val repetitions = (System.getProperty("notels.bench.backup.repetitions") ?: "1").toInt()
        require(repetitions in 1..3)
        val app: Application = RuntimeEnvironment.getApplication()
        val root = File(app.cacheDir, "oversize-backup-bench-${UUID.randomUUID()}").apply { check(mkdirs()) }
        val backupCache = File(root, "backup-cache").apply { check(mkdirs()) }
        val filesRoot = File(root, "files")
        val attachments = File(filesRoot, "attachments").apply { check(mkdirs()) }
        val context = object : ContextWrapper(app) {
            override fun getCacheDir() = backupCache
            override fun getFilesDir() = filesRoot
            override fun getApplicationContext() = this
        }
        val totalFixtureBytes = FILE_COUNT * FILE_BYTES
        assertEquals(2_199_999_978L, totalFixtureBytes)
        assertTrue(totalFixtureBytes > BackupArchive.MAX_BYTES)
        try {
            AppDatabase.closeInstance()
            app.deleteDatabase(BackupArchive.DATABASE)
            SettingsRepository.get(context).setBackupFrequency(BackupFrequency.MANUAL)
            val password = "Synthetic backup benchmark fixture".toCharArray()
            try {
                BackupManager.configureProtection(context, null, password)
            } finally {
                password.fill('\u0000')
            }

            val sha256 = zeroDigest(FILE_BYTES)
            val database = AppDatabase.get(context)
            val note = database.noteDao().upsert(NoteEntity(title = "Synthetic attachment quota case"))
            repeat(FILE_COUNT) { index ->
                val name = "fixture-${index + 1}.bin"
                val media = File(attachments, name)
                RandomAccessFile(media, "rw").use { it.setLength(FILE_BYTES) }
                assertEquals(FILE_BYTES, media.length())
                database.attachmentDao().upsert(AttachmentEntity(noteId = note, filePath = media.absolutePath,
                    mimeType = "application/octet-stream", sizeBytes = FILE_BYTES, displayName = name,
                    expectedSyncSha256 = sha256))
            }
            assertEquals(FILE_COUNT, database.attachmentDao().countByNoteId(note))
            assertSnapshotStagingEmpty(backupCache)

            repeat(repetitions) { sample ->
                val output = HeaderOnlySink()
                val charsBefore = readSelfChars()
                val cpuBefore = cpuNanos()
                val wallBefore = hostMilliseconds()
                val failure = runCatching { output.use { BackupManager.createBackup(context, it) } }.exceptionOrNull()
                val wallMs = hostMilliseconds() - wallBefore
                val cpuTime = delta(cpuBefore, cpuNanos())
                val chars = delta(charsBefore, readSelfChars())

                assertTrue(failure?.stackTraceToString(), failure is IllegalArgumentException)
                assertEquals(uiText("Слишком большой объём резервной копии"), failure?.message)
                assertSnapshotStagingEmpty(backupCache)
                assertEquals(FILE_COUNT, database.attachmentDao().countByNoteId(note))
                println(
                    "CLOUD_OVERSIZE_BACKUP {\"variant\":\"$variant\",\"sample\":${sample + 1}," +
                        "\"file_count\":$FILE_COUNT,\"file_bytes\":$FILE_BYTES,\"fixture_bytes\":$totalFixtureBytes," +
                        "\"host_wall_ms\":$wallMs,\"host_cpu_ns\":${cpuTime ?: "null"}," +
                        "\"host_process_rchar_delta\":${chars ?: "null"},\"output_bytes\":${output.bytes}," +
                        "\"aggregate_rejected\":true,\"backup_cache_empty\":true}"
                )
            }
        } finally {
            AppDatabase.closeInstance()
            app.deleteDatabase(BackupArchive.DATABASE)
            check(root.deleteRecursively()) { "Cannot clear the disposable benchmark files" }
        }
    }

    private fun assertSnapshotStagingEmpty(cache: File) {
        assertTrue("Disposable backup cache must remain readable", cache.isDirectory)
        val remaining = requireNotNull(cache.listFiles()).filter { it.name.startsWith("snapshot-") }
        assertTrue("Backup snapshot staging must be removed: ${remaining.map { it.name }}", remaining.isEmpty())
    }

    private fun zeroDigest(bytes: Long): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val block = ByteArray(64 * 1024)
        var remaining = bytes
        while (remaining > 0) {
            val count = minOf(remaining, block.size.toLong()).toInt()
            digest.update(block, 0, count)
            remaining -= count
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun hostMilliseconds() = uptime.invoke(runtime) as Long

    private fun cpuNanos(): Long? = cpuClock?.let { (bean, read) ->
        runCatching { (read.invoke(bean) as Long).takeIf { it >= 0L } }.getOrNull()
    }

    private fun readSelfChars(): Long? = runCatching {
        File("/proc/self/io").useLines { lines ->
            lines.firstOrNull { it.startsWith("rchar:") }?.substringAfter(':')?.trim()?.toLongOrNull()
        }
    }.getOrNull()

    private fun delta(before: Long?, after: Long?): Long? =
        if (before != null && after != null && after >= before) after - before else null

    private class HeaderOnlySink : OutputStream() {
        var bytes = 0L
            private set

        override fun write(value: Int) = count(1)
        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            require(offset >= 0 && length >= 0 && offset <= buffer.size - length)
            count(length)
        }

        private fun count(length: Int) {
            check(length.toLong() <= MAX_OUTPUT_BYTES - bytes) { "Backup output exceeded the diagnostic bound" }
            bytes += length
        }
    }

    private companion object {
        const val FILE_COUNT = 22
        const val FILE_BYTES = 99_999_999L
        const val MAX_OUTPUT_BYTES = 64 * 1024L
    }
}
