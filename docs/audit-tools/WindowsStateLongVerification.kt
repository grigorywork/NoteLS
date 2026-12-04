package com.notessync.desktop

import com.notessync.app.notes.board.BoardColumn
import com.notessync.app.notes.board.BoardColumnRole
import com.notessync.app.notes.board.BoardPayload
import com.notessync.app.notes.board.BoardPayloads
import com.notessync.app.notes.board.BoardRevision
import com.notessync.app.notes.board.ObjectBoard
import com.notessync.app.notes.board.QueueTarget
import com.notessync.app.sync.core.SyncAcknowledgements
import com.notessync.app.sync.core.SyncVersion
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.NotebookDto
import com.notessync.app.sync.protocol.SyncMessage
import com.notessync.app.sync.protocol.TaskDeadlineDto
import com.notessync.app.ui.calendar.CalendarMath
import com.notessync.app.ui.calendar.weeklyCalendarCopies
import com.notessync.app.ui.tasks.TaskDeadlines
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Path
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.Random
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WindowsStateLongVerification {
    @get:Rule val folder = TemporaryFolder()

    private val seed = System.getProperty("notels.audit.seed", "20261203").toLong()
    private val random = Random(seed)
    private val scenarios = listOf(
        "calendar", "board", "stale-ack", "backup", "deadline-wire", "calendar-edit", "column-merge", "column-boundary"
    )
    private val cases = LongArray(scenarios.size)
    private var activeMillis = 0L
    private var excludedMillis = 0L

    @Test fun exercisePersistentLibrary() = runBlocking {
        check(System.getProperty("os.name").startsWith("Windows", ignoreCase = true))
        val target = TimeUnit.SECONDS.toMillis(System.getProperty("notels.audit.active.seconds", "20").toLong())
        require(target > 0)
        var iteration = 0L
        var reported = 0L
        report("started", iteration, "startup")
        while (activeMillis < target || cases.any { it == 0L }) {
            val scenario = (iteration % scenarios.size).toInt()
            val root = folder.newFolder().toPath()
            val started = System.nanoTime()
            try {
                try {
                    when (scenario) {
                        0 -> calendarRoundTrip(root)
                        1 -> boardRoundTrip(root)
                        2 -> staleAcknowledgement(root)
                        3 -> backupRoundTrip(root)
                        4 -> deadlineWire(root)
                        5 -> calendarEditRoundTrip(root)
                        6 -> independentColumnMerge(root)
                        else -> addAfterMaximumColumnRank(root)
                    }
                } finally {
                    check(root.toFile().deleteRecursively()) { "Could not clean the disposable audit fixture" }
                }
            } catch (failure: Throwable) {
                report("FAILED", iteration, scenarios[scenario])
                throw failure
            }
            val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            if (elapsed > 30_000) {
                excludedMillis += elapsed
                report("execution_gap_excluded", iteration, scenarios[scenario])
            } else activeMillis += elapsed
            cases[scenario]++
            iteration++
            if (activeMillis - reported >= 15_000) {
                report("running", iteration, scenarios[scenario])
                reported = activeMillis
            }
        }
        report("completed", iteration, "complete")
    }

    private fun sampleText() = "Данные ${random.nextInt()} · " + "аΩ😀𐍈 ".repeat(1 + random.nextInt(700))

    private fun calendarRoundTrip(root: Path) {
        val month = YearMonth.of(1900 + random.nextInt(201), 1 + random.nextInt(12))
        val date = month.atDay(1 + random.nextInt(month.lengthOfMonth()))
        val timeZones = listOf("Europe/Moscow", "Europe/Berlin", "America/New_York", "Pacific/Auckland")
        val zone = ZoneId.of(timeZones[random.nextInt(timeZones.size)])
        val days = CalendarMath.grid(month)
        assertEquals(DayOfWeek.MONDAY, days.first().date.dayOfWeek)
        assertEquals((1..month.lengthOfMonth()).toList(), days.filter { it.inMonth }.map { it.date.dayOfMonth })
        assertTrue(days.zipWithNext().all { (left, right) -> left.date.plusDays(1) == right.date })
        assertEquals(date, taskEditorDate(null, date, date.plusDays(1), zone))
        val deadline = TaskDeadlineDto(date.atTime(LocalTime.of(23, 59)).atZone(zone).toInstant().toEpochMilli())
        val body = sampleText()
        val id = DesktopStore(root).use { store ->
            WorkspaceCommands(store).saveNote(null, null, null, true, "Датированная задача", body,
                deadline, dayKey = date.toEpochDay())
        }
        DesktopStore(root).use { store ->
            val note = store.current.notes.getValue(id)
            assertEquals(deadline, note.taskDeadline)
            assertEquals(date.toEpochDay(), note.dayKey)
            assertEquals(body, note.content)
        }
    }


    private fun calendarEditRoundTrip(root: Path) {
        val start = YearMonth.of(1901 + random.nextInt(198), 1 + random.nextInt(12)).atDay(14)
        val forward = start.plusDays(10).toEpochDay()
        val backward = start.minusDays(10).toEpochDay()
        val minute = random.nextInt(24 * 60)
        val time = LocalTime.of(minute / 60, minute % 60)
        val destinations = assertNotNull(weeklyCalendarCopies(start, start.plusWeeks(2), time))
        val task = random.nextBoolean()
        val body = sampleText()
        val id = DesktopStore(root).use { store ->
            val commands = WorkspaceCommands(store)
            val written = commands.saveNote(null, null, null, task, "Calendar entry", body, null,
                dayKey = start.toEpochDay().takeIf { random.nextBoolean() })
            val first = store.current.notes.getValue(written)
            commands.saveNote(first, null, null, task, first.title, body, null, dayKey = forward)
            val moved = store.current.notes.getValue(written)
            assertEquals(forward, moved.dayKey)
            commands.saveNote(moved, null, null, task, moved.title, body, null, dayKey = backward)
            val movedBack = store.current.notes.getValue(written)
            commands.saveNote(movedBack, null, null, task, movedBack.title, body, null, calendarCopies = destinations)
            assertEquals(movedBack, store.current.notes.getValue(written))
            written
        }
        DesktopStore(root).use { store ->
            val source = store.current.notes.getValue(id)
            val copies = store.current.notes.values.filter { it.syncId != id }.sortedBy { it.dayKey }
            assertEquals(backward, source.dayKey)
            assertEquals(destinations.map { it.day }, copies.map { it.dayKey })
            assertEquals(destinations.map { it.minute }, copies.map { it.calendarTime?.minute })
            assertTrue(copies.all { it.content == body && it.isTask == task })
        }
    }

    private suspend fun independentColumnMerge(root: Path) {
        val firstPath = root.resolve("first")
        val secondPath = root.resolve("second")
        val id = DesktopStore(firstPath).use { first ->
            DesktopStore(secondPath).use { second ->
                val local = WorkspaceCommands(first)
                val remote = WorkspaceCommands(second)
                val book = local.createNotebook("Independent columns")
                listOf("First", "Second", "Third").forEach { local.addColumn(book, null, it, null) }
                val original = board(first, book, null)
                val renamed = original.visibleColumns().last()
                DesktopSyncSource(second).applyChanges(DesktopSyncSource(first).getChangesSince(0))
                remote.editColumn(book, null, board(second, book, null).columns.getValue(renamed.id),
                    "Renamed", BoardColumnRole.SIGNED)
                val moved = original.visibleColumns().first().id
                local.orderColumn(book, null, original.columns.getValue(moved), 1)
                local.orderColumn(book, null, board(first, book, null).columns.getValue(moved), -1)
                val unchanged = board(first, book, null).columns.getValue(renamed.id)
                assertEquals(renamed, unchanged)
                val localChanges = DesktopSyncSource(first).getChangesSince(0)
                val peerChanges = DesktopSyncSource(second).getChangesSince(0)
                DesktopSyncSource(first).applyChanges(peerChanges)
                DesktopSyncSource(second).applyChanges(localChanges)
                assertEquals(board(first, book, null), board(second, book, null))
                book
            }
        }
        DesktopStore(firstPath).use { library ->
            val columns = board(library, id, null).visibleColumns()
            assertEquals(listOf("First", "Second", "Renamed"), columns.map { it.name })
            assertEquals(BoardColumnRole.SIGNED, columns.last().role)
        }
    }

    private suspend fun addAfterMaximumColumnRank(root: Path) {
        val book = uuid()
        val replica = uuid()
        val first = BoardColumn(uuid(), "First", 0, BoardRevision(1, replica))
        val last = BoardColumn("ffffffff-ffff-ffff-ffff-ffffffffffff", "Previous last", Long.MAX_VALUE, BoardRevision(2, replica))
        val imported = ObjectBoard().putColumn(first).putColumn(last)
        val notebook = NotebookDto(book, "Imported board", deleted = false, updatedAt = 1,
            boardPayload = BoardPayloads.encode(imported))
        DesktopStore(root).use { store ->
            val packet = SyncMessage.encode(SyncMessage.Changes(ChangeSet(notebooks = listOf(notebook))))
            val received = SyncMessage.decode(packet) as SyncMessage.Changes
            DesktopSyncSource(store).applyChanges(received.set)
            assertEquals(imported, board(store, book, null))
            WorkspaceCommands(store).addColumn(book, null, "New last", null)
        }
        DesktopStore(root).use { store ->
            val saved = board(store, book, null)
            assertEquals(listOf("First", "Previous last", "New last"), saved.visibleColumns().map { it.name })
            assertEquals(first, saved.columns.getValue(first.id))
        }
    }

    private fun boardRoundTrip(root: Path) {
        val snapshot = DesktopStore(root).use { store ->
            val commands = WorkspaceCommands(store)
            val book = commands.createNotebook("Работа")
            commands.setObjectMode(book, true)
            val first = commands.createObject(book, "Школа")
            val second = commands.createObject(book, "Склад")
            commands.addColumn(book, first, "Очередь", BoardColumnRole.QUEUE)
            commands.addColumn(book, second, "Очередь", BoardColumnRole.QUEUE)
            val queue = board(store, book, first).visibleColumns().single().id
            val destination = board(store, book, second).visibleColumns().single().id
            val cards = (1..(4 + random.nextInt(17))).map { index ->
                commands.saveNote(null, book, first, true, "Карточка $index", sampleText(), null, queue)
            }
            val moving = cards.last()
            val undo = assertNotNull(commands.move(book, first, moving, queue, QueueTarget.First))
            assertEquals(moving, board(store, book, first).orderedNoteIds(cards, queue).first())
            commands.undo(undo)
            assertEquals(cards, board(store, book, first).orderedNoteIds(cards, queue))
            val before = store.current.notes.getValue(moving)
            commands.assign(before, second)
            assertTrue(board(store, book, first).placements.getValue(moving).deleted)
            assertEquals(destination, board(store, book, second).visibleColumnId(moving))
            assertEquals(before, store.current.notes.getValue(moving))
            store.current
        }
        DesktopStore(root).use { assertEquals(snapshot, it.current) }
    }

    private suspend fun staleAcknowledgement(root: Path) {
        val snapshot = DesktopStore(root).use { store ->
            val commands = WorkspaceCommands(store)
            val id = commands.saveNote(null, null, null, false, "До обмена", sampleText(), null)
            val before = store.current.notes.getValue(id)
            val sent = DesktopSyncSource(store).getChangesSince(0).notes.single()
            assertEquals(before.updatedAt, sent.updatedAt)
            val body = "Новая правка · " + sampleText()
            commands.saveNote(before, null, null, false, "После обмена", body, null)
            val source = DesktopSyncSource(store)
            source.markAcknowledged(SyncAcknowledgements(notes = listOf(SyncVersion(id, sent.updatedAt))))
            assertTrue(id in store.current.dirtyNotes)
            assertFails { commands.saveNote(before, null, null, false, "Устаревший редактор", "", null) }
            assertEquals(body, store.current.notes.getValue(id).content)
            store.current
        }
        DesktopStore(root).use { assertEquals(snapshot, it.current) }
    }

    private fun backupRoundTrip(root: Path) {
        val library = root.resolve("library")
        val archive = root.resolve("fixture" + DesktopBackup.SUFFIX)
        val password = "Public synthetic backup password".toCharArray()
        val body = sampleText()
        val id = try {
            DesktopStore(library).use { store ->
                val commands = WorkspaceCommands(store)
                val initial = commands.saveNote(null, null, null, false, "В архиве", body, null)
                val backup = DesktopBackup(store)
                backup.save(archive, password)
                val transient = commands.saveNote(null, null, null, false, "После снимка", sampleText(), null)
                backup.restore(archive, password)
                assertTrue(transient !in store.current.notes)
                assertEquals(body, store.current.notes.getValue(initial).content)
                initial
            }
        } finally {
            password.fill('\u0000')
        }
        DesktopStore(library).use { assertEquals(body, it.current.notes.getValue(id).content) }
    }

    private suspend fun deadlineWire(root: Path) {
        val due = listOf(TaskDeadlines.MIN, TaskDeadlines.MAX, 0L, -1L)[random.nextInt(4)]
        val originalBody = sampleText()
        val id = DesktopStore(root).use { store ->
            val id = WorkspaceCommands(store).saveNote(null, null, null, true, "Deadline",
                originalBody, TaskDeadlineDto(due))
            val source = DesktopSyncSource(store)
            val sent = source.getChangesSince(0).notes.single()
            source.markSynced(ChangeSet(notes = listOf(sent)))
            val legacy = sent.copy(updatedAt = sent.updatedAt + 1, taskDeadline = null, title = "Legacy edit")
            val clear = legacy.copy(updatedAt = legacy.updatedAt + 1, taskDeadline = TaskDeadlineDto(null))
            for ((message, expected) in listOf(legacy to due, clear to null, legacy to null)) {
                val encoded = SyncMessage.encode(SyncMessage.Changes(ChangeSet(notes = listOf(message))))
                source.applyChanges((SyncMessage.decode(encoded) as SyncMessage.Changes).set)
                val stored = store.current.notes.getValue(id)
                assertEquals(expected, stored.taskDeadline?.at)
                assertEquals("Legacy edit", stored.title)
                assertEquals(originalBody, stored.content)
            }
            id
        }
        DesktopStore(root).use { store ->
            assertEquals(TaskDeadlineDto(null), store.current.notes.getValue(id).taskDeadline)
            assertEquals(originalBody, store.current.notes.getValue(id).content)
        }
    }

    private fun board(store: DesktopStore, book: String, id: String?) =
        (store.current.decodedBoard(book, id) as BoardPayload.Editable).board

    private fun report(status: String, iteration: Long, scenario: String) {
        println("WINDOWS_AUDIT status=$status utc=${Instant.now()} seed=$seed iterations=$iteration " +
            "cases=${cases.joinToString(",")} activeMillis=$activeMillis excludedMillis=$excludedMillis scenario=$scenario")
        System.out.flush()
    }
}
