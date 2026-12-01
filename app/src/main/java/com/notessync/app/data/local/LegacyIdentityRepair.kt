package com.notessync.app.data.local

import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

/** Data-only repairs run on live/staged databases before UI reads identities or deleted container links. */
internal object LegacyIdentityRepair : RoomDatabase.Callback() {
    override fun onOpen(db: SupportSQLiteDatabase) {
        super.onOpen(db)
        db.beginTransaction()
        try {
            // A notebook deletion keeps its notes; old partial syncs may have left an inaccessible parent.
            db.execSQL("UPDATE notes SET notebookId = NULL WHERE notebookId IN (SELECT id FROM notebooks WHERE isDeleted = 1)")
            repairLegacySyncIdentities(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}

internal fun repairLegacySyncIdentities(db: SupportSQLiteDatabase) {
    val now = System.currentTimeMillis()
    for (table in listOf("notes", "notebooks")) {
        db.execSQL(
            """UPDATE `$table` SET syncId = lower(
                 hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' ||
                 substr(hex(randomblob(2)), 2, 3) || '-' || substr('89ab', (random() & 3) + 1, 1) ||
                 substr(hex(randomblob(2)), 2, 3) || '-' || hex(randomblob(6))
               ), dirty = 1, updatedAt =
                 CASE WHEN updatedAt < 9223372036854775807 THEN MAX(updatedAt + 1, ?) ELSE updatedAt END
               WHERE syncId = ''""",
            arrayOf(now)
        )
    }
}
