package com.notessync.app.security

import com.notessync.app.data.local.model.NoteListEntry
import com.notessync.app.data.local.entity.NotebookEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ProtectionState(
    val notebookIds: Set<Long> = emptySet(),
    val taskSyncIds: Set<String> = emptySet()
)

object ProtectionSession {
    private val guard = Any()
    private val _state = MutableStateFlow(ProtectionState())
    val state: StateFlow<ProtectionState> = _state.asStateFlow()

    /** Only in-flight work is retained; explicit revocation also works when grants were already empty. */
    interface AuthenticationAttempt : AutoCloseable {
        fun isCurrent(): Boolean
        fun complete(grantAccess: Boolean = true): Boolean
    }
    private val pending = mutableSetOf<Attempt>()
    private const val MAX_PENDING = 128
    private class Attempt(val notebookId: Long?, val taskId: String?) : AuthenticationAttempt {
        override fun isCurrent(): Boolean = synchronized(guard) { this in pending }
        override fun complete(grantAccess: Boolean): Boolean = synchronized(guard) {
            if (!pending.remove(this)) return@synchronized false
            if (grantAccess) {
                val old = _state.value
                _state.value = if (notebookId != null) old.copy(notebookIds = old.notebookIds + notebookId)
                    else old.copy(taskSyncIds = old.taskSyncIds + requireNotNull(taskId))
            }
            true
        }
        override fun close() { synchronized(guard) { pending.remove(this) } }
    }
    internal fun notebookAuthentication(id: Long): AuthenticationAttempt = register(Attempt(id, null), id > 0)
    internal fun taskAuthentication(syncId: String): AuthenticationAttempt = register(Attempt(null, syncId), syncId.isNotBlank())
    private fun register(attempt: Attempt, valid: Boolean): AuthenticationAttempt = synchronized(guard) {
        if (valid && pending.size < MAX_PENDING) pending.add(attempt)
        attempt
    }

    fun isUnlocked(notebook: NotebookEntity): Boolean =
        !notebook.isProtected || notebook.id in _state.value.notebookIds

    fun isUnlocked(note: NoteListEntry): Boolean =
        !note.isProtected || (note.syncId.isNotBlank() && note.syncId in _state.value.taskSyncIds)

    fun lockAll() { synchronized(guard) { pending.clear(); _state.value = ProtectionState() } }

    fun unlockNotebook(notebookId: Long) {
        synchronized(guard) { _state.value = _state.value.let { it.copy(notebookIds = it.notebookIds + notebookId) } }
    }

    fun lockNotebook(notebookId: Long) {
        synchronized(guard) {
            pending.removeAll { it.notebookId == notebookId }
            _state.value = _state.value.let { it.copy(notebookIds = it.notebookIds - notebookId) }
        }
    }

    fun unlockTask(syncId: String) {
        if (syncId.isBlank()) return
        synchronized(guard) { _state.value = _state.value.let { it.copy(taskSyncIds = it.taskSyncIds + syncId) } }
    }

    fun lockTask(syncId: String) {
        synchronized(guard) {
            pending.removeAll { it.taskId == syncId }
            _state.value = _state.value.let { it.copy(taskSyncIds = it.taskSyncIds - syncId) }
        }
    }
}
