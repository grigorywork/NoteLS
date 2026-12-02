package com.notessync.app.sync.core

import com.notessync.app.sync.crypto.SessionCrypto
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.FrameTransport
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.sync.protocol.SyncMessage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val TARGET_PAYLOAD_BYTES = 4 * 1024 * 1024
private const val FRAME_OVERHEAD = FrameTransport.HEADER_BYTES + SessionCrypto.OVERHEAD
internal const val MAX_BATCHED_CHANGES_BYTES = 64L * 1024 * 1024
internal const val MAX_CHANGE_BATCHES = 256

/** Book and workspace metadata travel in the first frame; note order stays unchanged. */
internal suspend fun sendBatchedChanges(transport: FrameTransport, changes: ChangeSet) {
    val context = currentCoroutineContext()
    val empty = ChangeSet()
    val emptyBytes = SyncMessage.encode(SyncMessage.Changes(empty)).size.toLong()
    var metadata = if (changes.notebooks.isEmpty() && changes.workspace == null) empty else changes.copy(notes = emptyList())
    var payloadBytes = if (metadata === empty) emptyBytes else SyncMessage.encode(SyncMessage.Changes(metadata)).size.toLong()
    val notes = mutableListOf<NoteDto>()
    var sentBytes = 0L
    var batches = 0

    fun sendBatch() {
        context.ensureActive()
        require(payloadBytes + SessionCrypto.OVERHEAD <= FrameTransport.MAX_FRAME_BYTES) { "Sync change frame is too large" }
        sentBytes += payloadBytes + FRAME_OVERHEAD
        batches += 1
        require(sentBytes <= MAX_BATCHED_CHANGES_BYTES && batches <= MAX_CHANGE_BATCHES) { "Sync changes are too large" }
        transport.sendMessage(SyncMessage.Changes(metadata.copy(notes = notes)))
    }

    for (note in changes.notes) {
        context.ensureActive()
        val noteBytes = SyncMessage.json.encodeToString(NoteDto.serializer(), note).encodeToByteArray().size
        val comma = if (notes.isEmpty()) 0 else 1
        if ((metadata !== empty || notes.isNotEmpty()) && payloadBytes + noteBytes + comma > TARGET_PAYLOAD_BYTES) {
            sendBatch()
            metadata = empty
            payloadBytes = emptyBytes
            notes.clear()
        }
        payloadBytes += noteBytes + if (notes.isEmpty()) 0 else 1
        notes.add(note)
    }
    sendBatch()
}
