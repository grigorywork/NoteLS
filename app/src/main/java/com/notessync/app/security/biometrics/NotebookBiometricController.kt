package com.notessync.app.security.biometrics

import androidx.room.withTransaction
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.security.PasswordProtector
import com.notessync.app.security.PasswordRecord
import com.notessync.app.security.ProtectionSession
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.crypto.Cipher

/** One foreground operation, consumed once. Stale password snapshots and late callbacks grant no access. */
class NotebookBiometricController(private val scope: CoroutineScope, private val db: AppDatabase,
    private val vault: NotebookBiometricVault) {
    enum class PrepareResult { READY, PASSWORD, UNAVAILABLE, STALE }
    private class WrongPassword : Exception()
    private class StaleNotebook : Exception()
    data class Request(val token: Long, val notebookId: Long, val challenge: BiometricChallenge)
    @Volatile private var generation = 0L
    @Volatile private var attempt: ProtectionSession.AuthenticationAttempt? = null
    private val ready = scope.async { vault.load() }
    private val _request = MutableStateFlow<Request?>(null)
    val request = _request.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    val bindings = vault.bindings
    init { scope.coroutineContext[Job]?.invokeOnCompletion { cancel() } }

    fun unlockPassword(notebook: NotebookEntity, password: String, onResult: (Boolean) -> Unit) {
        cancel()
        // A disposed owner must not register work whose cancellation is still queued.
        if (!scope.isActive) return
        val token = generation
        val authorization = ProtectionSession.notebookAuthentication(notebook.id)
        attempt = authorization
        val diaryGeneration = com.notessync.app.notes.diary.DiarySession.generation
        _busy.value = true
        scope.launch {
            var accepted = false
            try {
                val fresh = db.notebookDao().getById(notebook.id)
                val binding = fresh?.let { NotebookBiometricBinding.from(it) }
                if (fresh?.isDiary == true) com.notessync.app.notes.diary.DiarySession.register(fresh.id)
                val verified = authorization.isCurrent() && binding != null && fresh.syncId == notebook.syncId && withContext(Dispatchers.Default) {
                    PasswordProtector.verify(password, PasswordRecord(fresh.passwordHash!!, fresh.passwordSalt!!))
                }
                accepted = db.withTransaction {
                    val unchanged = binding != null && matches(notebook.id, binding)
                    withContext(Dispatchers.Main.immediate) {
                        val valid = verified && unchanged && generation == token &&
                            (fresh?.isDiary != true || com.notessync.app.notes.diary.DiarySession.generation == diaryGeneration)
                        valid && authorization.complete()
                    }
                }
            } catch (error: Exception) { if (error is CancellationException) throw error }
            finally {
                authorization.close()
                if (attempt === authorization) attempt = null
                if (generation == token) {
                    _busy.value = false
                    if (isActive) onResult(accepted)
                }
            }
        }.invokeOnCompletion { authorization.close() }
    }

    fun prepare(notebook: NotebookEntity, enroll: Boolean, password: String = "", onReady: (PrepareResult) -> Unit) {
        cancel()
        // A disposed owner must not register work whose cancellation is still queued.
        if (!scope.isActive) return
        val token = generation
        val authorization = ProtectionSession.notebookAuthentication(notebook.id)
        attempt = authorization
        _busy.value = true
        var transferred = false
        scope.launch {
            var challenge: BiometricChallenge? = null
            try {
                ready.await()
                val fresh = db.notebookDao().getById(notebook.id)
                val binding = fresh?.let { NotebookBiometricBinding.from(it) }
                if (fresh?.isDiary == true || binding == null || fresh.syncId != notebook.syncId || binding != NotebookBiometricBinding.from(notebook)) throw StaleNotebook()
                if (enroll) {
                    val verified = withContext(Dispatchers.Default) {
                        PasswordProtector.verify(password, PasswordRecord(fresh.passwordHash!!, fresh.passwordSalt!!))
                    }
                    if (!verified) throw WrongPassword()
                }
                if (!matches(notebook.id, binding) || !authorization.isCurrent()) throw StaleNotebook()
                check(generation == token)
                // Keep ownership of any allocated alias if cancellation arrives while prepare returns from IO.
                withContext(NonCancellable) { challenge = vault.prepare(binding, enroll) }
                ensureActive()
                if (generation != token) return@launch
                if (!matches(notebook.id, binding) || !authorization.isCurrent()) throw StaleNotebook()
                _request.value = Request(token, notebook.id, checkNotNull(challenge))
                challenge = null // The pending request owns cleanup now.
                transferred = true
                onReady(PrepareResult.READY)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (isActive && generation == token) onReady(when (error) { is WrongPassword -> PrepareResult.PASSWORD; is StaleNotebook -> PrepareResult.STALE; else -> PrepareResult.UNAVAILABLE })
            } finally {
                challenge?.let { unused -> withContext(NonCancellable) { runCatching { vault.discard(unused) } } }
                if (!transferred) {
                    authorization.close()
                    if (attempt === authorization) attempt = null
                }
                if (generation == token) _busy.value = false
            }
        }.invokeOnCompletion { if (!transferred) authorization.close() }
    }

    fun authenticate(request: Request, authenticated: Cipher, onResult: (Boolean) -> Unit) {
        if (_request.value !== request || request.token != generation) return
        val authorization = attempt ?: return
        _request.value = null // Consume before any suspension; disposing the prompt cannot reuse it.
        _busy.value = true
        // The consumed request still needs cleanup when its owner is canceled before the first dispatch.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var accepted = false
            try {
                ensureActive()
                val binding = request.challenge.binding
                if (matches(request.notebookId, binding) && generation == request.token && authorization.isCurrent()) {
                    val cryptoVerified = vault.verify(request.challenge, authenticated)
                    accepted = db.withTransaction {
                        val fresh = matches(request.notebookId, binding)
                        withContext(Dispatchers.Main.immediate) {
                            cryptoVerified && fresh && vault.authorizeCurrent(request.challenge) {
                                generation == request.token && authorization.complete(grantAccess = !request.challenge.enroll)
                            }
                        }
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
            } finally {
                authorization.close()
                if (attempt === authorization) attempt = null
                if (!accepted) withContext(NonCancellable) { runCatching { vault.discard(request.challenge) } }
                if (isActive && generation == request.token) {
                    _busy.value = false
                    onResult(accepted)
                }
            }
        }.invokeOnCompletion { authorization.close() }
    }

    fun cancelIfPending(request: Request) { if (_request.value === request) cancel() }
    fun cancel() {
        generation++
        attempt?.close(); attempt = null
        val old = _request.value
        _request.value = null; _busy.value = false
        if (old != null) scope.launch(NonCancellable) { runCatching { vault.discard(old.challenge) } }
    }

    fun revoke(syncId: String, onResult: (Boolean) -> Unit) {
        cancel()
        scope.launch {
            val success = try { ready.await(); vault.revoke(syncId); true }
            catch (error: Exception) { if (error is CancellationException) throw error else false }
            onResult(success)
        }
    }
    private suspend fun matches(id: Long, binding: NotebookBiometricBinding): Boolean =
        db.notebookDao().getById(id)?.let { NotebookBiometricBinding.from(it) } == binding
}
