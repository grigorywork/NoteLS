package com.notessync.desktop

import androidx.compose.ui.graphics.Color
import com.notessync.app.data.backup.crypto.BackupIdentity
import com.notessync.app.sync.core.SyncAcknowledgements
import com.notessync.app.sync.core.SyncLimits
import com.notessync.app.sync.core.SyncVersion
import com.notessync.appearance.AppColorPreset
import com.notessync.appearance.NoteBackgroundPreset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Test
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.sql.DriverManager
import java.sql.SQLException
import java.time.Instant
import java.util.Random
import java.util.concurrent.TimeUnit
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Diagnostic JUnit source for a disposable Windows or Fedora data directory. */
class DesktopBackupStateAudit {
    private enum class Family { AUTO_PROFILE, THEME_RESTORE, NAMED_FILES, ACKNOWLEDGEMENTS }

    private class Window(private val clock: () -> Long) {
        var start = clock()
            private set
        var end = start
            private set

        fun verify(operation: () -> Unit) {
            start = clock()
            try {
                operation()
            } finally {
                end = clock()
            }
        }
    }

    @Test fun desktopBackupStateSegment() {
        val platform = requirePlatform()
        val seconds = requireNotNull(System.getProperty("notels.audit.active.seconds")).toLong()
        require(seconds in 1..7_200)
        val target = seconds * 1_000
        val seed = requireNotNull(System.getProperty("notels.audit.seed")).toLong()
        val ledger = Path.of(requireNotNull(System.getProperty("notels.audit.ledger"))).toAbsolutePath()
        val stop = System.getProperty("notels.audit.stop.file")?.let(Path::of)
        Files.createDirectories(ledger.parent)
        val random = Random(seed)
        val covered = mutableSetOf<Family>()
        val monotonicOrigin = System.nanoTime()
        fun now() = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - monotonicOrigin)

