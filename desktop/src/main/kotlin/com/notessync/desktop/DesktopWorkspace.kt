package com.notessync.desktop

import com.notessync.app.notes.board.BoardColumn
import com.notessync.app.notes.board.BoardColumnRole
import com.notessync.app.notes.board.BoardPayload
import com.notessync.app.notes.board.BoardPayloads
import com.notessync.app.notes.board.BoardPlacement
import com.notessync.app.notes.board.BoardRevision
import com.notessync.app.notes.board.BoardStageFact
import com.notessync.app.notes.board.BoardTemplate
import com.notessync.app.notes.board.BoardTemplateColumn
import com.notessync.app.notes.board.BoardTemplatePayload
import com.notessync.app.notes.board.ObjectBoard
import com.notessync.app.notes.board.QueueTarget
import com.notessync.app.notes.board.applyTemplate
import com.notessync.app.notes.board.boardFactOrder
import com.notessync.app.notes.board.isBoardUuid
import com.notessync.app.notes.board.moveInQueue
import com.notessync.app.notes.board.planTemplate
import com.notessync.app.notes.board.removeColumnTo
import com.notessync.app.notes.board.stableTemplateColumnIds
import com.notessync.app.notes.board.valid
import com.notessync.app.security.PasswordRecord
import com.notessync.app.sync.protocol.ChangeSet
import com.notessync.app.sync.protocol.BoardTemplateDto
import com.notessync.app.sync.protocol.CalendarTimeDto
import com.notessync.app.sync.protocol.NotebookBoardFactDto
import com.notessync.app.sync.protocol.NotebookObjectAssignmentDto
import com.notessync.app.sync.protocol.NotebookObjectDto
import com.notessync.app.sync.protocol.NotebookWorkspaceDto
import com.notessync.app.sync.protocol.NoteDto
import com.notessync.app.sync.protocol.NotebookDto
import com.notessync.app.sync.protocol.TaskDeadlineDto
import com.notessync.app.sync.protocol.WorkspaceModeDto
import com.notessync.app.ui.calendar.CalendarOccurrence
import com.notessync.app.ui.calendar.MAX_WEEKLY_COPIES
import com.notessync.app.ui.tasks.TaskDeadlines
import java.nio.file.Files
import java.time.LocalDate

internal fun Library.project(book: String) =
    workspace.notebooks.firstOrNull { it.notebookSyncId == book } ?: NotebookWorkspaceDto(book)

private fun Library.updateProject(project: NotebookWorkspaceDto) =
    copy(workspace = workspace.copy(notebooks =
        workspace.notebooks.filterNot { it.notebookSyncId == project.notebookSyncId } + project))

internal fun Library.decodedBoard(book: String, objectId: String?): BoardPayload {
    val raw = if (objectId == null) notebooks[book]?.boardPayload
    else project(book).objects.firstOrNull { it.id == objectId }?.boardPayload
    return raw?.let(BoardPayloads::decode) ?: BoardPayload.Editable(ObjectBoard())
}

internal fun Library.objectBelongs(book: String, objectId: String?) =
    objectId == null || project(book).objects.any { it.id == objectId && !it.deleted }

internal fun Library.objectFor(note: NoteDto): String? = note.notebookSyncId?.let { book ->
    project(book).assignments.firstOrNull { it.noteSyncId == note.syncId }?.objectId
        ?.takeIf { objectBelongs(book, it) }
}

internal fun NotebookWorkspaceDto.assignedObjectsByNote(): Map<String, String?> {
    val liveObjects = objects.filterNot { it.deleted }.mapTo(hashSetOf()) { it.id }
    val byNote = HashMap<String, String?>()
    for (assignment in assignments) {
        // A legacy duplicate assignment must still use the first row, including an explicit removal.
        if (assignment.noteSyncId !in byNote) {
            byNote[assignment.noteSyncId] = assignment.objectId?.takeIf { it in liveObjects }
        }
    }
    return byNote
}

