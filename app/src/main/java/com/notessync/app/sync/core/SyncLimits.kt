package com.notessync.app.sync.core

import com.notessync.app.i18n.uiText
import com.notessync.app.sync.protocol.AttachmentDto
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.FrameTransport
import com.notessync.app.sync.protocol.MAX_ATTACHMENT_NAME_LENGTH
import com.notessync.app.sync.protocol.SyncMessage
import com.notessync.app.sync.protocol.attachmentDisplayName

internal object SyncLimits {
    const val LEGACY_ATTACHMENT_BYTES = 32L * 1024 * 1024
    const val ATTACHMENT_BYTES = 99_999_999L
    private val hash = Regex("[0-9a-f]{64}")
    fun attachment(meta: AttachmentDto) {
        require(FrameTransport.SAFE_ID.matches(meta.syncId) && meta.sizeBytes in 0..ATTACHMENT_BYTES && hash.matches(meta.sha256)) {
            "Invalid attachment metadata"
        }
        meta.displayName?.let { name ->
            require(name.length <= MAX_ATTACHMENT_NAME_LENGTH && attachmentDisplayName(name) == name) {
                "Invalid attachment name"
            }
        }
    }

    fun requiresFileAttachmentSupport(meta: AttachmentDto): Boolean =
        meta.sizeBytes > LEGACY_ATTACHMENT_BYTES || (meta.displayName != null &&
            !meta.mimeType.startsWith("image/", ignoreCase = true) && !meta.mimeType.startsWith("audio/", ignoreCase = true))

    fun changes(set: ChangeSet, seenAttachments: MutableSet<String> = HashSet(), supportsFileAttachments: Boolean = true) {
        set.workspace?.let(::validateWorkspaceChanges)
        for (book in set.notebooks) if (book.isDiary == true) {
            require(!book.deleted && book.isProtected && com.notessync.app.notes.diary.DiaryPrivacy.validCredentials(book.passwordHash, book.passwordSalt)) { "Invalid diary metadata" }
        }
        for (book in set.notebooks) book.boardPayload?.let {
            require(!book.deleted && book.isDiary != true) { "Invalid board owner" }
            com.notessync.app.notes.board.BoardPayloads.decode(it)
        }
        for (note in set.notes) if (note.diary == true) require(!note.notebookSyncId.isNullOrBlank()) { "Missing diary parent" }
        for (note in set.notes) note.calendarTime?.minute?.let {
            require(note.dayKey != null && it in 0 until 24 * 60) { "Invalid calendar time" }
        }
        for (note in set.notes) note.subtasks?.let { com.notessync.app.notes.subtasks.Subtasks.checked(it) }
        for (note in set.notes) note.drawingData?.let { com.notessync.app.notes.drawing.Drawings.decode(it) }
        for (note in set.notes) for (meta in note.attachments) {
            attachment(meta)
            if (!supportsFileAttachments && requiresFileAttachmentSupport(meta)) throw LegacyAttachmentPeerException()
            require(meta.noteSyncId == note.syncId && seenAttachments.add(meta.syncId)) { "Invalid attachment owner" }
        }
    }
}

internal fun fileAttachmentUpdateMessage(): String =
    uiText("Для синхронизации документов и файлов больше 32 МиБ обновите NoteLS на обоих устройствах")

internal class LegacyAttachmentPeerException : Exception(fileAttachmentUpdateMessage())

internal fun SyncMessage.Error.asSyncFailure(): Exception =
    if (fileAttachmentSupportRequired) LegacyAttachmentPeerException()
    else SyncException(uiText("Другая сторона: %1\$s", message))
