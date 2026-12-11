package com.notessync.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.io.File
import java.util.UUID

@Entity(
    tableName = "attachments",
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["noteId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("noteId"), Index("syncId")]
)
data class AttachmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val syncId: String = UUID.randomUUID().toString(),
    val noteId: Long,
    val filePath: String,
    val mimeType: String,
    val sizeBytes: Long,
    val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "240") val displayWidthDp: Int = 240,
    @ColumnInfo(defaultValue = "180") val displayHeightDp: Int = 180,
    @ColumnInfo(defaultValue = "0") val previewRevision: Long = 0,
    val displayName: String? = null,
    val expectedSyncSha256: String? = null
)

private val SHA256 = Regex("[0-9a-f]{64}")

internal fun AttachmentEntity.expectedDigest(): String? {
    if (expectedSyncSha256 != null) return expectedSyncSha256
    val prefix = "await-$syncId-"
    val name = File(filePath).name
    return name.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)?.takeIf(SHA256::matches)
}
