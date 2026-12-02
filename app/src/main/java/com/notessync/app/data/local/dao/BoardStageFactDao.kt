package com.notessync.app.data.local.dao

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.notessync.app.data.local.entity.NotebookEntity
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "board_stage_facts",
    primaryKeys = ["notebookId", "boardId", "noteSyncId", "columnId"],
    foreignKeys = [ForeignKey(
        entity = NotebookEntity::class,
        parentColumns = ["id"],
        childColumns = ["notebookId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index("noteSyncId")]
)
internal data class BoardStageFactEntity(
    val notebookId: Long,
    /** Empty for the notebook's regular board. */
    val boardId: String,
    val noteSyncId: String,
    val columnId: String,
    val payload: String
)

@Dao
internal interface BoardStageFactDao {
    @Query(
        """SELECT f.payload FROM board_stage_facts f
           JOIN notebooks n ON n.id = f.notebookId
           WHERE f.notebookId = :notebookId AND f.boardId = :boardId AND n.syncId = :syncId
             AND n.isDeleted = 0 AND n.isDiary = 0 AND (:allowProtected OR n.isProtected = 0)
             AND EXISTS (
               SELECT 1 FROM notes INDEXED BY index_notes_syncId
               WHERE notes.syncId = f.noteSyncId AND notes.notebookId = f.notebookId
                 AND notes.isTask = 1 AND notes.isPurged = 0 AND notes.isDeleted = 0
                 AND (notes.isProtected = 0 OR notes.syncId IN (:unlockedTasks))
             )
             AND (:boardId = '' OR EXISTS (
               SELECT 1 FROM notebook_objects o
               JOIN notebook_object_modes m ON m.notebookId = o.notebookId
               WHERE o.id = :boardId AND o.notebookId = :notebookId AND o.deleted = 0 AND m.enabled = 1
             ))
             AND (:boardId = '' OR EXISTS (
               SELECT 1 FROM notebook_object_assignments a
               WHERE a.objectId = :boardId AND a.notebookId = :notebookId AND a.noteSyncId = f.noteSyncId
             ))"""
    )
    fun observe(notebookId: Long, syncId: String, boardId: String, allowProtected: Boolean,
        unlockedTasks: List<String>): Flow<List<String>>

    @Query(
        """SELECT * FROM board_stage_facts
           WHERE notebookId = :notebookId AND boardId = :boardId AND noteSyncId = :note AND columnId = :column"""
    )
    suspend fun get(notebookId: Long, boardId: String, note: String, column: String): BoardStageFactEntity?

    @Query(
        """SELECT * FROM board_stage_facts
           WHERE notebookId = :notebookId AND boardId = :boardId
             AND columnId = :column AND noteSyncId IN (:notes)"""
    )
    suspend fun getForStage(notebookId: Long, boardId: String, column: String, notes: List<String>): List<BoardStageFactEntity>

    @Query("SELECT syncId FROM notes WHERE syncId IN (:ids) AND isPurged = 1")
    suspend fun purgedNotes(ids: List<String>): List<String>

    @Query("DELETE FROM board_stage_facts WHERE noteSyncId = :identity")
    suspend fun deleteForNote(identity: String)

    @Query("DELETE FROM board_stage_facts WHERE notebookId = :notebookId")
    suspend fun deleteForNotebook(notebookId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: BoardStageFactEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(rows: List<BoardStageFactEntity>)
}
