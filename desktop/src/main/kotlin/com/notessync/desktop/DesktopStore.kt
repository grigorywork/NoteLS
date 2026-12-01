package com.notessync.desktop

import com.notessync.app.data.json.JsonDepth
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.sync.protocol.NotebookDto
import com.notessync.app.sync.protocol.WorkspaceChanges
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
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
    val version: Int = 1
)

internal fun uuid() = UUID.randomUUID().toString()

internal fun dataDirectory(): Path {
    val home = Path.of(System.getProperty("user.home"))
    val local = System.getenv("LOCALAPPDATA")?.takeIf(String::isNotBlank)?.let(Path::of)
        ?: home.resolve(".local").resolve("share")
    return local.resolve("NoteLS")
}

/** A process holds the directory lock for its lifetime. Only committed snapshots reach collectors. */
internal class DesktopStore(val directory: Path) : Closeable {
    private val lockChannel: FileChannel
    private val state: MutableStateFlow<Library>
    private var closed = false
    private val file = directory.resolve("library.json")
    val files: Path = directory.resolve("attachments")
    val library get() = state.asStateFlow()
    val current get() = state.value

    init {
        Files.createDirectories(directory)
        lockChannel = FileChannel.open(directory.resolve("library.lock"), CREATE, WRITE)
        try {
            check(lockChannel.tryLock() != null) { "NoteLS is already open for this data directory" }
            Files.createDirectories(files)
            val initial = if (Files.exists(file, NOFOLLOW_LINKS)) {
                require(Files.isRegularFile(file, NOFOLLOW_LINKS) && Files.size(file) in 1..MAX_LIBRARY_BYTES)
                json.decodeFromString(Library.serializer(), JsonDepth.bounded(Files.readString(file))).also {
                    require(it.version == 1 && UUID.fromString(it.deviceId).toString() == it.deviceId)
                    require(it.notebooks.all { (id, value) -> id == value.syncId })
                    require(it.notes.all { (id, value) -> id == value.syncId })
                }
            } else Library(uuid()).also(::persist)
            state = MutableStateFlow(initial)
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
            persist(after)
            state.value = after
        }
        return after
    }

    private fun persist(value: Library) {
        val temp = Files.createTempFile(directory, "library-", ".tmp")
        try {
            Files.newBufferedWriter(temp).use { it.write(json.encodeToString(Library.serializer(), value)) }
            require(Files.size(temp) <= MAX_LIBRARY_BYTES) { "NoteLS library is too large" }
            FileChannel.open(temp, WRITE).use { it.force(true) }
            Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    @Synchronized
    override fun close() {
        if (!closed) {
            closed = true
            lockChannel.close()
        }
    }

    companion object {
        private const val MAX_LIBRARY_BYTES = 192L * 1024 * 1024
        private val json = Json { encodeDefaults = true }
    }
}

internal fun nextTime(previous: Long): Long {
    require(previous < Long.MAX_VALUE)
    return maxOf(System.currentTimeMillis(), previous + 1)
}

internal fun NotebookDto.needsPassword() = isProtected || isDiary == true

internal fun NoteDto.hasPhoneEditorContent() =
    textFormat.isNotEmpty() || !tablesData.isNullOrEmpty() || !drawingData.isNullOrEmpty() ||
        subtasks?.isNotEmpty() == true || content.length > 200_000