internal fun Library.availableTemplates() = workspace.templates
    .map { BoardTemplatePayload.decode(it.id, it.payload) }
    .filterNot { it.deleted }.sortedBy { it.name }

internal class WorkspaceCommands(private val store: DesktopStore) {
    fun createNotebook(name: String): String {
        val id = uuid()
        val book = NotebookDto(id, validName(name), false, nextTime(0), isDiary = false)
        store.edit { it.copy(notebooks = it.notebooks + (id to book)) }
        return id
    }

    fun createDiary(password: PasswordRecord): String {
        val id = uuid()
        val book = NotebookDto(id, "Дневник", false, nextTime(0), isProtected = true,
            passwordHash = password.hash, passwordSalt = password.salt, isDiary = true)
        store.edit { library ->
            check(library.notebooks.values.none { !it.deleted && it.isDiary == true })
            library.copy(notebooks = library.notebooks + (id to book))
        }
        return id
    }

    fun renameNotebook(book: NotebookDto, name: String) = changeNotebook(book) {
        it.copy(name = validName(name), updatedAt = nextTime(it.updatedAt))
    }

    fun setNotebookPassword(book: NotebookDto, password: PasswordRecord) = changeNotebook(book) {
        it.copy(isProtected = true, passwordHash = password.hash, passwordSalt = password.salt,
            updatedAt = nextTime(it.updatedAt))
    }

    private fun changeNotebook(book: NotebookDto, edit: (NotebookDto) -> NotebookDto) = store.edit { library ->
        val current = library.writableBook(book.syncId)
        check(current == book) { "Notebook was changed" }
        library.copy(notebooks = library.notebooks + (book.syncId to edit(book)))
    }

    fun setObjectMode(book: String, enabled: Boolean) = store.edit { library ->
        library.writableBook(book)
        val project = library.project(book)
        if ((project.mode?.enabled == true) == enabled) library
        else library.updateProject(project.copy(mode = WorkspaceModeDto(enabled, library.revision(project))))
    }

    fun createObject(book: String, name: String): String {
        val id = uuid()
        store.edit { library ->
            library.writableBook(book)
            val project = library.project(book)
            check(project.mode?.enabled == true)
            library.updateProject(project.copy(objects = project.objects + NotebookObjectDto(
                id, validName(name), false, library.revision(project)
            )))
        }
        return id
    }

    fun renameObject(book: String, entry: NotebookObjectDto, name: String) = store.edit { library ->
        library.writableBook(book)
        val project = library.project(book)
        check(project.mode?.enabled == true && project.objects.any { it == entry && !it.deleted })
        library.updateProject(project.copy(objects = project.objects.map {
            if (it.id == entry.id) it.copy(name = validName(name), revision = library.revision(project)) else it
        }))
    }

