package com.notessync.app.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

/** Kept outside NoteEntity so list/widget/analytics queries never fetch vector payloads. */
@Entity(tableName = "note_drawings", foreignKeys = [ForeignKey(entity = NoteEntity::class,
    parentColumns = ["id"], childColumns = ["noteId"], onDelete = ForeignKey.CASCADE)])
data class NoteDrawingEntity(@PrimaryKey val noteId: Long, val byteCount: Int, val data: String)
