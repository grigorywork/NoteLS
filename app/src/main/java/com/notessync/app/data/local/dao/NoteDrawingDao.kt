package com.notessync.app.data.local.dao

import androidx.room.*
import com.notessync.app.data.local.entity.NoteDrawingEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface NoteDrawingDao {
    @Query("SELECT * FROM note_drawings WHERE noteId = :id")
    suspend fun get(id: Long): NoteDrawingEntity?
    @Query("SELECT * FROM note_drawings WHERE noteId = :id")
    fun observe(id: Long): Flow<NoteDrawingEntity?>
    @Query("SELECT * FROM note_drawings WHERE noteId IN (:ids)")
    suspend fun getForNotes(ids: List<Long>): List<NoteDrawingEntity>
    @Query("SELECT COUNT(*) FROM note_drawings")
    suspend fun count(): Long
    @Query("SELECT COALESCE(SUM(byteCount),0) FROM note_drawings")
    suspend fun bytes(): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: NoteDrawingEntity)
    @Query("DELETE FROM note_drawings WHERE noteId = :id")
    suspend fun clear(id: Long)
}