    fun saveNote(
        before: NoteDto?,
        notebook: String?,
        objectId: String?,
        isTask: Boolean,
        title: String,
        content: String,
        deadline: TaskDeadlineDto?,
        column: String? = null,
        dayKey: Long? = before?.dayKey,
        fields: EditorFields = EditorFields(),
        calendarCopies: List<CalendarOccurrence> = emptyList()
    ): String {
        require(calendarCopies.size <= MAX_WEEKLY_COPIES && calendarCopies.distinctBy { it.day }.size == calendarCopies.size)
        require(TaskDeadlines.valid(deadline?.at)) { "Invalid task deadline" }
        require(before?.content == content || content.length <= DESKTOP_EDITOR_BODY_LIMIT)
        fields.requireValid(content, before?.isTask ?: isTask)
        val id = before?.syncId ?: uuid()
        val media = fields.attachments
        val removals = media.removed
        val originalAttachments = before?.attachments.orEmpty()
        require(removals.all { removed -> originalAttachments.any { it.syncId == removed } })
        require(media.photoSizes.keys.all { photo -> originalAttachments.any { it.syncId == photo && photo !in removals } })
        require(media.newPhotoSizes.keys.all { it in media.added && it.attachmentMime().startsWith("image/") })
        val retained = if (!media.hasChanges) originalAttachments else originalAttachments
            .filterNot { it.syncId in removals }
            .map { meta -> media.photoSizes[meta.syncId]?.let(meta::withPhotoSize) ?: meta }
        val staged = mutableListOf<StagedAttachment>()
        try {
            for (file in media.added) {
                val attachment = stageAttachment(file, store.files, id)
                val size = media.newPhotoSizes[file]
                staged.add(if (size == null) attachment else attachment.copy(meta = attachment.meta.withPhotoSize(size)))
            }
            val attachments = if (staged.isEmpty()) retained else retained + staged.map { it.meta }
            val edit: (Library) -> Library = { library ->
                if (before == null) {
                    val book = notebook?.let { library.notebooks[it]?.takeUnless(NotebookDto::deleted) ?: error("Missing notebook") }
                    check(library.objectBelongs(notebook.orEmpty(), objectId) && (objectId == null || isTask))
                    val stamp = nextTime(0)
                    val note = NoteDto(id, title, content, false, false, stamp, stamp, notebook,
                        dayKey = dayKey, isTask = isTask, isCompleted = false, taskDeadline = deadline,
                        diary = book?.isDiary == true, textFormat = fields.formatting.orEmpty(), attachments = attachments,
                        tablesData = fields.tables.orEmpty(), subtasks = fields.subtasks.orEmpty(),
                        pinned = false, purged = false, drawingData = fields.drawing.orEmpty(),
                        taskColor = fields.color?.takeIf { isTask } ?: "violet",
                        taskPriority = if (isTask) fields.priority ?: 0 else 0,
                        noteColor = if (isTask) "" else fields.color.orEmpty(), tagNames = fields.tags.orEmpty())
                    val saved = library.save(fields.applyTiming(note))
                    val assigned = if (notebook != null && objectId != null) saved.assign(notebook, id, objectId) else saved
                    if (column != null) {
                        check(isTask && notebook != null)
                        assigned.changeBoard(notebook, objectId) { board, revision ->
                            board.placeAtEnd(id, column, revision).also { check(it.visibleColumnId(id) == column) }
                        }
                    } else assigned
                } else {
                    check(!before.deleted && before.purged != true && library.notes[id] == before) { "Note was changed" }
                    check(before.content == content || before.textFormat.isEmpty() || fields.formatting != null)
                    val edited = before.copy(title = title, content = content, taskDeadline = deadline, dayKey = dayKey,
                        calendarTime = before.calendarTime.takeIf { dayKey != null },
                        textFormat = fields.formatting ?: before.textFormat,
                        tablesData = fields.tables ?: before.tablesData,
                        subtasks = fields.subtasks ?: before.subtasks,
                        drawingData = fields.drawing ?: before.drawingData,
                        taskColor = fields.color?.takeIf { before.isTask } ?: before.taskColor,
                        taskPriority = fields.priority?.takeIf { before.isTask } ?: before.taskPriority,
                        noteColor = fields.color?.takeUnless { before.isTask } ?: before.noteColor,
                        tagNames = fields.tags ?: before.tagNames,
                        attachments = attachments)
                    val timed = fields.applyTiming(edited)
                    if (calendarCopies.isNotEmpty() && timed == before) library
                    else library.save(timed.copy(updatedAt = nextTime(before.updatedAt)))
                }
            }
            val write: (Library) -> Library = { library ->
                val saved = edit(library)
                if (calendarCopies.isEmpty()) saved else {
                    val source = saved.notes.getValue(id)
                    check(source.diary != true && saved.notebooks[source.notebookSyncId]?.isDiary != true)
                    val stamp = nextTime(0)
                    calendarCopies.fold(saved) { result, target ->
                        result.save(source.copyAsNewNote(uuid(), stamp, target))
                    }
                }
            }
            if (staged.isEmpty()) store.edit(write) else store.editWithAttachments(staged, write)
        } finally {
            staged.forEach { runCatching { Files.deleteIfExists(it.file) } }
        }
        return id
    }

