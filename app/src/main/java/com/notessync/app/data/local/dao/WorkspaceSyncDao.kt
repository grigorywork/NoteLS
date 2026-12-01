package com.notessync.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query

internal data class WorkspaceSyncRow(
    val kind: Int,
    val owner: String?,
    val id: String?,
    val flag: Boolean,
    val name: String?,
    val parentObject: String?,
    val counter: Long,
    val replica: String?,
    val payload: String?
)

@Dao
internal interface WorkspaceSyncDao {
    @Query(
        """SELECT 0 AS kind, n.syncId AS owner, NULL AS id, m.enabled AS flag, NULL AS name,
                  NULL AS parentObject, m.revisionCounter AS counter, m.revisionReplicaId AS replica, NULL AS payload
           FROM notebook_object_modes m JOIN notebooks n ON n.id = m.notebookId
           WHERE n.isDeleted = 0 AND n.isDiary = 0
           UNION ALL
           SELECT 1, n.syncId, o.id, o.deleted, o.name, NULL, o.revisionCounter, o.revisionReplicaId, o.boardPayload
           FROM notebook_objects o JOIN notebooks n ON n.id = o.notebookId
           WHERE n.isDeleted = 0 AND n.isDiary = 0
           UNION ALL
           SELECT 2, n.syncId, a.noteSyncId, 0, NULL, a.objectId, a.revisionCounter, a.revisionReplicaId, NULL
           FROM notebook_object_assignments a JOIN notebooks n ON n.id = a.notebookId
           WHERE n.isDeleted = 0 AND n.isDiary = 0
           UNION ALL
           SELECT 3, NULL, t.id, 0, NULL, NULL, 0, NULL, t.payload FROM board_templates t
           ORDER BY kind, owner, id"""
    )
    suspend fun snapshot(): List<WorkspaceSyncRow>
}
