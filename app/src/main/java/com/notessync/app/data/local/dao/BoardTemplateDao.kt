package com.notessync.app.data.local.dao

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "board_templates")
internal data class BoardTemplateEntity(@PrimaryKey val id: String, val payload: String)

@Dao
internal interface BoardTemplateDao {
    @Query("SELECT * FROM board_templates ORDER BY id")
    fun observeAll(): Flow<List<BoardTemplateEntity>>

    @Query("SELECT * FROM board_templates WHERE id = :id")
    suspend fun get(id: String): BoardTemplateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: BoardTemplateEntity)
}
