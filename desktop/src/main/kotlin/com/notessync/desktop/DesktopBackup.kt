package com.notessync.desktop

import com.notessync.app.data.backup.crypto.BackupEncryptedIO
import com.notessync.app.data.backup.crypto.BackupEnvelopeCodec
import com.notessync.app.data.backup.crypto.BackupIdentity
import com.notessync.app.data.backup.crypto.EncryptedBackupStreams
import com.notessync.app.data.json.JsonDepth
import com.notessync.app.sync.core.SyncLimits
import com.notessync.app.sync.protocol.AttachmentDto
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.FrameTransport
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.HexFormat
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

internal class DesktopBackup(private val store: DesktopStore) {
    fun save(destination: Path, password: CharArray, useForAutomatic: Boolean = false) {
        val identity = BackupIdentity.create(password)
        writeArchive(destination, identity, automatic = false)
        if (useForAutomatic) {
            val content = json.encodeToString(BackupIdentity.serializer(), identity)
            val profile = store.directory.resolve(PROFILE)
            val temp = Files.createTempFile(store.directory, ".backup-profile-", ".tmp")
            try {
                Files.writeString(temp, content)
                FileChannel.open(temp, WRITE).use { it.force(true) }
                Files.move(temp, profile, ATOMIC_MOVE, REPLACE_EXISTING)
                store.edit { current ->
                    current.copy(preferences = current.settings.copy(autoBackupConfiguredAt = nextTime(current.settings.autoBackupConfiguredAt),
                        lastAutoBackupAt = System.currentTimeMillis()))
                }
            } finally {
                runCatching { Files.deleteIfExists(temp) }
            }
        }
    }

    fun createAutomatic() {
        val root = store.directory.toRealPath()
        val directory = root.resolve(AUTOMATIC_DIR)
        Files.createDirectories(directory)
        require(Files.isDirectory(directory, NOFOLLOW_LINKS) && directory.toRealPath().parent == root)
        val profile = root.resolve(PROFILE)
        val encoded = Files.newInputStream(profile, NOFOLLOW_LINKS).use { it.readNBytes(16_385) }
        require(encoded.size in 1..16_384)
        val identity = json.decodeFromString(BackupIdentity.serializer(), JsonDepth.bounded(encoded.toString(Charsets.UTF_8)))
        identity.validate()
        val created = System.currentTimeMillis()
        val file = directory.resolve("notels-auto-$created-${uuid()}$SUFFIX")
        writeArchive(file, identity, automatic = true)
        store.edit { it.copy(preferences = it.settings.copy(lastAutoBackupAt = created)) }
        Files.list(directory).use { paths ->
            paths.filter { AUTO_NAME.matches(it.fileName.toString()) && Files.isRegularFile(it, NOFOLLOW_LINKS) }
                .sorted(Comparator.reverseOrder()).skip(5).forEach { runCatching { Files.deleteIfExists(it) } }
        }
    }

