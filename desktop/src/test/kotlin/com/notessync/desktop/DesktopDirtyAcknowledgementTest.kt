package com.notessync.desktop

import com.notessync.app.sync.core.SyncAcknowledgements
import com.notessync.app.sync.core.SyncVersion
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.sql.DriverManager
import kotlin.test.assertEquals
import kotlin.test.assertSame

class DesktopDirtyAcknowledgementTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun flagOnlyUpdatesLeavePayloadsIntactAndMixedEditsStillPersist() {
        val directory = folder.newFolder().toPath()
        val database = "jdbc:sqlite:${directory.resolve("library.sqlite3")}"
        val acknowledged: String
        val newer: String
        val newlyDirty: String
        val before = DesktopStore(directory).use { store ->
            val commands = WorkspaceCommands(store)
            acknowledged = commands.saveNote(null, null, null, false, "Acknowledged", "".padEnd(24_000, 'a'), null)
            newer = commands.saveNote(null, null, null, false, "Newer edit", "Retained body", null)
            newlyDirty = commands.saveNote(null, null, null, false, "New flag", "Unchanged content", null)
            store.edit { it.copy(dirtyNotes = setOf(acknowledged, newer, "missing-before")) }
            DriverManager.getConnection(database).use { connection ->
                connection.createStatement().use { sql ->
                    sql.execute("CREATE TABLE note_update_events (field TEXT NOT NULL)")
                    for (field in listOf("payload", "dirty")) {
                        sql.execute("""CREATE TRIGGER observe_$field AFTER UPDATE OF $field ON library_rows
                            WHEN NEW.kind = 1 BEGIN INSERT INTO note_update_events VALUES ('$field'); END""")
                    }
                }
            }
            val snapshot = store.current
            runBlocking {
                DesktopSyncSource(store).markAcknowledged(SyncAcknowledgements(notes = listOf(
                    SyncVersion(acknowledged, snapshot.notes.getValue(acknowledged).updatedAt),
                    SyncVersion(newer, snapshot.notes.getValue(newer).updatedAt - 1),
                    SyncVersion("missing-before", 1))))
            }
            assertEquals(setOf(newer, "missing-before"), store.current.dirtyNotes)
            store.edit { it.copy(dirtyNotes = setOf(newer, newlyDirty, "missing-after")) }
            assertSame(snapshot.notes, store.current.notes)
            snapshot
        }

        DriverManager.getConnection(database).use { connection ->
            connection.createStatement().use { sql ->
                sql.executeQuery("SELECT field FROM note_update_events").use { events ->
                    assertEquals(listOf("dirty", "dirty"), buildList { while (events.next()) add(events.getString(1)) })
                }
            }
        }
        DesktopStore(directory).use { store ->
            assertEquals(before.notes, store.current.notes)
            assertEquals(setOf(newer, newlyDirty), store.current.dirtyNotes)
            store.edit { library ->
                val changed = library.notes.getValue(acknowledged).copy(content = "Mixed edit")
                library.copy(notes = library.notes + (acknowledged to changed), dirtyNotes = setOf(acknowledged, newer))
            }
        }
        DesktopStore(directory).use { store ->
            assertEquals("Mixed edit", store.current.notes.getValue(acknowledged).content)
            assertEquals(before.notes.getValue(newlyDirty), store.current.notes.getValue(newlyDirty))
            assertEquals(setOf(acknowledged, newer), store.current.dirtyNotes)
        }
    }
}
