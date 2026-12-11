package com.notessync.app.data.backup

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import com.notessync.app.R
import com.notessync.app.data.backup.crypto.*
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.i18n.uiText
import com.notessync.app.settings.*
import com.notessync.app.sync.android.RoomSyncDataSource
import com.notessync.app.sync.core.Hashing
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.*
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class EncryptedBackupIntegrationTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val settings get() = SettingsRepository.get(app)
    private val db get() = AppDatabase.get(app)
    private val password get() = "integration password пароль".toCharArray()
    @Before fun before() {
        AppDatabase.closeInstance(); app.deleteDatabase("notessync.db")
        app.getSharedPreferences(BackupProtection.PREFS, 0).edit().clear().commit()
        File(app.filesDir, "backups").deleteRecursively()
        app.getExternalFilesDir(null)?.let { File(it, "backups").deleteRecursively() }
        settings.setBackupFrequency(BackupFrequency.MANUAL); settings.setLastAutoBackupAt(0)
    }
    @After fun after() { AppDatabase.closeInstance() }
    private suspend fun setup() = BackupManager.configureProtection(app, null, password)
    private suspend fun archive(): File = File(app.cacheDir, "encrypted.nlsbackup").also { file ->
        file.outputStream().use { BackupManager.createBackup(app, it) }
    }
    private suspend fun restore(file: File) = BackupManager.unlock(app, Uri.fromFile(file), password).use {
        BackupManager.restore(app, Uri.fromFile(file), it)
    }
    @Test fun `unconfigured manual and automatic backups never write plaintext`() = runBlocking {
        db.noteDao().upsert(NoteEntity(title = "Must stay private"))
        val output = ByteArrayOutputStream()
        assertTrue(runCatching { BackupManager.createBackup(app, output) }.isFailure); assertEquals(0, output.size())
        settings.setBackupFrequency(BackupFrequency.DAILY)
        BackupManager.autoBackupIfDue(app, false)
        assertTrue(BackupManager.localBackups(app).isEmpty()); assertEquals(0L, settings.state.value.lastAutoBackupAt)
    }
    @Test fun `manual archive is encrypted and restores after local configuration is gone`() = runBlocking {
        setup(); val id = db.noteDao().upsert(NoteEntity(title = "private_unique_123", content = "body123"))
        val file = archive(); val bytes = file.readBytes()
        assertArrayEquals(BackupEnvelopeCodec.MAGIC, bytes.copyOf(8))
        assertFalse(bytes.toString(Charsets.ISO_8859_1).contains("private_unique_123"))
        assertFalse(bytes.toString(Charsets.ISO_8859_1).contains("SQLite format 3"))
        assertTrue(BackupManager.inspect(app, Uri.fromFile(file))!!.encrypted)
        app.getSharedPreferences(BackupProtection.PREFS, 0).edit().clear().commit()
        db.noteDao().update(db.noteDao().getById(id)!!.copy(title = "Changed"))
        assertTrue(restore(file).isSuccess); assertEquals("private_unique_123", db.noteDao().getById(id)!!.title)
        assertNull(BackupManager.identity(app)) // Import never silently changes auto-backup recipient.
    }
    @Test fun `encrypted backup restores files with names and exact bytes alongside unnamed legacy rows`() = runBlocking {
        setup()
        val note = db.noteDao().upsert(NoteEntity(title = "Documents"))
        val fixtures = listOf(
            "Договор.pdf" to ByteArray(96 * 1024 + 17) { (it % 251).toByte() },
            "Пустой.txt" to ByteArray(0),
            null to byteArrayOf(4, 8, 15)
        )
        val original = fixtures.mapIndexed { index, (name, bytes) ->
            val file = File(app.filesDir, "attachments/document-$index").apply { parentFile!!.mkdirs(); writeBytes(bytes) }
            val attachment = AttachmentEntity(noteId = note, filePath = file.path, mimeType = "application/octet-stream",
                sizeBytes = bytes.size.toLong() + if (name == null) 1L else 0L, displayName = name)
            db.attachmentDao().upsert(attachment)
            attachment to bytes
        }
        val file = archive()
        original.forEach { (attachment, _) -> File(attachment.filePath).delete() }

        val result = restore(file)
        assertTrue(result.exceptionOrNull()?.stackTraceToString(), result.isSuccess)
        val restored = db.attachmentDao().getByNoteId(note).associateBy(AttachmentEntity::syncId)
        assertEquals(original.size, restored.size)
        for ((attachment, bytes) in original) {
            val copy = restored.getValue(attachment.syncId)
            assertNotEquals(attachment.filePath, copy.filePath)
            assertEquals(attachment.displayName, copy.displayName)
            assertEquals(attachment.sizeBytes, copy.sizeBytes)
            assertArrayEquals(bytes, File(copy.filePath).readBytes())
        }
    }

    @Test fun `archive waits for a same size replacement and restores its verified bytes`() = runBlocking {
        setup()
        val note = NoteEntity(title = "Attachment transfer", dirty = false)
        val id = db.noteDao().upsert(note)
        val oldBytes = byteArrayOf(2, 4, 6)
        val newBytes = byteArrayOf(1, 3, 5)
        val file = File(app.filesDir, "attachments/audio-fixture").apply {
            parentFile!!.mkdirs()
            writeBytes(oldBytes)
        }
        val attachment = AttachmentEntity(noteId = id, filePath = file.path, mimeType = "audio/ogg",
            sizeBytes = oldBytes.size.toLong())
        db.attachmentDao().upsert(attachment)
        val peer = RoomSyncDataSource(app, db)
        val initial = peer.getChangesSince(Long.MIN_VALUE)
        val original = initial.notes.single()
        val replacement = original.attachments.single().copy(sha256 = Hashing.sha256Hex(newBytes))
        val incoming = initial.copy(notes = listOf(original.copy(updatedAt = original.updatedAt + 1,
            attachments = listOf(replacement))))
        val transfer = peer.applyChanges(incoming).missingAttachments.single()

        val output = ByteArrayOutputStream()
        val failure = runCatching { BackupManager.createBackup(app, output) }.exceptionOrNull()
        assertEquals(uiText("Контрольная сумма вложения не совпадает"), failure?.message)
        assertArrayEquals(oldBytes, file.readBytes())

        peer.writeAttachmentBytes(transfer, newBytes)
        val successful = archive()
        db.noteDao().update(db.noteDao().getById(id)!!.copy(title = "After backup"))
        val restored = restore(successful)
        assertTrue(restored.exceptionOrNull()?.stackTraceToString(), restored.isSuccess)
        val row = db.attachmentDao().getBySyncId(attachment.syncId)!!
        assertEquals(replacement.sha256, row.expectedSyncSha256)
        assertArrayEquals(newBytes, File(row.filePath).readBytes())
    }

    @Test fun `aggregate quota is checked before reading attachments for their checksum`() = runBlocking {
        setup()
        val note = db.noteDao().upsert(NoteEntity(title = "Over quota"))
        val attachmentsRoot = File(app.filesDir, "attachments").apply { mkdirs() }
        val folder = Files.createTempDirectory(attachmentsRoot.toPath(), "backup-quota-").toFile()
        try {
            val pending = File(folder, "pending.bin").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val row = AttachmentEntity(noteId = note, filePath = pending.absolutePath, mimeType = "application/octet-stream",
                sizeBytes = pending.length(), displayName = pending.name, expectedSyncSha256 = Hashing.sha256Hex(byteArrayOf(4, 5, 6)))
            val pendingId = db.attachmentDao().upsert(row)
            repeat(22) { index ->
                val file = File(folder, "large-$index.bin")
                RandomAccessFile(file, "rw").use { it.setLength(99_999_999L) }
                db.attachmentDao().upsert(AttachmentEntity(noteId = note, filePath = file.absolutePath,
                    mimeType = "application/octet-stream", sizeBytes = file.length(), displayName = file.name))
            }

            val overQuota = runCatching { BackupManager.createBackup(app, ByteArrayOutputStream()) }.exceptionOrNull()
            assertEquals(uiText("Слишком большой объём резервной копии"), overQuota?.message)
            db.attachmentDao().upsert(row.copy(id = pendingId, expectedSyncSha256 = "invalid"))
            val invalidDeclaration = runCatching { BackupManager.createBackup(app, ByteArrayOutputStream()) }.exceptionOrNull()
            assertEquals(uiText("Некорректная контрольная сумма вложения"), invalidDeclaration?.message)
            assertFalse(app.cacheDir.listFiles().orEmpty().any { it.name.startsWith("snapshot-") })
        } finally { folder.deleteRecursively() }
    }

    @Test fun `rows sharing one file restore one copy and keep every declared checksum`() = runBlocking {
        setup()
        val note = db.noteDao().upsert(NoteEntity(title = "Shared attachment"))
        val bytes = byteArrayOf(1, 2, 3)
        val source = File(app.filesDir, "attachments/shared-backup.bin").apply { parentFile!!.mkdirs(); writeBytes(bytes) }
        val sha256 = Hashing.sha256Hex(bytes)
        val first = AttachmentEntity(noteId = note, filePath = source.absolutePath, mimeType = "application/octet-stream",
            sizeBytes = bytes.size.toLong(), displayName = source.name, expectedSyncSha256 = sha256)
        val second = first.copy(syncId = java.util.UUID.randomUUID().toString(), displayName = "second.bin")
        val legacy = first.copy(syncId = java.util.UUID.randomUUID().toString(), sizeBytes = 1,
            displayName = null, expectedSyncSha256 = null)
        db.attachmentDao().upsert(first)
        val secondId = db.attachmentDao().upsert(second)
        db.attachmentDao().upsert(legacy)
        val saved = archive()

        db.attachmentDao().upsert(second.copy(id = secondId, expectedSyncSha256 = Hashing.sha256Hex(byteArrayOf(4, 5, 6))))
        val conflict = runCatching { BackupManager.createBackup(app, ByteArrayOutputStream()) }.exceptionOrNull()
        assertEquals(uiText("Контрольная сумма вложения не совпадает"), conflict?.message)

        val result = restore(saved)
        assertTrue(result.exceptionOrNull()?.stackTraceToString(), result.isSuccess)
        val restored = db.attachmentDao().getByNoteId(note).associateBy { it.syncId }
        val path = restored.values.map { it.filePath }.distinct().single()
        assertArrayEquals(bytes, File(path).readBytes())
        assertEquals(sha256, restored.getValue(first.syncId).expectedSyncSha256)
        assertEquals(sha256, restored.getValue(second.syncId).expectedSyncSha256)
        assertNull(restored.getValue(legacy.syncId).expectedSyncSha256)
        assertEquals(1L, restored.getValue(legacy.syncId).sizeBytes)
    }

    @Test fun `invalid declared or mismatching named attachment sizes leave live notes and files untouched`() = runBlocking {
        setup()
        val note = db.noteDao().upsert(NoteEntity(title = "Archived"))
        val bytes = byteArrayOf(2, 4, 6)
        val source = File(app.filesDir, "attachments/named-document").apply { parentFile!!.mkdirs(); writeBytes(bytes) }
        val attachment = AttachmentEntity(noteId = note, filePath = source.path, mimeType = "application/pdf",
            sizeBytes = bytes.size.toLong(), displayName = "Смета.pdf")
        db.attachmentDao().upsert(attachment)
        val valid = archive()
        db.noteDao().update(db.noteDao().getById(note)!!.copy(title = "Current"))
        val originals = source.parentFile!!.list().orEmpty().toSet()

        val staged = Files.createTempDirectory(app.cacheDir.toPath(), "named-archive-fixture-").toFile()
        try {
            BackupManager.unlock(app, Uri.fromFile(valid), password).use { access ->
                valid.inputStream().use { input -> BackupEncryptedIO.read(input, access) { BackupArchive.extract(it, staged) } }
            }
            val cases = listOf(
                100_000_000L to "Недопустимый размер вложения в резервной копии",
                4L to "Размер вложения не совпадает с данными резервной копии"
            )
            for ((declaredSize, expected) in cases) {
                SQLiteDatabase.openDatabase(File(staged, BackupArchive.DATABASE).path, null, SQLiteDatabase.OPEN_READWRITE).use { snapshot ->
                    snapshot.execSQL("UPDATE attachments SET sizeBytes = ?", arrayOf(declaredSize))
                    snapshot.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use {
                        assertTrue(it.moveToFirst()); assertEquals(0, it.getInt(0))
                    }
                }
                val malformed = File(staged, "invalid.zip")
                ZipOutputStream(malformed.outputStream()).use { zip ->
                    for (entry in listOf(BackupArchive.MANIFEST, BackupArchive.DATABASE, "attachments/named-document")) {
                        zip.putNextEntry(ZipEntry(entry))
                        File(staged, entry).inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }

                val result = BackupManager.restore(app, Uri.fromFile(malformed))
                assertEquals(uiText(expected), result.exceptionOrNull()?.message)
                assertEquals("Current", db.noteDao().getById(note)!!.title)
                assertEquals(source.path, db.attachmentDao().getBySyncId(attachment.syncId)?.filePath)
                assertArrayEquals(bytes, source.readBytes())
                assertEquals(originals, source.parentFile!!.list().orEmpty().toSet())
            }
        } finally { staged.deleteRecursively() }
    }
    @Test fun `wrong password and late authentication failure leave current live data unchanged`() = runBlocking {
        setup(); val id = db.noteDao().upsert(NoteEntity(title = "Archived")); val file = archive()
        db.noteDao().update(db.noteDao().getById(id)!!.copy(title = "Current"))
        assertTrue(runCatching { BackupManager.unlock(app, Uri.fromFile(file), "wrong password".toCharArray()) }.isFailure)
        assertEquals("Current", db.noteDao().getById(id)!!.title)
        val valid = file.readBytes()
        for (bad in listOf(valid.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }, valid.dropLast(25).toByteArray(), valid + byteArrayOf(9))) {
            file.writeBytes(bad); assertTrue(restore(file).isFailure)
            assertEquals("Current", db.noteDao().getById(id)!!.title)
            assertFalse(app.cacheDir.listFiles().orEmpty().any { it.name.startsWith("restore-") })
        }
    }
    @Test fun `automatic copy and exported legacy copy are encrypted and local conversion preserves restore`() = runBlocking {
        setup(); val id = db.noteDao().upsert(NoteEntity(title = "Automatic"))
        settings.setBackupFrequency(BackupFrequency.DAILY); BackupManager.autoBackupIfDue(app, false)
        val auto = BackupManager.localBackups(app).single(); assertTrue(auto.info.encrypted)
        assertEquals("nlsbackup", auto.file.extension); assertTrue(settings.state.value.lastAutoBackupAt > 0)
        val rawZip = BackupManager.unlock(app, Uri.fromFile(auto.file), password).use { lease ->
            BackupEncryptedIO.read(auto.file.inputStream(), lease) { it.readBytes() }
        }
        val legacy = File(auto.file.parentFile, "notels-auto-old.zip").apply { writeBytes(rawZip); setLastModified(1234567) }
        val legacyId = BackupManager.localBackups(app).single { it.file == legacy }.exportId
        val output = ByteArrayOutputStream(); assertTrue(BackupManager.exportLocalCopy(app, legacyId) { output })
        assertArrayEquals(BackupEnvelopeCodec.MAGIC, output.toByteArray().copyOf(8))
        assertArrayEquals(rawZip, legacy.readBytes()) // Export does not destroy the local source.
        assertEquals(1, BackupManager.protectLocalCopies(app)); assertEquals(1234567L, legacy.lastModified())
        assertTrue(BackupManager.inspect(app, Uri.fromFile(legacy))!!.encrypted)
        db.noteDao().update(db.noteDao().getById(id)!!.copy(title = "Changed"))
        assertTrue(restore(legacy).isSuccess); assertEquals("Automatic", db.noteDao().getById(id)!!.title)
        assertEquals(0, BackupManager.protectLocalCopies(app))
        val raw = File(app.cacheDir, "legacy.zip").apply { writeBytes(rawZip) }
        assertFalse(BackupManager.inspect(app, Uri.fromFile(raw))!!.encrypted)
        assertTrue(BackupManager.restore(app, Uri.fromFile(raw)).isSuccess)
    }
    @Test fun `failed old copy conversion retains original and removes pending file`() = runBlocking {
        setup(); db.noteDao().upsert(NoteEntity(title = "Legacy"))
        settings.setBackupFrequency(BackupFrequency.DAILY); BackupManager.autoBackupIfDue(app, false)
        val auto = BackupManager.localBackups(app).single()
        val zip = BackupManager.unlock(app, Uri.fromFile(auto.file), password).use { lease -> BackupEncryptedIO.read(auto.file.inputStream(), lease) { it.readBytes() } }
        val old = File(auto.file.parentFile, "notels-auto-old.zip").apply { writeBytes(zip) }
        val pending = File(old.parentFile, old.name + ".protecting").apply { mkdir() }
        assertTrue(runCatching { BackupManager.protectLocalCopies(app) }.isFailure)
        assertArrayEquals(zip, old.readBytes()); assertFalse(pending.exists())
        assertTrue(BackupManager.restore(app, Uri.fromFile(old)).isSuccess)
    }
    @Test fun `OS backup and both transfer paths exclude plaintext and device protected data`() {
        val domains = setOf("root", "file", "database", "sharedpref", "external", "device_root", "device_file", "device_database", "device_sharedpref")
        for (resource in listOf(R.xml.backup_rules, R.xml.data_extraction_rules)) {
            val exclusions = mutableMapOf<String, MutableSet<String>>()
            var section = "legacy"
            app.resources.getXml(resource).use { parser ->
                while (parser.eventType != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                    if (parser.eventType == org.xmlpull.v1.XmlPullParser.START_TAG) {
                        if (parser.name == "cloud-backup" || parser.name == "device-transfer") section = parser.name
                        if (parser.name == "exclude" && parser.getAttributeValue(null, "path") == ".") {
                            exclusions.getOrPut(section) { mutableSetOf() }.add(parser.getAttributeValue(null, "domain"))
                        }
                    }
                    parser.next()
                }
            }
            assertEquals(if (resource == R.xml.backup_rules) setOf("legacy") else setOf("cloud-backup", "device-transfer"), exclusions.keys)
            exclusions.values.forEach { assertEquals(domains, it) }
        }
    }
    @Test fun `incorrect old password never replaces backup configuration`() = runBlocking {
        setup(); val original = BackupManager.identity(app)
        assertTrue(runCatching { BackupManager.configureProtection(app, "wrong password".toCharArray(), "new password123".toCharArray()) }.isFailure)
        assertEquals(original, BackupManager.identity(app)); original!!.unlock(password).close()
    }
}
