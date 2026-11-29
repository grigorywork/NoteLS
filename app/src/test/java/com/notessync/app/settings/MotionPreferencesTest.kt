package com.notessync.app.settings

import android.app.Application
import android.content.SharedPreferences
import android.os.Looper
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MotionPreferencesTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("settings", 0)
    private fun reload(): SettingsRepository {
        SettingsRepository::class.java.getDeclaredField("instance").apply { isAccessible = true; set(null, null) }
        return SettingsRepository.get(app)
    }
    @Before fun before() { prefs.edit().clear().commit() }
    @After fun after() { prefs.edit().clear().commit(); reload() }

    @Test fun `motion defaults on without changing completed archive or task notifications`() {
        val state = reload().state.value
        assertTrue(state.uiAnimations); assertFalse(state.archiveCompletedTasks); assertTrue(state.runningTaskNotifications)
    }
    @Test fun `off and on survive repository recreation and preserve independent typography`() {
        val repository = reload()
        repository.setAppFont(AppFont.PT_SANS)
        repository.setCalendarWidgetTypography(CalendarWidgetTypography(CalendarWidgetFont.MONO, CalendarTextSize.LARGE))
        repository.setUiAnimations(false)
        assertFalse(reload().state.value.uiAnimations)
        reload().setUiAnimations(true)
        val state = reload().state.value
        assertTrue(state.uiAnimations); assertEquals(AppFont.PT_SANS, state.appFont)
        assertEquals(CalendarWidgetTypography(CalendarWidgetFont.MONO, CalendarTextSize.LARGE), state.calendarWidgetTypography)
    }
    @Test fun `wrong preference type keeps safe default and unrelated stored data`() {
        prefs.edit().putString("ui_animations", "invalid").putString("unrelated", "preserve").commit()
        assertTrue(reload().state.value.uiAnimations)
        assertEquals("preserve", prefs.getString("unrelated", null))
        reload().setUiAnimations(false)
        assertFalse(reload().state.value.uiAnimations)
    }
    @Test fun `identical setting does not rewrite preferences`() {
        val repository = reload(); var changes = 0
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == "ui_animations") changes++ }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        repository.setUiAnimations(true); shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, changes); assertFalse(prefs.contains("ui_animations"))
        repository.setUiAnimations(false); shadowOf(Looper.getMainLooper()).idle()
        val afterChange = changes
        repository.setUiAnimations(false); shadowOf(Looper.getMainLooper()).idle()
        assertEquals(afterChange, changes); assertTrue(afterChange > 0)
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }
}
