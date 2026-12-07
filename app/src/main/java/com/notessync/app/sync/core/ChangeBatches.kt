package com.notessync.app.sync.core

import com.notessync.app.sync.crypto.SessionCrypto
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.FrameTransport
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.sync.protocol.SyncMessage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val TARGET_PAYLOAD_BYTES = 4 * 1024 * 1024
internal const val CHANGE_FRAME_OVERHEAD = FrameTransport.HEADER_BYTES + SessionCrypto.OVERHEAD
internal const val MAX_BATCHED_CHANGES_BYTES = 64L * 1024 * 1024
internal const val MAX_CHANGE_BATCHES = 256

/** Book and workspace metadata travel in the first frame; note order stays unchanged. */
internal suspend fun sendBatchedChanges(transport: FrameTransport, changes: ChangeSet) {
    var sentBytes = 0L
    var batches = 0
    val writer = ChangeBatchWriter(transport, changes.copy(notes = emptyList())) { _, frameBytes ->
        sentBytes += frameBytes
        batches += 1
        require(sentBytes <= MAX_BATCHED_CHANGES_BYTES && batches <= MAX_CHANGE_BATCHES) { "Sync changes are too large" }
    }
    writer.add(changes.notes)
    writer.finish()
}

/** Only this frame builder and the current data-source page retain full note bodies. */
internal class ChangeBatchWriter(
    private val transport: FrameTransport,
    private var metadata: ChangeSet = ChangeSet(),
    private val beforeSend: (ChangeSet, Long) -> Unit
) {
    private val empty = ChangeSet()
    private val emptyBytes = SyncMessage.encode(SyncMessage.Changes(empty)).size.toLong()
    private var payloadBytes = if (metadata == empty) emptyBytes else
        SyncMessage.encode(SyncMessage.Changes(metadata)).size.toLong()
    private val notes = mutableListOf<NoteDto>()

    suspend fun add(page: List<NoteDto>) {
        val context = currentCoroutineContext()
        for (note in page) {
            context.ensureActive()
            val noteBytes = SyncMessage.json.encodeToString(NoteDto.serializer(), note).encodeToByteArray().size
            val comma = if (notes.isEmpty()) 0 else 1
            if ((metadata != empty || notes.isNotEmpty()) && payloadBytes + noteBytes + comma > TARGET_PAYLOAD_BYTES) flush()
            payloadBytes += noteBytes + if (notes.isEmpty()) 0 else 1
            notes.add(note)
        }
    }

    suspend fun finish(allowEmpty: Boolean = true) {
        if (allowEmpty || notes.isNotEmpty() || metadata != empty) flush()
    }

    private suspend fun flush() {
        currentCoroutineContext().ensureActive()
        require(payloadBytes + SessionCrypto.OVERHEAD <= FrameTransport.MAX_FRAME_BYTES) { "Sync change frame is too large" }
        val batch = metadata.copy(notes = notes)
        beforeSend(batch, payloadBytes + CHANGE_FRAME_OVERHEAD)
        transport.sendMessage(SyncMessage.Changes(batch))
        notes.clear()
        metadata = empty
        payloadBytes = emptyBytes
    }
}
