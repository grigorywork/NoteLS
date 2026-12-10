package com.notessync.app.sync.core

import com.notessync.app.i18n.uiText
import com.notessync.app.sync.crypto.SessionCrypto
import com.notessync.app.sync.protocol.AttachmentDto
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.FrameTransport
import com.notessync.app.sync.protocol.SyncMessage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal const val MAX_STREAMED_NOTES = 50_000
private const val MAX_STREAMED_ATTACHMENTS = 100_000
private const val MAX_STREAMED_BYTES = 2L * 1024 * 1024 * 1024
private const val MAX_STREAMED_FRAMES = 4_096
private const val STAGING_EXPIRY_MS = 24 * 60 * 60 * 1000L

private class ChangeStreamBudget(
    private val supportsFileAttachments: Boolean,
    private val attachmentIds: MutableSet<String> = HashSet()
) {
    private val noteIds = HashSet<String>()
    private var bytes = 0L
    private var frames = 0

    fun accept(changes: ChangeSet, frameBytes: Long) {
        bytes += frameBytes
        frames++
        require(bytes <= MAX_STREAMED_BYTES && frames <= MAX_STREAMED_FRAMES) { "Sync changes are too large" }
        for (note in changes.notes) {
            require(note.syncId.isNotBlank() && note.syncId.length <= 160 && noteIds.add(note.syncId)) {
                "Invalid or duplicate note identity"
            }
        }
        require(noteIds.size <= MAX_STREAMED_NOTES) { "Too many notes in sync snapshot" }
        SyncLimits.changes(changes, attachmentIds, supportsFileAttachments)
        require(attachmentIds.size <= MAX_STREAMED_ATTACHMENTS) { "Too many attachments in sync snapshot" }
    }
}

internal suspend fun sendStreamedChanges(
    transport: FrameTransport,
    source: StreamedChangesDataSource,
    since: Long,
    offered: MutableSet<String>,
    supportsFileAttachments: Boolean,
    active: () -> Unit
): SyncAcknowledgements {
    val budget = ChangeStreamBudget(supportsFileAttachments, offered)
    var notebooks: List<SyncVersion>? = null
    val notes = mutableListOf<SyncVersion>()
    val writer = ChangeBatchWriter(transport) { batch, bytes ->
        active()
        budget.accept(batch, bytes)
        batch.notes.mapTo(notes) { SyncVersion(it.syncId, it.updatedAt) }
    }
    source.visitChangesSince(since) { page ->
        if (notebooks == null) {
            active()
            require(page.notes.isEmpty()) { "Expected sync snapshot metadata" }
            val message = SyncMessage.Changes(page)
            budget.accept(page, SyncMessage.encode(message).size.toLong() + CHANGE_FRAME_OVERHEAD)
            transport.sendMessage(message)
            notebooks = page.notebooks.map { SyncVersion(it.syncId, it.updatedAt) }
        } else {
            require(page.notebooks.isEmpty() && page.workspace == null) { "Unexpected sync snapshot metadata" }
            writer.add(page.notes)
        }
    }
    writer.finish(allowEmpty = false)
    val headerVersions = checkNotNull(notebooks)
    transport.sendMessage(SyncMessage.ChangesDone)
    return SyncAcknowledgements(notes, headerVersions)
}

internal suspend fun receiveStreamedChanges(
    transport: FrameTransport,
    source: StreamedChangesDataSource,
    supportsFileAttachments: Boolean,
    readMessage: () -> SyncMessage,
    beforeApply: suspend () -> Unit,
    active: () -> Unit
): ApplyStats {
    val start = transport.bytesReceived.get()
    val first = when (val message = readMessage()) {
        is SyncMessage.Changes -> message
        is SyncMessage.Error -> throw message.asSyncFailure()
        else -> throw SyncException(uiText("Ожидался пакет изменений"))
    }
    require(first.set.notes.isEmpty()) { "Expected sync snapshot metadata" }
    val budget = ChangeStreamBudget(supportsFileAttachments)
    budget.accept(first.set, transport.bytesReceived.get() - start)
    val purges = HashSet<String>()
    val seed = ByteArray(32).also { SecureRandom().nextBytes(it) }
    val (encrypt, decrypt) = try {
        SessionCrypto.derive(seed, client = true) to SessionCrypto.derive(seed, client = false)
    } finally { seed.fill(0) }
    val file = changeStagingFile(source.changeStagingDirectory)
    try {
        var frames = 0
        file.outputStream().buffered().use { output ->
            val staging = FrameTransport(ByteArrayInputStream(byteArrayOf()), output, encrypt)
            // Validate every incoming frame before applying anything. Only encrypted pages go to disk.
            while (true) {
                currentCoroutineContext().ensureActive()
                active()
                val before = transport.bytesReceived.get()
                when (val message = readMessage()) {
                    SyncMessage.ChangesDone -> break
                    is SyncMessage.Changes -> {
                        val page = message.set
                        require(page.notes.isNotEmpty() && page.notebooks.isEmpty() && page.workspace == null) {
                            "Invalid sync note page"
                        }
                        budget.accept(page, transport.bytesReceived.get() - before)
                        for (note in page.notes) if (note.purged == true) purges.add(note.syncId)
                        staging.sendMessage(message)
                        frames++
                    }
                    is SyncMessage.Error -> throw message.asSyncFailure()
                    else -> throw SyncException(uiText("Синхронизация прервана"))
                }
            }
        }
        beforeApply()
        val metadata = source.applyChangePage(first.set, purges)
        val missing = ArrayList<AttachmentDto>(metadata.missingAttachments)
        var notes = metadata.appliedNotes
        var notebooks = metadata.appliedNotebooks
        var conflicts = metadata.conflicts
        file.inputStream().buffered().use { input ->
            val staging = FrameTransport(input, ByteArrayOutputStream(0), decrypt)
            repeat(frames) {
                currentCoroutineContext().ensureActive()
                active()
                val frame = staging.readFrame() as FrameTransport.Frame.Message
                val page = (frame.message as SyncMessage.Changes).set
                val applied = source.applyChangePage(page, purges)
                notes += applied.appliedNotes
                notebooks += applied.appliedNotebooks
                conflicts += applied.conflicts
                missing.addAll(applied.missingAttachments)
            }
        }
        return ApplyStats(notes, notebooks, conflicts, missing)
    } finally {
        file.delete()
    }
}

private fun changeStagingFile(directory: File): File {
    check(directory.isDirectory || directory.mkdirs()) { "Sync staging directory unavailable" }
    val cutoff = System.currentTimeMillis() - STAGING_EXPIRY_MS
    directory.listFiles()?.forEach { file ->
        if (file.name.startsWith("sync-changes-") && file.name.endsWith(".part") && file.lastModified() < cutoff) file.delete()
    }
    return File.createTempFile("sync-changes-", ".part", directory)
}
