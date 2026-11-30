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

    @Query("SELECT * FROM object_boards WHERE notebookId = :notebookId")
    fun observe(notebookId: Long): Flow<ObjectBoardEntity?>

    @Query("DELETE FROM object_boards WHERE notebookId = :notebookId")
    suspend fun delete(notebookId: Long)

    @Upsert
    suspend fun put(board: ObjectBoardEntity)
}
