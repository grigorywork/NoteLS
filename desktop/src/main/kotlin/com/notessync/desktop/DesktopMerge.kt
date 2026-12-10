package com.notessync.desktop

import com.notessync.app.notes.board.BoardPayload
import com.notessync.app.notes.board.BoardPayloads
import com.notessync.app.notes.board.BoardTemplatePayload
import com.notessync.app.notes.board.boardFactOrder
import com.notessync.app.notes.diary.DiaryPrivacy
import com.notessync.app.sync.core.ApplyStats
import com.notessync.app.sync.core.ConflictResolver
import com.notessync.app.sync.core.Hashing
import com.notessync.app.sync.core.SyncLimits
import com.notessync.app.sync.protocol.BoardTemplateDto
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.NotebookObjectAssignmentDto
import com.notessync.app.sync.protocol.NotebookObjectDto
import com.notessync.app.sync.protocol.NotebookWorkspaceDto
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.sync.protocol.NotebookDto
import com.notessync.app.sync.protocol.SyncMessage
import com.notessync.app.sync.protocol.WorkspaceChanges
import com.notessync.app.sync.protocol.WorkspaceModeDto
import com.notessync.app.ui.tasks.TaskDeadlines
import java.util.UUID

internal fun mergeChanges(before: Library, incoming: ChangeSet, snapshotPurges: Set<String> = emptySet()): Pair<Library, ApplyStats> {
    SyncLimits.changes(incoming)
    require(incoming.notebooks.map { it.syncId }.toSet().size == incoming.notebooks.size)
    require(incoming.notes.map { it.syncId }.toSet().size == incoming.notes.size)
    val notebooks = before.notebooks.toMutableMap()
    val notes = before.notes.toMutableMap()
    val dirty = before.dirtyNotes.toMutableSet()
    val changedBooks = mutableSetOf<String>()
    val now = System.currentTimeMillis()
    var applied = 0
    var conflicts = 0
    for (remote in incoming.notebooks) {
        require(remote.syncId.validSyncId())
        require(!remote.isProtected || remote.deleted || DiaryPrivacy.validCredentials(remote.passwordHash, remote.passwordSalt))
        val local = notebooks[remote.syncId]
        val next = mergeNotebook(local, remote)
        if (next != local) {
            notebooks[remote.syncId] = next
            changedBooks += remote.syncId
        }
    }

    for (remote in incoming.notes) {
        require(remote.syncId.validSyncId() && remote.notebookSyncId?.validSyncId() != false)
        require(TaskDeadlines.valid(remote.taskDeadline?.at))
        require(remote.purged == true || !remote.isProtected || DiaryPrivacy.validCredentials(remote.passwordHash, remote.passwordSalt))
        val local = notes[remote.syncId]
        val localParent = notebooks[local?.notebookSyncId]
        val remoteParent = notebooks[remote.notebookSyncId]
        if (remote.diary == true && remote.purged != true) {
            require(remoteParent?.isDiary == true && DiaryPrivacy.validCredentials(remoteParent.passwordHash, remoteParent.passwordSalt))
        }
        val parent = when {
            localParent?.isDiary == true && remoteParent?.isDiary != true -> localParent.syncId
            remoteParent?.deleted == true && !remoteParent.needsPassword() -> null
            else -> remote.notebookSyncId
        }
        val localAttachments = local?.attachments.orEmpty().associateBy { it.syncId }
        val candidate = if (remote.purged == true) {
            NoteDto(remote.syncId, "", "", false, true, remote.createdAt, remote.updatedAt, purged = true)
        } else remote.copy(
            notebookSyncId = parent,
            diary = if (notebooks[parent]?.isDiary == true || local?.diary == true) true else remote.diary ?: local?.diary,
            tablesData = remote.tablesData ?: local?.tablesData,
            subtasks = remote.subtasks ?: local?.subtasks,
            drawingData = remote.drawingData ?: local?.drawingData,
            pinned = remote.pinned ?: local?.pinned,
            noteColor = remote.noteColor ?: local?.noteColor,
            taskDeadline = remote.taskDeadline ?: local?.taskDeadline,
            calendarTime = if (remote.dayKey == null) null else remote.calendarTime ?: local?.calendarTime,
            attachments = remote.attachments.map { meta ->
                val old = localAttachments[meta.syncId]
                if (meta.displayName == null && old?.displayName != null && meta.sameFileAs(old)) {
                    meta.copy(displayName = old.displayName)
                } else meta
            }
        ).let { entry ->
            if (entry.isTask && entry.isCompleted) entry.pauseClocks(now).copy(reminderAt = null)
            else if (entry.deleted) entry.pauseClocks(now)
            else entry
        }
        if (local != null) {
            val tie = resolveEqualVersion(local, candidate)
            if (tie != null) {
                notes[remote.syncId] = tie.first
                dirty += remote.syncId
                tie.second?.let { copy ->
                    notes.putIfAbsent(copy.syncId, copy)
                    dirty += copy.syncId
                    conflicts++
                }
                applied++
                continue
            }
        }
        when (val resolution = ConflictResolver.resolve(local, candidate, remote.syncId in dirty)) {
            ConflictResolver.Resolution.KeepLocal -> continue
            ConflictResolver.Resolution.ApplyRemote -> Unit
            is ConflictResolver.Resolution.ApplyRemoteKeepConflictCopy -> {
                val copy = resolution.conflictCopy
                notes[copy.syncId] = copy
                dirty += copy.syncId
                conflicts++
            }
        }
        notes[remote.syncId] = candidate
        dirty.remove(remote.syncId)
        applied++
    }

    for ((id, item) in notes) {
        val owner = notebooks[item.notebookSyncId]
        if (owner?.deleted == true && !owner.needsPassword() && item.diary != true) {
            notes[id] = item.copy(notebookSyncId = null)
        }
    }
    val attachmentIds = HashSet<String>()
    require(notes.values.all { note -> note.attachments.all { it.noteSyncId == note.syncId && attachmentIds.add(it.syncId) } }) {
        "Attachment already belongs to another note"
    }

    val purged = notes.values.filter { it.purged == true }.mapTo(hashSetOf()) { it.syncId }
    purged.addAll(snapshotPurges)
    val workspace = mergeWorkspace(before.workspace, incoming.workspace, notebooks, purged)
    val oldProjects = before.workspace.notebooks.associateBy { it.notebookSyncId }
    workspace.notebooks.filter { oldProjects[it.notebookSyncId] != it }.forEach { changedBooks += it.notebookSyncId }
    if (purged.isNotEmpty()) for ((id, book) in notebooks) {
        val board = withoutPurged(book.boardPayload, purged)
        if (board != book.boardPayload) notebooks[id] = book.copy(boardPayload = board)
    }
    val merged = before.copy(notebooks = notebooks, notes = notes, workspace = workspace, dirtyNotes = dirty)
    return merged to ApplyStats(applied, changedBooks.size, conflicts)
}

