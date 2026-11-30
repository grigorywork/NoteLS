package com.notessync.app.security.audit

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.model.NoteCardEntry
import com.notessync.app.security.*
import com.notessync.app.settings.*
import com.notessync.app.ui.notes.NoteEditorViewModel
import com.notessync.app.ui.notes.NotesViewModel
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

/** Real JCA setup proof paused before publication, with positive owner-isolation controls. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class CredentialSetupRevocationTest {
    private val models=ViewModelStore()
    private val app:Application get()=RuntimeEnvironment.getApplication()
    private val db get()=AppDatabase.get(app)
    private lateinit var scope:CoroutineScope
    private val gate=Barrier()
    @Before fun before() {
        Dispatchers.setMain(UnconfinedTestDispatcher());scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate);ProtectionSession.lockAll()
        AppDatabase.closeInstance();app.deleteDatabase("notessync.db")
        SettingsRepository.get(app).setBackupFrequency(BackupFrequency.MANUAL)
        check(Security.getProvider(PROVIDER)==null)
    }
    @After fun after() {
        gate.release.countDown();scope.cancel();models.clear();Security.removeProvider(PROVIDER);active=null
        ProtectionSession.lockAll();AppDatabase.closeInstance();Dispatchers.resetMain()
    }
    private suspend fun scenario(kind:String,revoke:String) {
        val book=NotebookEntity(name="Public setup owner").let {it.copy(id=db.notebookDao().upsert(it))}
        val note=NoteEntity(title="Public setup",content="Exact unchanged body 😀",isTask=true)
            .let {it.copy(id=db.noteDao().upsert(it))}
        val other=NotebookEntity(name="Unrelated setup owner").let {it.copy(id=db.notebookDao().upsert(it))}
        val notes=NotesViewModel(app).also {models.put("notes",it)}
        val editor=NoteEditorViewModel(app,SavedStateHandle(mapOf("noteId" to note.id,"isTask" to true)))
            .also {models.put("editor",it)}
        withTimeout(15_000) {while(!editor.isReady && !editor.accessDenied)delay(1)}
        assertTrue(editor.isReady);assertFalse(editor.accessDenied)
        val list=ListTaskProtection(app,db,scope)
        originalProvider=SecretKeyFactory.getInstance(ALGORITHM).provider;active=gate
        val provider=object:Provider(PROVIDER,1.0,"Pause after real setup PBKDF2") {
            init {put("SecretKeyFactory.$ALGORITHM",PausingPbkdf::class.java.name)}
        }
        assertEquals(1,Security.insertProviderAt(provider,1))
        val parent=when(kind) {"book"->notes.viewModelScope.coroutineContext[Job]!!;"editor"->editor.viewModelScope.coroutineContext[Job]!!;else->scope.coroutineContext[Job]!!}
        val existing=parent.children.toSet();val listDone=CompletableDeferred<Boolean>()
        when(kind) {
            "book"->notes.protectNotebook(book,PASSWORD)
            "editor"->editor.protectTask(PASSWORD)
            "list"->list.change(NoteCardEntry(id=note.id,syncId=note.syncId,isTask=true),PASSWORD,false) {listDone.complete(it)}
            else->error("Bad fixture kind")
        }
        try {
            withContext(Dispatchers.Default) {withTimeout(15_000) {gate.entered.await()}}
            assertTrue(gate.realFinished)
            if(kind=="editor")assertTrue(editor.taskProtectionBusy)
            if(kind=="list")assertFalse(listDone.isCompleted)
            val pending=parent.children.filter {it !in existing}.toList();assertTrue(pending.isNotEmpty())
            when(revoke) {
                "global"->ProtectionSession.lockAll()
                "other"->if(kind=="book")ProtectionSession.lockNotebook(other.id) else ProtectionSession.lockTask("unrelated-task-identity")
                "none"->Unit
                else->error("Bad revoke fixture")
            }
            gate.release.countDown()
            withContext(Dispatchers.Default) {withTimeout(15_000) {
                // The editor starts long-lived observer jobs after readiness. Await the
                // actual public protection operation, not every new ViewModel child.
                when(kind) {
                    "editor"->while(editor.taskProtectionBusy)delay(1)
                    "list"->listDone.await()
                    else->pending.joinAll()
                }
            }}
            if(kind=="editor")assertFalse(editor.taskProtectionBusy)
            if(kind=="list")assertTrue(listDone.isCompleted)
            val freshBook=db.notebookDao().getById(book.id)!!;val freshNote=db.noteDao().getById(note.id)!!
            val granted=if(kind=="book")book.id in ProtectionSession.state.value.notebookIds else note.syncId in ProtectionSession.state.value.taskSyncIds
            val protected=if(kind=="book")freshBook.isProtected else freshNote.isProtected
            assertEquals(book,freshBook.copy(isProtected=book.isProtected,passwordHash=book.passwordHash,passwordSalt=book.passwordSalt,updatedAt=book.updatedAt,dirty=book.dirty))
            assertEquals(note,freshNote.copy(isProtected=note.isProtected,passwordHash=note.passwordHash,passwordSalt=note.passwordSalt,updatedAt=note.updatedAt,dirty=note.dirty))
            assertEquals(other,db.notebookDao().getById(other.id))
            println("CREDENTIAL_SETUP_REVOKE kind=$kind revoke=$revoke actualKdf=true protected=$protected granted=$granted unrelatedWholeOwnerUnchanged=true")
            if(revoke=="global")assertFalse("Global revocation must not be undone by a credential setup begun earlier",granted)
            else {
                assertTrue("Current setup must protect and authorize its owner",protected && granted)
                val hash=if(kind=="book")freshBook.passwordHash else freshNote.passwordHash
                val salt=if(kind=="book")freshBook.passwordSalt else freshNote.passwordSalt
                val record=if(hash!=null && salt!=null)PasswordRecord(hash,salt) else null
                assertNotNull(record);assertTrue(PasswordProtector.verify(PASSWORD,record!!))
            }
        }finally {gate.release.countDown();list.cancel()}
    }
    @Test fun `book setup cannot publish access after global lock`()=runBlocking<Unit> {scenario("book","global")}
    @Test fun `editor setup cannot publish access after global lock`()=runBlocking<Unit> {scenario("editor","global")}
    @Test fun `list setup cannot publish access after global lock`()=runBlocking<Unit> {scenario("list","global")}
    @Test fun `book setup survives unrelated owner lock control`()=runBlocking<Unit> {scenario("book","other")}
    @Test fun `editor setup survives unrelated owner lock control`()=runBlocking<Unit> {scenario("editor","other")}
    @Test fun `list setup survives unrelated owner lock control`()=runBlocking<Unit> {scenario("list","other")}
    @Test fun `book setup with no revocation authorizes current owner control`()=runBlocking<Unit> {scenario("book","none")}
    @Test fun `editor setup with no revocation authorizes current owner control`()=runBlocking<Unit> {scenario("editor","none")}
    @Test fun `list setup with no revocation authorizes current owner control`()=runBlocking<Unit> {scenario("list","none")}
    class Barrier {val entered=CompletableDeferred<Unit>();val release=CountDownLatch(1);@Volatile var realFinished=false}
    class PausingPbkdf:SecretKeyFactorySpi() {
        private val real=SecretKeyFactory.getInstance(ALGORITHM,originalProvider)
        override fun engineGenerateSecret(spec:KeySpec):SecretKey {
            val key=real.generateSecret(spec)
            active?.let {it.realFinished=true;it.entered.complete(Unit);check(it.release.await(15,TimeUnit.SECONDS))}
            return key
        }
        override fun engineGetKeySpec(key:SecretKey,type:Class<*>):KeySpec=real.getKeySpec(key,type)
        override fun engineTranslateKey(key:SecretKey):SecretKey=real.translateKey(key)
    }
    companion object {
        private const val PROVIDER="NoteLSSetupAuditPBKDF2"
        private const val ALGORITHM="PBKDF2WithHmacSHA256"
        private const val PASSWORD="synthetic setup current password"
        lateinit var originalProvider:Provider
        @Volatile var active:Barrier?=null
    }
}
