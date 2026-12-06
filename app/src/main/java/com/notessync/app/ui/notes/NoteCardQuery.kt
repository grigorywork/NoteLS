package com.notessync.app.ui.notes

import androidx.sqlite.db.SimpleSQLiteQuery
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.security.ProtectionState

/** SUBSTR counts Unicode codepoints: body <=4000 UTF16 units, clipped again at the visible2000-unit boundary. */
private const val CARD_ID_AND_TITLE = "notes.id, notes.syncId, SUBSTR(notes.title,1,256) AS title, "
private const val CARD_METADATA = "notes.notebookId, notes.isFavorite, notes.isDeleted, notes.isPurged, " +
    "notes.isPinned, SUBSTR(notes.noteColor,1,16) AS noteColor, notes.taskDueAt, notes.isTask, notes.isCompleted, " +
    "SUBSTR(notes.taskColor,1,16) AS taskColor, notes.taskPriority, notes.taskElapsedMillis, notes.taskTimerStartedAt, " +
    "notes.taskCountdownMillis, notes.taskCountdownEndAt, notes.isProtected, notes.updatedAt"

internal const val NOTE_CARD_COLUMNS = CARD_ID_AND_TITLE + "SUBSTR(notes.content,1,2000) AS content, " +
    "SUBSTR(notes.textFormat,1,250001) AS textFormat, (notes.tablesData != '') AS hasTables, " + CARD_METADATA

internal const val COMPACT_NOTE_CARD_COLUMNS = CARD_ID_AND_TITLE +
    "'' AS content, '' AS textFormat, 0 AS hasTables, " + CARD_METADATA

private const val BOARD_CARD_COLUMNS = CARD_ID_AND_TITLE +
    "CASE WHEN notes.isTask = 0 THEN SUBSTR(notes.content,1,2000) ELSE '' END AS content, " +
    "'' AS textFormat, 0 AS hasTables, " + CARD_METADATA

internal fun buildBoardCardQuery(owner: NotebookEntity, search: String, sort: NoteSort,
    access: ProtectionState, objectId: String? = null, tasksOnly: Boolean = false): SimpleSQLiteQuery {
    val sql = StringBuilder("SELECT $BOARD_CARD_COLUMNS FROM notes")
    if (objectId != null) sql.append(" INDEXED BY index_notes_syncId")
    sql.append(" JOIN notebooks ON notebooks.id = notes.notebookId")
    if (objectId != null) sql.append(
        """ JOIN notebook_object_assignments a ON a.noteSyncId = notes.syncId AND a.notebookId = notes.notebookId
            JOIN notebook_objects o ON o.id = a.objectId AND o.notebookId = a.notebookId
            JOIN notebook_object_modes m ON m.notebookId = o.notebookId"""
    )
    sql.append(
        " WHERE notes.notebookId = ? AND notebooks.syncId = ? AND notebooks.syncId != ''" +
            " AND notebooks.isDeleted = 0 AND notebooks.isDiary = 0 AND (notebooks.isProtected = 0 OR ? = 1)" +
            " AND notes.isPurged = 0 AND notes.isDeleted = 0"
    )
    val args = mutableListOf<Any>(owner.id, owner.syncId, if (owner.id in access.notebookIds) 1 else 0)
    if (objectId != null) {
        sql.append(" AND o.id = ? AND o.deleted = 0 AND m.enabled = 1")
        args.add(objectId)
    }
    if (tasksOnly) sql.append(" AND notes.isTask = 1")
    sql.appendCardProtection(access.taskSyncIds, args)
    sql.appendCardSearch(search, args)
    sql.appendCardOrder(sort)
    return SimpleSQLiteQuery(sql.toString(), args.toTypedArray())
}

internal fun StringBuilder.appendCardProtection(unlockedTaskIds: Set<String>, args: MutableList<Any>) {
    append(" AND (notes.isProtected = 0")
    if (unlockedTaskIds.isNotEmpty()) {
        append(" OR (notes.syncId != '' AND notes.syncId IN (${unlockedTaskIds.joinToString(",") { "?" }}))")
        args.addAll(unlockedTaskIds)
    }
    append(")")
}

private val CARD_SEARCH_NUMBER = Regex("[0-9]{3,}")

internal fun StringBuilder.appendCardSearch(search: String, args: MutableList<Any>) {
    if (search.isBlank()) return
    val literal = search.trim()
    val needle = "?${args.size + 1}"
    args.add(literal)
    val titleMatch = "INSTR(LOWER(notes.title), LOWER($needle)) > 0"
    val bodyMatch = "INSTR(LOWER(notes.content), LOWER($needle)) > 0"
    // Keep even the escaped UTF-8 pattern below SQLite's LIKE limit.
    val shortSearch = literal.length <= 4_096 && '\u0000' !in literal
    val digits = if (shortSearch) CARD_SEARCH_NUMBER.findAll(literal).maxByOrNull { it.range.last - it.range.first }?.value else null
    if (digits != null) {
        // LOWER preserves digits, so a date or record number can reject a row before folding long text.
        val number = "?${args.size + 1}"
        args.add(digits)
        append(" AND ((INSTR(notes.title, $number) > 0 AND $titleMatch)" +
            " OR (INSTR(notes.content, $number) > 0 AND $bodyMatch))")
    } else if (shortSearch) {
        val pattern = "?${args.size + 1}"
        args.add("%${NotesViewModel.escapeLike(literal)}%")
        // Android SQLite may provide Unicode LOWER. Use LIKE only with matching ASCII rules.
        val asciiCaseRules = "LOWER('ÉЁΣİK') = 'ÉЁΣİK' AND 'A' LIKE 'a' AND 'Ё' NOT LIKE 'ё'"
        // LIKE stops at embedded NUL. Keep the original match for those stored values.
        append(" AND (($asciiCaseRules AND" +
            " (notes.title LIKE $pattern ESCAPE '\\' OR notes.content LIKE $pattern ESCAPE '\\'" +
            " OR (INSTR(notes.title, CHAR(0)) > 0 AND $titleMatch)" +
            " OR (INSTR(notes.content, CHAR(0)) > 0 AND $bodyMatch))" +
            ") OR (NOT ($asciiCaseRules) AND ($titleMatch OR $bodyMatch)))")
    } else {
        append(" AND ($titleMatch OR $bodyMatch)")
    }
}

internal fun StringBuilder.appendCardOrder(sort: NoteSort) {
    append(when (sort) {
        NoteSort.BY_DATE -> " ORDER BY notes.isPinned DESC, notes.updatedAt DESC, notes.id DESC"
        NoteSort.BY_NAME -> " ORDER BY notes.isPinned DESC, notes.title COLLATE NOCASE ASC, notes.id DESC"
        NoteSort.BY_DUE -> " ORDER BY notes.isPinned DESC, notes.taskDueAt IS NULL ASC, notes.taskDueAt ASC, notes.taskPriority DESC, notes.updatedAt DESC, notes.id DESC"
    })
}
