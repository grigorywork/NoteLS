package com.notessync.app.data.board

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.notessync.app.data.local.repairLegacySyncIdentities

internal val notebookObjectMigration = object : Migration(22, 23) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS notebook_object_modes (
                notebookId INTEGER NOT NULL PRIMARY KEY,
                enabled INTEGER NOT NULL,
                revisionCounter INTEGER NOT NULL,
                revisionReplicaId TEXT NOT NULL,
                FOREIGN KEY(notebookId) REFERENCES notebooks(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )"""
        )
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS notebook_objects (
                id TEXT NOT NULL PRIMARY KEY,
                notebookId INTEGER NOT NULL,
                name TEXT NOT NULL,
                deleted INTEGER NOT NULL,
                revisionCounter INTEGER NOT NULL,
                revisionReplicaId TEXT NOT NULL,
                boardPayload TEXT,
                FOREIGN KEY(notebookId) REFERENCES notebooks(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )"""
        )
        db.execSQL(
            """CREATE INDEX IF NOT EXISTS index_notebook_objects_notebookId_deleted_name
               ON notebook_objects(notebookId, deleted, name)"""
        )
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS notebook_object_assignments (
                noteSyncId TEXT NOT NULL PRIMARY KEY,
                notebookId INTEGER NOT NULL,
                objectId TEXT,
                revisionCounter INTEGER NOT NULL,
                revisionReplicaId TEXT NOT NULL,
                FOREIGN KEY(notebookId) REFERENCES notebooks(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )"""
        )
        db.execSQL(
            """CREATE INDEX IF NOT EXISTS index_notebook_object_assignments_notebookId_objectId
               ON notebook_object_assignments(notebookId, objectId)"""
        )
        db.execSQL("CREATE TABLE IF NOT EXISTS board_templates (id TEXT NOT NULL PRIMARY KEY, payload TEXT NOT NULL)")
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS board_stage_facts (
                notebookId INTEGER NOT NULL,
                boardId TEXT NOT NULL,
                noteSyncId TEXT NOT NULL,
                columnId TEXT NOT NULL,
                payload TEXT NOT NULL,
                PRIMARY KEY(notebookId, boardId, noteSyncId, columnId),
                FOREIGN KEY(notebookId) REFERENCES notebooks(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )"""
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_board_stage_facts_noteSyncId ON board_stage_facts(noteSyncId)")
        repairLegacySyncIdentities(db)
    }
}
