package com.notessync.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.notessync.app.data.local.entity.ObjectBoardEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ObjectBoardDao {
    @Query("SELECT * FROM object_boards WHERE notebookId = :notebookId")
    suspend fun get(notebookId: Long): ObjectBoardEntity?

    @Query(
        """SELECT b.* FROM object_boards b JOIN notebooks n ON n.id = b.notebookId
           WHERE n.id = :notebookId AND n.syncId = :syncId AND n.isDeleted = 0 AND n.isDiary = 0"""
    )
    fun observe(notebookId: Long, syncId: String): Flow<ObjectBoardEntity?>

    @Query("DELETE FROM object_boards WHERE notebookId = :notebookId")
    suspend fun delete(notebookId: Long)

    @Upsert
    suspend fun put(board: ObjectBoardEntity)
}