private fun String.validSyncId() = isNotBlank() && length <= 160

private fun resolveEqualVersion(local: NoteDto, remote: NoteDto): Pair<NoteDto, NoteDto?>? {
    if (local.updatedAt != remote.updatedAt || local.updatedAt == Long.MAX_VALUE ||
        local.purged == true || remote.purged == true || local == remote) return null
    val lhs = canonicalNote(local)
    val rhs = canonicalNote(remote)
    if (lhs == rhs) return null
    val preferred = if (lhs > rhs) local else remote
    val alternate = if (lhs > rhs) remote else local
    val winner = preferred.copy(updatedAt = preferred.updatedAt + 1)
    if (ConflictResolver.resolve(alternate, winner, localDirty = true)
        !is ConflictResolver.Resolution.ApplyRemoteKeepConflictCopy) return null
    val seed = "notels/desktop/conflict/${alternate.syncId}/${alternate.updatedAt}/" +
        Hashing.sha256Hex((if (lhs > rhs) rhs else lhs).encodeToByteArray())
    val copyId = UUID.nameUUIDFromBytes(seed.encodeToByteArray()).toString()
    val attachments = alternate.attachments.map {
        it.copy(syncId = UUID.nameUUIDFromBytes("$seed/${it.syncId}".encodeToByteArray()).toString(), noteSyncId = copyId)
    }
    val title = alternate.title.ifBlank { "Без названия" } + ConflictResolver.CONFLICT_SUFFIX
    return winner to alternate.copy(syncId = copyId, title = title, updatedAt = winner.updatedAt, attachments = attachments)
}

private fun canonicalNote(note: NoteDto) = SyncMessage.json.encodeToString(NoteDto.serializer(), note.copy(
    tagNames = note.tagNames.sorted(), attachments = note.attachments.sortedBy { it.syncId },
    tablesData = note.tablesData.orEmpty(), drawingData = note.drawingData.orEmpty(), subtasks = note.subtasks.orEmpty(),
    pinned = note.pinned == true, noteColor = note.noteColor.orEmpty(), diary = note.diary == true,
    taskDeadline = note.taskDeadline?.takeIf { it.at != null },
    calendarTime = note.calendarTime?.takeIf { it.minute != null }, purged = false
))

