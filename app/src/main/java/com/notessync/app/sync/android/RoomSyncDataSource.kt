package com.notessync.app.sync.android

import com.notessync.app.i18n.uiText

import android.content.Context
import androidx.room.withTransaction
import com.notessync.app.notes.actions.NoteActions
import com.notessync.app.reminders.AlarmReconciler
import com.notessync.app.notes.photos.PhotoDisplaySize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import com.notessync.app.data.attachments.PhotoFileWriter
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.dao.SyncNotePageKey
import com.notessync.app.data.local.dao.SyncNoteRow
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NoteTagCrossRef
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.entity.TagEntity
import com.notessync.app.data.local.entity.expectedDigest
import com.notessync.app.security.ProtectionSession
import com.notessync.app.sync.core.ApplyStats
import com.notessync.app.sync.core.ConflictResolver
import com.notessync.app.sync.core.Hashing
import com.notessync.app.sync.core.MAX_STREAMED_NOTES
import com.notessync.app.sync.core.StreamedChangesDataSource
import com.notessync.app.sync.core.SyncDataSource
import com.notessync.app.sync.core.SyncLimits
import com.notessync.app.sync.protocol.AttachmentDto
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.data.local.entity.ObjectBoardEntity
import com.notessync.app.notes.board.BoardPayloads
import com.notessync.app.sync.protocol.NotebookDto
import com.notessync.app.sync.protocol.attachmentDisplayName
import com.notessync.app.sync.core.StreamingSyncDataSource
import com.notessync.app.sync.core.SyncAttachmentSource
import com.notessync.app.sync.core.SyncAttachmentSink
import com.notessync.app.sync.core.VerifiedAttachmentSink
import java.io.BufferedOutputStream
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.File
import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference
import java.util.UUID

