package com.notessync.app.sync.protocol

import com.notessync.app.notes.board.BoardRevision
import kotlinx.serialization.Serializable

@Serializable
data class WorkspaceModeDto(val enabled: Boolean, val revision: BoardRevision)

@Serializable
data class NotebookObjectDto(
    val id: String,
    val name: String,
    val deleted: Boolean,
    val revision: BoardRevision,
    val boardPayload: String? = null
)

@Serializable
data class NotebookObjectAssignmentDto(
    val noteSyncId: String,
    val objectId: String?,
    val revision: BoardRevision
)

@Serializable
data class NotebookWorkspaceDto(
    val notebookSyncId: String,
    val mode: WorkspaceModeDto? = null,
    val objects: List<NotebookObjectDto> = emptyList(),
    val assignments: List<NotebookObjectAssignmentDto> = emptyList()
)

@Serializable
data class BoardTemplateDto(val id: String, val payload: String)

@Serializable
data class WorkspaceChanges(
    val notebooks: List<NotebookWorkspaceDto> = emptyList(),
    val templates: List<BoardTemplateDto> = emptyList()
)
