package com.notessync.app.data.board

import androidx.sqlite.db.SupportSQLiteDatabase
import com.notessync.app.notes.board.BoardPayloads

internal fun validateBoardSnapshot(db: SupportSQLiteDatabase, cancelled: () -> Unit) {
    db.query(
        "SELECT length(CAST(b.payload AS BLOB)), n.isDiary, typeof(b.payload) " +
            "FROM object_boards b LEFT JOIN notebooks n ON n.id = b.notebookId"
    ).use { cursor ->
        while (cursor.moveToNext()) {
            cancelled()
            require(cursor.getString(2) == "text" && cursor.getLong(0) in 1..BoardPayloads.MAX_BYTES.toLong())
            require(!cursor.isNull(1) && cursor.getInt(1) == 0)
        }
    }
    db.query("SELECT payload FROM object_boards").use { cursor ->
        while (cursor.moveToNext()) {
            cancelled()
            BoardPayloads.decode(cursor.getString(0))
        }
    }
}
