package com.notessync.desktop

import com.notessync.app.data.json.JsonDepth
import com.notessync.app.sync.core.Hashing
import com.notessync.app.sync.protocol.BoardTemplateDto
import com.notessync.app.sync.protocol.NotebookDto
import com.notessync.app.sync.protocol.NotebookWorkspaceDto
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.sync.protocol.WorkspaceChanges
import com.notessync.appearance.AppColorPreset
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.util.UUID

/** Durable row-level storage. Large unchanged bodies never enter an edit transaction. */
internal class DesktopDatabase(directory: Path) : Closeable {
    private val legacy = directory.resolve("library.json")
    private val dbFile = directory.resolve("library.sqlite3")
    private val connection: Connection
    val initial: Library

    init {
        val exists = Files.exists(dbFile, NOFOLLOW_LINKS)
        require(!exists || Files.isRegularFile(dbFile, NOFOLLOW_LINKS))
        Class.forName("org.sqlite.JDBC")
        connection = DriverManager.getConnection("jdbc:sqlite:$dbFile")
        try {
            statement("PRAGMA journal_mode = DELETE")
            statement("PRAGMA synchronous = FULL")
            statement("PRAGMA secure_delete = ON")
            val pageSize = connection.createStatement().use { query ->
                query.executeQuery("PRAGMA page_size").use { row ->
                    check(row.next())
                    row.getLong(1)
                }
            }
            statement("PRAGMA max_page_count = ${MAX_DATABASE_BYTES / pageSize}")
            statement("CREATE TABLE IF NOT EXISTS desktop_preferences (id INTEGER PRIMARY KEY CHECK(id = 1), payload TEXT NOT NULL)")
            // Keep the preset outside the preferences JSON, which older builds decode strictly.
            statement("CREATE TABLE IF NOT EXISTS desktop_appearance (id INTEGER PRIMARY KEY CHECK(id = 1), color_preset TEXT NOT NULL)")
            statement("CREATE TABLE IF NOT EXISTS desktop_backup_protection (id INTEGER PRIMARY KEY CHECK(id = 1), profile TEXT NOT NULL)")
            initial = when (schemaVersion()) {
                0 -> {
                    val old = readLegacy()
                    val library = old?.first ?: Library(uuid(), preferences = DesktopSettings())
                    transaction {
                        statement("""
                            CREATE TABLE library_rows (
                                kind INTEGER NOT NULL,
                                id TEXT NOT NULL,
                                payload TEXT NOT NULL,
                                dirty INTEGER NOT NULL DEFAULT 0,
                                PRIMARY KEY (kind, id)
                            ) WITHOUT ROWID
                        """.trimIndent())
                        statement("PRAGMA user_version = 1")
                        insertHeader(library, old?.second)
                        library.preferences?.let(::writePreferences)
                        persistRows(Library(library.deviceId), library)
                    }
                    val migrated = old?.second
                    if (migrated != null) removeMigratedLegacy(migrated)
                    library
                }
                1 -> load()
                else -> error("Unsupported NoteLS library")
            }
        } catch (failure: Throwable) {
            connection.close()
            throw failure
        }
    }

    fun save(before: Library, after: Library, backupProfile: String? = null) = transaction {
        check(before.deviceId == after.deviceId && before.version == after.version)
        if (before.dark != after.dark) {
            val header = readHeader().copy(dark = after.dark)
            writeOne(HEADER, "settings", json.encodeToString(Header.serializer(), header))
        }
        if (before.preferences != after.preferences) {
            val settings = after.preferences
            if (settings == null) statement("DELETE FROM desktop_preferences WHERE id = 1")
            else writePreferences(settings)
            writeAppearance(settings?.appColorPreset ?: AppColorPreset.DEFAULT)
        }
        backupProfile?.let(::writeAutomaticBackupProfile)
        persistRows(before, after)
    }

    fun readAutomaticBackupProfile(): String? = connection.createStatement().use { query ->
        query.executeQuery("SELECT profile FROM desktop_backup_protection WHERE id = 1").use {
            if (it.next()) it.getString(1) else null
        }
    }

    fun importAutomaticBackupProfile(profile: String) = transaction { writeAutomaticBackupProfile(profile) }

    private fun writeAutomaticBackupProfile(profile: String) {
        connection.prepareStatement("INSERT OR REPLACE INTO desktop_backup_protection (id,profile) VALUES (1,?)").use {
            it.setString(1, profile)
            it.executeUpdate()
        }
    }