        Files.newBufferedWriter(ledger, CREATE_NEW, WRITE).use { log ->
            val root = Files.createTempDirectory("notels-desktop-state-audit-")
            var active = 0L
            var completed = 0
            try {
                val allowed = sizedFile(root.resolve("below-limit.bin"), SyncLimits.ATTACHMENT_BYTES)
                val oversized = sizedFile(root.resolve("over-limit.bin"), SyncLimits.ATTACHMENT_BYTES + 1)
                val boot = now()
                var heartbeat = boot
                log.appendLine("# started utc=${Instant.now()} seed=$seed target_ms=$target")
                log.appendLine("outcome\tsequence\tfamily\tcase_seed\tfile_bytes\tstart_host_ms\tend_host_ms\tactive_ms")
                log.flush()
                while (active < target || covered.size < Family.entries.size) {
                    check(completed < MAX_SCENARIOS && now() - boot <= 3 * target + 60_000) { "Audit budget exhausted" }
                    check(stop == null || !Files.exists(stop)) { "Desktop audit stopped" }
                    val family = Family.entries[completed % Family.entries.size]
                    val caseSeed = random.nextLong()
                    val fileBytes = if (family == Family.NAMED_FILES) 257 + random.nextInt(65_536) else 0
                    val window = Window(::now)
                    val checked = runCatching {
                        val case = Files.createTempDirectory(root, "case-")
                        try {
                            when (family) {
                                Family.AUTO_PROFILE -> autoProfile(case, caseSeed, window)
                                Family.THEME_RESTORE -> themeRestore(case, caseSeed, window)
                                Family.NAMED_FILES -> namedFiles(case, caseSeed, fileBytes, allowed, oversized, window)
                                Family.ACKNOWLEDGEMENTS -> acknowledgements(case, caseSeed, window)
                            }
                        } finally {
                            check(case.toFile().deleteRecursively()) { "Cannot clear disposable case" }
                        }
                    }
                    val duration = window.end - window.start
                    val credit = if (checked.isSuccess && duration in 1..MAX_WINDOW_MS) duration else 0L
                    val outcome = when {
                        checked.isFailure -> "failed"
                        credit == 0L -> "excluded"
                        else -> "passed"
                    }
                    log.appendLine("$outcome\t${completed + 1}\t$family\t$caseSeed\t$fileBytes\t${window.start}\t${window.end}\t$credit")
                    if (checked.isFailure) log.flush()
                    checked.getOrThrow()
                    completed++
                    active += credit
                    if (credit > 0) covered += family
                    if (now() - heartbeat >= 60_000) {
                        log.flush()
                        println("DESKTOP_STATE_AUDIT status=running platform=$platform active_ms=$active cases=$completed")
                        heartbeat = now()
                    }
                }
            } finally {
                check(root.toFile().deleteRecursively()) { "Cannot clear disposable audit directory" }
            }
            val summary = "active_ms=$active cases=$completed coverage=${covered.size}/${Family.entries.size}"
            log.appendLine("# completed utc=${Instant.now()} $summary")
            log.flush()
            println("DESKTOP_STATE_AUDIT status=completed platform=$platform $summary")
        }
    }

    private fun autoProfile(case: Path, seed: Long, window: Window) {
        val library = Files.createDirectory(case.resolve("library"))
        val previousPassword = "Synthetic old copy $seed".toCharArray()
        val nextPassword = "Synthetic new copy $seed".toCharArray()
        try {
            val profile = Json.encodeToString(BackupIdentity.serializer(), BackupIdentity.create(previousPassword, rounds = 100_000))
            Files.writeString(library.resolve("backup-protection.json"), profile)
            DesktopStore(library).use { store ->
                val title = "Backup fixture $seed"
                val id = WorkspaceCommands(store).saveNote(null, null, null, false, title, "Public synthetic text", null)
                store.edit { it.copy(preferences = it.settings.copy(autoBackupConfiguredAt = 1L)) }
                DriverManager.getConnection(database(library)).use { connection ->
                    connection.createStatement().use { query ->
                        // Allow first migration. Reject only the later replacement as an ordinary write fault.
                        query.executeUpdate("""CREATE TRIGGER audit_backup_write_failure BEFORE INSERT ON desktop_backup_protection
                            WHEN EXISTS (SELECT 1 FROM desktop_backup_protection WHERE id=1)
                            BEGIN SELECT RAISE(ABORT, 'synthetic configuration write failure'); END""")
                    }
                }
                window.verify {
                    val backup = DesktopBackup(store)
                    backup.createAutomatic()
                    val previous = store.current.settings
                    assertProfile(library, profile)
                    val manual = case.resolve("manual${DesktopBackup.SUFFIX}")
                    var published = false
                    assertFailsWith<SQLException> {
                        backup.save(manual, nextPassword, useForAutomatic = true) { published = true }
                    }
                    assertTrue(published)
                    assertEquals(previous, store.current.settings)
                    DesktopStore(case.resolve("manual-restore")).use { manualRestore ->
                        DesktopBackup(manualRestore).restore(manual, nextPassword)
                        assertEquals(title, manualRestore.current.notes.getValue(id).title)
                        assertFalse(manualRestore.current.settings.autoSync)
                    }
                    store.close()
                    DesktopStore(library).use { reopened ->
                        assertEquals(previous, reopened.current.settings)
                        assertProfile(library, profile)
                        val copies = library.resolve(DesktopBackup.AUTOMATIC_DIR)
                        val existing = Files.list(copies).use { it.toList().toSet() }
                        val resumed = DesktopBackup(reopened)
                        resumed.createAutomatic()
                        val copy = Files.list(copies).use { it.toList().toSet() }.minus(existing).single()
                        resumed.restore(copy, previousPassword)
                        assertEquals(title, reopened.current.notes.getValue(id).title)
                    }
                }
            }
        } finally {
            previousPassword.fill('\u0000')
            nextPassword.fill('\u0000')
        }
    }

    private fun assertProfile(library: Path, expected: String) {
        DriverManager.getConnection(database(library)).use { connection ->
            connection.createStatement().use { query ->
                query.executeQuery("SELECT profile FROM desktop_backup_protection WHERE id=1").use { row ->
                    check(row.next() && row.getString(1) == expected) { "Committed backup profile changed" }
                }
            }
        }
    }

    private fun themeRestore(case: Path, seed: Long, window: Window) {
        val library = case.resolve("library")
        val archive = case.resolve("theme${DesktopBackup.SUFFIX}")
        val password = "Synthetic theme copy $seed".toCharArray()
        val random = Random(seed)
        val presets = AppColorPreset.entries.filter { it != AppColorPreset.DEFAULT }
        val oldPalette = presets[random.nextInt(presets.size)]
        val otherPalettes = presets.filter { it != oldPalette }
        val devicePalette = otherPalettes[random.nextInt(otherPalettes.size)]
        val notePreset = NoteBackgroundPreset.entries[random.nextInt(NoteBackgroundPreset.entries.size)]
        try {
            DesktopStore(library).use { store ->
                val commands = WorkspaceCommands(store)
                val id = commands.saveNote(null, null, null, false, "Local theme fixture", "Before restore", null,
                    fields = EditorFields(color = notePreset.key))
                store.edit { it.copy(preferences = it.settings.copy(colorPreset = oldPalette.name, animations = false)) }
                window.verify {
                    val backup = DesktopBackup(store)
                    backup.save(archive, password)
                    store.edit { it.copy(preferences = it.settings.copy(colorPreset = devicePalette.name, animations = true)) }
                    val changed = store.current.notes.getValue(id)
                    commands.saveNote(changed, null, null, false, changed.title, "Edited", null, fields = EditorFields(color = ""))
                    backup.restore(archive, password)
                    store.close()
                    DesktopStore(library).use { reopened ->
                        val note = reopened.current.notes.getValue(id)
                        assertEquals(devicePalette, reopened.current.settings.appColorPreset)
                        assertEquals(false, reopened.current.settings.animations)
                        assertFalse(reopened.current.settings.autoSync)
                        assertFailsWith<CancellationException> {
                            runBlocking {
                                reopened.syncGate.transfer(automatic = true) { error("Automatic exchange must be blocked") }
                            }
                        }
                        assertEquals(note, runBlocking {
                            reopened.syncGate.transfer(automatic = false) { reopened.current.notes.getValue(id) }
                        })
                        assertEquals("Before restore", note.content)
                        assertEquals(notePreset.key, note.noteColor)
                        NoteBackgroundPreset.entries.forEach { preset ->
                            assertEquals(Color(preset.light), desktopNoteBackground(preset.key, Color.White, dark = false))
                            assertEquals(Color(preset.dark), desktopNoteBackground(preset.key, Color.White, dark = true))
                        }
                    }
                }
            }
        } finally {
            password.fill('\u0000')
        }
    }

    private fun acknowledgements(case: Path, seed: Long, window: Window) {
        val library = case.resolve("library")
        DesktopStore(library).use { store ->
            val commands = WorkspaceCommands(store)
            val count = 8 + Random(seed).nextInt(17)
            val ids = List(count) { index ->
                commands.saveNote(null, null, null, false, "Note $index", "Synthetic $seed-$index ".repeat(256), null)
            }
            val stale = ids.last()
            val before = store.current.notes
            val revisions = ids.map { id ->
                val timestamp = before.getValue(id).updatedAt
                SyncVersion(id, if (id == stale) timestamp - 1 else timestamp)
            }
            window.verify {
                runBlocking { DesktopSyncSource(store).markAcknowledged(SyncAcknowledgements(notes = revisions)) }
                val dirty = setOf(stale)
                assertSame(before, store.current.notes)
                assertEquals(dirty, store.current.dirtyNotes)
                store.close()
                DesktopStore(library).use { reopened ->
                    assertEquals(before, reopened.current.notes)
                    assertEquals(dirty, reopened.current.dirtyNotes)
                }
            }
        }
    }

    private fun namedFiles(case: Path, seed: Long, size: Int, allowed: Path, oversized: Path, window: Window) {
        val content = ByteArray(size)
        Random(seed).nextBytes(content)
        val document = Files.write(case.resolve("Смета.unknown"), content)
        val empty = Files.createFile(case.resolve("empty"))
        val library = case.resolve("library")
        DesktopStore(library).use { store ->
            val commands = WorkspaceCommands(store)
            window.verify {
                allowed.checkAttachmentSource()
                assertFailsWith<AttachmentTooLargeException> {
                    commands.saveNote(null, null, null, false, "Rejected attachment", "", null,
                        fields = EditorFields(attachments = AttachmentEdits(added = listOf(document, oversized))))
                }
                assertTrue(store.current.notes.isEmpty())
                assertEquals(0L, Files.list(store.files).use { it.count() })
                val id = commands.saveNote(null, null, null, false, "Local documents", "", null,
                    fields = EditorFields(attachments = AttachmentEdits(added = listOf(document, empty))))
                store.close()
                DesktopStore(library).use { reopened ->
                    val note = reopened.current.notes.getValue(id)
                    val attachments = note.attachments.associateBy { it.displayName }
                    assertEquals(setOf("Смета.unknown", "empty"), attachments.keys)
                    val named = attachments.getValue("Смета.unknown")
                    val blank = attachments.getValue("empty")
                    assertEquals("application/octet-stream", named.mimeType)
                    assertEquals("application/octet-stream", blank.mimeType)
                    assertEquals(size.toLong(), named.sizeBytes)
                    assertEquals(0L, blank.sizeBytes)
                    assertContentEquals(content, Files.readAllBytes(reopened.files.resolve(named.sha256)))
                    val exported = case.resolve("Exported.unknown")
                    DesktopSyncSource(reopened).exportAttachment(note, named, exported)
                    assertContentEquals(content, Files.readAllBytes(exported))
                }
            }
        }
    }

    private fun database(library: Path) = "jdbc:sqlite:${library.resolve("library.sqlite3")}"

    private fun sizedFile(path: Path, bytes: Long): Path {
        RandomAccessFile(path.toFile(), "rw").use { it.setLength(bytes) }
        return path
    }

    private fun requirePlatform(): String {
        val platform = requireNotNull(System.getProperty("notels.audit.platform"))
        val os = System.getProperty("os.name")
        when (platform) {
            "windows" -> check(os.startsWith("Windows", ignoreCase = true))
            "fedora" -> {
                check(os == "Linux")
                check(Files.readAllLines(Path.of("/etc/os-release")).any { it == "ID=fedora" || it == "ID=\"fedora\"" })
            }
            else -> error("Expected notels.audit.platform=windows or fedora")
        }
        return platform
    }

    private companion object {
        const val MAX_WINDOW_MS = 3_000L
        const val MAX_SCENARIOS = 250_000
    }
}