    private fun writeArchive(destination: Path, identity: BackupIdentity, automatic: Boolean) {
        val target = destination.toAbsolutePath().normalize()
        val directory = requireNotNull(target.parent).toRealPath()
        if (automatic) require(directory == store.directory.toRealPath().resolve(AUTOMATIC_DIR))
        else require(!directory.startsWith(store.directory.toRealPath()))
        require(target.fileName.toString().endsWith(SUFFIX, ignoreCase = true))
        val temp = Files.createTempFile(directory, ".notels-backup-", ".tmp")
        try {
            synchronized(store) {
                val library = store.current
                val manifest = json.encodeToString(Library.serializer(), library).toByteArray(Charsets.UTF_8)
                require(manifest.size <= MAX_MANIFEST)
                val files = backupFiles(library)
                Files.newOutputStream(temp).buffered().use { output ->
                    BackupEncryptedIO.write(output, identity) { encrypted ->
                        ZipOutputStream(encrypted).use { zip ->
                            zip.putNextEntry(ZipEntry(MANIFEST))
                            zip.write(manifest)
                            zip.closeEntry()
                            for ((sha, meta) in files) {
                                val path = store.files.resolve(sha)
                                require(Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.size(path) == meta.sizeBytes)
                                zip.putNextEntry(ZipEntry("attachments/$sha"))
                                Files.newInputStream(path, NOFOLLOW_LINKS).use { copyVerified(it, zip, meta) }
                                zip.closeEntry()
                            }
                        }
                    }
                }
            }
            FileChannel.open(temp, WRITE).use { it.force(true) }
            Files.move(temp, directory.resolve(target.fileName), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }

    fun restore(source: Path, password: CharArray) {
        require(Files.isRegularFile(source, NOFOLLOW_LINKS))
        require(Files.size(source) <= EncryptedBackupStreams.MAX_PLAIN + 2L * 1024 * 1024)
        val staged = mutableListOf<StagedAttachment>()
        try {
            val restored = Files.newInputStream(source, NOFOLLOW_LINKS).buffered().use { input ->
                val envelope = BackupEnvelopeCodec.read(input)
                envelope.header.identity.unlock(password).use { access ->
                    EncryptedBackupStreams.Reader(input, envelope, access) {}.use { stream ->
                        val zip = ZipInputStream(object : java.io.FilterInputStream(stream) {
                            override fun close() = Unit
                        })
                        val snapshot = zip.use { unpack(it, staged) }
                        stream.verifyEnd()
                        snapshot
                    }
                }
            }
            store.editWithAttachments(staged) { current ->
                val local = current.settings
                val preferences = if (restored.preferences == null && local.autoBackupConfiguredAt <= 0) null
                    else restored.settings.copy(autoBackupConfiguredAt = local.autoBackupConfiguredAt, lastAutoBackupAt = local.lastAutoBackupAt)
                restored.copy(deviceId = current.deviceId, preferences = preferences)
            }
        } finally {
            staged.forEach { runCatching { Files.deleteIfExists(it.file) } }
        }
    }

    private fun unpack(zip: ZipInputStream, staged: MutableList<StagedAttachment>): Library {
        require(zip.nextEntry?.let { it.name == MANIFEST && !it.isDirectory } == true)
        val manifest = ByteArrayOutputStream()
        zip.copyBoundedTo(manifest, MAX_MANIFEST.toLong())
        val library = json.decodeFromString(Library.serializer(), JsonDepth.bounded(manifest.toString(Charsets.UTF_8)))
        zip.closeEntry()
        val pending = backupFiles(library).toMutableMap()
        while (true) {
            val entry = zip.nextEntry ?: break
            require(!entry.isDirectory && entry.name.startsWith("attachments/"))
            val meta = requireNotNull(pending.remove(entry.name.removePrefix("attachments/")))
            val file = Files.createTempFile(store.files, "incoming-", ".tmp")
            staged += StagedAttachment(file, meta)
            Files.newOutputStream(file).use { copyVerified(zip, it, meta) }
            FileChannel.open(file, WRITE).use { it.force(true) }
            zip.closeEntry()
        }
        require(pending.isEmpty()) { "Backup has missing attachments" }
        return library
    }

    private fun backupFiles(library: Library): Map<String, AttachmentDto> {
        require(library.version == 1 && FrameTransport.SAFE_ID.matches(library.deviceId))
        require(library.notes.all { (id, note) -> id == note.syncId && FrameTransport.SAFE_ID.matches(id) })
        require(library.notebooks.all { (id, book) -> id == book.syncId && FrameTransport.SAFE_ID.matches(id) })
        require(library.notes.keys.containsAll(library.dirtyNotes))
        SyncLimits.changes(ChangeSet(library.notebooks.values.toList(), library.notes.values.toList(), library.workspace))
        val result = mutableMapOf<String, AttachmentDto>()
        for (note in library.notes.values) for (meta in note.attachments) {
            val prior = result.putIfAbsent(meta.sha256, meta)
            require(prior == null || prior.sizeBytes == meta.sizeBytes)
        }
        require(result.values.sumOf { it.sizeBytes } <= MAX_ATTACHMENTS_BYTES)
        return result
    }

    private fun copyVerified(input: InputStream, output: java.io.OutputStream, meta: AttachmentDto) {
        val digest = MessageDigest.getInstance("SHA-256")
        val count = DigestInputStream(input, digest).copyBoundedTo(output, meta.sizeBytes)
        require(count == meta.sizeBytes && HexFormat.of().formatHex(digest.digest()) == meta.sha256) {
            "Attachment data was changed"
        }
    }

    companion object {
        const val SUFFIX = ".notels-win"
        const val AUTOMATIC_DIR = "automatic-copies"
        private const val PROFILE = "backup-protection.json"
        private val AUTO_NAME = Regex("notels-auto-[0-9]+-[0-9a-f-]{36}\\.notels-win")
        private const val MANIFEST = "windows-library-v1.json"
        private const val MAX_MANIFEST = 192 * 1024 * 1024
        private const val MAX_ATTACHMENTS_BYTES = 2L * 1024 * 1024 * 1024
        private val json = Json { encodeDefaults = true }
    }
}