    fun toggleDone(note: NoteDto) = changeNote(note) {
        check(it.isTask && !it.deleted)
        val now = System.currentTimeMillis()
        val stamp = nextTime(it.updatedAt)
        if (it.isCompleted) it.copy(isCompleted = false, taskCompletedAt = null, updatedAt = stamp)
        else it.pauseClocks(now).copy(isCompleted = true, taskCompletedAt = now, reminderAt = null, updatedAt = stamp)
    }

    fun favorite(note: NoteDto) = changeNote(note) {
        it.copy(favorite = !it.favorite, updatedAt = nextTime(it.updatedAt))
    }

    fun pin(note: NoteDto) = changeNote(note) {
        it.copy(pinned = it.pinned != true, updatedAt = nextTime(it.updatedAt))
    }

    fun notePassword(note: NoteDto, password: PasswordRecord?) = changeNote(note) {
        check(!it.deleted)
        it.copy(isProtected = password != null, passwordHash = password?.hash, passwordSalt = password?.salt,
            updatedAt = nextTime(it.updatedAt))
    }

    fun updateClock(note: NoteDto, command: ClockCommand, duration: Long = 0) = changeNote(note) {
        val changed = it.changeClock(command, System.currentTimeMillis(), duration)
        if (changed == it) it else changed.copy(updatedAt = nextTime(it.updatedAt))
    }

    fun duplicateBoardCard(book: String, objectId: String?, note: NoteDto) = store.edit { library ->
        library.requireBoardMember(book, objectId, note.syncId)
        check(library.notes[note.syncId] == note)
        val id = uuid()
        val now = nextTime(0)
        val copy = note.copyAsNewNote(id, now)
        val saved = library.save(copy)
        val assigned = if (objectId == null) saved else saved.assign(book, id, objectId)
        assigned.changeBoard(book, objectId) { board, revision ->
            board.placeAtEnd(id, board.visibleColumnId(note.syncId), revision)
        }
    }

    fun moveToNotebook(note: NoteDto, notebook: String?) = store.edit { library ->
        check(library.notes[note.syncId] == note && !note.deleted && note.purged != true && note.diary != true)
        note.notebookSyncId?.let { library.writableBook(it) }
        notebook?.let { library.writableBook(it) }
        if (note.notebookSyncId == notebook) library else {
            val detached = if (note.isTask && note.notebookSyncId != null) {
                library.assign(note.notebookSyncId, note.syncId, null, allowDisabled = true)
            } else library
            detached.save(note.copy(notebookSyncId = notebook, diary = false, updatedAt = nextTime(note.updatedAt)))
        }
    }

    fun setDeleted(note: NoteDto, deleted: Boolean) = changeNote(note) {
        it.pauseClocks(System.currentTimeMillis()).copy(deleted = deleted, updatedAt = nextTime(it.updatedAt))
    }

    fun purge(note: NoteDto) = store.edit { library ->
        check(library.notes[note.syncId] == note && note.deleted && note.purged != true)
        val tombstone = NoteDto(note.syncId, "", "", false, true, note.createdAt,
            nextTime(note.updatedAt), purged = true)
        val merged = mergeChanges(library, ChangeSet(notes = listOf(tombstone))).first
        merged.copy(dirtyNotes = merged.dirtyNotes + note.syncId)
    }

    private fun changeNote(note: NoteDto, edit: (NoteDto) -> NoteDto) = store.edit { library ->
        check(library.notes[note.syncId] == note && note.purged != true) { "Note was changed" }
        library.save(edit(note))
    }

    fun assign(note: NoteDto, objectId: String?) = store.edit { library ->
        check(library.notes[note.syncId] == note && note.isTask && !note.deleted && note.purged != true)
        library.assign(requireNotNull(note.notebookSyncId), note.syncId, objectId)
    }

