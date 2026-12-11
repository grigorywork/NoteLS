package com.notessync.app.ui.navigation

import android.app.Application
import android.app.KeyguardManager
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.notessync.app.MainActivity
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.settings.*
import com.notessync.app.security.ProtectionSession
import com.notessync.app.security.applock.AppLockSession
import com.notessync.app.security.applock.AppLockSettings
import com.notessync.app.widget.WidgetNoteLinks
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBiometricManager
import org.robolectric.shadows.ShadowKeyguardManager
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "ru-w320dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityLaunchTest {
    private val fixture = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            AppDatabase.closeInstance(); app.deleteDatabase("notessync.db"); ProtectionSession.lockAll()
            SettingsRepository.get(app).apply { setUiLanguage(UiLanguage.RUSSIAN); setBackupFrequency(BackupFrequency.MANUAL) }
        }
        override fun after() {
            runBlocking { AppLockSettings.get(RuntimeEnvironment.getApplication()).disable() }
            AppDatabase.closeInstance()
            ProtectionSession.lockAll()
        }
    }
    val compose = createAndroidComposeRule<MainActivity>()
    private val diagnostics = object : org.junit.rules.TestWatcher() {
        override fun failed(error: Throwable, description: org.junit.runner.Description) {
            System.err.println("Navigation test body failure: " + error.stackTraceToString())
        }
    }
    @get:Rule val chain: RuleChain = RuleChain.outerRule(fixture).around(compose).around(diagnostics)
    private fun await(matcher: SemanticsMatcher) {
        compose.waitUntil(10_000) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(350)); compose.waitForIdle()
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        }
    }
    @Test fun `real MainActivity launches navigation through the localized context in both UI languages`() {
        await(hasContentDescription("Поиск заметок"))
        compose.onNodeWithContentDescription("Поиск заметок").assertIsDisplayed()
        compose.runOnIdle { SettingsRepository.get(compose.activity).setUiLanguage(UiLanguage.ENGLISH) }
        compose.onNodeWithContentDescription("Search notes").assertIsDisplayed()
        compose.runOnIdle { SettingsRepository.get(compose.activity).setUiLanguage(UiLanguage.RUSSIAN) }
        compose.onNodeWithContentDescription("Поиск заметок").assertIsDisplayed()
    }

    @Test fun `entry screen shields navigation and discards a previous foreground authorization`() {
        val notes = hasContentDescription("Поиск заметок")
        val gate = hasTestTag("app-lock-screen")
        await(notes)
        val originalGeneration = AppLockSession.state.value.generation
        runBlocking { assertTrue(AppLockSettings.get(RuntimeEnvironment.getApplication()).enable(originalGeneration)) }

        compose.runOnIdle { AppLockSession.lock() }
        await(gate)
        compose.onNode(notes).assertDoesNotExist()
        compose.runOnIdle { AppLockSession.unlock(originalGeneration) }
        compose.onNode(gate).assertIsDisplayed()
        compose.onNode(notes).assertDoesNotExist()

        compose.runOnIdle { AppLockSession.unlock(AppLockSession.state.value.generation) }
        await(notes)
        compose.onNode(gate).assertDoesNotExist()
    }

    @Test @Config(sdk = [35])
    fun `locked entry offers fingerprint and device credential as independent choices through recreation`() {
        val app = RuntimeEnvironment.getApplication()
        val home = hasContentDescription("Поиск заметок")
        val gate = hasTestTag("app-lock-screen")
        val credential = "PIN, графический ключ или пароль"
        val fingerprint = "Разблокировать по отпечатку"
        await(home)
        compose.runOnIdle {
            Shadow.extract<ShadowKeyguardManager>(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
            Shadow.extract<ShadowBiometricManager>(app.getSystemService(BiometricManager::class.java))
                .setAuthenticatorType(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        }
        runBlocking { assertTrue(AppLockSettings.get(app).enable(AppLockSession.state.value.generation)) }
        compose.runOnIdle { AppLockSession.lock() }
        await(gate)
        compose.onNodeWithText(credential).assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText(fingerprint).assertIsDisplayed().assertIsEnabled()
        compose.onNode(home).assertDoesNotExist()

        compose.activityRule.scenario.recreate()
        await(gate)
        compose.onNodeWithText(credential).assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText(fingerprint).assertIsDisplayed().assertIsEnabled()
        compose.onNode(home).assertDoesNotExist()
    }

    @Test fun `equal shares remain distinct and wait for authorization through activity recreation`() {
        val noteTitle = "Repeated locked share"
        val body = "A synthetic queued share"
        val database = AppDatabase.get(RuntimeEnvironment.getApplication())
        val home = hasContentDescription("Поиск заметок")
        val gate = hasTestTag("app-lock-screen")
        await(home)
        runBlocking { assertTrue(AppLockSettings.get(RuntimeEnvironment.getApplication()).enable(AppLockSession.state.value.generation)) }
        val activity = compose.activity
        compose.runOnIdle {
            AppLockSession.lock()
            repeat(2) {
                val share = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, body).putExtra(Intent.EXTRA_SUBJECT, noteTitle)
                InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(activity, share)
            }
        }
        await(gate)
        assertTrue(runBlocking { database.noteDao().getRecentWidgetNotes().none { it.title == noteTitle } })
        compose.activityRule.scenario.recreate()
        await(gate)
        assertTrue(runBlocking { database.noteDao().getRecentWidgetNotes().none { it.title == noteTitle } })

        compose.runOnIdle { AppLockSession.unlock(AppLockSession.state.value.generation) }
        await(hasText(body) and hasSetTextAction())
        compose.waitUntil(10_000) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(350)); compose.waitForIdle()
            runBlocking { database.noteDao().getRecentWidgetNotes().count { it.title == noteTitle } == 2 }
        }
        assertEquals(2, runBlocking { database.noteDao().getRecentWidgetNotes().filter { it.title == noteTitle }
            .map { it.id }.distinct().size })
    }

    @Test fun `locked widget intent waits through recreation and Back opens the original home screen`() {
        val database = AppDatabase.get(RuntimeEnvironment.getApplication())
        val note = NoteEntity(id = 1, syncId = "locked-widget-entry", title = "Locked widget destination", content = "Fixture")
        runBlocking { database.noteDao().upsert(note) }
        val home = hasContentDescription("Поиск заметок")
        val gate = hasTestTag("app-lock-screen")
        await(home)
        runBlocking { assertTrue(AppLockSettings.get(RuntimeEnvironment.getApplication()).enable(AppLockSession.state.value.generation)) }
        val activity = compose.activity
        compose.runOnIdle {
            AppLockSession.lock()
            val original = activity.intent
            val widget = WidgetNoteLinks.intent(activity, 1, note.id, note.syncId)
            InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(activity, widget)
            // ActivityScenario links recreation to the original launch intent.
            activity.intent = original
        }
        await(gate)
        compose.onNode(hasText(note.title) and hasSetTextAction()).assertDoesNotExist()
        compose.activityRule.scenario.recreate()
        await(gate)
        compose.runOnIdle { AppLockSession.unlock(AppLockSession.state.value.generation) }
        await(hasText(note.title) and hasSetTextAction())
        compose.onNodeWithContentDescription("Назад").performClick()
        await(home)
    }
}
