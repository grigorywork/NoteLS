package com.notessync.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.notessync.app.data.local.entity.NotebookObjectAssignmentEntity
import com.notessync.app.data.local.entity.NotebookObjectEntity
import com.notessync.app.data.local.entity.NotebookObjectModeEntity
import kotlinx.coroutines.flow.Flow

internal data class NotebookObjectSummary(val id: String, val name: String)
internal data class NotebookObjectOwner(val id: String, val notebookId: Long)

@Dao
internal interface NotebookObjectDao {
    @Query(
        """SELECT m.enabled
           FROM notebook_object_modes m
           JOIN notebooks n ON n.id = m.notebookId
           WHERE n.id = :notebookId AND n.syncId = :notebookSyncId
             AND n.isDeleted = 0 AND n.isDiary = 0 AND (:allowProtected OR n.isProtected = 0)"""
    )
    fun observeMode(notebookId: Long, notebookSyncId: String, allowProtected: Boolean): Flow<Boolean?>

    @Query(
        """SELECT o.id, o.name
           FROM notebook_objects o
           JOIN notebooks n ON n.id = o.notebookId
           WHERE n.id = :notebookId AND n.syncId = :notebookSyncId
             AND n.isDeleted = 0 AND n.isDiary = 0 AND (:allowProtected OR n.isProtected = 0)
             AND o.deleted = 0
           ORDER BY o.name COLLATE NOCASE, o.id"""
    )
    fun observeSummaries(notebookId: Long, notebookSyncId: String, allowProtected: Boolean): Flow<List<NotebookObjectSummary>>

    @Query(
        """SELECT o.boardPayload
           FROM notebook_objects o
           JOIN notebooks n ON n.id = o.notebookId
           JOIN notebook_object_modes m ON m.notebookId = n.id
           WHERE o.id = :id AND n.id = :notebookId AND n.syncId = :notebookSyncId
             AND n.isDeleted = 0 AND n.isDiary = 0 AND (:allowProtected OR n.isProtected = 0)
             AND m.enabled = 1 AND o.deleted = 0"""
    )
    fun observeBoard(notebookId: Long, notebookSyncId: String, id: String, allowProtected: Boolean): Flow<String?>

    @Query("SELECT * FROM notebook_object_modes WHERE notebookId = :notebookId")
    suspend fun mode(notebookId: Long): NotebookObjectModeEntity?

    @Query("SELECT * FROM notebook_objects WHERE notebookId = :notebookId AND id = :id")
    suspend fun get(notebookId: Long, id: String): NotebookObjectEntity?

    @Query("SELECT * FROM notebook_object_assignments WHERE noteSyncId = :noteSyncId")
    suspend fun assignment(noteSyncId: String): NotebookObjectAssignmentEntity?

    @Query("SELECT * FROM notebook_objects WHERE id IN (:ids)")
    suspend fun objectsByIds(ids: List<String>): List<NotebookObjectEntity>

    @Query("SELECT id, notebookId FROM notebook_objects WHERE id IN (:ids)")
    suspend fun objectOwners(ids: List<String>): List<NotebookObjectOwner>

    @Query("SELECT * FROM notebook_object_assignments WHERE noteSyncId IN (:ids)")
    suspend fun assignmentsByIds(ids: List<String>): List<NotebookObjectAssignmentEntity>

    @Query("DELETE FROM notebook_object_assignments WHERE notebookId = :notebookId")
    suspend fun deleteAssignments(notebookId: Long)

    @Query("DELETE FROM notebook_objects WHERE notebookId = :notebookId")
    suspend fun deleteObjects(notebookId: Long)

    @Query("DELETE FROM notebook_object_modes WHERE notebookId = :notebookId")
    suspend fun deleteMode(notebookId: Long)

    @Query(
        """SELECT EXISTS (
               SELECT 1 FROM notebook_object_assignments a
               JOIN notebook_objects o ON o.id = a.objectId AND o.notebookId = a.notebookId
               JOIN notebook_object_modes m ON m.notebookId = o.notebookId
               WHERE a.noteSyncId = :noteSyncId AND a.notebookId = :notebookId
                 AND o.id = :objectId AND o.deleted = 0 AND m.enabled = 1
           )"""
    )
    suspend fun isMember(notebookId: Long, noteSyncId: String, objectId: String): Boolean

    @Query("UPDATE notebook_objects SET boardPayload = :payload WHERE notebookId = :notebookId AND id = :id AND deleted = 0")
    suspend fun updateBoard(notebookId: Long, id: String, payload: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMode(mode: NotebookObjectModeEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putObject(entry: NotebookObjectEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAssignment(entry: NotebookObjectAssignmentEntity)
}
