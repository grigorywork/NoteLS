package com.notessync.app.data.backup

import com.notessync.app.data.backup.crypto.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.notessync.app.i18n.uiText

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.reminders.ReminderScheduler
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.sync.core.Hashing
import com.notessync.app.sync.core.SyncLimits
import com.notessync.app.sync.protocol.MAX_ATTACHMENT_NAME_LENGTH
import com.notessync.app.sync.protocol.attachmentDisplayName
import com.notessync.app.widget.CalendarWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Finite, event-driven work only: no service, repeating job, wake lock or polling timer. */
object BackupManager {
    data class BackupInfo(val createdAt: Long, val noteCount: Long, val dbVersion: Int, val encrypted: Boolean = false)
    data class LocalBackup(val file: File, val info: BackupInfo, val exportId: String)
    private data class AttachmentDigest(val sha256: String, val sizeBytes: Long)
    private val operation = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val revision = AtomicLong(0)
    private var backedUpRevision = 0L
    private const val ATTACHMENT_ROWS = "SELECT filePath, sizeBytes, displayName, id, expectedSyncSha256 FROM attachments"
    private val attachmentSha256 = Regex("[0-9a-f]{64}")
    private val tables = listOf(
        "notebooks", "tags", "notes", "note_tag_cross_ref", "attachments", "custom_quotes",
        "quote_library_state", "note_subtasks", "note_drawings", "object_boards",
        "notebook_object_modes", "notebook_objects", "notebook_object_assignments", "board_templates", "board_stage_facts"
    )

    fun noteChanged() { revision.incrementAndGet() }

    private val automaticQueue = AutoBackupQueue(scope) { context, afterNote -> autoBackupIfDue(context, afterNote) }

    fun requestAutoBackup(context: Context, afterNote: Boolean) {
        automaticQueue.request(context.applicationContext, afterNote)
    }

    internal fun removeAbandonedStagingOnStartup(context: Context) {
        val app = context.applicationContext
        // A new operation may start while this I/O task is queued. Share its lock.
        scope.launch { operation.withLock { BackupStaging.removeAbandoned(app.cacheDir) } }
    }

    private suspend fun <T> snapshotOperation(context: Context, action: suspend () -> T): T {
        val pause = com.notessync.app.sync.auto.AutomaticSyncRuntime.existing(context)?.pauseManual()
            ?: com.notessync.app.sync.core.SyncWorkGate.pauseAutomatic()
        try {
            // Same order as restore: transfer gate before operation, never the reverse.
            return com.notessync.app.sync.core.SyncWorkGate.transfer(automatic = false) {
                operation.withLock { action() }
            }
        } finally { pause.close() }
    }

    suspend fun createBackup(context: Context, out: OutputStream): BackupInfo = withContext(Dispatchers.IO) {
        snapshotOperation(context) {
            val identity = BackupProtection(context).current() ?: error(uiText("Сначала задайте пароль резервных копий"))
            writeEncryptedSnapshot(context, out, identity).copy(encrypted = true)
        }
    }

    private suspend fun writeEncryptedSnapshot(context: Context, out: OutputStream, identity: BackupIdentity): BackupInfo {
        val job = currentCoroutineContext()
        val checkCancelled = { job.ensureActive() }
        return BackupEncryptedIO.write(out, identity, checkCancelled = checkCancelled) {
            createUnlocked(context, it, checkCancelled)
        }
    }