    private fun persistRows(before: Library, after: Library) {
        if (before.notes !== after.notes) {
            persist(NOTE, NoteDto.serializer(), before.notes, after.notes, before.dirtyNotes, after.dirtyNotes)
        } else if (before.dirtyNotes != after.dirtyNotes) {
            persistNoteFlags(after.notes.keys, before.dirtyNotes, after.dirtyNotes)
        }
        persist(BOOK, NotebookDto.serializer(), before.notebooks, after.notebooks)
        if (before.workspace.notebooks !== after.workspace.notebooks) {
            persist(PROJECT, NotebookWorkspaceDto.serializer(),
                before.workspace.notebooks.associateBy { it.notebookSyncId },
                after.workspace.notebooks.associateBy { it.notebookSyncId })
        }
        if (before.workspace.templates !== after.workspace.templates) {
            persist(TEMPLATE, BoardTemplateDto.serializer(),
                before.workspace.templates.associateBy { it.id }, after.workspace.templates.associateBy { it.id })
        }
    }

    private fun persistNoteFlags(notes: Set<String>, oldDirty: Set<String>, dirty: Set<String>) {
        connection.prepareStatement("UPDATE library_rows SET dirty = ? WHERE kind = $NOTE AND id = ?").use { update ->
            for (id in oldDirty.asSequence() + dirty.asSequence()) {
                val isDirty = id in dirty
                if (isDirty == (id in oldDirty) || id !in notes) continue
                update.setInt(1, if (isDirty) 1 else 0)
                update.setString(2, id)
                update.addBatch()
            }
            update.executeBatch()
        }
    }

    private fun <T> persist(kind: Int, serializer: KSerializer<T>, before: Map<String, T>, after: Map<String, T>,
        oldDirty: Set<String> = emptySet(), dirty: Set<String> = emptySet()) {
        if (before === after && oldDirty == dirty) return
        connection.prepareStatement("DELETE FROM library_rows WHERE kind = ? AND id = ?").use { delete ->
            before.keys.asSequence().filterNot(after::containsKey).forEach { id ->
                delete.setInt(1, kind)
                delete.setString(2, id)
                delete.addBatch()
            }
            delete.executeBatch()
        }
        connection.prepareStatement(UPSERT).use { write ->
            for ((id, item) in after) {
                val flagged = id in dirty
                if (before[id] == item && flagged == (id in oldDirty)) continue
                write.setInt(1, kind)
                write.setString(2, id)
                write.setString(3, json.encodeToString(serializer, item))
                write.setInt(4, if (flagged) 1 else 0)
                write.addBatch()
            }
            write.executeBatch()
        }
    }

    private fun load(): Library {
        val header = readHeader()
        require(UUID.fromString(header.deviceId).toString() == header.deviceId)
        val notes = linkedMapOf<String, NoteDto>()
        val books = linkedMapOf<String, NotebookDto>()
        val projects = mutableListOf<NotebookWorkspaceDto>()
        val templates = mutableListOf<BoardTemplateDto>()
        val dirty = hashSetOf<String>()
        connection.prepareStatement("SELECT kind, id, payload, dirty FROM library_rows WHERE kind <> 0 ORDER BY kind, id").use { query ->
            query.executeQuery().use { rows ->
                while (rows.next()) {
                    val id = rows.getString(2)
                    val value = JsonDepth.bounded(rows.getString(3))
                    when (rows.getInt(1)) {
                        NOTE -> {
                            val note = json.decodeFromString(NoteDto.serializer(), value)
                            require(note.syncId == id)
                            notes[id] = note
                            if (rows.getInt(4) == 1) dirty.add(id)
                        }
                        BOOK -> books[id] = json.decodeFromString(NotebookDto.serializer(), value)
                            .also { require(it.syncId == id) }
                        PROJECT -> projects.add(json.decodeFromString(NotebookWorkspaceDto.serializer(), value)
                            .also { require(it.notebookSyncId == id) })
                        TEMPLATE -> templates.add(json.decodeFromString(BoardTemplateDto.serializer(), value)
                            .also { require(it.id == id) })
                        else -> error("Unsupported NoteLS data")
                    }
                }
            }
        }
        header.legacySha?.let(::removeMigratedLegacy)
        return Library(header.deviceId, books, notes, WorkspaceChanges(projects, templates), dirty, header.dark,
            preferences = readPreferences())
    }