    fun addColumn(book: String, objectId: String?, name: String, role: BoardColumnRole?) =
        editBoard(book, objectId) { board, revision ->
            val columns = board.visibleColumns()
            val last = columns.lastOrNull()?.position ?: -1
            val next = if (last < Long.MAX_VALUE) last + 1 else last
            val column = BoardColumn(uuid(), validName(name), next, revision, role = role)
            board.placeColumn(column, columns.size, revision)
        }

    fun editColumn(book: String, objectId: String?, column: BoardColumn, name: String, role: BoardColumnRole?) =
        editBoard(book, objectId) { board, revision ->
            check(board.columns[column.id] == column && !column.deleted)
            board.putColumn(column.copy(name = validName(name), role = role, revision = revision))
        }

    fun orderColumn(book: String, objectId: String?, columnId: String, destinationId: String): List<String> {
        var savedOrder = emptyList<String>()
        editBoard(book, objectId) { board, revision ->
            val current = board.visibleColumns()
            val column = current.firstOrNull { it.id == columnId }
            val index = current.indexOfFirst { it.id == destinationId }
            check(index >= 0)
            val changed = board.placeColumn(checkNotNull(column), index, revision)
            savedOrder = changed.visibleColumns().map(BoardColumn::id)
            changed
        }
        return savedOrder
    }

    fun deleteColumn(book: String, objectId: String?, column: BoardColumn, destinationId: String?) =
        editBoard(book, objectId) { board, revision ->
            check(board.columns[column.id] == column && !column.deleted)
            checkNotNull(board.removeColumnTo(column.id, destinationId, revision))
        }

    fun move(book: String, objectId: String?, note: String, column: String?, target: QueueTarget? = null): MoveUndo? {
        var undo: MoveUndo? = null
        store.edit { library ->
            library.requireBoardMember(book, objectId, note)
            library.changeBoard(book, objectId) { board, revision ->
                val old = board.placements[note]
                val changed = if (target == null) board.placeAtEnd(note, column, revision)
                else board.moveInQueue(note, requireNotNull(column), target, revision)
                val updated = changed.placements[note]
                if (updated != null && updated != old) {
                    undo = MoveUndo(book, objectId, note, updated.revision, old)
                }
                changed
            }
        }
        return undo
    }

    fun undo(move: MoveUndo) = store.edit { library ->
        library.requireBoardMember(move.book, move.objectId, move.note)
        library.changeBoard(move.book, move.objectId) { board, revision ->
            check(board.placements[move.note]?.revision == move.appliedRevision) { "Card has changed" }
            val old = move.previous?.takeUnless { it.deleted }
            check(old?.columnId == null || board.columns[old.columnId]?.deleted == false) { "Column has changed" }
            if (old == null) board.putPlacement(board.placements.getValue(move.note).copy(columnId = null,
                position = Long.MAX_VALUE, revision = revision, deleted = true, queueRank = null))
            else board.putPlacement(old.copy(revision = revision))
        }
    }

    fun applyTemplate(book: String, objectId: String?, template: BoardTemplate,
        plan: com.notessync.app.notes.board.BoardTemplatePlan, destinations: Map<String, String?>) =
        editBoard(book, objectId) { board, revision ->
            requireNotNull(board.applyTemplate(template, plan, destinations,
                board.stableTemplateColumnIds(book, objectId, template, plan), revision)) { "Board has changed" }
        }

    fun saveTemplate(previous: BoardTemplate?, name: String, columns: List<BoardTemplateColumn>) = store.edit { library ->
        val id = previous?.id ?: uuid()
        val prior = library.workspace.templates.firstOrNull { it.id == id }?.let {
            BoardTemplatePayload.decode(it.id, it.payload)
        }
        check(prior == previous)
        val counter = prior?.revision?.counter ?: 0L
        check(counter < Long.MAX_VALUE)
        val template = BoardTemplate(id, validName(name), columns, BoardRevision(counter + 1, library.deviceId))
        val encoded = BoardTemplateDto(id, BoardTemplatePayload.encode(template))
        library.copy(workspace = library.workspace.copy(templates =
            library.workspace.templates.filterNot { it.id == id } + encoded))
    }

