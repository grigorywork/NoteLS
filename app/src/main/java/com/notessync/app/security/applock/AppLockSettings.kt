package com.notessync.app.security.applock

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** An authorization belongs to the current foreground session and never survives process death. */
internal object AppLockSession {
    data class State(val generation: Long = 0, val unlocked: Boolean = false)

    private val current = MutableStateFlow(State())
    val state = current.asStateFlow()

    fun unlock(generation: Long) {
        current.update { if (it.generation == generation) it.copy(unlocked = true) else it }
    }

    fun lock() {
        current.update { State(generation = it.generation + 1) }
    }
}

/** The app entry setting is local to this installation, like the device credentials it uses. */
internal class AppLockSettings private constructor(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("application_lock", Context.MODE_PRIVATE)
    private val writes = Mutex()
    private val current = MutableStateFlow(preferences.getBoolean("enabled", false))
    val enabled = current.asStateFlow()

    suspend fun enable(authenticatedGeneration: Long): Boolean = setEnabled(true, authenticatedGeneration)

    suspend fun disable(): Boolean = setEnabled(false)

    private suspend fun setEnabled(value: Boolean, authenticatedGeneration: Long? = null): Boolean {
        return withContext(NonCancellable) {
            writes.withLock {
                val saved = withContext(Dispatchers.IO) { preferences.edit().putBoolean("enabled", value).commit() }
                if (saved) {
                    authenticatedGeneration?.let(AppLockSession::unlock)
                    current.value = value
                    if (!value) AppLockSession.lock()
                }
                saved
            }
        }
    }

    companion object {
        @Volatile private var instance: AppLockSettings? = null

        fun get(context: Context): AppLockSettings = instance ?: synchronized(this) {
            instance ?: AppLockSettings(context).also { instance = it }
        }
    }
}
