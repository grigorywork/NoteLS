package com.notessync.desktop

import androidx.compose.ui.graphics.Color
import com.notessync.app.data.backup.crypto.BackupIdentity
import com.notessync.app.notes.board.BoardColumnRole
import com.notessync.app.notes.board.BoardPayload
import com.notessync.app.notes.board.BoardRevision
import com.notessync.app.notes.board.BoardTemplateColumn
import com.notessync.app.notes.board.QueueTarget
import com.notessync.app.notes.board.documentBoardTemplate
import com.notessync.app.notes.board.documentStageNames
import com.notessync.app.notes.board.planTemplate
import com.notessync.app.notes.photos.PhotoDisplaySize
import com.notessync.app.notes.tables.NoteTables
import com.notessync.app.notes.tables.TableCellRef
import com.notessync.app.security.PasswordProtector
import com.notessync.app.sync.core.Hashing
import com.notessync.app.sync.core.SyncAcknowledgements
import com.notessync.app.sync.core.SyncVersion
import com.notessync.app.sync.crypto.PairingSecret
import com.notessync.app.sync.protocol.AttachmentDto
import com.notessync.app.sync.protocol.CalendarTimeDto
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.NotebookDto
import com.notessync.app.sync.protocol.NotebookObjectAssignmentDto
import com.notessync.app.sync.protocol.NotebookObjectDto
import com.notessync.app.sync.protocol.NotebookWorkspaceDto
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.sync.protocol.TaskDeadlineDto
import com.notessync.app.sync.protocol.WorkspaceChanges
import com.notessync.app.sync.protocol.WorkspaceModeDto
import com.notessync.app.ui.calendar.CalendarOccurrence
import com.notessync.app.ui.calendar.MAX_WEEKLY_COPIES
import com.notessync.app.ui.calendar.weeklyCalendarCopies
import com.notessync.appearance.AppColorPreset
import com.notessync.appearance.NoteBackgroundPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.sql.DriverManager
import java.sql.SQLException
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowsPortTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun taskEditorUsesCalendarOrTodayForNewTasksAndPreservesSavedDates() {
        val today = LocalDate.of(2026, 12, 2)
        val selected = today.plusDays(2)
        val zone = ZoneOffset.ofHours(3)
        val note = NoteDto(uuid(), "Задача", "", false, false, 1, 2, isTask = true)
        assertEquals(today, taskEditorDate(null, null, today, zone))
        assertEquals(selected, taskEditorDate(null, selected, today, zone))
        assertNull(taskEditorDate(null, LocalDate.of(2101, 1, 1), today, zone))
        assertNull(taskEditorDate(note, selected, today, zone))
        val earlier = today.minusDays(1)
        val stored = earlier.atStartOfDay().toInstant(zone).toEpochMilli()
        assertEquals(earlier, taskEditorDate(note.copy(taskDeadline = TaskDeadlineDto(stored)), selected, today, zone))
    }

    @Test fun deadlineKeepsTheSelectedLocalTimeAcrossClockChanges() {
        val berlin = ZoneId.of("Europe/Berlin")
        val time = LocalTime.of(2, 30)
        assertNull(taskDeadlineAt(LocalDate.of(2027, 3, 28), time, berlin))
        val overlap = LocalDate.of(2027, 10, 31)
        assertEquals(overlap.atTime(time).toInstant(ZoneOffset.ofHours(2)).toEpochMilli(),
            taskDeadlineAt(overlap, time, berlin))
        val apia = ZoneId.of("Pacific/Apia")
        assertNull(taskDeadlineAt(LocalDate.of(2011, 12, 30), LocalTime.of(23, 59), apia))
        assertNull(taskDeadlineAt(LocalDate.MAX, time, berlin))
    }

    @Test fun calendarMovesAndCopiesSurviveReopeningTheLibrary() {
        val path = folder.newFolder().toPath()
        val saturday = LocalDate.of(2026, 12, 5)
        val earlier = saturday.minusDays(8).toEpochDay()
        val later = saturday.toEpochDay()
        val copies = assertNotNull(weeklyCalendarCopies(saturday, saturday.plusDays(20), LocalTime.of(10, 15)))
        val id: String
        DesktopStore(path).use { store ->
            val commands = WorkspaceCommands(store)
            id = commands.saveNote(null, null, null, false, "Запись", "Текст", null)
            val undated = store.current.notes.getValue(id)
            assertNull(undated.dayKey)
            commands.saveNote(undated, null, null, false, undated.title, undated.content, null, dayKey = later)
            val forward = store.current.notes.getValue(id)
            assertEquals(later, forward.dayKey)
            commands.saveNote(forward, null, null, false, forward.title, forward.content, null, dayKey = earlier)
            val moved = store.current.notes.getValue(id)
            assertEquals(earlier, moved.dayKey)
            commands.saveNote(moved, null, null, false, moved.title, moved.content, null, calendarCopies = copies)
            assertEquals(moved, store.current.notes.getValue(id))
        }
        DesktopStore(path).use { store ->
            val original = store.current.notes.getValue(id)
            val actual = store.current.notes.values.filter { it.syncId != id }.sortedBy { it.dayKey }
            assertEquals(earlier, original.dayKey)
            assertEquals(List(3) { saturday.plusWeeks(it.toLong()).toEpochDay() }, actual.map { it.dayKey })
            assertEquals(List(3) { CalendarTimeDto(615) }, actual.map { it.calendarTime })
            assertTrue(actual.all { it.title == original.title && it.content == original.content })

            val timed = actual.first()
            val olderPeerEdit = timed.copy(content = "Правка", calendarTime = null, updatedAt = timed.updatedAt + 1)
            val (merged, _) = mergeChanges(store.current, ChangeSet(notes = listOf(olderPeerEdit)))
            assertEquals("Правка", merged.notes.getValue(timed.syncId).content)
            assertEquals(timed.calendarTime, merged.notes.getValue(timed.syncId).calendarTime)
        }
        assertEquals(listOf(CalendarOccurrence(later, 0)), weeklyCalendarCopies(saturday, saturday, LocalTime.MIDNIGHT))
        assertNull(weeklyCalendarCopies(saturday, saturday.minusDays(1), LocalTime.NOON))
        assertNull(weeklyCalendarCopies(saturday, saturday.plusWeeks(MAX_WEEKLY_COPIES.toLong()), LocalTime.NOON))
    }

    @Test fun objectIndexPreservesFirstAssignmentInOlderLibraries() {
        val device = uuid()
        val revision = BoardRevision(1, device)
        val book = uuid()
        val live = uuid()
        val deleted = uuid()
        val expected = listOf(live, null, null, null, null)
        val notes = List(expected.size) {
            NoteDto(uuid(), "Task $it", "", false, false, 1, 1, notebookSyncId = book, isTask = true)
        }
        val project = NotebookWorkspaceDto(book, objects = listOf(
            NotebookObjectDto(live, "Open", false, revision),
            NotebookObjectDto(deleted, "Deleted", true, revision)
        ), assignments = listOf(null to live, deleted to live, uuid() to live).flatMapIndexed { index, (first, next) ->
            val id = notes[index + 1].syncId
            listOf(NotebookObjectAssignmentDto(id, first, revision), NotebookObjectAssignmentDto(id, next, revision))
        } + NotebookObjectAssignmentDto(notes.first().syncId, live, revision))
        val library = Library(device, workspace = WorkspaceChanges(notebooks = listOf(project)))
        val index = project.assignedObjectsByNote()
        assertEquals(expected, notes.map { index[it.syncId] })
        assertEquals(notes.map(library::objectFor), notes.map { index[it.syncId] })
    }

    @Test fun rememberedPeerUsesPlatformAccountEncryptionAndCanBeRevoked() = runBlocking {
        val fedoraKeyring = com.sun.jna.Platform.isLinux() && System.getenv("NOTELS_FEDORA_KEYRING_TEST") == "1"
        if (!com.sun.jna.Platform.isWindows() && !fedoraKeyring) return@runBlocking
        val directory = folder.newFolder().toPath()
        val file = desktopSecretFile(directory, "trusted-peers")
        val original = DesktopTrustedPeers(directory)
        val id = uuid()
        val key = com.notessync.app.sync.crypto.PairingSecret.generate()
        original.load()
        assertTrue(original.state.value.available)
        original.pair(id, "Phone", key, "192.168.10.2", 10)
        val before = assertNotNull(original.get(id))
        assertFalse(Files.readAllBytes(file).toString(Charsets.ISO_8859_1).contains(key))
        val reopened = DesktopTrustedPeers(directory)
        reopened.load()
        assertTrue(reopened.current(id, before.revision))
        assertEquals(before, reopened.get(id))
        if (fedoraKeyring) {
            val packed = Files.readAllBytes(file)
            val cipher = desktopSecretCipher(directory, "trusted-peers")
            packed[packed.lastIndex] = (packed.last().toInt() xor 1).toByte()
            assertFails { cipher.decrypt(packed) }
            assertFails { desktopSecretCipher(directory, "other-purpose").decrypt(Files.readAllBytes(file)) }
        }
        reopened.forget(id)
        assertFalse(reopened.current(id, before.revision))
        assertFalse(Files.exists(file))
        assertTrue(reopened.state.value.peers.isEmpty())
    }

    @Test fun attachmentEditsPublishBytesAndKeepSharedImagesUntilTheLastOwnerIsRemoved() = store { desktop, commands ->
        val directory = folder.newFolder().toPath()
        val png = directory.resolve("fixture.png")
        val invalid = directory.resolve("missing-document.txt")
        assertTrue(ImageIO.write(BufferedImage(3, 2, BufferedImage.TYPE_INT_ARGB), "png", png.toFile()))
        assertFails {
            commands.saveNote(null, null, null, false, "Rejected", "", null,
                fields = EditorFields(attachments = AttachmentEdits(added = listOf(png, invalid))))
        }
        assertTrue(desktop.current.notes.isEmpty())
        assertEquals(0L, Files.list(desktop.files).use { it.count() })
        val fields = EditorFields(attachments = AttachmentEdits(added = listOf(png)))
        val first = commands.saveNote(null, null, null, false, "First", "", null, fields = fields)
        val second = commands.saveNote(null, null, null, false, "Second", "", null, fields = fields)
        val original = Files.readAllBytes(png)
        val meta = desktop.current.notes.getValue(first).attachments.single()
        val blob = desktop.files.resolve(meta.sha256)
        assertContentEquals(original, Files.readAllBytes(blob))
        for (id in listOf(first, second)) {
            val note = desktop.current.notes.getValue(id)
            commands.saveNote(note, null, null, false, note.title, "", null,
                fields = EditorFields(attachments = AttachmentEdits(removed = setOf(note.attachments.single().syncId))))
            assertTrue(desktop.current.notes.getValue(id).attachments.isEmpty())
            assertEquals(id == first, Files.exists(blob))
        }
    }

    @Test fun documentsKeepTheirNamesAndCanBeEmptyOrHaveAnUnknownType() = store { desktop, commands ->
        val directory = folder.newFolder().toPath()
        val document = Files.writeString(directory.resolve("Смета.unknown"), "Document bytes")
        val empty = Files.createFile(directory.resolve("empty"))
        val oversized = directory.resolve("oversized.bin")
        java.io.RandomAccessFile(oversized.toFile(), "rw").use { file ->
            file.setLength(99_999_999L)
            oversized.checkAttachmentSource()
            file.setLength(100_000_000L)
        }
        kotlin.test.assertFailsWith<AttachmentTooLargeException> {
            commands.saveNote(null, null, null, false, "Too large", "", null,
                fields = EditorFields(attachments = AttachmentEdits(added = listOf(document, oversized))))
        }
        assertTrue(desktop.current.notes.isEmpty())
        assertEquals(0L, Files.list(desktop.files).use { it.count() })

        val id = commands.saveNote(null, null, null, false, "Documents", "", null,
            fields = EditorFields(attachments = AttachmentEdits(added = listOf(document, empty))))
        val note = desktop.current.notes.getValue(id)
        assertEquals(listOf("Смета.unknown", "empty"), note.attachments.map { it.displayName })
        assertEquals(listOf("application/octet-stream", "application/octet-stream"), note.attachments.map { it.mimeType })
        assertEquals(0L, note.attachments.last().sizeBytes)
        assertEquals("_CON.txt", safeDesktopAttachmentName("folder/CON.txt"))
        val sync = DesktopSyncSource(desktop)
        assertTrue(runBlocking { sync.requiresFileAttachmentSupport() })
        val destination = directory.resolve("saved-copy.unknown")
        sync.exportAttachment(note, note.attachments.first(), destination)
        assertContentEquals(Files.readAllBytes(document), Files.readAllBytes(destination))
    }

    @Test fun anOlderPeerCanRequestMissingPhotoBytesWithoutDroppingTheLocalName() = store { desktop, commands ->
        val directory = folder.newFolder().toPath()
        val png = directory.resolve("Named.png")
        assertTrue(ImageIO.write(BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB), "png", png.toFile()))
        val id = commands.saveNote(null, null, null, false, "Photo", "", null,
            fields = EditorFields(attachments = AttachmentEdits(added = listOf(png))))
        val note = desktop.current.notes.getValue(id)
        val meta = note.attachments.single()
        val blob = desktop.files.resolve(meta.sha256)
        Files.delete(blob)
        val legacy = note.copy(updatedAt = note.updatedAt + 1, attachments = listOf(meta.copy(displayName = null)))
        val sync = DesktopSyncSource(desktop)
        runBlocking {
            assertFalse(sync.requiresFileAttachmentSupport())
            val result = sync.applyChanges(ChangeSet(notes = listOf(legacy)))
            assertEquals(listOf(meta), result.missingAttachments)
            sync.writeAttachmentBytes(result.missingAttachments.single(), Files.readAllBytes(png))
        }
        assertEquals(meta, desktop.current.notes.getValue(id).attachments.single())
        assertContentEquals(Files.readAllBytes(png), Files.readAllBytes(blob))
    }

    @Test fun photoSizeAndInlineTableEditsSurviveRestartAndCalendarCopy() {
        val directory = folder.newFolder().toPath()
        val png = folder.newFolder().toPath().resolve("parity.png")
        assertTrue(ImageIO.write(BufferedImage(5, 3, BufferedImage.TYPE_INT_ARGB), "png", png.toFile()))
        val originalBytes = Files.readAllBytes(png)
        val tableId = uuid()
        val tables = NoteTables().add(tableId, 3, 3)
            .editCell(TableCellRef(tableId, 0, 0), "Смета")
            .resizeColumn(tableId, 0, 240).resizeRow(tableId, 0, 100)
        val originalSize = PhotoDisplaySize(192, 144)
        val editedSize = PhotoDisplaySize(216, 162)
        val originalId = DesktopStore(directory).use { desktop ->
            val commands = WorkspaceCommands(desktop)
            val id = commands.saveNote(null, null, null, false, "Фото и таблица", "Текст", null,
                fields = EditorFields(attachments = AttachmentEdits(listOf(png), newPhotoSizes = mapOf(png to originalSize))))
            val note = desktop.current.notes.getValue(id)
            val meta = note.attachments.single()
            assertEquals(originalSize.width, meta.displayWidthDp)
            assertEquals(originalSize.height, meta.displayHeightDp)
            val blob = desktop.files.resolve(meta.sha256)
            val modified = Files.getLastModifiedTime(blob)
            assertFails {
                commands.saveNote(note, null, null, false, note.title, note.content, null,
                    fields = EditorFields(attachments = AttachmentEdits(removed = setOf(meta.syncId),
                        photoSizes = mapOf(meta.syncId to editedSize))))
            }
            assertEquals(note, desktop.current.notes.getValue(id))
            commands.saveNote(note, null, null, false, note.title, note.content, null,
                fields = EditorFields(tables = tables.encode(), noteColor = "mint",
                    attachments = AttachmentEdits(photoSizes = mapOf(meta.syncId to editedSize))),
                calendarCopies = listOf(CalendarOccurrence(java.time.LocalDate.of(2026, 12, 12).toEpochDay(), 10 * 60)))
            assertEquals(modified, Files.getLastModifiedTime(blob))
            assertContentEquals(originalBytes, Files.readAllBytes(blob))
            id
        }
        DesktopStore(directory).use { desktop ->
            val original = desktop.current.notes.getValue(originalId)
            val copy = desktop.current.notes.values.single { it.syncId != originalId }
            assertEquals(CalendarTimeDto(600), copy.calendarTime)
            for (note in listOf(original, copy)) {
                assertEquals("mint", note.noteColor)
                assertEquals(tables, NoteTables.decode(note.tablesData.orEmpty()))
                val meta = note.attachments.single()
                assertEquals(editedSize.width, meta.displayWidthDp)
                assertEquals(editedSize.height, meta.displayHeightDp)
                assertEquals(note.syncId, meta.noteSyncId)
                assertContentEquals(originalBytes, Files.readAllBytes(desktop.files.resolve(meta.sha256)))
            }
            assertTrue(original.attachments.single().syncId != copy.attachments.single().syncId)
        }
    }

    @Test fun encryptedWindowsBackupRestoresSettingsAndFilesAndRejectsBadPasswordsOrTruncation() {
        val directory = folder.newFolder().toPath()
        val archive = directory.resolve("test${DesktopBackup.SUFFIX}")
        val path = folder.newFolder().toPath()
        DesktopStore(path).use { desktop ->
            val commands = WorkspaceCommands(desktop)
            val source = directory.resolve("fixture.png")
            assertTrue(ImageIO.write(BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB), "png", source.toFile()))
            val settings = DesktopSettings(animations = false, accent = AccentColor.GREEN,
                colorPreset = AppColorPreset.PLUM_EVENING.name)
            desktop.edit { it.copy(preferences = settings) }
            val id = commands.saveNote(null, null, null, false, "Original", "", null,
                fields = EditorFields(attachments = AttachmentEdits(added = listOf(source))))
            val task = commands.saveNote(null, null, null, true, "Original task", "", null,
                fields = EditorFields(taskColor = "blue", noteColor = NoteBackgroundPreset.LINEN.key))
            val expected = desktop.current
            val backup = DesktopBackup(desktop)
            val password = "backup test fixture".toCharArray()
            backup.save(archive, password)
            val bytes = Files.readAllBytes(archive)
            assertEquals("NoteLSB1", bytes.copyOf(8).toString(Charsets.US_ASCII))
            val bad = directory.resolve("truncated${DesktopBackup.SUFFIX}")
            Files.write(bad, bytes.copyOf(bytes.size - 1))
            val original = expected.notes.getValue(id)
            val meta = original.attachments.single()
            commands.saveNote(original, null, null, false, "Edited", "", null,
                fields = EditorFields(attachments = AttachmentEdits(removed = setOf(meta.syncId))))
            commands.saveNote(expected.notes.getValue(task), null, null, true, "Edited task", "", null,
                fields = EditorFields(taskColor = "pink", noteColor = ""))
            desktop.edit { it.copy(preferences = it.settings.copy(accent = AccentColor.TEAL,
                colorPreset = AppColorPreset.MINT_MIST.name)) }
            val changed = desktop.current
            assertFalse(Files.exists(desktop.files.resolve(meta.sha256)))
            assertFails { backup.restore(archive, "incorrect test password".toCharArray()) }
            assertFails { backup.restore(bad, password) }
            assertEquals(changed, desktop.current)
            assertEquals(0L, Files.list(desktop.files).use { it.count() })
            backup.restore(archive, password)
            assertEquals(expected.copy(preferences = settings.copy(autoSync = false,
                colorPreset = AppColorPreset.MINT_MIST.name)), desktop.current)
            assertContentEquals(Files.readAllBytes(source), Files.readAllBytes(desktop.files.resolve(meta.sha256)))
        }
    }

    @Test fun automaticCopiesKeepFiveArchivesAndReuseTheConfiguredBackupPassword() = store { desktop, commands ->
        val directory = folder.newFolder().toPath()
        val password = "automatic fixture password".toCharArray()
        val manager = DesktopBackup(desktop)
        val id = commands.saveNote(null, null, null, false, "Saved", "Body", null)
        manager.save(directory.resolve("manual${DesktopBackup.SUFFIX}"), password, useForAutomatic = true)
        assertTrue(desktop.current.settings.autoBackupConfiguredAt > 0)
        repeat(6) { manager.createAutomatic() }
        val copies = desktop.directory.resolve(DesktopBackup.AUTOMATIC_DIR)
        val archives = Files.list(copies).use { it.sorted().toList() }
        assertEquals(5, archives.size)
        val before = desktop.current.notes.getValue(id)
        commands.saveNote(before, null, null, false, "Changed", "Body", null)
        manager.restore(archives.last(), password)
        assertEquals("Saved", desktop.current.notes.getValue(id).title)
        assertTrue(desktop.current.settings.autoBackupConfiguredAt > 0)
    }

    @Test fun automaticBackupRetainsMigratedRecipientAndScheduleWhenConfigurationFails() {
        val path = folder.newFolder().toPath()
        val output = folder.newFolder().toPath()
        val manual = output.resolve("manual${DesktopBackup.SUFFIX}")
        val legacyPassword = "legacy backup fixture".toCharArray()
        val replacementPassword = "replacement backup fixture".toCharArray()
        val legacyProfile = Json.encodeToString(BackupIdentity.serializer(), BackupIdentity.create(legacyPassword, rounds = 100_000))
        val profilePath = path.resolve("backup-protection.json")
        Files.writeString(profilePath, legacyProfile)
        val database = "jdbc:sqlite:${path.resolve("library.sqlite3")}"
        val copies = path.resolve(DesktopBackup.AUTOMATIC_DIR)

        val expected = DesktopStore(path).use { desktop ->
            val commands = WorkspaceCommands(desktop)
            commands.saveNote(null, null, null, false, "Legacy copy fixture", "", null)
            desktop.edit { it.copy(preferences = it.settings.copy(autoBackupConfiguredAt = 1L)) }
            val manager = DesktopBackup(desktop)
            manager.createAutomatic()
            val before = desktop.current.settings
            DriverManager.getConnection(database).use { connection ->
                connection.createStatement().use { query ->
                    query.executeQuery("SELECT profile FROM desktop_backup_protection WHERE id = 1").use {
                        assertTrue(it.next())
                        assertEquals(legacyProfile, it.getString(1))
                    }
                    query.executeUpdate("""CREATE TRIGGER test_unavailable_backup_profile BEFORE INSERT ON desktop_backup_protection
                        BEGIN SELECT RAISE(ABORT, 'simulated write failure'); END""")
                }
            }
            var published = 0
            val unavailable = output.resolve("missing").resolve(manual.fileName)
            assertFails { manager.save(unavailable, replacementPassword, useForAutomatic = true) { published++ } }
            assertEquals(0, published)
            assertFalse(Files.exists(unavailable))
            assertFailsWith<SQLException> {
                manager.save(manual, replacementPassword, useForAutomatic = true) { published++ }
            }
            assertEquals(1, published)
            assertEquals(before, desktop.current.settings)
            assertEquals(legacyProfile, Files.readString(profilePath))
            before
        }

        DesktopStore(folder.newFolder().toPath()).use { restored ->
            DesktopBackup(restored).restore(manual, replacementPassword)
            assertEquals("Legacy copy fixture", restored.current.notes.values.single().title)
        }

        DesktopStore(path).use { desktop ->
            assertEquals(expected, desktop.current.settings)
            val manager = DesktopBackup(desktop)
            val existing = Files.list(copies).use { it.toList().toSet() }
            manager.createAutomatic()
            val next = Files.list(copies).use { it.toList().toSet() }.minus(existing).single()
            manager.restore(next, legacyPassword)
            assertEquals("Legacy copy fixture", desktop.current.notes.values.single().title)
        }
    }

    @Test fun savesNotesAndReopensWithoutCreatingAnotherIdentity() {
        val path = folder.newFolder().toPath()
        val book: String
        val id: String
        val replica: String
        DesktopStore(path).use { store ->
            replica = store.current.deviceId
            val commands = WorkspaceCommands(store)
            book = commands.createNotebook("Работа")
            id = commands.saveNote(null, book, null, false, "Запись", "Строка\nПроверка", null)
            commands.favorite(store.current.notes.getValue(id))
            assertFails { DesktopStore(path).close() }
        }
        DesktopStore(path).use { store ->
            assertEquals(replica, store.current.deviceId)
            val note = store.current.notes.getValue(id)
            assertEquals(book, note.notebookSyncId)
            assertEquals("Строка\nПроверка", note.content)
            assertTrue(note.favorite)
            WorkspaceCommands(store).setDeleted(note, true)
            WorkspaceCommands(store).setDeleted(store.current.notes.getValue(id), false)
            assertFalse(store.current.notes.getValue(id).deleted)
        }
    }

    @Test fun desktopSettingsPersistSeparatelyFromAnExistingLibrary() {
        val directory = folder.newFolder().toPath()
        val legacy = Library(uuid(), dark = false)
        Files.writeString(directory.resolve("library.json"), Json.encodeToString(Library.serializer(), legacy))
        val chosen = DesktopSettings(theme = ThemeMode.DARK, accent = AccentColor.GREEN, fontScale = 1.15f,
            layout = NotesLayout.GRID, formattingAtTop = true, archiveCompleted = true, colorPreset = AppColorPreset.PLUM_EVENING.name)
        val noteBackground = NoteBackgroundPreset.PEONY.key
        val note: String
        DesktopStore(directory).use { store ->
            assertEquals(ThemeMode.LIGHT, store.current.settings.theme)
            assertEquals(AppColorPreset.DEFAULT, store.current.settings.appColorPreset)
            note = WorkspaceCommands(store).saveNote(null, null, null, false, "Запись", "Текст", null,
                fields = EditorFields(noteColor = noteBackground))
            store.edit { it.copy(preferences = chosen) }
        }
        val database = "jdbc:sqlite:${directory.resolve("library.sqlite3")}"
        DriverManager.getConnection(database).use { connection ->
            connection.createStatement().use { query ->
                query.executeQuery("SELECT payload FROM desktop_preferences WHERE id = 1").use { rows ->
                    assertTrue(rows.next())
                    val payload = rows.getString(1)
                    assertFalse("\"colorPreset\"" in payload)
                    assertEquals(chosen.copy(colorPreset = AppColorPreset.DEFAULT.name),
                        Json.decodeFromString(DesktopSettings.serializer(), payload))
                }
                query.executeQuery("SELECT color_preset FROM desktop_appearance WHERE id = 1").use { rows ->
                    assertTrue(rows.next())
                    assertEquals(AppColorPreset.PLUM_EVENING.name, rows.getString(1))
                }
            }
        }
        DesktopStore(directory).use { store ->
            assertEquals(chosen, store.current.settings)
            assertEquals(legacy.deviceId, store.current.deviceId)
            assertEquals("Текст", store.current.notes.getValue(note).content)
            assertEquals(noteBackground, store.current.notes.getValue(note).noteColor)
            assertEquals(setOf(note), store.current.dirtyNotes)
            store.edit { it.copy(preferences = it.settings.copy(colorPreset = AppColorPreset.DEFAULT.name)) }
        }
        DriverManager.getConnection(database).use { connection ->
            connection.createStatement().use { query ->
                query.executeQuery("SELECT color_preset FROM desktop_appearance").use { assertFalse(it.next()) }
                query.executeQuery("PRAGMA user_version").use {
                    assertTrue(it.next())
                    assertEquals(1, it.getInt(1))
                }
            }
        }
    }

    @Test fun desktopNoteBackgroundPresetsAdaptToTheEffectiveThemeAndKeepLegacyColors() {
        val base = Color.White
        NoteBackgroundPreset.entries.forEach { preset ->
            assertEquals(Color(preset.light), desktopNoteBackground(preset.key, base, dark = false))
            assertEquals(Color(preset.dark), desktopNoteBackground(preset.key, base, dark = true))
            assertEquals(Color(preset.light), desktopNoteBackground(preset.key, base, dark = false, task = true))
            assertEquals(Color(preset.dark), desktopNoteBackground(preset.key, base, dark = true, task = true))
        }
        assertEquals(base, desktopNoteBackground("future-color", base, dark = false))
        assertFalse(base == desktopNoteBackground("mint", base, dark = false))
        assertEquals(base, desktopNoteBackground("mint", base, dark = false, task = true))
        assertFails { EditorFields(taskColor = NoteBackgroundPreset.MINT.key).requireValid("Task", isTask = true) }
    }

    @Test fun taskBackgroundAndAccentPersistSeparatelyAndTheBackgroundResetReachesThePeer() = runBlocking {
        val path = folder.newFolder().toPath()
        val peerPath = folder.newFolder().toPath()
        val background = NoteBackgroundPreset.LAVENDER.key
        val id = DesktopStore(path).use { store ->
            WorkspaceCommands(store).saveNote(null, null, null, true, "Task", "", null,
                fields = EditorFields(taskColor = "blue", noteColor = background))
        }
        DesktopStore(path).use { store ->
            val original = store.current.notes.getValue(id)
            assertEquals("blue", original.taskColor)
            assertEquals(background, original.noteColor)
            WorkspaceCommands(store).saveNote(original, null, null, true, original.title, "", null,
                fields = EditorFields(taskColor = "pink"))
            val source = DesktopSyncSource(store)
            val outgoing = source.getChangesSince(0)
            DesktopStore(peerPath).use { peer ->
                val replica = DesktopSyncSource(peer)
                replica.applyChanges(outgoing)
                source.markSynced(outgoing)
                val received = peer.current.notes.getValue(id)
                assertEquals("pink", received.taskColor)
                assertEquals(background, received.noteColor)
                WorkspaceCommands(peer).saveNote(received, null, null, true, received.title, "", null,
                    fields = EditorFields(noteColor = ""))
                source.applyChanges(replica.getChangesSince(0))
                val reset = store.current.notes.getValue(id)
                assertEquals("pink", reset.taskColor)
                assertEquals("", reset.noteColor)
            }
        }
    }

    @Test fun editorRetainsPhoneFieldsWhenOtherFieldsAreSaved() = store { store, commands ->
        val body = "Формат 🚀"
        val formatting = com.notessync.app.notes.text.TextFormatting()
            .apply(0, 6, com.notessync.app.notes.text.FormatKind.BOLD, "1").encode()
        val tables = com.notessync.app.notes.tables.NoteTables().add("table", 2, 2).encode()
        val subtasks = listOf(com.notessync.app.notes.subtasks.Subtask("item", "Шаг"))
        val id = commands.saveNote(null, null, null, false, "Запись", body, null,
            fields = EditorFields(formatting, tables, subtasks, null))
        val note = store.current.notes.getValue(id)
        assertEquals(formatting, note.textFormat)
        assertEquals(tables, note.tablesData)
        assertEquals(subtasks, note.subtasks)
        assertFails { commands.saveNote(note, null, null, false, note.title, "Обычный текст", null) }
        val unknownDrawing = """{"version":99,"feature":"future"}"""
        store.edit { it.copy(notes = it.notes + (id to note.copy(drawingData = unknownDrawing))) }
        val current = store.current.notes.getValue(id)
        commands.saveNote(current, null, null, false, "Новое название", body, null)
        val edited = store.current.notes.getValue(id)
        assertEquals(unknownDrawing, edited.drawingData)
        assertEquals(tables, edited.tablesData)
        assertEquals(formatting, edited.textFormat)
        assertEquals(subtasks, edited.subtasks)
    }

    @Test fun corruptFileIsReportedAndPreserved() {
        val path = folder.newFolder().toPath()
        val file = path.resolve("library.json")
        Files.writeString(file, "incomplete")
        assertFails { DesktopStore(path).close() }
        assertEquals("incomplete", Files.readString(file))
    }

    @Test fun legacySnapshotMigratesBeforeCleanupAndRetainsIdentityAndDraftFlags() {
        val directory = folder.newFolder().toPath()
        val id = uuid()
        val note = NoteDto(id, "Запись", "Данные", false, false, 1, 2)
        val original = Library(uuid(), notes = mapOf(id to note), dirtyNotes = setOf(id), dark = false)
        val legacy = directory.resolve("library.json")
        Files.writeString(legacy, Json.encodeToString(Library.serializer(), original))
        val interrupted = Files.writeString(directory.resolve("library-123.tmp"), "Incomplete copy")
        val blobDirectory = Files.createDirectory(directory.resolve("attachments"))
        val partial = Files.writeString(blobDirectory.resolve("incoming-123.tmp"), "Incomplete attachment")
        val unreferenced = Files.writeString(blobDirectory.resolve("a".repeat(64)), "Orphan")
        DesktopStore(directory).use { assertEquals(original, it.current) }
        assertTrue(Files.isRegularFile(directory.resolve("library.sqlite3")))
        listOf(legacy, interrupted, partial, unreferenced).forEach { assertFalse(Files.exists(it)) }
        DesktopStore(directory).use { assertEquals(original, it.current) }
    }

    @Test fun failedSecondRowRollsBackWholeDatabaseTransaction() = store { store, commands ->
        val id = commands.saveNote(null, null, null, false, "Earlier text", "Earlier body", null)
        val before = store.current
        DriverManager.getConnection("jdbc:sqlite:${store.directory.resolve("library.sqlite3")}").use { connection ->
            connection.createStatement().use { sql ->
                sql.execute("""CREATE TRIGGER test_abort BEFORE INSERT ON library_rows
                    WHEN NEW.payload LIKE '%RollbackCanary%' BEGIN SELECT RAISE(ABORT, 'fixture rejected'); END""")
            }
        }
        val other = uuid()
        assertFails {
            store.edit { it.copy(dark = !it.dark, notes = it.notes +
                (other to NoteDto(other, "RollbackCanary", "", false, false, 1, 2))) }
        }
        assertEquals(before, store.current)
        assertEquals("Earlier text", store.current.notes.getValue(id).title)
        store.close()
        DesktopStore(store.directory).use { assertEquals(before, it.current) }
    }

    @Test fun objectAssignmentsAreScopedToTheNotebook() = store { store, commands ->
        val work = commands.createNotebook("Работа")
        val personal = commands.createNotebook("Личное")
        commands.setObjectMode(work, true)
        val school = commands.createObject(work, "Школа")
        val id = commands.saveNote(null, work, null, true, "Реестр", "", null)
        val note = store.current.notes.getValue(id)
        commands.assign(note, school)
        assertEquals(school, store.current.objectFor(note))
        assertEquals(work, store.current.notes.getValue(id).notebookSyncId)
        val other = commands.saveNote(null, personal, null, true, "Личное", "", null)
        assertFails { commands.assign(store.current.notes.getValue(other), school) }
        commands.assign(note, null)
        assertNull(store.current.objectFor(note))
    }

    @Test fun notebookMoveKeepsTheTaskAndCalendarDateAndDetachesTheObject() = store { store, commands ->
        val (work, item, _) = seedBoard(store, commands)
        val personal = commands.createNotebook("Личное")
        val date = LocalDate.of(2026, 12, 31).toEpochDay()
        val id = commands.saveNote(null, work, item, true, "Задача", "Запись", null, dayKey = date)
        val before = store.current.notes.getValue(id)
        commands.moveToNotebook(before, personal)
        val after = store.current.notes.getValue(id)
        assertEquals(personal, after.notebookSyncId)
        assertEquals(date, after.dayKey)
        assertNull(store.current.objectFor(after))
        assertNull(store.current.project(work).assignments.single { it.noteSyncId == id }.objectId)
        commands.pin(after)
        assertTrue(store.current.notes.getValue(id).pinned == true)
    }

    @Test fun notebookPasswordAndRenamePreserveStableIdentity() = store { store, commands ->
        val id = commands.createNotebook("Работа")
        val original = store.current.notebooks.getValue(id)
        commands.renameNotebook(original, "Новая работа")
        val renamed = store.current.notebooks.getValue(id)
        assertEquals(id, renamed.syncId)
        assertEquals("Новая работа", renamed.name)
        val password = PasswordProtector.create("test fixture")
        assertFails { commands.setNotebookPassword(original, password) }
        commands.setNotebookPassword(renamed, password)
        val protected = store.current.notebooks.getValue(id)
        assertTrue(protected.needsPassword())
        assertTrue(PasswordProtector.verify("test fixture", password))
        assertEquals(password.hash, protected.passwordHash)
        assertTrue(protected.updatedAt > renamed.updatedAt)
    }

    @Test fun queueOrderingUndoAndStageFactsUseTheSharedModel() = store { store, commands ->
        val (book, objectId, queue) = seedBoard(store, commands)
        val cards = (1..55).map {
            commands.saveNote(null, book, objectId, true, "Задача $it", "", null, column = queue)
        }
        val undo = assertNotNull(commands.move(book, objectId, cards.first(), queue, QueueTarget.After(cards[24])))
        assertEquals(cards.first(), editable(store, book, objectId).orderedNoteIds(cards, queue)[24])
        commands.undo(undo)
        assertEquals(cards, editable(store, book, objectId).orderedNoteIds(cards, queue))
        val date = LocalDate.of(2026, 12, 14)
        commands.saveFact(book, objectId, cards.first(), queue, null, date, "Начальник", "На проверку")
        val saved = store.current.fact(book, objectId, editable(store, book, objectId), cards.first(), queue)
        assertEquals(date.toEpochDay(), saved?.dateEpochDay)
        assertEquals("Начальник", saved?.recipient)
        assertEquals("На проверку", saved?.comment)
        assertFails { commands.saveFact(book, objectId, cards.first(), queue, null, date, "", "stale") }
        val count = store.current.notes.size
        assertFails { commands.saveNote(null, book, objectId, true, "Atomic", "", null, column = uuid()) }
        assertEquals(count, store.current.notes.size)
    }

    @Test fun objectMoveMarksOldPlacementAndEntersDestinationQueueWhileModeIsEnabled() = store { store, commands ->
        val (book, origin, queue) = seedBoard(store, commands)
        val other = commands.createObject(book, "Другой объект")
        commands.addColumn(book, other, "Очередь", BoardColumnRole.QUEUE)
        val destination = editable(store, book, other).visibleColumns().single().id
        val existing = commands.saveNote(null, book, other, true, "Существующая", "", null, destination)
        val task = commands.saveNote(null, book, origin, true, "Переносимая", "", null, queue)
        val note = store.current.notes.getValue(task)
        commands.assign(note, other)
        assertTrue(editable(store, book, origin).placements.getValue(task).deleted)
        assertEquals(listOf(existing, task), editable(store, book, other).orderedNoteIds(listOf(task, existing), destination))
        val undo = assertNotNull(commands.move(book, other, task, destination, QueueTarget.First))
        commands.setObjectMode(book, false)
        assertFails { commands.undo(undo) }
        assertFails { commands.assign(note, origin) }
    }

    @Test fun deletingColumnsMovesCardsAndPreservesTheTasksOnDisk() {
        val path = folder.newFolder().toPath()
        val ids = DesktopStore(path).use { store ->
            val commands = WorkspaceCommands(store)
            val (book, objectId, sourceId) = seedBoard(store, commands)
            val board = editable(store, book, objectId)
            val source = board.columns.getValue(sourceId)
            val destination = board.visibleColumns().first { it.id != sourceId }
            val task = commands.saveNote(null, book, objectId, true, "Переносимая", "Содержимое", null, source.id)
            val note = store.current.notes.getValue(task)
            val before = editable(store, book, objectId)
            assertFails { commands.deleteColumn(book, objectId, source, uuid()) }
            assertEquals(before, editable(store, book, objectId))
            commands.deleteColumn(book, objectId, source, destination.id)
            assertEquals(destination.id, editable(store, book, objectId).visibleColumnId(task))
            commands.deleteColumn(book, objectId, destination, null)
            assertEquals(note, store.current.notes.getValue(task))
            Triple(book, objectId, task)
        }
        DesktopStore(path).use { store ->
            val (book, objectId, task) = ids
            val board = editable(store, book, objectId)
            assertEquals(2, board.columns.values.count { it.deleted })
            assertNull(board.placements.getValue(task).columnId)
            assertTrue(!store.current.notes.getValue(task).deleted)
            assertEquals(objectId, store.current.objectFor(store.current.notes.getValue(task)))
        }
    }

    @Test fun historicalFactsStayEditableAfterTaskMovesForward() = store { store, commands ->
        val (book, item, queue) = seedBoard(store, commands)
        val id = commands.saveNote(null, book, item, true, "Акт", "", null, queue)
        val signed = editable(store, book, item).visibleColumns().first { it.role == BoardColumnRole.SIGNED }.id
        commands.move(book, item, id, signed)
        commands.saveFact(book, item, id, queue, null, LocalDate.of(2026, 12, 4), "История", "Ранее в очереди")
        val board = editable(store, book, item)
        assertEquals(signed, board.visibleColumnId(id))
        assertEquals("История", store.current.factsFor(book, item, board).getValue("$id/$queue").recipient)
    }

    @Test fun completionAndTrashStopImportedClocksAndValidatePhoneDeadlineRange() = store { store, commands ->
        val stamp = System.currentTimeMillis()
        val id = uuid()
        val reminder = stamp + 30_000
        val task = NoteDto(id, "Отсчёт", "", false, false, 1, 2, isTask = true, reminderAt = reminder,
            taskTimerStartedAt = stamp - 1000, taskCountdownMillis = 30_000,
            taskCountdownEndAt = stamp + 40_000,
            subtasks = listOf(com.notessync.app.notes.subtasks.Subtask("clock", startedAt = stamp - 1000)))
        runBlocking { DesktopSyncSource(store).applyChanges(ChangeSet(notes = listOf(task))) }
        commands.toggleDone(store.current.notes.getValue(id))
        val done = store.current.notes.getValue(id)
        assertTrue(done.isCompleted && done.taskElapsedMillis > 0)
        assertNull(done.reminderAt)
        assertNull(done.taskTimerStartedAt)
        assertNull(done.taskCountdownEndAt)
        assertNull(done.subtasks?.single()?.startedAt)
        val other = uuid()
        runBlocking { DesktopSyncSource(store).applyChanges(ChangeSet(notes = listOf(task.copy(syncId = other)))) }
        commands.setDeleted(store.current.notes.getValue(other), true)
        val trash = store.current.notes.getValue(other)
        assertEquals(reminder, trash.reminderAt)
        assertNull(trash.taskTimerStartedAt)
        assertNull(trash.taskCountdownEndAt)
        assertFails { commands.saveNote(null, null, null, true, "Недопустимый срок", "", TaskDeadlineDto(Long.MAX_VALUE)) }
    }

    @Test fun savesCustomTemplateAndExplicitlyMovesReplacedColumn() = store { store, commands ->
        val (book, objectId, queue) = seedBoard(store, commands)
        val id = commands.saveNote(null, book, objectId, true, "Реестр", "", null, column = queue)
        val custom = listOf(BoardTemplateColumn(uuid(), "Сдан заказчику", BoardColumnRole.HANDOVER))
        commands.saveTemplate(null, "Передача", custom)
        val template = store.current.availableTemplates().single()
        val plan = editable(store, book, objectId).planTemplate(template)
        assertFails { commands.applyTemplate(book, objectId, template, plan, emptyMap()) }
        commands.applyTemplate(book, objectId, template, plan, plan.removed.associateWith { custom.single().id })
        val after = editable(store, book, objectId)
        assertEquals("Сдан заказчику", after.visibleColumns().single().name)
        assertEquals(after.visibleColumns().single().id, after.visibleColumnId(id))
    }

    @Test fun sameNamedTemplateStageKeepsTheCardAndStageDetailsAfterReopen() {
        val directory = folder.newFolder().toPath()
        val handover = BoardTemplateColumn(uuid(), "Согласование", BoardColumnRole.HANDOVER)
        val queue = BoardTemplateColumn(uuid(), "Согласование", BoardColumnRole.QUEUE)
        val (book, item, card) = DesktopStore(directory).use { store ->
            val commands = WorkspaceCommands(store)
            val book = commands.createNotebook("Работа")
            commands.setObjectMode(book, true)
            val item = commands.createObject(book, "Объект")
            commands.saveTemplate(null, "Проверка", listOf(handover))
            val initial = store.current.availableTemplates().single()
            commands.applyTemplate(book, item, initial, editable(store, book, item).planTemplate(initial), emptyMap())
            val column = editable(store, book, item).visibleColumns().single().id
            val card = commands.saveNote(null, book, item, true, "Акт", "", null, column)
            commands.saveFact(book, item, card, column, null, LocalDate.of(2026, 12, 3), "Получатель", "Передано")

            commands.saveTemplate(initial, initial.name, listOf(queue, handover))
            val updated = store.current.availableTemplates().single()
            val plan = editable(store, book, item).planTemplate(updated)
            assertEquals(mapOf(handover.id to column), plan.retained)
            commands.applyTemplate(book, item, updated, plan, emptyMap())
            Triple(book, item, card)
        }
        DesktopStore(directory).use { store ->
            val board = editable(store, book, item)
            assertEquals(listOf(queue.id, handover.id), board.visibleColumns().map { it.templateColumnId })
            val retained = board.visibleColumns().last()
            assertEquals(BoardColumnRole.HANDOVER, retained.role)
            assertEquals(retained.id, board.visibleColumnId(card))
            assertEquals("Передано", store.current.factsFor(book, item, board).getValue("$card/${retained.id}").comment)
        }
    }

    @Test fun olderPeerPreservesWorkspaceAndPermanentDeletionWins() = store { store, commands ->
        val (book, objectId, queue) = seedBoard(store, commands)
        val id = commands.saveNote(null, book, objectId, true, "Секрет для удаления", "", null, column = queue)
        val source = DesktopSyncSource(store)
        runBlocking {
            val existing = store.current.notes.getValue(id)
            source.applyChanges(ChangeSet(notebooks = listOf(store.current.notebooks.getValue(book).copy(
                updatedAt = nextTime(store.current.notebooks.getValue(book).updatedAt), boardPayload = null))))
            assertEquals(queue, editable(store, book, objectId).visibleColumnId(id))
            source.applyChanges(ChangeSet(notes = listOf(existing.copy(purged = true, updatedAt = nextTime(existing.updatedAt)))))
            source.applyChanges(ChangeSet(notes = listOf(existing.copy(updatedAt = nextTime(existing.updatedAt) + 10))))
            assertEquals("", store.current.notes.getValue(id).title)
            assertTrue(store.current.notes.getValue(id).purged == true)
            assertNull(editable(store, book, objectId).visibleColumnId(id))
        }
    }

    @Test fun rejectsInvalidDiaryAndKeepsExistingDiaryPrivateOnLegacySave() = store { store, _ ->
        val source = DesktopSyncSource(store)
        val bookId = uuid()
        val noteId = uuid()
        val password = PasswordProtector.create("test fixture")
        val book = NotebookDto(bookId, "Дневник", false, 1, true, password.hash, password.salt, isDiary = true)
        val note = NoteDto(noteId, "День", "Запись", false, false, 1, 1, bookId, diary = true)
        runBlocking {
            assertFails { source.applyChanges(ChangeSet(notes = listOf(note))) }
            assertTrue(store.current.notes.isEmpty())
            source.applyChanges(ChangeSet(listOf(book), listOf(note)))
            source.applyChanges(ChangeSet(listOf(book.copy(isDiary = null, isProtected = false, updatedAt = 2)),
                listOf(note.copy(notebookSyncId = null, diary = null, updatedAt = 2))))
        }
        assertTrue(store.current.notebooks.getValue(bookId).needsPassword())
        assertEquals(bookId, store.current.notes.getValue(noteId).notebookSyncId)
        assertTrue(store.current.notes.getValue(noteId).diary == true)
    }

    @Test fun deletedOwnerDetachesPublicEntryAndKeepsProtectedEntryConcealed() = store { store, _ ->
        val public = NotebookDto(uuid(), "Обычный", false, 1)
        val password = PasswordProtector.create("test fixture")
        val hidden = NotebookDto(uuid(), "Личный", false, 1, true, password.hash, password.salt)
        val first = NoteDto(uuid(), "Public", "", false, false, 1, 1, public.syncId)
        val second = NoteDto(uuid(), "Hidden", "", false, false, 1, 1, hidden.syncId)
        runBlocking {
            val source = DesktopSyncSource(store)
            source.applyChanges(ChangeSet(listOf(public, hidden), listOf(first, second)))
            source.applyChanges(ChangeSet(listOf(public.copy(deleted = true, updatedAt = 2),
                hidden.copy(deleted = true, isProtected = false, passwordHash = null, passwordSalt = null, updatedAt = 2))))
        }
        assertNull(store.current.notes.getValue(first.syncId).notebookSyncId)
        assertEquals(hidden.syncId, store.current.notes.getValue(second.syncId).notebookSyncId)
        assertTrue(store.current.notebooks.getValue(hidden.syncId).needsPassword())
    }

    @Test fun sameTimestampConflictConvergesAndKeepsOneLoserCopy() = store { store, _ ->
        val id = uuid()
        val first = NoteDto(id, "Variant A", "different body", false, false, 1, 2)
        val second = first.copy(title = "Variant B", content = "other edit")
        val empty = Library(store.current.deviceId)
        val forward = mergeChanges(mergeChanges(empty, ChangeSet(notes = listOf(first))).first, ChangeSet(notes = listOf(second))).first
        val reverse = mergeChanges(mergeChanges(empty, ChangeSet(notes = listOf(second))).first, ChangeSet(notes = listOf(first))).first
        assertEquals(forward.notes, reverse.notes)
        assertEquals(2, forward.notes.size)
        assertEquals(3L, forward.notes.getValue(id).updatedAt)
        assertEquals(forward.notes, mergeChanges(forward, ChangeSet(notes = listOf(first))).first.notes)
    }

    @Test fun attachmentOwnershipIsGlobalAndPurgeKeepsOnlyStillReferencedBytes() = store { store, commands ->
        val bytes = "Synthetic attachment kept by reference".encodeToByteArray()
        val sha = Hashing.sha256Hex(bytes)
        val n1 = uuid()
        val n2 = uuid()
        val descriptor = AttachmentDto(uuid(), n1, "text/plain", bytes.size.toLong(), sha)
        val note = NoteDto(n1, "File", "", false, false, 1, 2, attachments = listOf(descriptor))
        val collision = note.copy(syncId = n2, attachments = listOf(descriptor.copy(noteSyncId = n2)))
        runBlocking {
            val source = DesktopSyncSource(store)
            source.applyChanges(ChangeSet(notes = listOf(note)))
            source.writeAttachmentBytes(descriptor, bytes)
            assertFails { source.applyChanges(ChangeSet(notes = listOf(collision))) }
            assertNull(store.current.notes[n2])
            val other = collision.copy(attachments = collision.attachments.map { it.copy(syncId = uuid()) })
            source.applyChanges(ChangeSet(notes = listOf(other)))
            commands.setDeleted(note, true)
            commands.purge(store.current.notes.getValue(n1))
            assertTrue(Files.isRegularFile(store.files.resolve(sha)))
            commands.setDeleted(other, true)
            commands.purge(store.current.notes.getValue(n2))
        }
        assertFalse(Files.exists(store.files.resolve(sha)))
        assertTrue(store.current.notes.values.all { it.purged == true && it.content.isEmpty() })
    }

    @Test fun concurrentObjectChangesConverge() = store { store, commands ->
        val (book, objectId, queue) = seedBoard(store, commands)
        val note = commands.saveNote(null, book, objectId, true, "Реестр", "", null, column = queue)
        val replica = uuid()
        DesktopStore(folder.newFolder().toPath()).use { second ->
            runBlocking {
                val desktop = DesktopSyncSource(store)
                val peer = DesktopSyncSource(second)
                peer.applyChanges(desktop.getChangesSince(0))
                WorkspaceCommands(second).createObject(book, "Remote")
                commands.createObject(book, "Local")
                WorkspaceCommands(second).saveFact(book, objectId, note, queue, null, null, "Peer", "Synced")
                desktop.applyChanges(peer.getChangesSince(0))
                peer.applyChanges(desktop.getChangesSince(0))
            }
            assertEquals(store.current.project(book).objects.toSet(), second.current.project(book).objects.toSet())
            assertEquals("Peer", store.current.fact(book, objectId, editable(store, book, objectId), note, queue)?.recipient)
            val invalid = NotebookWorkspaceDto(book, mode = WorkspaceModeDto(false, BoardRevision(0, replica)))
            assertFails { runBlocking { DesktopSyncSource(store).applyChanges(ChangeSet(workspace = WorkspaceChanges(listOf(invalid)))) } }
            assertTrue(store.current.project(book).mode?.enabled == true)
        }
    }

    @Test fun encryptedLanSessionTransfersBoardNoteAndVerifiedAttachment() = store { serverStore, commands ->
        val (book, objectId, queue) = seedBoard(serverStore, commands)
        val id = commands.saveNote(null, book, objectId, true, "Реестр", "Synthetic", null, queue)
        val bytes = "Файл с телефона".encodeToByteArray()
        val meta = AttachmentDto(uuid(), id, "text/plain", bytes.size.toLong(), Hashing.sha256Hex(bytes))
        serverStore.edit { state -> state.copy(notes = state.notes + (id to state.notes.getValue(id).copy(attachments = listOf(meta)))) }
        DesktopStore(folder.newFolder().toPath()).use { clientStore ->
            val secret = PairingSecret.generate()
            runBlocking {
                val source = DesktopSyncSource(serverStore)
                assertFails { source.writeAttachmentBytes(meta, bytes.copyOf().also { it[0] = 0 }) }
                assertFalse(source.hasAttachmentBytes(meta.syncId))
                source.writeAttachmentBytes(meta, bytes)
                ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
                    val accepting = async(Dispatchers.IO) {
                        server.accept().use { exchange(serverStore, it, secret, false) }
                    }
                    val result = Socket(InetAddress.getLoopbackAddress(), server.localPort).use {
                        exchange(clientStore, it, secret, true)
                    }
                    assertEquals(1, accepting.await().sentAttachments)
                    assertEquals(1, result.receivedAttachments)
                }
                assertContentEquals(bytes, DesktopSyncSource(clientStore).readAttachmentBytes(meta.syncId))
            }
            assertEquals(queue, editable(clientStore, book, objectId).visibleColumnId(id))
            assertEquals("Synthetic", clientStore.current.notes.getValue(id).content)
        }
    }

    @Test fun desktopStreamTransfersMoreThanTheLegacyMetadataLimit() = store { serverStore, _ ->
        val body = "Строка для обмена. ".repeat(20_000)
        val source = List(116) { index -> NoteDto(uuid(), "Большая заметка $index", body, false, false, 1, 1) }
        assertTrue(body.encodeToByteArray().size.toLong() * source.size > 64L * 1024 * 1024)
        serverStore.edit { state -> state.copy(notes = source.associateBy(NoteDto::syncId)) }
        DesktopStore(folder.newFolder().toPath()).use { clientStore ->
            val secret = PairingSecret.generate()
            runBlocking(Dispatchers.IO) {
                ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { socket ->
                    val listener = async {
                        socket.accept().use { exchange(serverStore, it, secret, false) }
                    }
                    val client = Socket(InetAddress.getLoopbackAddress(), socket.localPort).use {
                        exchange(clientStore, it, secret, true)
                    }
                    assertEquals(0, client.conflicts)
                    assertEquals(0, listener.await().conflicts)
                }
            }
            assertEquals(source.associateBy(NoteDto::syncId), clientStore.current.notes)
            assertEquals(0L, Files.list(clientStore.directory.resolve(".sync-changes")).use { it.count() })
        }
    }

    @Test fun dirtyAcknowledgementDoesNotClearAnEditThatHappenedDuringSync() = store { store, commands ->
        val note = commands.saveNote(null, null, null, false, "First", "One", null)
        val before = store.current.notes.getValue(note)
        commands.saveNote(before, null, null, false, "Second", "Two", null)
        runBlocking { DesktopSyncSource(store).markAcknowledged(SyncAcknowledgements(notes = listOf(SyncVersion(note, before.updatedAt)))) }
        assertTrue(note in store.current.dirtyNotes)
        assertFails { commands.saveNote(before, null, null, false, "Stale", "", null) }
        assertEquals("Second", store.current.notes.getValue(note).title)
    }

    private fun store(test: (DesktopStore, WorkspaceCommands) -> Unit) =
        DesktopStore(folder.newFolder().toPath()).use { test(it, WorkspaceCommands(it)) }

    private fun seedBoard(store: DesktopStore, commands: WorkspaceCommands): Triple<String, String, String> {
        val book = commands.createNotebook("Работа")
        commands.setObjectMode(book, true)
        val item = commands.createObject(book, "Школа")
        val template = documentBoardTemplate("Документы", documentStageNames)
        val plan = editable(store, book, item).planTemplate(template)
        commands.applyTemplate(book, item, template, plan, emptyMap())
        val board = editable(store, book, item)
        assertEquals(documentStageNames, board.visibleColumns().map { it.name })
        return Triple(book, item, board.visibleColumns().first().id)
    }

    private fun editable(store: DesktopStore, book: String, objectId: String) =
        (store.current.decodedBoard(book, objectId) as BoardPayload.Editable).board
}