    private fun createUnlocked(context: Context, out: OutputStream, checkCancelled: () -> Unit): BackupInfo {
        val temp = temporaryDirectory(context, "snapshot-")
        try {
            val room = AppDatabase.get(context)
            val snapshot = File(temp, BackupArchive.DATABASE)
            // Hold the writer lock while copying DB + WAL; checkpoint only the isolated copy.
            room.runInTransaction {
                val live = context.getDatabasePath(BackupArchive.DATABASE)
                live.copyTo(snapshot)
                File(live.path + "-wal").takeIf { it.isFile }?.copyTo(File(snapshot.path + "-wal"))
            }
            val info: BackupInfo
            val attachments = linkedMapOf<String, File>()
            val expectedDigests = linkedMapOf<File, AttachmentDigest>()
            SQLiteDatabase.openDatabase(snapshot.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use {
                    check(it.moveToFirst() && it.getInt(0) == 0) { uiText("База занята, повторите копирование") }
                }
                val count = db.rawQuery("SELECT COUNT(*) FROM notes WHERE isDeleted = 0", null).use {
                    check(it.moveToFirst()); it.getLong(0)
                }
                info = BackupInfo(System.currentTimeMillis(), count, db.version)
                val root = File(context.filesDir, "attachments").canonicalFile
                db.rawQuery(ATTACHMENT_ROWS, null).use { cursor ->
                    while (cursor.moveToNext()) {
                        checkCancelled()
                        val file = File(cursor.getString(0)).canonicalFile
                        check(file.path.startsWith(root.path + File.separator) && file.isFile) {
                            uiText("Не найдено вложение: %1\$s", file.name)
                        }
                        val expectedDigest = cursor.getString(4)
                        val expectedBytes = cursor.checkAttachmentSize(file, expectedDigest)
                        if (expectedDigest != null) {
                            requireValidAttachmentDigest(expectedDigest)
                            val digest = AttachmentDigest(expectedDigest, checkNotNull(expectedBytes))
                            val previous = expectedDigests.putIfAbsent(file, digest)
                            check(previous == null || previous == digest) { uiText("Контрольная сумма вложения не совпадает") }
                        }
                        attachments[file.relativeTo(root).invariantSeparatorsPath] = file
                        require(attachments.size <= BackupArchive.MAX_ENTRIES - 2) { uiText("Слишком много файлов в копии") }
                    }
                }
            }
            val manifest = BackupArchive.manifest(info.archiveInfo()).toByteArray(Charsets.UTF_8)
            // Only check file lengths until the full snapshot fits the archive quota.
            var remainingBytes = BackupArchive.MAX_BYTES - snapshot.length() - manifest.size
            for (file in attachments.values) {
                if (remainingBytes < 0L) break
                checkCancelled()
                remainingBytes -= file.length()
            }
            require(remainingBytes >= 0L) { uiText("Слишком большой объём резервной копии") }
            for ((file, expected) in expectedDigests) {
                checkCancelled()
                checkAttachmentLength(file, expected.sizeBytes)
                val actual = readAttachmentDigest(file, expected.sizeBytes, checkCancelled)
                check(actual == expected.sha256) { uiText("Контрольная сумма вложения не совпадает") }
            }
            ZipOutputStream(out.buffered()).use { zip ->
                zip.putNextEntry(ZipEntry(BackupArchive.MANIFEST))
                zip.write(manifest)
                zip.closeEntry()
                zip.addFile(BackupArchive.DATABASE, snapshot)
                attachments.forEach { (path, file) -> zip.addFile(BackupArchive.ATTACHMENTS + path, file) }
            }
            return info
        } finally { temp.deleteRecursively() }
    }

    suspend fun inspect(context: Context, uri: Uri): BackupInfo? = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openInputStream(uri)?.use {
                val input = it.buffered()
                if (BackupEncryptedIO.encrypted(input)) {
                    val header = BackupEnvelopeCodec.read(input).header
                    BackupInfo(header.createdAt, -1, 0, encrypted = true)
                } else BackupArchive.inspect(input).also { info -> check(info.dbVersion <= AppDatabase.VERSION) }.publicInfo()
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { null }
    }

    suspend fun localBackups(context: Context): List<LocalBackup> = withContext(Dispatchers.IO) {
        autoDirectories(context).flatMapIndexed { index, directory ->
            directory.listFiles().orEmpty().filter(::isLocalBackupFile).map { index to it }
        }.sortedByDescending { (_, file) -> file.lastModified() }
            .mapNotNull { (index, file) ->
                inspect(context, Uri.fromFile(file))?.let { LocalBackup(file, it, "$index/${file.name}") }
            }
            .take(5)
    }

