package com.notessync.app.data.local.dao

import androidx.room.Embedded
import androidx.sqlite.db.SimpleSQLiteQuery
import com.notessync.app.data.local.entity.NoteEntity
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Query projection only. Text members contain bounded HEX byte fragments until assembled. */
data class NoteFragment(@Embedded val note: NoteEntity, val fragmentIndex: Int, val fragmentCount: Int,
    val linkedNotebookSyncId: String?, val linkedNotebookDiary: Boolean, val linkedDrawingData: String)

/** Keeps a complete parent and its drawing in one statement without a complete text in a cursor row. */
internal object NoteFragments {
    private const val CHUNK = 16 * 1024
    private val textFields = listOf("syncId", "title", "content", "textFormat", "tablesData", "noteColor",
        "taskColor", "passwordHash", "passwordSalt", "linkedNotebookSyncId", "linkedDrawingData")
    private val scalarFields = listOf("id", "notebookId", "isFavorite", "isDeleted", "isPurged", "isPinned",
        "createdAt", "reminderAt", "taskDueAt", "dayKey", "calendarMinute", "isTask", "isCompleted", "taskPriority",
        "taskElapsedMillis", "taskTimerStartedAt", "taskCountdownMillis", "taskCountdownEndAt", "taskCompletedAt",
        "isProtected", "updatedAt", "dirty", "linkedNotebookDiary")

    // These SQL fragments are internal fixed statements, never user-provided identifiers or order clauses.
    fun query(selected: String, args: Array<out Any?> = emptyArray(), order: String = "id"): SimpleSQLiteQuery {
        val bytes = textFields.joinToString(",") { "COALESCE(LENGTH(CAST($it AS BLOB)),0)" }
        val pieces = "MAX(1,(MAX($bytes)+${CHUNK - 1})/$CHUNK)"
        val projection = scalarFields.joinToString(",") + ",fragmentIndex,fragmentCount," + textFields.joinToString(",") {
            "CASE WHEN $it IS NULL THEN NULL ELSE HEX(SUBSTR(CAST($it AS BLOB),fragmentIndex*$CHUNK+1,$CHUNK)) END AS $it"
        }
        val sql = "WITH RECURSIVE selected AS ($selected), numbered AS (SELECT selected.*,$pieces AS fragmentCount FROM selected), " +
            "series(fragmentIndex) AS (SELECT 0 UNION ALL SELECT fragmentIndex+1 FROM series " +
            "WHERE fragmentIndex+1<(SELECT MAX(fragmentCount) FROM numbered)) " +
            // Business sort keys can tie. Keep every note's parts adjacent before assembly.
            "SELECT $projection FROM numbered CROSS JOIN series WHERE fragmentIndex<fragmentCount ORDER BY $order,id,fragmentIndex"
        return SimpleSQLiteQuery(sql, args)
    }

    fun ordinary(selected: String, args: Array<out Any?> = emptyArray(), order: String = "id") =
        query("SELECT source.*,NULL AS linkedNotebookSyncId,0 AS linkedNotebookDiary,'' AS linkedDrawingData FROM ($selected) source", args, order)

    private fun values(row: NoteFragment) = with(row.note) {
        listOf(syncId, title, content, textFormat, tablesData, noteColor, taskColor, passwordHash, passwordSalt,
            row.linkedNotebookSyncId, row.linkedDrawingData)
    }
    private fun metadata(note: NoteEntity) = note.copy(syncId = "", title = "", content = "", textFormat = "",
        tablesData = "", noteColor = "", taskColor = "", passwordHash = null, passwordSalt = null)

    suspend fun assemble(rows: List<NoteFragment>): List<SyncNoteRow> {
        val result = ArrayList<SyncNoteRow>()
        var index = 0
        val work = currentCoroutineContext()
        while (index < rows.size) {
            work.ensureActive()
            val first = rows[index]
            require(first.fragmentIndex == 0 && first.fragmentCount > 0)
            val header = metadata(first.note)
            val buffers = values(first).map { if (it == null) null else ByteArrayOutputStream() }
            for (part in 0 until first.fragmentCount) {
                work.ensureActive()
                require(index < rows.size)
                val row = rows[index++]
                require(row.note.id == first.note.id && row.fragmentIndex == part && row.fragmentCount == first.fragmentCount &&
                    row.linkedNotebookDiary == first.linkedNotebookDiary && metadata(row.note) == header)
                for ((column, value) in values(row).withIndex()) {
                    val buffer = buffers[column]
                    require((buffer == null) == (value == null))
                    if (buffer != null && value != null) {
                        require(value.length % 2 == 0 && value.length <= 2 * CHUNK)
                        val bytes = ByteArray(value.length / 2)
                        for (i in bytes.indices) {
                            val high = value[2 * i].digitToIntOrNull(16) ?: error("Invalid note fragment")
                            val low = value[2 * i + 1].digitToIntOrNull(16) ?: error("Invalid note fragment")
                            bytes[i] = ((high shl 4) or low).toByte()
                        }
                        buffer.write(bytes)
                    }
                }
            }
            // UTF-8 code points may straddle chunks. Decode only the complete field, preserving NUL.
            val strings = buffers.map { bytes -> bytes?.let {
                Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(it.toByteArray())).toString()
            } }
            val note = first.note.copy(syncId = strings[0]!!, title = strings[1]!!, content = strings[2]!!,
                textFormat = strings[3]!!, tablesData = strings[4]!!, noteColor = strings[5]!!, taskColor = strings[6]!!,
                passwordHash = strings[7], passwordSalt = strings[8])
            result.add(SyncNoteRow(note, strings[9], first.linkedNotebookDiary, strings[10]!!))
        }
        return result
    }
}
