package com.notessync.app.data.local.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Query
import com.notessync.app.data.local.entity.NotebookEntity

internal data class WorkspaceSyncRow(
    val kind: Int,
    val owner: String?,
    val id: String?,
    val flag: Boolean,
    val name: String?,
    val parentObject: String?,
    val counter: Long,
    val replica: String?,
    val payload: String?,
    @Embedded(prefix = "book_") val notebook: NotebookEntity?
)

@Dao
internal interface WorkspaceSyncDao {
    @Query(
        """SELECT -1 AS kind, n.syncId AS owner, NULL AS id, 0 AS flag, NULL AS name,
                  NULL AS parentObject, 0 AS counter, NULL AS replica, b.payload AS payload,
                  n.id AS book_id, n.syncId AS book_syncId, n.name AS book_name,
                  n.isDeleted AS book_isDeleted, n.isProtected AS book_isProtected,
                  n.passwordHash AS book_passwordHash, n.passwordSalt AS book_passwordSalt,
                  n.createdAt AS book_createdAt, n.updatedAt AS book_updatedAt,
                  n.dirty AS book_dirty, n.isDiary AS book_isDiary
           FROM notebooks n
           LEFT JOIN object_boards b ON b.notebookId = n.id AND n.isDiary = 0 AND n.isDeleted = 0
           WHERE n.dirty = 1 OR n.updatedAt > :since OR b.notebookId IS NOT NULL
              OR (n.isDeleted = 0 AND n.isDiary = 0 AND (
                  EXISTS (SELECT 1 FROM notebook_object_modes m WHERE m.notebookId = n.id)
                  OR EXISTS (SELECT 1 FROM notebook_objects o WHERE o.notebookId = n.id)
                  OR EXISTS (SELECT 1 FROM notebook_object_assignments a WHERE a.notebookId = n.id)
                  OR EXISTS (SELECT 1 FROM board_stage_facts f WHERE f.notebookId = n.id)
              ))
           UNION ALL
           SELECT 0, n.syncId, NULL, m.enabled, NULL, NULL, m.revisionCounter, m.revisionReplicaId, NULL,
                  NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL
           FROM notebook_object_modes m JOIN notebooks n ON n.id = m.notebookId
           WHERE n.isDeleted = 0 AND n.isDiary = 0
           UNION ALL
           SELECT 1, n.syncId, o.id, o.deleted, o.name, NULL, o.revisionCounter, o.revisionReplicaId, o.boardPayload,
                  NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL
           FROM notebook_objects o JOIN notebooks n ON n.id = o.notebookId
           WHERE n.isDeleted = 0 AND n.isDiary = 0
           UNION ALL
           SELECT 2, n.syncId, a.noteSyncId, 0, NULL, a.objectId, a.revisionCounter, a.revisionReplicaId, NULL,
                  NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL
           FROM notebook_object_assignments a JOIN notebooks n ON n.id = a.notebookId
           WHERE n.isDeleted = 0 AND n.isDiary = 0
           UNION ALL
           SELECT 3, NULL, t.id, 0, NULL, NULL, 0, NULL, t.payload,
                  NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL
           FROM board_templates t
           UNION ALL
           SELECT 4, n.syncId, f.noteSyncId, 0, f.columnId, NULLIF(f.boardId, ''), 0, NULL, f.payload,
                  NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL
           FROM board_stage_facts f JOIN notebooks n ON n.id = f.notebookId
           WHERE n.isDeleted = 0 AND n.isDiary = 0"""
    )
    suspend fun snapshot(since: Long): List<WorkspaceSyncRow>
}