    suspend fun restore(context: Context, uri: Uri, access: BackupAccess? = null): Result<BackupInfo> = withContext(Dispatchers.IO) {
        val pause = com.notessync.app.sync.auto.AutomaticSyncRuntime.existing(context)?.pauseManual()
            ?: com.notessync.app.sync.core.SyncWorkGate.pauseAutomatic()
        try {
            com.notessync.app.sync.core.SyncWorkGate.transfer(automatic = false) { restoreData(context, uri, access) }
        } finally { pause.close() }
    }

    private suspend fun restoreData(context: Context, uri: Uri, access: BackupAccess?): Result<BackupInfo> = withContext(Dispatchers.IO) {
        operation.withLock {
            val temp = File(context.cacheDir, "restore-${UUID.randomUUID()}")
            val incoming = File(context.filesDir, "attachments/restored-${UUID.randomUUID()}")
            var preserveIncoming = false
            try {
                check(temp.mkdirs()) { uiText("Не удалось подготовить восстановление") }
                val job = currentCoroutineContext()
                val info = context.contentResolver.openInputStream(uri)?.use { input ->
                    BackupEncryptedIO.read(input, access, { job.ensureActive() }) { BackupArchive.extract(it, temp, checkCancelled = { job.ensureActive() }) }
                }
                    ?: error(uiText("Не удалось открыть файл"))
                check(info.dbVersion <= AppDatabase.VERSION) { uiText("Обновите NoteLS для восстановления этой копии") }
                val snapshot = File(temp, BackupArchive.DATABASE)
                SQLiteDatabase.openDatabase(snapshot.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    check(db.version == info.dbVersion) { uiText("Версия базы не совпадает с манифестом") }
                    db.rawQuery("PRAGMA quick_check", null).use {
                        check(it.moveToFirst() && it.getString(0) == "ok") { uiText("База резервной копии повреждена") }
                    }
                }
                // Room migrates and validates the staged schema before the live DB is touched.
                val source = AppDatabase.openForRestore(context, snapshot.absolutePath)
                try {
                    val packed = source.openHelper.writableDatabase
                    packed.query("PRAGMA foreign_key_check").use {
                        check(!it.moveToFirst()) { uiText("Нарушены связи записей резервной копии") }
                    }
                    try {
                        com.notessync.app.data.quotes.validateQuoteSnapshot(packed) { job.ensureActive() }
                    } catch (_: com.notessync.app.data.quotes.QuoteException) {
                        error(uiText("Некорректный цитатник в резервной копии"))
                    }
                    try {
                        com.notessync.app.notes.diary.validateDiarySnapshot(packed) { job.ensureActive() }
                    } catch (_: com.notessync.app.notes.diary.DiarySnapshotException) {
                        error(uiText("Некорректный дневник в резервной копии"))
                    }
                    com.notessync.app.data.subtasks.validateSubtaskSnapshot(packed) { job.ensureActive() }
                    com.notessync.app.data.drawing.validateDrawingSnapshot(packed) { job.ensureActive() }
                    com.notessync.app.data.board.validateBoardSnapshot(packed) { job.ensureActive() }
                    com.notessync.app.data.board.validateNotebookObjectSnapshot(packed) { job.ensureActive() }
                    com.notessync.app.data.board.validateBoardTemplates(packed) { job.ensureActive() }
                    com.notessync.app.data.board.validateBoardStageFactSnapshot(packed) { job.ensureActive() }
                    val count = packed.query("SELECT COUNT(*) FROM notes WHERE isDeleted = 0").use {
                        check(it.moveToFirst()); it.getLong(0)
                    }
                    check(count == info.noteCount) { uiText("Число заметок не совпадает с манифестом") }
                    check(incoming.mkdirs()) { uiText("Не удалось подготовить вложения") }
                    val attachmentBuffer = ByteArray(32 * 1024)
                    val digests = hashMapOf<File, String>()
                    packed.query(ATTACHMENT_ROWS).use { cursor ->
                        while (cursor.moveToNext()) {
                            job.ensureActive()
                            val relative = BackupArchive.relativeAttachmentPath(cursor.getString(0))
                            val file = File(temp, BackupArchive.ATTACHMENTS + relative)
                            check(file.isFile) { uiText("В копии отсутствует вложение") }
                            val expectedDigest = cursor.getString(4)
                            val expectedBytes = cursor.checkAttachmentSize(file, expectedDigest)
                            val stableName = UUID.nameUUIDFromBytes(relative.toByteArray(Charsets.UTF_8)).toString()
                            val target = File(incoming, stableName)
                            if (!target.isFile) {
                                copyRestoredAttachment(file, target, attachmentBuffer, expectedBytes) { job.ensureActive() }
                            }
                            if (expectedBytes != null) checkAttachmentLength(target, expectedBytes)
                            checkAttachmentDigest(target, expectedDigest, expectedBytes, digests) { job.ensureActive() }
                            packed.execSQL("UPDATE attachments SET filePath = ? WHERE id = ?",
                                arrayOf(target.absolutePath, cursor.getLong(3)))
                        }
                    }
                    val live = AppDatabase.get(context)
                    val oldPhotos = live.openHelper.readableDatabase.query("SELECT filePath FROM attachments").use { cursor ->
                        buildList { while (cursor.moveToNext()) add(File(cursor.getString(0))) }
                    }
                    val oldAlarms = live.openHelper.readableDatabase.query(
                        "SELECT id FROM notes WHERE reminderAt IS NOT NULL OR taskCountdownEndAt IS NOT NULL"
                    ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getLong(0)) } }
                    com.notessync.app.reminders.AlarmReconciler.requireRecovery(context)
                    currentCoroutineContext().ensureActive()
                    val settings = SettingsRepository.get(context)
                    val autoSyncWasEnabled = settings.state.value.autoSyncEnabled
                    try {
                        // A restart after the database commit must not publish the restored data automatically.
                        check(settings.persistAutoSyncEnabled(false)) { uiText("Не удалось подготовить восстановление") }
                        live.runInTransaction {
                            job.ensureActive()
                            val target = live.openHelper.writableDatabase
                            tables.asReversed().forEach { target.execSQL("DELETE FROM `$it`") }
                            tables.forEach { BackupTableCopy.copy(packed, target, it) { job.ensureActive() } }
                            // Local numeric IDs may now belong to different protected notebooks.
                            com.notessync.app.notes.diary.DiarySession.lock()
                            com.notessync.app.security.ProtectionSession.lockAll()
                            preserveIncoming = true
                        }
                    } finally {
                        if (autoSyncWasEnabled && !preserveIncoming) {
                            // Room never marked a failed body successful. A failure during commit is uncertain.
                            settings.persistAutoSyncEnabled(true)
                        }
                    }
                    // Only after commit may files referenced by the old DB be removed.
                    // Nonessential refresh failures must not report a successful restore as failed.
                    runCatching {
                        val attachmentsRoot = File(context.filesDir, "attachments").canonicalPath + File.separator
                        oldPhotos.filter { it.canonicalPath.startsWith(attachmentsRoot) }.forEach { it.delete() }
                        oldAlarms.forEach {
                            ReminderScheduler.cancel(context, it)
                            ReminderScheduler.cancelTimer(context, it)
                        }
                        com.notessync.app.reminders.AlarmReconciler.reschedule(context)
                        CalendarWidgetProvider.refreshAll(context)
                    }
                    backedUpRevision = revision.get()
                } finally { runCatching { source.close() } }
                Result.success(info.publicInfo())
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { Result.failure(error) }
            finally {
                if (!preserveIncoming) incoming.deleteRecursively()
                temp.deleteRecursively()
            }
        }
    }

    private fun Cursor.checkAttachmentSize(file: File, expectedDigest: String?): Long? {
        val name = getString(2)
        if (name == null && expectedDigest == null) return null // Legacy rows may have an older size hint.
        if (name != null) {
            require(name.length <= MAX_ATTACHMENT_NAME_LENGTH && attachmentDisplayName(name) == name) {
                uiText("Некорректное имя вложения в резервной копии")
            }
        }
        require(getType(1) == Cursor.FIELD_TYPE_INTEGER) { uiText("Недопустимый размер вложения в резервной копии") }
        val expectedBytes = getLong(1)
        require(expectedBytes in 0..SyncLimits.ATTACHMENT_BYTES) { uiText("Недопустимый размер вложения в резервной копии") }
        checkAttachmentLength(file, expectedBytes)
        return expectedBytes
    }

    private fun checkAttachmentDigest(file: File, expected: String?, size: Long?,
        digests: MutableMap<File, String>, checkCancelled: () -> Unit) {
        if (expected == null) return
        requireValidAttachmentDigest(expected)
        val actual = digests.getOrPut(file) { readAttachmentDigest(file, checkNotNull(size), checkCancelled) }
        check(actual == expected) { uiText("Контрольная сумма вложения не совпадает") }
    }

    private fun requireValidAttachmentDigest(expected: String) {
        require(attachmentSha256.matches(expected)) { uiText("Некорректная контрольная сумма вложения") }
    }

    private fun readAttachmentDigest(file: File, size: Long, checkCancelled: () -> Unit): String =
        file.inputStream().use { Hashing.sha256Hex(it, size, checkCancelled) }

    private fun checkAttachmentLength(file: File, expectedBytes: Long) {
        require(file.length() == expectedBytes) { uiText("Размер вложения не совпадает с данными резервной копии") }
    }

    private fun copyRestoredAttachment(file: File, target: File, buffer: ByteArray,
        expectedBytes: Long?, checkCancelled: () -> Unit) {
        val limit = expectedBytes ?: BackupArchive.MAX_BYTES
        file.inputStream().use { input ->
            target.outputStream().use { output ->
                var copied = 0L
                while (true) {
                    checkCancelled()
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(count.toLong() <= limit - copied) { uiText("Размер вложения не совпадает с данными резервной копии") }
                    output.write(buffer, 0, count)
                    copied += count
                }
            }
        }
    }

    suspend fun autoBackupIfDue(context: Context, afterNote: Boolean) = withContext(Dispatchers.IO) {
        try { snapshotOperation(context) {
            val settings = SettingsRepository.get(context)
            val state = settings.state.value
            val current = revision.get()
            if (!BackupPolicy.isDue(state.backupFrequency, afterNote && current != backedUpRevision,
                    state.lastAutoBackupAt, System.currentTimeMillis())) return@snapshotOperation
            val identity = BackupProtection(context).current() ?: return@snapshotOperation
            val directory = autoDirectories(context).first().apply { check(isDirectory || mkdirs()) }
            val file = File(directory, "notels-auto-${System.currentTimeMillis()}-${UUID.randomUUID()}.nlsbackup")
            val pending = File(directory, file.name + ".pending")
            try {
                pending.outputStream().use { output ->
                    writeEncryptedSnapshot(context, output, identity)
                    output.fd.sync()
                }
                check(pending.renameTo(file)) { uiText("Не удалось сохранить копию") }
                settings.setLastAutoBackupAt(System.currentTimeMillis())
                backedUpRevision = current
                autoDirectories(context).flatMap { it.listFiles().orEmpty().toList() }
                    .filter { it.isFile && it.name.startsWith("notels-auto-") && it.extension in setOf("zip", "nlsbackup") }
                    .sortedByDescending { it.lastModified() }.drop(5).forEach { it.delete() }
            } finally { pending.delete() }
        } } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { /* A failed copy must not interrupt saving a note. */ }
    }

    suspend fun unlock(context: Context, uri: Uri, password: CharArray): BackupAccess = withContext(Dispatchers.IO) {
        val identity = identity(context, uri) ?: error(uiText("Это не зашифрованная копия NoteLS"))
        identity.unlock(password)
    }
    internal suspend fun identity(context: Context, uri: Uri? = null): BackupIdentity? = withContext(Dispatchers.IO) {
        if (uri == null) BackupProtection(context).current()
        else context.contentResolver.openInputStream(uri)?.use { source ->
            val input = source.buffered()
            if (BackupEncryptedIO.encrypted(input)) BackupEnvelopeCodec.read(input).header.identity else null
        }
    }
    suspend fun configureProtection(context: Context, oldPassword: CharArray?, password: CharArray): Unit = operation.withLock {
        BackupProtection(context).configure(oldPassword, password)
        Unit
    }
    internal suspend fun exportLocalCopy(context: Context, id: String, openOutput: () -> OutputStream?): Boolean = withContext(Dispatchers.IO) {
        operation.withLock {
            val index = id.substringBefore('/').toIntOrNull() ?: return@withLock false
            val name = id.substringAfter('/', "")
            if (name.isBlank() || '/' in name || '\\' in name) return@withLock false
            val root = autoDirectories(context).getOrNull(index)?.canonicalFile ?: return@withLock false
            val file = File(root, name).canonicalFile
            if (file.parentFile != root || file.name != name || !isLocalBackupFile(file)) return@withLock false
            val info = inspect(context, Uri.fromFile(file)) ?: return@withLock false
            val identity = BackupProtection(context).current() ?: error(uiText("Сначала задайте пароль резервных копий"))
            val job = currentCoroutineContext()
            file.inputStream().buffered().use { input ->
                val encrypted = BackupEncryptedIO.encrypted(input)
                if (encrypted != info.encrypted) return@withLock false
                job.ensureActive()
                val target = openOutput() ?: error("Output unavailable")
                target.use { output ->
                    if (encrypted) BackupEncryptedIO.copy(input, output) { job.ensureActive() }
                    else BackupEncryptedIO.write(output, identity, createdAt = info.createdAt,
                        checkCancelled = { job.ensureActive() }) { BackupEncryptedIO.copy(input, it) { job.ensureActive() } }
                }
            }
            true
        }
    }

    private fun isLocalBackupFile(file: File): Boolean = file.isFile && file.name.startsWith("notels-auto-") &&
        (file.extension == "zip" || file.extension == "nlsbackup")
    suspend fun protectLocalCopies(context: Context): Int = withContext(Dispatchers.IO) {
        operation.withLock {
            val identity = BackupProtection(context).current() ?: error(uiText("Сначала задайте пароль резервных копий"))
            val job = currentCoroutineContext(); var count = 0
            for (file in autoDirectories(context).flatMap { it.listFiles().orEmpty().toList() }
                .filter { it.isFile && it.name.startsWith("notels-auto-") && it.extension in setOf("zip", "nlsbackup") }) {
                job.ensureActive()
                file.inputStream().buffered().use { input ->
                    if (BackupEncryptedIO.encrypted(input)) return@use
                    val modified = file.lastModified(); val pending = File(file.parentFile, file.name + ".protecting")
                    try {
                        pending.outputStream().use { output ->
                            BackupEncryptedIO.write(output, identity, legacyCreatedAt(file), { job.ensureActive() }) {
                                BackupEncryptedIO.copy(input, it) { job.ensureActive() }
                            }
                            output.fd.sync()
                        }
                        check(pending.renameTo(file)); file.setLastModified(modified); count++
                    } finally { pending.delete() }
                }
            }
            count
        }
    }

    private fun legacyCreatedAt(file: File): Long = file.inputStream().use { BackupArchive.inspect(it).createdAt }

    // Preserve access to v1.10.0 copies previously stored in external app storage.
    private fun autoDirectories(context: Context): List<File> = buildList {
        add(File(context.filesDir, "backups"))
        context.getExternalFilesDir(null)?.let { add(File(it, "backups")) }
    }
    private fun temporaryDirectory(context: Context, prefix: String): File =
        File(context.cacheDir, prefix + UUID.randomUUID()).apply { check(mkdirs()) }
    fun suggestedFileName(): String = "NoteLS-backup-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.nlsbackup"
    private fun BackupInfo.archiveInfo() = BackupArchive.Info(createdAt, noteCount, dbVersion)
    private fun BackupArchive.Info.publicInfo() = BackupInfo(createdAt, noteCount, dbVersion)
    private fun ZipOutputStream.addFile(name: String, file: File) {
        putNextEntry(ZipEntry(name))
        file.inputStream().use { it.copyTo(this) }
        closeEntry()
    }
}
