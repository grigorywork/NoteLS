package com.notessync.app.settings

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.ui.screens.SettingsScreen
import com.notessync.app.ui.theme.NoteSyncTheme
import com.notessync.appearance.AppColorPreset
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "ru-w320dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsGroupsUiTest {
    @get:Rule val compose = createComposeRule()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val settings get() = SettingsRepository.get(app)
    @Before fun before() {
        settings.apply { setUiLanguage(UiLanguage.RUSSIAN); setThemeMode(ThemeMode.LIGHT)
            setAppColorPreset(AppColorPreset.DEFAULT); setAccentColor(AccentColor.DYNAMIC); setInterfaceStyle(InterfaceStyle.CLASSIC)
            setFontScale(SettingsRepository.FONT_NORMAL); setEditorHistory(true); setAudioRecording(true)
            setBackupFrequency(BackupFrequency.MANUAL); setAiEnabled(false); setArchiveCompletedTasks(false) }
    }
    @After fun after() {
        settings.apply { setUiLanguage(UiLanguage.RUSSIAN); setThemeMode(ThemeMode.SYSTEM)
            setAppColorPreset(AppColorPreset.DEFAULT); setAccentColor(AccentColor.DYNAMIC); setInterfaceStyle(InterfaceStyle.CLASSIC)
            setFontScale(SettingsRepository.FONT_NORMAL); setEditorHistory(true); setAudioRecording(true); setArchiveCompletedTasks(false) }
    }
    private fun group(id: String) = compose.onNodeWithTag("settings-group-$id")
    private fun open(id: String) { group(id).performScrollTo().performClick() }
    @Test fun `only open settings compose and labelled rows toggle real preferences`() {
        compose.setContent { NoteSyncTheme { Box(Modifier.requiredSize(320.dp, 760.dp)) { SettingsScreen({}, {}) } } }
        compose.onNodeWithText("Русский").assertIsDisplayed()
        compose.onNodeWithText("История изменений").assertDoesNotExist()
        compose.onNodeWithText("API-ключ не настроен").assertDoesNotExist()
        open("editor")
        group("editor").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Развёрнуто"))
        compose.onNodeWithText("Выполненные — в отдельный раздел").performScrollTo().assertIsOff().performClick().assertIsOn()
        assertTrue(settings.state.value.archiveCompletedTasks)
        compose.onNodeWithText("История изменений").performScrollTo().assertIsOn().performClick().assertIsOff()
        assertFalse(settings.state.value.editorHistory)
        open("voice")
        compose.onNodeWithTag("settings-content-editor").assertDoesNotExist()
        compose.onNodeWithText("Запись аудио в заметку").performScrollTo().assertIsOn().performClick().assertIsOff()
        assertFalse(settings.state.value.audioRecording)
        open("editor")
        compose.onNodeWithText("История изменений").performScrollTo().assertIsOff()
    }
    @Test fun `English dark narrow settings keep backup and sync actions reachable at large font`() {
        settings.apply { setUiLanguage(UiLanguage.ENGLISH); setThemeMode(ThemeMode.DARK); setFontScale(SettingsRepository.FONT_LARGE) }
        val opens = AtomicInteger()
        compose.setContent { NoteSyncTheme { Box(Modifier.requiredSize(320.dp, 760.dp)) { SettingsScreen({}, { opens.incrementAndGet() }) } } }
        open("backup")
        compose.onNodeWithText("Save a backup").performScrollTo().assertIsDisplayed()
        open("sync")
        compose.onNodeWithTag("settings-content-backup").assertDoesNotExist()
        compose.onNodeWithText("Wi-Fi sync").performScrollTo().performClick()
        assertEquals(1, opens.get())
        group("voice").performScrollTo().assert(hasText("Voice and audio"))
    }
    @Test fun `open group survives recreation and Back collapses before leaving settings`() {
        val back = AtomicInteger()
        val restore = StateRestorationTester(compose)
        restore.setContent { NoteSyncTheme { Box(Modifier.requiredSize(320.dp, 760.dp)) { SettingsScreen({ back.incrementAndGet() }, {}) } } }
        open("editor")
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("settings-content-editor").assertExists()
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.onNodeWithTag("settings-content-editor").assertDoesNotExist()
        assertEquals(0, back.get())
        compose.onNodeWithContentDescription("Назад").performClick()
        assertEquals(1, back.get())
    }

    @Test fun `appearance keeps icon selection without the old planner shortcut`() {
        compose.setContent { NoteSyncTheme { Box(Modifier.requiredSize(320.dp, 760.dp)) { SettingsScreen({}, {}) } } }
        open("appearance")
        compose.onNodeWithText("Значок приложения").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Ярлык планировщика").assertDoesNotExist()
        compose.onNodeWithTag("pin-planner-shortcut").assertDoesNotExist()
    }

    @Test fun `preset hides custom colours but keeps both interface styles and retains the default choices`() {
        settings.apply {
            setAppColorPreset(AppColorPreset.DEFAULT)
            setThemeMode(ThemeMode.DARK)
            setAccentColor(AccentColor.ORANGE)
            setInterfaceStyle(InterfaceStyle.CLASSIC)
        }
        compose.setContent { NoteSyncTheme { Box(Modifier.requiredSize(320.dp, 760.dp)) { SettingsScreen({}, {}) } } }
        open("appearance")
        compose.onNodeWithText("Режим экрана").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("settings-app-color-MINT_MIST").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("Режим экрана").assertDoesNotExist()
        compose.onNodeWithText("Акцент").assertDoesNotExist()
        compose.onNodeWithText("Классика").performScrollTo().assertIsEnabled()
        compose.onNodeWithText("Матовое стекло").performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithTag("settings-glass-open").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("settings-app-color-DEFAULT").performScrollTo().performClick()
        compose.onNodeWithText("Режим экрана").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Акцент").performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            val state = settings.state.value
            assertEquals(AppColorPreset.DEFAULT, state.appColorPreset)
            assertEquals(ThemeMode.DARK, state.themeMode)
            assertEquals(AccentColor.ORANGE, state.accentColor)
            assertEquals(InterfaceStyle.GLASS, state.interfaceStyle)
        }
    }

    @Test fun `transform settings entry opens just that group and retains normal Back behavior`() {
        settings.apply { setAiEnabled(true); setAiProvider(com.notessync.app.ai.AiProvider.OPENAI) }
        val back = AtomicInteger()
        compose.setContent { NoteSyncTheme { Box(Modifier.requiredSize(320.dp, 760.dp)) {
            SettingsScreen({ back.incrementAndGet() }, {}, initialGroup = "transform")
        } } }
        compose.onNodeWithTag("settings-content-transform").assertExists()
        compose.onNodeWithTag("settings-content-editor").assertDoesNotExist()
        compose.onNodeWithText("Подписка ChatGPT не включает API. Нужны API-ключ, доступная модель и отдельный баланс API-проекта.")
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.onNodeWithTag("settings-content-transform").assertDoesNotExist()
        assertEquals(0, back.get())
        compose.onNodeWithContentDescription("Назад").performClick(); assertEquals(1, back.get())
        settings.setAiEnabled(false)
    }
}
