package com.notessync.app.settings

import android.app.Application
import android.content.Context
import com.notessync.appearance.AppColorPreset
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AppColorPresetPreferencesTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    @Before fun before() {
        resetRepository()
        prefs.edit().clear().commit()
    }

    @After fun after() {
        resetRepository()
    }

    @Test fun `palette survives reload and default restores previous mode and accent`() {
        val settings = SettingsRepository.get(app)
        settings.setThemeMode(ThemeMode.LIGHT)
        settings.setAccentColor(AccentColor.ORANGE)
        settings.setAppColorPreset(AppColorPreset.MINT_MIST)
        assertEquals("MINT_MIST", prefs.getString("app_color_preset", null))
        assertTrue(settings.state.value.darkAppearance(systemDark = false))

        resetRepository()
        val restored = SettingsRepository.get(app)
        assertEquals(AppColorPreset.MINT_MIST, restored.state.value.appColorPreset)
        restored.setAppColorPreset(AppColorPreset.DEFAULT)
        assertFalse(restored.state.value.darkAppearance(systemDark = true))
        assertEquals(AccentColor.ORANGE, restored.state.value.accentColor)
    }

    @Test fun `unknown palette keeps existing mode and system fallback`() {
        prefs.edit().putString("app_color_preset", "FUTURE_THEME").commit()
        val state = SettingsRepository.get(app).state.value
        assertEquals(AppColorPreset.DEFAULT, state.appColorPreset)
        assertFalse(state.darkAppearance(systemDark = false))
        assertTrue(state.darkAppearance(systemDark = true))
    }

    private fun resetRepository() {
        SettingsRepository::class.java.getDeclaredField("instance").apply {
            isAccessible = true
            set(null, null)
        }
    }
}
