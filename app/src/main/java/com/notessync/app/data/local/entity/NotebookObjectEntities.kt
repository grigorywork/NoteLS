package com.notessync.app.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "notebook_object_modes",
    foreignKeys = [ForeignKey(
        entity = NotebookEntity::class,
        parentColumns = ["id"],
        childColumns = ["notebookId"],
        onDelete = ForeignKey.CASCADE
    )]
)
internal data class NotebookObjectModeEntity(
    @PrimaryKey val notebookId: Long,
    val enabled: Boolean,
    val revisionCounter: Long,
    val revisionReplicaId: String
)

@Entity(
    tableName = "notebook_objects",
    foreignKeys = [ForeignKey(
        entity = NotebookEntity::class,
        parentColumns = ["id"],
        childColumns = ["notebookId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index(value = ["notebookId", "deleted", "name"])]
)
internal data class NotebookObjectEntity(
    @PrimaryKey val id: String,
    val notebookId: Long,
    val name: String,
    val deleted: Boolean,
    val revisionCounter: Long,
    val revisionReplicaId: String,
    val boardPayload: String? = null
)

@Entity(
    tableName = "notebook_object_assignments",
    foreignKeys = [ForeignKey(
        entity = NotebookEntity::class,
        parentColumns = ["id"],
        childColumns = ["notebookId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index(value = ["notebookId", "objectId"])]
)
internal data class NotebookObjectAssignmentEntity(
    @PrimaryKey val noteSyncId: String,
    val notebookId: Long,
    val objectId: String?,
    val revisionCounter: Long,
    val revisionReplicaId: String
)
