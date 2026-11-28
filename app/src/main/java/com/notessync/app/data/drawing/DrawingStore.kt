package com.notessync.app.data.drawing

import androidx.sqlite.db.SupportSQLiteDatabase
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteDrawingEntity
import com.notessync.app.notes.drawing.Drawings

/** Caller owns the parent identity/access transaction; no point-by-point persistence. */
internal suspend fun replaceDrawing(db: AppDatabase, noteId: Long, raw: String) {
    Drawings.decode(raw)
    val dao = db.drawingDao(); val old = dao.get(noteId)
    if (old?.data.orEmpty() == raw) return
    if (raw.isEmpty()) { dao.clear(noteId); return }
    val bytes = raw.toByteArray(Charsets.UTF_8).size
    if (old == null) require(dao.count() < Drawings.MAX_DRAWINGS) { "Drawing library limit" }
    if (bytes > (old?.byteCount ?: 0)) require(dao.bytes() - (old?.byteCount ?: 0) + bytes <= Drawings.MAX_LIBRARY_BYTES) { "Drawing library limit" }
    dao.put(NoteDrawingEntity(noteId, bytes, raw))
}

internal fun validateDrawingSnapshot(db: SupportSQLiteDatabase, cancelled: () -> Unit) {
    var total = 0L; var count = 0
    db.query("SELECT d.noteId,d.byteCount,length(CAST(d.data AS BLOB)),n.isPurged FROM note_drawings d LEFT JOIN notes n ON n.id=d.noteId").use { cursor ->
        while (cursor.moveToNext()) {
            cancelled(); count++
            require(count <= Drawings.MAX_DRAWINGS && !cursor.isNull(3) && cursor.getInt(3) == 0) { "Invalid drawing owner" }
            val size = cursor.getLong(2)
            require(size in 1..Drawings.MAX_BYTES.toLong() && size == cursor.getLong(1)) { "Invalid drawing size" }
            total += size; require(total <= Drawings.MAX_LIBRARY_BYTES) { "Drawing library limit" }
        }
    }
    db.query("SELECT data FROM note_drawings").use { cursor -> while (cursor.moveToNext()) {
        cancelled(); require(Drawings.decode(cursor.getString(0)).present) { "Empty drawing row" }
    } }
}