    fun saveFact(book: String, objectId: String?, note: String, column: String,
        old: BoardStageFact?, date: LocalDate?, recipient: String, comment: String) = store.edit { library ->
        library.requireBoardMember(book, objectId, note)
        val project = library.project(book)
        val board = (library.decodedBoard(book, objectId) as? BoardPayload.Editable)?.board
            ?: error("Unsupported board")
        check(board.columns[column]?.deleted == false)
        val others = project.facts.filterNot { it.objectId == objectId && it.fact.noteId == note && it.fact.columnId == column }
        check(library.fact(book, objectId, board, note, column) == old) { "Stage details were changed" }
        if (old?.dateEpochDay == date?.toEpochDay() && old?.recipient.orEmpty() == recipient.trim() &&
            old?.comment.orEmpty() == comment.trim()) return@edit library
        val fact = BoardStageFact(note, column, date?.toEpochDay(), recipient.trim(), comment.trim(), library.revision(project, board))
        require(fact.valid())
        library.updateProject(project.copy(facts = others + NotebookBoardFactDto(objectId, fact)))
    }

    private fun editBoard(book: String, objectId: String?, edit: (ObjectBoard, BoardRevision) -> ObjectBoard) =
        store.edit { it.changeBoard(book, objectId, edit) }

    private fun Library.changeBoard(book: String, objectId: String?, edit: (ObjectBoard, BoardRevision) -> ObjectBoard): Library {
        val notebook = writableBook(book)
        val project = project(book)
        check(objectId == null || (project.mode?.enabled == true && objectBelongs(book, objectId)))
        val before = (decodedBoard(book, objectId) as? BoardPayload.Editable)?.board ?: error("Unsupported board")
        val after = edit(before, revision(project, before))
        if (after == before) return this
        val payload = BoardPayloads.encode(after)
        return if (objectId == null) copy(notebooks = notebooks + (book to notebook.copy(boardPayload = payload)))
        else updateProject(project.copy(objects = project.objects.map {
            if (it.id == objectId) it.copy(boardPayload = payload) else it
        }))
    }

    private fun Library.requireBoardMember(book: String, objectId: String?, note: String) {
        val item = notes.getValue(note)
        writableBook(book)
        check(item.notebookSyncId == book && item.isTask && !item.deleted && item.purged != true)
        if (objectId != null) check(project(book).mode?.enabled == true && objectFor(item) == objectId)
    }

    private fun Library.assign(book: String, note: String, objectId: String?, allowDisabled: Boolean = false): Library {
        writableBook(book)
        check(objectBelongs(book, objectId))
        val initial = project(book)
        check(allowDisabled || initial.mode?.enabled == true)
        val leaving = initial.assignments.firstOrNull { it.noteSyncId == note }
        if (leaving?.objectId == objectId) return this
        var updated = this
        if (isBoardUuid(note)) {
            leaving?.objectId?.let { previous ->
                updated = updated.changeAssignmentBoard(book, previous) { board, revision ->
                    if (board.placements[note]?.deleted == false) {
                        board.putPlacement(BoardPlacement(note, null, 0, revision, deleted = true))
                    } else board
                }
            }
            if (objectId != null) {
                updated = updated.changeAssignmentBoard(book, objectId) { board, revision ->
                    val queue = board.visibleColumns().firstOrNull { it.role == BoardColumnRole.QUEUE }?.id
                    if (queue != null || board.placements[note]?.deleted == false) board.placeAtEnd(note, queue, revision)
                    else board
                }
            }
        }
        val project = updated.project(book)
        val assignment = NotebookObjectAssignmentDto(note, objectId, updated.revision(project))
        val without = updated.workspace.notebooks.map { it.copy(assignments = it.assignments.filterNot { item -> item.noteSyncId == note }) }
        return updated.copy(workspace = updated.workspace.copy(notebooks = without)).updateProject(
            project.copy(assignments = project.assignments.filterNot { it.noteSyncId == note } + assignment)
        )
    }

