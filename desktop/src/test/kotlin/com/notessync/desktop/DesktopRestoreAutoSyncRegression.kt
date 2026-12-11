package com.notessync.desktop

import com.notessync.app.data.backup.crypto.BackupEncryptedIO
import com.notessync.app.data.backup.crypto.BackupIdentity
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.appearance.AppColorPreset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.sql.SQLException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DesktopRestoreAutoSyncRegression {
    @get:Rule val folder = TemporaryFolder()

    @Test fun currentArchiveDisablesAutoSyncAndCommitFailureKeepsTheCurrentLibrary() = restoreFixture(legacy = false)

    @Test fun legacyArchiveKeepsAutoSyncOffAndCommitFailureKeepsTheCurrentLibrary() = restoreFixture(legacy = true)

    private fun restoreFixture(legacy: Boolean) {
        val exports = folder.newFolder().toPath()
        val archive = exports.resolve("fixture${DesktopBackup.SUFFIX}")
        val password = "Public synthetic restore password".toCharArray()
        try {
            val archivedBytes = byteArrayOf(1, 2, 3)
            val archivedDocument = Files.write(exports.resolve("archived.txt"), archivedBytes)
            val (archivedDevice, archivedNote) = DesktopStore(folder.newFolder().toPath()).use { source ->
                source.edit { it.copy(preferences = it.settings.copy(autoSync = true)) }
                val note = addNote(source, "Archived note", archivedDocument)
                if (legacy) writeLegacyArchive(source, note, archive, password)
                else DesktopBackup(source).save(archive, password)
                source.current.deviceId to note
            }
            // Default local appearance also exercises the old no-preferences branch on legacy restores.
            val palette = if (legacy) AppColorPreset.DEFAULT else AppColorPreset.MINT_MIST
            restoreCase(archive, password, archivedDevice, archivedNote, archivedBytes, palette)
        } finally {
            password.fill('\u0000')
        }
    }

    private fun restoreCase(archive: Path, password: CharArray, archivedDevice: String, archivedNote: NoteDto,
        archivedBytes: ByteArray, devicePalette: AppColorPreset) {
        val destination = folder.newFolder().toPath()
        val localBytes = byteArrayOf(4, 5, 6)
        val document = Files.write(folder.newFolder().toPath().resolve("local.txt"), localBytes)
        val original = DesktopStore(destination).use { store ->
            store.edit { it.copy(preferences = it.settings.copy(autoSync = true, colorPreset = devicePalette.name)) }
            val note = addNote(store, "Original note", document)
            val expected = store.current
            assertNotEquals(archivedDevice, expected.deviceId)
            assertCommitBusy(destination) { DesktopBackup(store).restore(archive, password) }
            assertEquals(expected, store.current)
            assertEquals(expected.deviceId,
                runBlocking { store.syncGate.transfer(automatic = true) { store.current.deviceId } })
            assertFiles(store, note, localBytes)
            expected
        }

        DesktopStore(destination).use { store ->
            assertEquals(original, store.current)
            val local = original.notes.values.single()
            assertFiles(store, local, localBytes)
            // Exercise a previously enabled destination and a previously disabled destination.
            if (devicePalette == AppColorPreset.DEFAULT) store.edit { it.copy(preferences = it.settings.copy(autoSync = false)) }
            DesktopBackup(store).restore(archive, password)
            assertRestored(store, original.deviceId, archivedNote, archivedBytes, devicePalette)
        }
        DesktopStore(destination).use { store ->
            assertRestored(store, original.deviceId, archivedNote, archivedBytes, devicePalette)
        }
    }

    private fun assertCommitBusy(library: Path, restore: () -> Unit) {
        DriverManager.getConnection("jdbc:sqlite:${library.resolve("library.sqlite3")}").use { reader ->
            reader.autoCommit = false
            try {
                reader.createStatement().use { query ->
                    query.executeQuery("SELECT payload FROM library_rows WHERE kind=1").use { row ->
                        assertTrue(row.next())
                        // A reader can coexist with the writer's reserved lock in DELETE journal mode.
                        // The writer cannot acquire the exclusive lock needed to commit.
                        val failure = assertFailsWith<SQLException> { restore() }
                        assertEquals(5, failure.errorCode and 0xff, "Expected SQLITE_BUSY from the held reader")
                        assertTrue(failure.stackTrace.any { it.className.startsWith("org.sqlite.") && it.methodName == "commit" },
                            "The fixture must reach the JDBC commit boundary")
                    }
                }
            } finally {
                reader.rollback()
            }
        }
    }

    private fun assertRestored(store: DesktopStore, deviceId: String, note: NoteDto,
        bytes: ByteArray, devicePalette: AppColorPreset) {
        assertEquals(deviceId, store.current.deviceId)
        assertFalse(store.current.settings.autoSync)
        assertFailsWith<CancellationException> {
            runBlocking { store.syncGate.transfer(automatic = true) { error("Automatic exchange is blocked") } }
        }
        assertEquals(deviceId, runBlocking { store.syncGate.transfer(automatic = false) { store.current.deviceId } })
        assertEquals(devicePalette, store.current.settings.appColorPreset)
        assertEquals(note, store.current.notes.values.single())
        assertFiles(store, note, bytes)
    }

    private fun assertFiles(store: DesktopStore, note: NoteDto, bytes: ByteArray) {
        val name = note.attachments.single().sha256
        assertContentEquals(bytes, Files.readAllBytes(store.files.resolve(name)))
        assertEquals(listOf(name), Files.list(store.files).use { paths -> paths.map { it.fileName.toString() }.toList() })
    }

    private fun addNote(store: DesktopStore, title: String, file: Path): NoteDto {
        val id = WorkspaceCommands(store).saveNote(null, null, null, false, title, "Synthetic body", null,
            fields = EditorFields(attachments = AttachmentEdits(added = listOf(file))))
        return store.current.notes.getValue(id)
    }

    private fun writeLegacyArchive(store: DesktopStore, note: NoteDto, archive: Path, password: CharArray) {
        val manifest = Json.encodeToJsonElement(Library.serializer(), store.current.copy(preferences = null)).jsonObject
        assertFalse("preferences" in manifest)
        val meta = note.attachments.single()
        val identity = BackupIdentity.create(password)
        Files.newOutputStream(archive).buffered().use { output ->
            BackupEncryptedIO.write(output, identity) { encrypted ->
                ZipOutputStream(encrypted).use { zip ->
                    zip.putNextEntry(ZipEntry("windows-library-v1.json"))
                    zip.write(manifest.toString().toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                    zip.putNextEntry(ZipEntry("attachments/${meta.sha256}"))
                    Files.copy(store.files.resolve(meta.sha256), zip)
                    zip.closeEntry()
                }
            }
        }
    }
}