private fun mergeNotebook(local: NotebookDto?, remote: NotebookDto): NotebookDto {
    val safeMetadata = when {
        local == null -> remote
        local.isDiary == true && (remote.isDiary != true || remote.deleted || !remote.isProtected) -> local
        remote.isDiary == true && local.isDiary != true -> remote
        remote.updatedAt > local.updatedAt -> remote
        else -> local
    }
    val retained = if (safeMetadata.deleted && local?.needsPassword() == true && !safeMetadata.isProtected) {
        safeMetadata.copy(isProtected = true, passwordHash = local.passwordHash, passwordSalt = local.passwordSalt)
    } else safeMetadata
    return retained.copy(boardPayload = if (retained.deleted || retained.isDiary == true) null
        else mergeBoards(local?.boardPayload, remote.boardPayload))
}

private fun mergeBoards(local: String?, remote: String?): String? = when {
    local == null -> remote
    remote == null || local == remote -> local
    else -> BoardPayloads.merge(local, remote)
}

private fun withoutPurged(payload: String?, purged: Set<String>): String? {
    if (payload == null || purged.isEmpty()) return payload
    val board = (BoardPayloads.decode(payload) as? BoardPayload.Editable)?.board ?: return payload
    val changed = board.copy(placements = board.placements.filterKeys { it !in purged },
        facts = board.facts.filterValues { it.noteId !in purged })
    return if (changed == board) payload else BoardPayloads.encode(changed)
}

private fun mergeWorkspace(
    local: WorkspaceChanges,
    remote: WorkspaceChanges?,
    notebooks: Map<String, NotebookDto>,
    purged: Set<String>
): WorkspaceChanges {
    val projects = local.notebooks.associateByTo(linkedMapOf()) { it.notebookSyncId }
    val objectOwners = local.notebooks.flatMap { book -> book.objects.map { it.id to book.notebookSyncId } }.toMap().toMutableMap()
    val templates = local.templates.associateByTo(linkedMapOf()) { it.id }
    for (book in remote?.notebooks.orEmpty()) {
        val owner = notebooks[book.notebookSyncId] ?: continue
        if (owner.isDiary == true || owner.deleted) continue
        val current = projects[owner.syncId] ?: NotebookWorkspaceDto(owner.syncId)
        val objects = current.objects.associateByTo(linkedMapOf()) { it.id }
        for (incoming in book.objects) {
            val actualOwner = objectOwners[incoming.id]
            if (actualOwner != null && actualOwner != owner.syncId) continue
            objectOwners[incoming.id] = owner.syncId
            val previous = objects[incoming.id]
            val meta = if (previous == null) incoming else maxOf(previous, incoming,
                compareBy(NotebookObjectDto::deleted, NotebookObjectDto::revision, NotebookObjectDto::name))
            objects[incoming.id] = meta.copy(boardPayload = mergeBoards(previous?.boardPayload, incoming.boardPayload))
        }
        val mode = listOfNotNull(current.mode, book.mode).maxWithOrNull(compareBy(WorkspaceModeDto::revision, WorkspaceModeDto::enabled))
        val assignments = current.assignments + book.assignments.filter { it.objectId == null || it.objectId in objects }
        val facts = (current.facts + book.facts.filter { it.objectId == null || it.objectId in objects })
            .groupBy { it.objectId to it.fact.key }.values.map { group ->
                group.maxWith(compareBy(boardFactOrder) { it.fact })
            }
        projects[owner.syncId] = current.copy(mode = mode, objects = objects.values.toList(), assignments = assignments, facts = facts)
    }
    for (item in remote?.templates.orEmpty()) {
        val previous = templates[item.id]
        val order = compareBy<BoardTemplateDto>(
            { BoardTemplatePayload.decode(it.id, it.payload).deleted },
            { BoardTemplatePayload.decode(it.id, it.payload).revision },
            BoardTemplateDto::payload
        )
        if (previous == null || order.compare(item, previous) > 0) templates[item.id] = item
    }
    val remaining = projects.values.filter { notebooks[it.notebookSyncId]?.let { it.isDiary != true && !it.deleted } == true }
    val assignmentOrder = compareBy<Pair<String, NotebookObjectAssignmentDto>>({ it.second.revision }, { it.first }, { it.second.objectId })
    val assignments = remaining.flatMap { book -> book.assignments.map { book.notebookSyncId to it } }
        .filter { (_, entry) -> entry.noteSyncId !in purged }
        .groupBy { (_, entry) -> entry.noteSyncId }
        .values.map { it.maxWith(assignmentOrder) }.groupBy({ it.first }, { it.second })
    return WorkspaceChanges(remaining.map { book ->
        book.copy(
            assignments = assignments[book.notebookSyncId].orEmpty(),
            objects = book.objects.map { it.copy(boardPayload = withoutPurged(it.boardPayload, purged)) },
            facts = book.facts.filterNot { it.fact.noteId in purged }
        )
    }, templates.values.toList())
}