    private fun Library.changeAssignmentBoard(book: String, objectId: String,
        edit: (ObjectBoard, BoardRevision) -> ObjectBoard): Library {
        val project = project(book)
        val item = project.objects.firstOrNull { it.id == objectId } ?: return this
        val raw = item.boardPayload ?: return this
        val before = (BoardPayloads.decode(raw) as? BoardPayload.Editable)?.board ?: return this
        val after = edit(before, revision(project, before))
        if (before == after) return this
        val payload = BoardPayloads.encode(after)
        return updateProject(project.copy(objects = project.objects.map { if (it.id == objectId) it.copy(boardPayload = payload) else it }))
    }

    private fun Library.writableBook(id: String) =
        notebooks.getValue(id).also { check(!it.deleted && it.isDiary != true) }

    private fun Library.save(note: NoteDto) =
        copy(notes = notes + (note.syncId to note), dirtyNotes = dirtyNotes + note.syncId)

    private fun Library.revision(project: NotebookWorkspaceDto, board: ObjectBoard? = null): BoardRevision {
        val counter = maxOf(
            project.mode?.revision?.counter ?: 0L,
            project.objects.maxOfOrNull { it.revision.counter } ?: 0L,
            workspace.notebooks.maxOfOrNull { book -> book.assignments.maxOfOrNull { it.revision.counter } ?: 0L } ?: 0L,
            project.facts.maxOfOrNull { it.fact.revision.counter } ?: 0L,
            board?.nextRevision(deviceId)?.counter?.minus(1) ?: 0L
        )
        check(counter < Long.MAX_VALUE)
        return BoardRevision(counter + 1, deviceId)
    }
}

internal data class MoveUndo(
    val book: String,
    val objectId: String?,
    val note: String,
    val appliedRevision: BoardRevision,
    val previous: com.notessync.app.notes.board.BoardPlacement?
)

internal fun Library.fact(book: String, objectId: String?, board: ObjectBoard, note: String, column: String) =
    listOfNotNull(
        project(book).facts.firstOrNull { it.objectId == objectId && it.fact.noteId == note && it.fact.columnId == column }?.fact,
        board.facts["$note/$column"]
    ).maxWithOrNull(boardFactOrder)

internal fun Library.factsFor(book: String, objectId: String?, board: ObjectBoard): Map<String, BoardStageFact> =
    (board.facts.values + project(book).facts.filter { it.objectId == objectId }.map { it.fact })
        .groupBy(BoardStageFact::key).mapValues { (_, rows) -> rows.maxWith(boardFactOrder) }

private fun NoteDto.copyAsNewNote(id: String, now: Long, destination: CalendarOccurrence? = null) =
    copy(syncId = id, createdAt = now, updatedAt = now, dayKey = destination?.day ?: dayKey,
        calendarTime = destination?.minute?.let(::CalendarTimeDto) ?: calendarTime, isCompleted = false,
        taskCompletedAt = null, reminderAt = null, taskElapsedMillis = 0, taskTimerStartedAt = null,
        taskCountdownMillis = 0, taskCountdownEndAt = null,
        attachments = attachments.map { it.copy(syncId = uuid(), noteSyncId = id) },
        subtasks = subtasks?.map {
            it.copy(elapsedMillis = 0, startedAt = null, countdownMillis = 0,
                countdownEndAt = null, countdownFinishedAt = null)
        })

private fun validName(raw: String): String = raw.trim().also { require(it.isNotBlank() && it.length <= 120) }
