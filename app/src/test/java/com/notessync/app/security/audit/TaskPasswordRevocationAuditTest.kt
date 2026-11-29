package com.notessync.app.security.audit

import android.app.Application
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.security.PasswordProtector
import com.notessync.app.security.ProtectionSession
import com.notessync.app.security.TaskPasswordController
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.security.Provider
import java.security.Security
import java.security.spec.KeySpec
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.SecretKeyFactorySpi

/** Real KDF is completed before the barrier; no password result or production branch is mocked. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class TaskPasswordRevocationAuditTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private lateinit var db: AppDatabase
    private lateinit var note: NoteEntity
    private lateinit var controller: TaskPasswordController
    private val gate = Barrier()

    @Before fun before() = runBlocking {
        Dispatchers.setMain(dispatcher)
        val app: Application = RuntimeEnvironment.getApplication()
        AppDatabase.closeInstance(); app.deleteDatabase("notessync.db"); db = AppDatabase.get(app)
        ProtectionSession.lockAll()
        check(Security.getProvider(PROVIDER) == null)
        val record = PasswordProtector.create(PASSWORD)
        val raw = NoteEntity(title = "Synthetic protected task", content = "Unchanged private fixture",
            isTask = true, isProtected = true, passwordHash = record.hash, passwordSalt = record.salt)
        note = raw.copy(id = db.noteDao().upsert(raw))
        controller = TaskPasswordController(scope, db)
        originalProvider = SecretKeyFactory.getInstance(ALGORITHM).provider
        activeBarrier = gate
        val provider = object : Provider(PROVIDER, 1.0, "Audit pause after real PBKDF2") {
            init { put("SecretKeyFactory.$ALGORITHM", PausingPbkdfSpi::class.java.name) }
        }
        assertEquals(1, Security.insertProviderAt(provider, 1))
        assertEquals(PROVIDER, SecretKeyFactory.getInstance(ALGORITHM).provider.name)
    }
    @After fun after() {
        gate.release.countDown(); controller.cancel(); scope.cancel(); dispatcher.scheduler.runCurrent()
        activeBarrier = null; Security.removeProvider(PROVIDER)
        ProtectionSession.lockAll(); AppDatabase.closeInstance(); Dispatchers.resetMain()
    }
    private suspend fun pending(revoke: () -> Unit, mustReject: Boolean) {
        val done = CompletableDeferred<Boolean>()
        controller.unlock(note.id, note.syncId, false, PASSWORD) { done.complete(it) }
        withContext(Dispatchers.Default) { withTimeout(15_000) { gate.entered.await() } }
        assertTrue(gate.realKdfFinished)
        assertFalse(done.isCompleted)
        revoke()
        assertFalse(ProtectionSession.isUnlocked(note))
        gate.release.countDown()
        val accepted = withContext(Dispatchers.Default) { withTimeout(15_000) { done.await() } }
        assertEquals("Authentication must not mutate the whole task", note, db.noteDao().getById(note.id))
        println("TASK_PASSWORD_REVOCATION requiredReject=$mustReject accepted=$accepted unlocked=${ProtectionSession.isUnlocked(note)} actualKdfCompleted=true wholeTaskUnchanged=true")
        if (mustReject) {
            assertFalse("A password proof begun before explicit task/global lock must not restore access", accepted)
            assertFalse(ProtectionSession.isUnlocked(note))
        } else {
            assertTrue("Current valid password proof must still grant access", accepted)
            assertTrue(ProtectionSession.isUnlocked(note))
        }
    }
    @Test fun `task lock cancels pending password authorization from another controller`() = runTest(dispatcher) {
        pending({ ProtectionSession.lockTask(note.syncId) }, mustReject = true)
    }
    @Test fun `global lock cancels pending task password even when grants were already empty`() = runTest(dispatcher) {
        pending({ ProtectionSession.lockAll() }, mustReject = true)
    }
    @Test fun `unrelated task lock preserves a current valid password proof`() = runTest(dispatcher) {
        pending({ ProtectionSession.lockTask("unrelated-synthetic-owner") }, mustReject = false)
    }
    @Test fun `unchanged current password authorizes without any revocation`() = runTest(dispatcher) {
        pending({}, mustReject = false)
    }
    class Barrier {
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        @Volatile var realKdfFinished = false
    }
    class PausingPbkdfSpi : SecretKeyFactorySpi() {
        private val real = SecretKeyFactory.getInstance(ALGORITHM, originalProvider)
        override fun engineGenerateSecret(spec: KeySpec): SecretKey {
            val derived = real.generateSecret(spec)
            activeBarrier?.let {
                it.realKdfFinished = true; it.entered.complete(Unit)
                check(it.release.await(15, TimeUnit.SECONDS)) { "Audit KDF barrier was not released" }
            }
            return derived
        }
        @Suppress("UNCHECKED_CAST")
        override fun engineGetKeySpec(key: SecretKey, type: Class<*>): KeySpec =
            real.getKeySpec(key, type as Class<out KeySpec>)
        override fun engineTranslateKey(key: SecretKey): SecretKey = real.translateKey(key)
    }
    companion object {
        private const val PROVIDER = "NoteLSAuditPBKDF2"
        private const val ALGORITHM = "PBKDF2WithHmacSHA256"
        private const val PASSWORD = "synthetic current task password"
        lateinit var originalProvider: Provider
        @Volatile var activeBarrier: Barrier? = null
    }
}
