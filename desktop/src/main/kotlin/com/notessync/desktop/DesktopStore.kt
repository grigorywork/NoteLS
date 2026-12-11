package com.notessync.desktop

import com.notessync.app.sync.core.SyncTransferGate

import com.notessync.app.sync.protocol.AttachmentDto
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.sync.protocol.NotebookDto
import com.notessync.app.sync.protocol.WorkspaceChanges
import com.sun.jna.Platform
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import java.io.Closeable
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.util.UUID

@Serializable
internal data class Library(
    val deviceId: String,
    val notebooks: Map<String, NotebookDto> = emptyMap(),
    val notes: Map<String, NoteDto> = emptyMap(),
    val workspace: WorkspaceChanges = WorkspaceChanges(),
    val dirtyNotes: Set<String> = emptySet(),
    val dark: Boolean = true,
    val version: Int = 1,
    val preferences: DesktopSettings? = null
) {
    val settings: DesktopSettings
        get() = preferences ?: DesktopSettings(theme = if (dark) ThemeMode.DARK else ThemeMode.LIGHT)
}

internal fun uuid() = UUID.randomUUID().toString()

internal fun dataDirectory(): Path {
    val home = Path.of(System.getProperty("user.home"))
    val local = if (Platform.isLinux()) {
        System.getenv("XDG_DATA_HOME")?.takeIf(String::isNotBlank)?.let(Path::of)?.takeIf(Path::isAbsolute)
    } else {
        System.getenv("LOCALAPPDATA")?.takeIf(String::isNotBlank)?.let(Path::of)
    } ?: home.resolve(".local").resolve("share")
    return local.resolve("NoteLS")
}

/** A process holds the directory lock for its lifetime. Only committed snapshots reach collectors. */
internal class DesktopStore(val directory: Path) : Closeable {
    val syncGate = SyncTransferGate { current.settings.autoSync }
    private val lockChannel: FileChannel
    private val database: DesktopDatabase
    private val state: MutableStateFlow<Library>
    private var closed = false
    val files: Path = directory.resolve("attachments")
    val library: kotlinx.coroutines.flow.StateFlow<Library>
    val current get() = state.value

    init {
        Files.createDirectories(directory)
        lockChannel = FileChannel.open(directory.resolve("library.lock"), CREATE, WRITE, NOFOLLOW_LINKS)
        try {
            check(lockChannel.tryLock() != null) { "NoteLS is already open for this data directory" }
            Files.createDirectories(files)
            require(Files.isDirectory(files, NOFOLLOW_LINKS))
            database = DesktopDatabase(directory)
            state = MutableStateFlow(database.initial)
            library = state.asStateFlow()
            cleanInterruptedWrites(database.initial)
        } catch (failure: Throwable) {
            lockChannel.close()
            throw failure
        }
    }

    @Synchronized
    fun edit(transform: (Library) -> Library): Library {
        check(!closed)
        val before = state.value
        val after = transform(before)
        if (after != before) {
            database.save(before, after)
            state.value = after
            removeUnreferenced(before, after)
        }
        return after
    }

    @Synchronized
    fun configureAutomaticBackup(profile: String, createdAt: Long) {
        check(!closed)
        val before = state.value
        val settings = before.settings
        val after = before.copy(preferences = settings.copy(
            autoBackupConfiguredAt = nextTime(settings.autoBackupConfiguredAt), lastAutoBackupAt = createdAt))
        database.save(before, after, backupProfile = profile)
        state.value = after
    }

    @Synchronized
    fun automaticBackupProfile(loadLegacy: () -> String): String {
        check(!closed)
        return database.readAutomaticBackupProfile() ?: loadLegacy().also(database::importAutomaticBackupProfile)
    }

    @Synchronized
    fun publishAttachment(meta: AttachmentDto, staged: Path, destination: Path) {
        check(!closed)
        require(staged.parent == files && destination.parent == files && destination.fileName.toString() == meta.sha256)
        if (state.value.notes[meta.noteSyncId]?.attachments?.contains(meta) == true) {
            Files.move(staged, destination, ATOMIC_MOVE, REPLACE_EXISTING)
        }
    }

    @Synchronized
    fun editWithAttachments(staged: List<StagedAttachment>, transform: (Library) -> Library): Library {
        check(!closed)
        val before = state.value
        val after = transform(before)
        val placements = mutableSetOf<String>()
        try {
            for ((file, meta) in staged) {
                require(file.parent == files && after.notes[meta.noteSyncId]?.attachments?.contains(meta) == true)
                val destination = files.resolve(meta.sha256)
                if (!destination.containsAttachment(meta)) {
                    Files.move(file, destination, ATOMIC_MOVE, REPLACE_EXISTING)
                    placements += meta.sha256
                }
            }
            return edit { after }
        } catch (failure: Throwable) {
            for (note in state.value.notes.values) for (meta in note.attachments) placements.remove(meta.sha256)
            placements.forEach { deleteOwned(files.resolve(it)) }
            throw failure
        }
    }

    private fun cleanInterruptedWrites(initial: Library) {
        runCatching {
            val live = initial.notes.values.flatMap { it.attachments }.mapTo(hashSetOf()) { it.sha256 }
            Files.list(files).use { items ->
                items.forEach { path ->
                    val name = path.fileName.toString()
                    if (INCOMING_TEMP.matches(name) || (BLOB.matches(name) && name !in live)) deleteOwned(path)
                }
            }
            Files.list(directory).use { items ->
                items.filter { LEGACY_TEMP.matches(it.fileName.toString()) }.forEach(::deleteOwned)
            }
            val audioDrafts = directory.resolve(AUDIO_DRAFT_DIRECTORY)
            if (Files.isDirectory(audioDrafts, NOFOLLOW_LINKS)) Files.list(audioDrafts).use { items ->
                items.filter { audioDraftName.matches(it.fileName.toString()) }.forEach(::deleteOwned)
            }
        }
    }

    private fun removeUnreferenced(before: Library, after: Library) {
        if (before.notes === after.notes) return
        val removed = before.notes.values.asSequence().filter { it.attachments.isNotEmpty() &&
            it.attachments != after.notes[it.syncId]?.attachments }
            .flatMap { it.attachments.asSequence() }.mapTo(hashSetOf()) { it.sha256 }
        if (removed.isEmpty()) return
        for (note in after.notes.values) for (meta in note.attachments) removed.remove(meta.sha256)
        removed.filter(BLOB::matches).forEach { deleteOwned(files.resolve(it)) }
    }

    private fun deleteOwned(path: Path) {
        if (Files.isRegularFile(path, NOFOLLOW_LINKS)) runCatching { Files.deleteIfExists(path) }
    }

    @Synchronized
    override fun close() {
        if (!closed) {
            closed = true
            try { database.close() } finally { lockChannel.close() }
        }
    }

    companion object {
        private val BLOB = Regex("[0-9a-f]{64}")
        private val INCOMING_TEMP = Regex("incoming-[0-9]+\\.tmp")
        private val LEGACY_TEMP = Regex("library-[0-9]+\\.tmp")
    }
}

internal fun nextTime(previous: Long): Long {
    require(previous < Long.MAX_VALUE)
    return maxOf(System.currentTimeMillis(), previous + 1)
}

internal fun NotebookDto.needsPassword() = isProtected || isDiary == true
