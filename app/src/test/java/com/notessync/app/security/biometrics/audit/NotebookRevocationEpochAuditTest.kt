package com.notessync.app.security.biometrics.audit

import android.app.Application
import androidx.lifecycle.ViewModelStore
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.security.PasswordProtector
import com.notessync.app.security.ProtectionSession
import com.notessync.app.security.biometrics.*
import com.notessync.app.settings.BackupFrequency
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.ui.notes.NotesViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

/** Deterministic policy race with real Room and software AEAD, not a physical sensor claim. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class NotebookRevocationEpochAuditTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val models = ViewModelStore()
    private lateinit var db: AppDatabase
    private lateinit var book: NotebookEntity
    private lateinit var other: NotesViewModel
    private lateinit var vault: SoftwareVault
    private lateinit var controller: NotebookBiometricController
    @Before fun before() = runBlocking {
        Dispatchers.setMain(dispatcher)
        val app: Application = RuntimeEnvironment.getApplication()
        AppDatabase.closeInstance(); app.deleteDatabase("notessync.db"); db = AppDatabase.get(app)
        ProtectionSession.lockAll()
        SettingsRepository.get(app).setBackupFrequency(BackupFrequency.MANUAL)
        val record = PasswordProtector.create("synthetic owner password")
        val raw = NotebookEntity(name = "Synthetic private", isProtected = true,
            passwordHash = record.hash, passwordSalt = record.salt)
        book = raw.copy(id = db.notebookDao().upsert(raw))
        vault = SoftwareVault(); controller = NotebookBiometricController(scope, db, vault)
        other = NotesViewModel(app); models.put("second-list", other)
    }
    @After fun after() {
        controller.cancel(); models.clear(); scope.cancel(); dispatcher.scheduler.runCurrent()
        ProtectionSession.lockAll(); AppDatabase.closeInstance(); Dispatchers.resetMain()
    }
    private suspend fun prepare(enroll: Boolean): NotebookBiometricController.Request {
        val done = CompletableDeferred<NotebookBiometricController.PrepareResult>()
        controller.prepare(book, enroll, "synthetic owner password") { done.complete(it) }
        assertEquals(NotebookBiometricController.PrepareResult.READY, done.await())
        return controller.request.value!!
    }
    private suspend fun authenticate(request: NotebookBiometricController.Request): Boolean {
        val done = CompletableDeferred<Boolean>()
        controller.authenticate(request, request.challenge.cipher) { done.complete(it) }
        return done.await()
    }
    private suspend fun pending(revoke: () -> Unit, mustReject: Boolean) {
        assertTrue(authenticate(prepare(true)))
        assertFalse(ProtectionSession.isUnlocked(book))
        val request = prepare(false)
        val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        vault.beforeVerify = { entered.complete(Unit); release.await() }
        val done = CompletableDeferred<Boolean>()
        controller.authenticate(request, request.challenge.cipher) { done.complete(it) }
        entered.await(); revoke()
        assertFalse("Revocation boundary must begin locked", ProtectionSession.isUnlocked(book))
        release.complete(Unit)
        val accepted = done.await()
        assertEquals(book, db.notebookDao().getById(book.id))
        println("NOTEBOOK_REVOKE_EPOCH rejectedRequired=$mustReject accepted=$accepted unlocked=${ProtectionSession.isUnlocked(book)} wholeBookUnchanged=true")
        if (mustReject) {
            assertFalse("A pre-lock authentication must not reopen a notebook after explicit revocation", accepted)
            assertFalse(ProtectionSession.isUnlocked(book))
        } else {
            assertTrue("Unrevoked current valid proof must remain usable", accepted)
            assertTrue(ProtectionSession.isUnlocked(book))
        }
    }
    @Test fun `second production list lock revokes another controller pending proof`() = runTest(dispatcher) {
        pending({ other.lockNotebook(book) }, mustReject = true)
    }
    @Test fun `global session lock revokes already pending notebook proof`() = runTest(dispatcher) {
        pending({ ProtectionSession.lockAll() }, mustReject = true)
    }
    @Test fun `locking a different notebook does not revoke the current valid proof`() = runTest(dispatcher) {
        val unrelated = book.copy(id = 900_000, syncId = "unrelated-owner")
        pending({ other.lockNotebook(unrelated) }, mustReject = false)
    }
    @Test fun `unchanged current notebook proof still grants access`() = runTest(dispatcher) {
        pending({}, mustReject = false)
    }
    @Test fun `late requests to disposed owners cannot exhaust permission for a live controller`() = runTest(dispatcher) {
        val stopped = CoroutineScope(Job().apply { cancel() } + dispatcher)
        repeat(200) {
            NotebookBiometricController(stopped, db, vault).unlockPassword(book, "synthetic owner password") {}
        }
        assertFalse(ProtectionSession.isUnlocked(book))
        pending({}, mustReject = false)
    }
    private class SoftwareVault : NotebookBiometricVault {
        override val bindings = MutableStateFlow<Map<String, String>>(emptyMap())
        private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        private var iv = byteArrayOf(); private var ciphertext = byteArrayOf()
        var beforeVerify: suspend () -> Unit = {}
        override suspend fun load() {}
        override suspend fun prepare(binding: NotebookBiometricBinding, enroll: Boolean): BiometricChallenge {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            if (enroll) cipher.init(Cipher.ENCRYPT_MODE, key)
            else {
                check(bindings.value[binding.syncId] == binding.credentialTag)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            }
            cipher.updateAAD(binding.credentialTag.toByteArray())
            return BiometricChallenge(binding, enroll, cipher, "audit-software-only", ciphertext.copyOf())
        }
        override suspend fun verify(challenge: BiometricChallenge, cipher: Cipher): Boolean {
            beforeVerify(); if (!challenge.consume(cipher)) return false
            return if (challenge.enroll) {
                ciphertext = cipher.doFinal("synthetic permission".toByteArray()); iv = cipher.iv
                bindings.value = mapOf(challenge.binding.syncId to challenge.binding.credentialTag); true
            } else cipher.doFinal(challenge.ciphertext).contentEquals("synthetic permission".toByteArray())
        }
        override suspend fun authorizeCurrent(challenge: BiometricChallenge, authorize: () -> Boolean): Boolean =
            bindings.value[challenge.binding.syncId] == challenge.binding.credentialTag && authorize()
        override suspend fun discard(challenge: BiometricChallenge) {}
        override suspend fun revoke(syncId: String) { bindings.value = emptyMap() }
    }
}