    private fun readPreferences(): DesktopSettings? {
        val settings = connection.createStatement().use { query ->
            query.executeQuery("SELECT payload FROM desktop_preferences WHERE id = 1").use {
                if (!it.next()) return null
                json.decodeFromString(DesktopSettings.serializer(), JsonDepth.bounded(it.getString(1)))
            }
        }
        val preset = connection.createStatement().use { query ->
            query.executeQuery("SELECT color_preset FROM desktop_appearance WHERE id = 1").use {
                if (it.next()) it.getString(1) else null
            }
        }
        return settings.copy(colorPreset = preset ?: AppColorPreset.DEFAULT.name)
    }

    private fun writePreferences(settings: DesktopSettings) {
        connection.prepareStatement("INSERT OR REPLACE INTO desktop_preferences (id,payload) VALUES (1,?)").use {
            it.setString(1, json.encodeToString(DesktopSettings.serializer(), settings))
            it.executeUpdate()
        }
    }

    private fun writeAppearance(preset: AppColorPreset) {
        if (preset == AppColorPreset.DEFAULT) {
            statement("DELETE FROM desktop_appearance WHERE id = 1")
            return
        }
        connection.prepareStatement("INSERT OR REPLACE INTO desktop_appearance (id,color_preset) VALUES (1,?)").use {
            it.setString(1, preset.name)
            it.executeUpdate()
        }
    }

    private fun insertHeader(library: Library, legacySha: String?) {
        val header = Header(library.deviceId, library.dark, legacySha)
        writeOne(HEADER, "settings", json.encodeToString(Header.serializer(), header))
    }

    private fun writeOne(kind: Int, id: String, payload: String) {
        connection.prepareStatement(UPSERT).use {
            it.setInt(1, kind)
            it.setString(2, id)
            it.setString(3, payload)
            it.setInt(4, 0)
            it.executeUpdate()
        }
    }

    private fun readHeader(): Header = connection.createStatement().use { query ->
        query.executeQuery("SELECT payload FROM library_rows WHERE kind = 0 AND id = 'settings'").use {
            check(it.next()) { "Missing NoteLS library identity" }
            json.decodeFromString(Header.serializer(), JsonDepth.bounded(it.getString(1)))
        }
    }

    private fun readLegacy(): Pair<Library, String>? {
        if (!Files.exists(legacy, NOFOLLOW_LINKS)) return null
        require(Files.isRegularFile(legacy, NOFOLLOW_LINKS) && Files.size(legacy) in 1..MAX_LEGACY_BYTES)
        val bytes = Files.readAllBytes(legacy)
        val library = json.decodeFromString(Library.serializer(), JsonDepth.bounded(bytes.decodeToString(throwOnInvalidSequence = true)))
        require(library.version == 1 && UUID.fromString(library.deviceId).toString() == library.deviceId &&
            library.notebooks.all { (id, value) -> id == value.syncId } &&
            library.notes.all { (id, value) -> id == value.syncId })
        return library to Hashing.sha256Hex(bytes)
    }

    private fun removeMigratedLegacy(hash: String) {
        if (Files.isRegularFile(legacy, NOFOLLOW_LINKS) && Files.size(legacy) <= MAX_LEGACY_BYTES) {
            runCatching {
                if (Files.newInputStream(legacy).use { Hashing.sha256Hex(it, MAX_LEGACY_BYTES) } == hash) {
                    Files.delete(legacy)
                }
            }
        }
    }

    private fun schemaVersion() = connection.createStatement().use { query ->
        query.executeQuery("PRAGMA user_version").use { check(it.next()); it.getInt(1) }
    }

    private fun statement(sql: String) { connection.createStatement().use { it.execute(sql) } }

    private fun transaction(block: () -> Unit) {
        connection.autoCommit = false
        try {
            block()
            connection.commit()
        } catch (failure: Throwable) {
            try { connection.rollback() } catch (rollback: Throwable) { failure.addSuppressed(rollback) }
            throw failure
        } finally {
            connection.autoCommit = true
        }
    }

    override fun close() = connection.close()

    @Serializable
    private data class Header(val deviceId: String, val dark: Boolean, val legacySha: String? = null)

    private companion object {
        const val MAX_LEGACY_BYTES = 192L * 1024 * 1024
        const val MAX_DATABASE_BYTES = 3L * 1024 * 1024 * 1024
        const val HEADER = 0
        const val NOTE = 1
        const val BOOK = 2
        const val PROJECT = 3
        const val TEMPLATE = 4
        const val UPSERT = """INSERT INTO library_rows(kind,id,payload,dirty) VALUES(?,?,?,?)
            ON CONFLICT(kind,id) DO UPDATE SET payload=excluded.payload, dirty=excluded.dirty"""
        val json = Json { encodeDefaults = true }
    }
}