/** Реализация [SyncDataSource] поверх Room и файлового хранилища вложений. */
class RoomSyncDataSource(
    private val context: Context,
    private val db: AppDatabase,
    private val attachmentDigest: suspend (File) -> String = { file ->
        val work = currentCoroutineContext()
        file.inputStream().use { Hashing.sha256Hex(it, SyncLimits.ATTACHMENT_BYTES) { work.ensureActive() } }
    }
) : StreamingSyncDataSource, StreamedChangesDataSource {

    private val attachmentsDir = File(context.filesDir, "attachments")
    private val incomingDir = File(attachmentsDir, ".sync-incoming")
    private val sweptIncoming = java.util.concurrent.atomic.AtomicBoolean(false)
    // A queued retry keeps its authorization until its descriptor is released by the session.
    private val releasedRetries = ReferenceQueue<AttachmentDto>()
    private val retainedRetries = HashMap<RetryKey, AttachmentEntity>()
    override val changeStagingDirectory = File(context.cacheDir, "sync-changes")

    private data class CapturedNote(val note: NoteEntity, val notebook: String?, val tags: List<String>,
        val files: List<AttachmentEntity>, val diary: Boolean, val subtasks: List<com.notessync.app.notes.subtasks.Subtask>,
        val drawing: String)

    private class RetryKey(meta: AttachmentDto, queue: ReferenceQueue<AttachmentDto>? = null) :
        WeakReference<AttachmentDto>(meta, queue) {
        private val identity = System.identityHashCode(meta)
        override fun hashCode(): Int = identity
        override fun equals(other: Any?): Boolean =
            this === other || (other is RetryKey && get()?.let { it === other.get() } == true)
    }

    private fun retainedRetry(meta: AttachmentDto, row: AttachmentEntity? = null): AttachmentEntity? =
        synchronized(retainedRetries) {
            while (true) retainedRetries.remove(releasedRetries.poll() as? RetryKey ?: break)
            if (row == null) retainedRetries[RetryKey(meta)] else retainedRetries.put(RetryKey(meta, releasedRetries), row)
        }

    override suspend fun ensureSyncIds() {
        synchronized(retainedRetries) { retainedRetries.clear() }
        // UPDATE preserves dependent rows; INSERT OR REPLACE would cascade-delete attachments/tags.
        assignMissingIds({ db.noteDao().idsWithoutSyncId() }) { id ->
            db.noteDao().assignSyncId(id, UUID.randomUUID().toString(), System.currentTimeMillis())
        }
        assignMissingIds({ db.notebookDao().idsWithoutSyncId() }) { id ->
            db.notebookDao().assignSyncId(id, UUID.randomUUID().toString(), System.currentTimeMillis())
        }
        assignMissingIds({ db.attachmentDao().idsWithoutSyncId() }) { id ->
            db.withTransaction {
                if (db.attachmentDao().assignSyncId(id, UUID.randomUUID().toString()) != 0) {
                    db.attachmentDao().markParentIdentityChanged(id, System.currentTimeMillis())
                }
            }
        }
    }

    override suspend fun requiresFileAttachmentSupport(): Boolean =
        db.attachmentDao().requiresFileAttachmentSupport(SyncLimits.LEGACY_ATTACHMENT_BYTES)

    private suspend fun assignMissingIds(load: suspend () -> List<Long>, assign: suspend (Long) -> Unit) {
        while (true) {
            currentCoroutineContext().ensureActive()
            val ids = load()
            if (ids.isEmpty()) return
            for (id in ids) { currentCoroutineContext().ensureActive(); assign(id) }
        }
    }

    override suspend fun getChangesSince(since: Long): ChangeSet = withContext(Dispatchers.IO) {
        val (header, captured) = db.withTransaction {
            val rows = db.noteDao().getSyncSnapshotSince(since)
            val diaryParents = rows.mapNotNull { row ->
                row.note.notebookId?.takeIf { row.linkedNotebookDiary }?.let { it to row.linkedNotebookSyncId }
            }.toMap()
            captureHeader(since, diaryParents) to rows.chunked(200).flatMap { captureNotes(it) }
        }
        header.copy(notes = transportNotes(captured))
    }

    override suspend fun visitChangesSince(since: Long, emit: suspend (ChangeSet) -> Unit): Unit = withContext(Dispatchers.IO) {
        val (header, keys) = db.withTransaction {
            val keys = db.noteDao().getSyncPageKeys(since, MAX_STREAMED_NOTES + 1)
            require(keys.size <= MAX_STREAMED_NOTES) { "Too many notes in sync snapshot" }
            val diaryParents = keys.mapNotNull { key ->
                key.notebookId?.takeIf { key.linkedNotebookDiary }?.let { it to key.linkedNotebookSyncId }
            }.toMap()
            captureHeader(since, diaryParents) to keys
        }
        emit(header)
        val page = ArrayList<SyncNotePageKey>(32)
        var textBytes = 0L
        for (key in keys) {
            if (page.isNotEmpty() && (page.size == 32 || textBytes + key.textBytes > 2 * 1024 * 1024)) {
                emit(readPage(page))
                page.clear()
                textBytes = 0
            }
            page.add(key)
            textBytes += key.textBytes
        }
        if (page.isNotEmpty()) emit(readPage(page))
    }

    private suspend fun readPage(keys: List<SyncNotePageKey>): ChangeSet {
        currentCoroutineContext().ensureActive()
        val byId = keys.associateBy { it.id }
        val captured = db.withTransaction {
            val rows = db.noteDao().getSyncSnapshotByIds(keys.map { it.id })
            // A later edit is sent on the next exchange and must not be acknowledged by this one.
            captureNotes(rows.filter { row ->
                val key = byId.getValue(row.note.id)
                row.note.updatedAt == key.updatedAt && row.note.notebookId == key.notebookId &&
                    row.linkedNotebookSyncId == key.linkedNotebookSyncId && row.linkedNotebookDiary == key.linkedNotebookDiary
            })
        }
        return ChangeSet(notes = transportNotes(captured))
    }

    private suspend fun captureHeader(since: Long, diaryParents: Map<Long, String?>): ChangeSet {
        val workspace = db.workspaceSyncDao().snapshot(since)
        val notebooks = workspace.mapNotNullTo(mutableListOf()) { it.notebook?.toDto(it.payload) }
        val capturedBooks = notebooks.mapTo(hashSetOf()) { it.syncId }
        for (ids in diaryParents.filterValues { it !in capturedBooks }.keys.chunked(200)) {
            notebooks.addAll(db.notebookDao().getByIds(ids).map { it.toDto() })
        }
        return ChangeSet(notebooks = notebooks, workspace = captureWorkspaceChanges(workspace))
    }

    private suspend fun captureNotes(rows: List<SyncNoteRow>): List<CapturedNote> {
        if (rows.isEmpty()) return emptyList()
        val ids = rows.map { it.note.id }
        val files = db.attachmentDao().getForSyncNotes(ids).groupBy { it.noteId }
        val tags = db.tagDao().getForSyncNotes(ids).groupBy { it.noteId }
        val children = db.subtaskDao().getForNotes(ids).groupBy { it.noteId }
        return rows.map { row ->
            val id = row.note.id
            CapturedNote(row.note, row.linkedNotebookSyncId, tags[id].orEmpty().map { it.name }, files[id].orEmpty(),
                row.linkedNotebookDiary, children[id].orEmpty().map { it.item() }, row.linkedDrawingData)
        }
    }

    private suspend fun transportNotes(captured: List<CapturedNote>): List<NoteDto> =
        captured.mapNotNull { row ->
            currentCoroutineContext().ensureActive()
            val files = if (row.note.isPurged) emptyList() else row.files.mapNotNull { it.toDto(row.note.syncId) }
            // A missing payload is not an attachment removal. Do not offer or acknowledge a partial note.
            if (!row.note.isPurged && files.size != row.files.size) null
            else row.note.toDto(row.notebook, row.tags, files, row.diary, row.subtasks, row.drawing)
        }

    override suspend fun applyChanges(changes: ChangeSet): ApplyStats =
        applyChangePage(changes, changes.notes.filter { it.purged == true }.mapTo(hashSetOf()) { it.syncId })

    override suspend fun applyChangePage(changes: ChangeSet, snapshotPurges: Set<String>): ApplyStats = withContext(Dispatchers.IO) {
        SyncLimits.changes(changes)
        val appliedNotebooks = linkedSetOf<String>()
        var appliedNotes = 0
        var conflicts = 0

        val discardedFiles = mutableListOf<String>()
        val changedAlarms = linkedSetOf<Long>()
        var recoveryMarked = false
        try {
            for (dto in changes.notebooks) syncTransaction {
                val local = db.notebookDao().getBySyncId(dto.syncId)
                var owner = local
                var notebookChanged = false
                if (local == null || dto.updatedAt > local.updatedAt) {
                    val diary = local?.isDiary == true || dto.isDiary == true
                    val validPassword = dto.isProtected && com.notessync.app.notes.diary.DiaryPrivacy.validCredentials(dto.passwordHash, dto.passwordSalt)
                    val corrected = local?.isDiary == true && (dto.isDiary != true || dto.deleted || !validPassword)
                    val entity = NotebookEntity(
                        id = local?.id ?: 0,
                        syncId = dto.syncId,
                        name = dto.name,
                        isDeleted = if (diary) false else dto.deleted,
                        isDiary = diary,
                        isProtected = diary || dto.isProtected,
                        passwordHash = if (local?.isDiary == true && (dto.isDiary != true || !validPassword)) local.passwordHash else dto.passwordHash,
                        passwordSalt = if (local?.isDiary == true && (dto.isDiary != true || !validPassword)) local.passwordSalt else dto.passwordSalt,
                        createdAt = local?.createdAt ?: System.currentTimeMillis(),
                        updatedAt = if (corrected) com.notessync.app.data.local.model.nextChangeTimestamp(dto.updatedAt) else dto.updatedAt,
                        dirty = corrected
                    )
                    ProtectionSession.lockNotebook(local?.id ?: entity.id)
                    val storedId = if (local == null) db.notebookDao().upsert(entity) else {
                        db.notebookDao().update(entity); entity.id
                    }
                    if (entity.isDeleted) db.noteDao().detachDeletedNotebook(storedId)
                    if (diary && local?.isDiary == false) {
                        db.objectBoardDao().delete(storedId)
                        db.boardStageFactDao().deleteForNotebook(storedId)
                        val objects = db.notebookObjectDao()
                        objects.deleteAssignments(storedId)
                        objects.deleteObjects(storedId)
                        objects.deleteMode(storedId)
                    }
                    owner = entity.copy(id = storedId)
                    notebookChanged = true
                }
                val boardPayload = dto.boardPayload
                if (owner != null && !owner.isDiary && !owner.isDeleted && boardPayload != null) {
                    val previous = db.objectBoardDao().get(owner.id)?.payload
                    val merged = if (previous == null) boardPayload else BoardPayloads.merge(previous, boardPayload)
                    if (merged != previous) {
                        db.objectBoardDao().put(ObjectBoardEntity(owner.id, merged))
                        notebookChanged = true
                    }
                }
                if (notebookChanged) appliedNotebooks.add(dto.syncId)
            }

            appliedNotebooks += db.applyWorkspaceChanges(changes.workspace, snapshotPurges)
            for (incoming in changes.notes) {
                val committed = linkedSetOf<Long>()
                syncTransaction(afterCommit = { changedAlarms.addAll(committed) }) {
                    val remoteBook = incoming.notebookSyncId?.let { db.notebookDao().getBySyncId(it)?.takeUnless { book -> book.isDeleted } }
                    require(incoming.diary != true || remoteBook?.let { com.notessync.app.notes.diary.DiaryPrivacy.valid(it) } == true) { "Missing or invalid diary parent" }
                    val version = db.noteDao().getSyncNoteState(incoming.syncId)
                    // A replay still checks for missing files without decoding the local document.
                    if (version != null && (version.isPurged ||
                            (incoming.purged != true && incoming.updatedAt <= version.updatedAt))) return@syncTransaction
                    val local = version?.let { db.noteDao().getById(it.id) }
                    val localBook = local?.notebookId?.let { db.notebookDao().getById(it) }
                    // An older peer can omit the marker or detach a deleted parent. Keep private content private.
                    val parent = if (localBook?.isDiary == true && remoteBook?.isDiary != true) localBook else remoteBook
                    val notebookId = parent?.id
                    val dto = incoming.copy(notebookSyncId = parent?.syncId, diary = if (parent?.isDiary == true) true else incoming.diary)
                    val mayConflict = local != null && local.dirty && !local.isPurged && dto.purged != true && dto.updatedAt > local.updatedAt
                    val localFiles = if (mayConflict) db.attachmentDao().getByNoteId(local!!.id) else emptyList()
                    val localSnapshot = local?.toDto(
                        if (mayConflict) local.notebookId?.let { db.notebookDao().getById(it)?.syncId } else null,
                        if (mayConflict) db.tagDao().getTagNamesForNote(local.id) else emptyList(),
                        if (mayConflict) localFiles.mapNotNull { it.toDto(local.syncId) } else emptyList(), localBook?.isDiary == true, db.subtaskDao().get(local.id).map { it.item() },
                        if (mayConflict) db.drawingDao().get(local.id)?.data.orEmpty() else "")
                    val resolution = ConflictResolver.resolve(localSnapshot, dto, local?.dirty ?: false)
                    val alarmsRelevant = local?.reminderAt != null || local?.taskCountdownEndAt != null ||
                        dto.reminderAt != null || dto.taskCountdownEndAt != null || dto.subtasks?.isNotEmpty() == true ||
                        (local != null && db.subtaskDao().get(local.id).isNotEmpty())
                    if (alarmsRelevant && resolution != ConflictResolver.Resolution.KeepLocal && !recoveryMarked) {
                        AlarmReconciler.requireRecovery(context)
                        recoveryMarked = true
                    }
                    when (resolution) {
                        is ConflictResolver.Resolution.ApplyRemote -> {
                            val appliedId = applyNote(dto, local, discardedFiles, notebookId)
                            if (alarmsRelevant) committed.add(appliedId)
                            appliedNotes++
                        }
                        is ConflictResolver.Resolution.ApplyRemoteKeepConflictCopy -> {
                            val appliedId = applyNote(dto, local, discardedFiles, notebookId)
                            if (alarmsRelevant) committed.add(appliedId)
                            val copyNotebookId = resolution.conflictCopy.notebookSyncId?.let { db.notebookDao().getBySyncId(it)?.takeUnless { book -> book.isDeleted }?.id }
                            val copyId = applyNote(resolution.conflictCopy, existing = null, discardedFiles = discardedFiles, notebookId = copyNotebookId, localConflict = true)
                            if (alarmsRelevant) committed.add(copyId)
                            preserveConflictFiles(localSnapshot!!, resolution.conflictCopy, localFiles, discardedFiles)
                            appliedNotes++
                            conflicts++
                        }
                        ConflictResolver.Resolution.KeepLocal -> Unit
                    }
                }
            }

        } finally {
            withContext(NonCancellable) {
                runCatching { db.withTransaction { NoteActions.deleteUnreferencedFiles(context, db, discardedFiles) } }
                if (changedAlarms.isNotEmpty()) runCatching { AlarmReconciler.refreshNotes(context, db, changedAlarms) }
            }
        }
        val missing = changes.notes.flatMap { dto ->
            if (dto.attachments.isEmpty()) return@flatMap emptyList()
            val version = db.noteDao().getSyncNoteState(dto.syncId)
            if (version == null || version.isPurged || version.updatedAt < dto.updatedAt) return@flatMap emptyList()
            dto.attachments.mapNotNull { meta ->
                val row = db.attachmentDao().findOwnedSyncAttachment(meta.syncId, meta.noteSyncId)
                    ?.takeIf { it.noteId == version.id } ?: return@mapNotNull null
                val expected = row.expectedDigest()
                if (!row.accepts(meta, expected)) return@mapNotNull null
                val file = File(row.filePath)
                // A newer note can still need bytes, provided its retained attachment expects the same digest.
                if (version.updatedAt > dto.updatedAt) {
                    if (expected == null) return@mapNotNull null
                    if (row.expectedSyncSha256 == null && (file.exists() || row.displayName != meta.displayName)) return@mapNotNull null
                }
                if (file.isFile && file.length() == meta.sizeBytes && attachmentDigest(file) == meta.sha256) return@mapNotNull null
                meta.copy().also { retainedRetry(it, row) }
            }
        }
        ApplyStats(appliedNotes, appliedNotebooks.size, conflicts, missing)
    }

    /** Finish the current entity transaction; cancellation is checked before the next one. */
    private suspend fun syncTransaction(afterCommit: () -> Unit = {}, block: suspend () -> Unit) {
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            db.withTransaction { block() }
            afterCommit() // Record ownership before cancellation can resume at the caller.
        }
    }

    private suspend fun applyNote(dto: NoteDto, existing: NoteEntity?, discardedFiles: MutableList<String>, notebookId: Long?, localConflict: Boolean = false): Long {
        val rawEntity = NoteEntity(
            id = existing?.id ?: 0,
            syncId = dto.syncId,
            title = dto.title,
            content = dto.content,
            textFormat = dto.textFormat,
            tablesData = dto.tablesData ?: existing?.tablesData.orEmpty(),
            notebookId = notebookId,
            isFavorite = dto.favorite,
            isDeleted = dto.deleted,
            isPinned = dto.pinned ?: existing?.isPinned ?: false,
            isPurged = dto.purged == true,
            noteColor = dto.noteColor ?: existing?.noteColor.orEmpty(),
            createdAt = dto.createdAt,
            reminderAt = dto.reminderAt,
            taskDueAt = if (dto.taskDeadline != null) dto.taskDeadline.at.also { require(com.notessync.app.ui.tasks.TaskDeadlines.valid(it)) { "Invalid task deadline" } } else existing?.taskDueAt,
            dayKey = dto.dayKey,
            calendarMinute = if (dto.dayKey == null) null
                else if (dto.calendarTime != null) dto.calendarTime.minute else existing?.calendarMinute,
            isTask = dto.isTask,
            isCompleted = dto.isCompleted,
            taskColor = dto.taskColor,
            taskPriority = dto.taskPriority.takeIf { it in 0..3 } ?: 0,
            taskElapsedMillis = dto.taskElapsedMillis,
            taskTimerStartedAt = dto.taskTimerStartedAt,
            taskCountdownMillis = dto.taskCountdownMillis,
            taskCountdownEndAt = dto.taskCountdownEndAt,
            taskCompletedAt = dto.taskCompletedAt,
            isProtected = dto.isProtected,
            passwordHash = dto.passwordHash,
            passwordSalt = dto.passwordSalt,
            updatedAt = dto.updatedAt,
            dirty = localConflict
        )
        val entity = when {
            dto.purged == true -> NoteActions.tombstone(rawEntity, dto.updatedAt).copy(dirty = false)
            dto.deleted -> NoteActions.paused(rawEntity, System.currentTimeMillis())
            else -> rawEntity
        }
        val localId = if (existing == null) {
            db.noteDao().upsert(entity)
        } else {
            db.noteDao().update(entity)
            existing.id
        }
        if (entity.isPurged) db.boardStageFactDao().deleteForNote(entity.syncId)
        val children = if (entity.isPurged) emptyList() else (dto.subtasks ?: db.subtaskDao().get(localId).map { it.item() })
            .let { rows -> if (entity.isDeleted || (entity.isTask && entity.isCompleted)) rows.map { it.paused(System.currentTimeMillis()) } else rows }
        com.notessync.app.data.subtasks.replaceSubtasks(db, localId, children)
        com.notessync.app.data.drawing.replaceDrawing(db, localId,
            if (entity.isPurged) "" else dto.drawingData ?: db.drawingDao().get(localId)?.data.orEmpty())
        ProtectionSession.lockTask(dto.syncId)

        val previousAttachments = db.attachmentDao().getByNoteId(localId).associateBy { it.syncId }
        db.attachmentDao().deleteByNoteId(localId)
        val retained = if (entity.isPurged) emptySet() else dto.attachments.map { it.syncId }.toSet()
        discardedFiles.addAll(previousAttachments.filterKeys { it !in retained }.values.map { it.filePath })
        for (meta in if (entity.isPurged) emptyList() else dto.attachments) {
            // Вложения с небезопасным идентификатором пропускаем (см. attachmentFile).
            if (!SAFE_ATTACHMENT_ID.matches(meta.syncId)) continue
            val old = previousAttachments[meta.syncId]
            val size = PhotoDisplaySize(meta.displayWidthDp ?: old?.displayWidthDp ?: PhotoDisplaySize.DEFAULT_WIDTH,
                meta.displayHeightDp ?: old?.displayHeightDp ?: PhotoDisplaySize.DEFAULT_HEIGHT).bounded()
            db.attachmentDao().upsert(
                AttachmentEntity(
                    id = old?.id ?: 0,
                    syncId = meta.syncId,
                    noteId = localId,
                    filePath = old?.filePath?.takeIf { File(it).isFile } ?: pendingAttachmentFile(meta).absolutePath,
                    mimeType = meta.mimeType,
                    sizeBytes = meta.sizeBytes,
                    createdAt = old?.createdAt ?: System.currentTimeMillis(),
                    displayWidthDp = size.width, displayHeightDp = size.height,
                    previewRevision = old?.previewRevision ?: 0,
                    displayName = meta.displayName ?: old?.takeIf {
                        it.mimeType == meta.mimeType && it.sizeBytes == meta.sizeBytes
                    }?.displayName,
                    expectedSyncSha256 = meta.sha256
                )
            )
        }

        db.tagDao().detachAllFromNote(localId)
        for (name in if (entity.isPurged) emptyList() else dto.tagNames) {
            val tag = db.tagDao().getByName(name) ?: TagEntity(name = name, dirty = false)
                .also { db.tagDao().insert(it) }
            db.tagDao().attachToNote(NoteTagCrossRef(noteId = localId, tagId = tag.id))
        }
        return localId
    }

    private suspend fun preserveConflictFiles(original: NoteDto, copy: NoteDto, files: List<AttachmentEntity>, discarded: MutableList<String>) {
        val sources = files.associateBy { it.syncId }
        for ((old, fresh) in original.attachments.zip(copy.attachments)) {
            val file = File(sources.getValue(old.syncId).filePath)
            val target = attachmentFile(fresh.syncId)
            discarded.add(target.absolutePath) // On rollback remove new files; committed references keep them.
            val size = file.inputStream().use { PhotoFileWriter(SyncLimits.ATTACHMENT_BYTES).write(it, target) }
            require(size == fresh.sizeBytes && target.inputStream().use { Hashing.sha256Hex(it, SyncLimits.ATTACHMENT_BYTES) } == fresh.sha256) { "Conflict attachment changed" }
            db.attachmentDao().updateFile(fresh.syncId, target.absolutePath, size)
        }
    }

    override suspend fun hasAttachmentBytes(attachmentSyncId: String): Boolean = withContext(Dispatchers.IO) {
        if (!SAFE_ATTACHMENT_ID.matches(attachmentSyncId)) return@withContext true
        val row = db.attachmentDao().getBySyncId(attachmentSyncId)
        val file = row?.let { File(it.filePath) } ?: attachmentFile(attachmentSyncId)
        if (!file.isFile) return@withContext false
        if (row == null) return@withContext file.length() in 1..SyncLimits.ATTACHMENT_BYTES
        if (file.length() != row.sizeBytes || row.sizeBytes !in 0..SyncLimits.ATTACHMENT_BYTES) return@withContext false
        val expected = row.expectedDigest() ?: return@withContext true
        attachmentDigest(file) == expected && db.attachmentDao().getBySyncId(attachmentSyncId) == row
    }

    override suspend fun readAttachmentBytes(attachmentSyncId: String): ByteArray? = withContext(Dispatchers.IO) {
        val source = verifiedAttachment(attachmentSyncId, SyncLimits.LEGACY_ATTACHMENT_BYTES) ?: return@withContext null
        // A growing file is bounded too; length() alone is not an allocation limit.
        source.use {
            val bytes = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = source.input.read(buffer)
                if (count < 0) break
                require(bytes.size().toLong() + count <= SyncLimits.LEGACY_ATTACHMENT_BYTES) { "Legacy attachment is too large" }
                bytes.write(buffer, 0, count)
            }
            bytes.toByteArray()
        }
    }

    override suspend fun openAttachment(attachmentSyncId: String): SyncAttachmentSource? = withContext(Dispatchers.IO) {
        verifiedAttachment(attachmentSyncId, SyncLimits.ATTACHMENT_BYTES)
    }

    private suspend fun verifiedAttachment(syncId: String, limit: Long): SyncAttachmentSource? {
        if (!SAFE_ATTACHMENT_ID.matches(syncId)) return null
        val attachments = db.attachmentDao()
        val row = attachments.getBySyncId(syncId)
        val file = row?.let { File(it.filePath) } ?: attachmentFile(syncId)
        if (!file.isFile) return null
        val input = try { FileInputStream(file) } catch (_: FileNotFoundException) { return null }
        var opened = false
        try {
            val size = input.channel.size()
            val expected = row?.expectedDigest()
            if (row != null && (expected != null || row.displayName != null) && size != row.sizeBytes) return null
            require(size <= limit) { "Attachment too large" }
            if (expected != null) {
                val work = currentCoroutineContext()
                if (Hashing.sha256Hex(input, limit) { work.ensureActive() } != expected) return null
                if (attachments.getBySyncId(syncId) != row) return null
                input.channel.position(0)
            }
            opened = true
            return SyncAttachmentSource(size, input)
        } finally {
            if (!opened) input.close()
        }
    }

    override suspend fun receiveAttachment(meta: AttachmentDto): SyncAttachmentSink = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        SyncLimits.attachment(meta)
        val attachments = db.attachmentDao()
        val retry = retainedRetry(meta)
        val expected = db.withTransaction {
            val owner = db.noteDao().findUnpurgedNoteId(meta.noteSyncId) ?: return@withTransaction null
            val row = attachments.getBySyncId(meta.syncId)?.takeIf { it.noteId == owner } ?: return@withTransaction null
            if (retry != null && row != retry) return@withTransaction null
            if (!row.accepts(meta)) return@withTransaction null
            row
        }
        check(incomingDir.isDirectory || incomingDir.mkdirs()) { "Cannot prepare sync file" }
        if (sweptIncoming.compareAndSet(false, true)) {
            val cutoff = System.currentTimeMillis() - 30L * 60 * 1000
            incomingDir.listFiles()?.forEach { if (it.name.startsWith("receive-") && it.name.endsWith(".tmp") && it.lastModified() < cutoff) it.delete() }
        }
        val pending = File.createTempFile("receive-", ".tmp", incomingDir)
        val raw = try { FileOutputStream(pending) } catch (error: Throwable) { pending.delete(); throw error }
        val output = BufferedOutputStream(raw, 64 * 1024)
        VerifiedAttachmentSink(meta, output, publish = {
            currentCoroutineContext().ensureActive()
            withContext(Dispatchers.IO + NonCancellable) {
                raw.fd.sync(); output.close()
                var destination: File? = null
                var committed = false
                try {
                    val previousPath = db.withTransaction {
                        val owner = db.noteDao().findUnpurgedNoteId(meta.noteSyncId) ?: return@withTransaction null
                        val row = attachments.getBySyncId(meta.syncId) ?: return@withTransaction null
                        if (expected == null || row.id != expected.id || row.noteId != owner || row.noteId != expected.noteId ||
                            row.filePath != expected.filePath || row.mimeType != expected.mimeType ||
                            row.sizeBytes != expected.sizeBytes || row.previewRevision != expected.previewRevision ||
                            row.expectedSyncSha256 != expected.expectedSyncSha256) return@withTransaction null
                        // Reserve a fresh path without replacing existing bytes. First arrivals keep the
                        // canonical sync ID path for a pending request whose metadata may later disappear.
                        val canonical = attachmentFile(meta.syncId)
                        val file = if (canonical.createNewFile()) canonical
                            else File.createTempFile("sync-", ".attachment", attachmentsDir)
                        destination = file
                        check(pending.renameTo(file)) { "Cannot publish sync file" }
                        val revision = if (row.previewRevision == Long.MAX_VALUE) 0 else row.previewRevision + 1
                        check(attachments.publishFile(row.id, owner, file.absolutePath, meta.sizeBytes, revision, meta.sha256) == 1)
                        row.filePath
                    }
                    committed = true
                    if (previousPath != null && previousPath != destination?.absolutePath && File(previousPath).isFile) runCatching {
                        db.withTransaction { NoteActions.deleteUnreferencedFiles(context, db, listOf(previousPath)) }
                    }
                } finally {
                    if (!committed) destination?.delete()
                }
            }
        }, cleanup = { pending.delete() })
    }

    override suspend fun writeAttachmentBytes(meta: AttachmentDto, data: ByteArray) = withContext(Dispatchers.IO + NonCancellable) {
        SyncLimits.attachment(meta)
        require(meta.sizeBytes <= SyncLimits.LEGACY_ATTACHMENT_BYTES && data.size.toLong() <= SyncLimits.LEGACY_ATTACHMENT_BYTES) {
            "Legacy attachment is too large"
        }
        if (db.noteDao().findUnpurgedNoteId(meta.noteSyncId) == null) return@withContext
        receiveAttachment(meta).use { sink -> sink.output.write(data); sink.commit() }
    }

    override suspend fun markSynced(changeSet: ChangeSet) = markAcknowledged(com.notessync.app.sync.core.SyncAcknowledgements(
        changeSet.notes.map { com.notessync.app.sync.core.SyncVersion(it.syncId, it.updatedAt) },
        changeSet.notebooks.map { com.notessync.app.sync.core.SyncVersion(it.syncId, it.updatedAt) }))

    override suspend fun markAcknowledged(versions: com.notessync.app.sync.core.SyncAcknowledgements) {
        for (group in versions.notes.chunked(128)) {
            currentCoroutineContext().ensureActive()
            db.withTransaction { group.forEach { db.noteDao().markVersionSynced(it.syncId, it.updatedAt) } }
        }
        for (group in versions.notebooks.chunked(128)) {
            currentCoroutineContext().ensureActive()
            db.withTransaction { group.forEach { db.notebookDao().markVersionSynced(it.syncId, it.updatedAt) } }
        }
    }

    private fun attachmentFile(syncId: String): File {
        // Аудит 2026-11-11: syncId приходит от пира и становится именем файла.
        // Без проверки «../../../…» позволял бы писать вне каталога вложений.
        require(SAFE_ATTACHMENT_ID.matches(syncId)) { uiText("Некорректный syncId вложения") }
        return File(attachmentsDir, syncId)
    }

    private fun pendingAttachmentFile(meta: AttachmentDto): File =
        File(attachmentsDir, "await-${meta.syncId}-${meta.sha256}")

    private fun AttachmentEntity.accepts(meta: AttachmentDto, expected: String? = expectedDigest()): Boolean {
        if (expected == null) return true
        return expected == meta.sha256 && sizeBytes == meta.sizeBytes && mimeType == meta.mimeType &&
            (expectedSyncSha256 != null || filePath == pendingAttachmentFile(meta).absolutePath)
    }

    private fun NotebookEntity.toDto(boardPayload: String? = null) = NotebookDto(
        syncId = syncId,
        name = name,
        deleted = isDeleted,
        updatedAt = updatedAt,
        isProtected = isProtected,
        passwordHash = passwordHash,
        passwordSalt = passwordSalt,
        isDiary = if (isDiary) true else null,
        boardPayload = boardPayload
    )

    private fun NoteEntity.toDto(
        notebookSyncId: String?,
        tagNames: List<String>,
        attachments: List<AttachmentDto>,
        diary: Boolean = false,
        subtasks: List<com.notessync.app.notes.subtasks.Subtask> = emptyList(),
        drawing: String = ""
    ) = NoteDto(
        syncId = syncId,
        title = title,
        content = content,
        textFormat = textFormat,
        tablesData = tablesData,
        subtasks = subtasks,
        drawingData = drawing,
        favorite = isFavorite,
        pinned = isPinned, purged = isPurged, noteColor = noteColor,
        deleted = isDeleted,
        createdAt = createdAt,
        updatedAt = updatedAt,
        notebookSyncId = notebookSyncId,
        diary = if (diary) true else null,
        tagNames = tagNames,
        attachments = attachments,
        reminderAt = reminderAt,
        taskDeadline = com.notessync.app.sync.protocol.TaskDeadlineDto(taskDueAt),
        dayKey = dayKey,
        calendarTime = calendarMinute?.let { com.notessync.app.sync.protocol.CalendarTimeDto(it) },
        isTask = isTask,
        isCompleted = isCompleted,
        taskColor = taskColor,
        taskPriority = taskPriority,
        taskElapsedMillis = taskElapsedMillis,
        taskTimerStartedAt = taskTimerStartedAt,
        taskCountdownMillis = taskCountdownMillis,
        taskCountdownEndAt = taskCountdownEndAt,
        taskCompletedAt = taskCompletedAt,
        isProtected = isProtected,
        passwordHash = passwordHash,
        passwordSalt = passwordSalt
    )

    private suspend fun AttachmentEntity.toDto(noteSyncId: String): AttachmentDto? = withContext(Dispatchers.IO) {
        val file = File(filePath)
        if (!file.isFile) return@withContext null
        val length = file.length()
        val expected = expectedDigest()
        if ((expected != null || displayName != null) && length != sizeBytes) return@withContext null
        require(length <= SyncLimits.ATTACHMENT_BYTES) { "Attachment too large" }
        val hash = attachmentDigest(file)
        if (expected != null && hash != expected) return@withContext null
        AttachmentDto(
            syncId = syncId,
            noteSyncId = noteSyncId,
            mimeType = mimeType,
            sizeBytes = length,
            sha256 = hash,
            displayWidthDp = displayWidthDp, displayHeightDp = displayHeightDp,
            displayName = attachmentDisplayName(displayName)
        )
    }

    companion object {
        // UUID вида 8-4-4-4-12: единственная допустимая форма syncId вложения.
        private val SAFE_ATTACHMENT_ID = Regex("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
    }
}
