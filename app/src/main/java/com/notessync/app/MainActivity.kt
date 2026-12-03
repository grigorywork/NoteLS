package com.notessync.app

import android.graphics.Color
import android.os.Bundle
import android.content.Intent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.MutableStateFlow
import com.notessync.app.widget.WidgetNoteLinks
import com.notessync.app.widget.WidgetNoteRequest
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.settings.ThemeMode
import com.notessync.app.ui.navigation.AppNavHost
import com.notessync.app.ui.theme.NoteSyncTheme

class MainActivity : FragmentActivity() {
    private val widgetRequests = MutableStateFlow<WidgetNoteRequest?>(null)
    private val calendarRequests = MutableStateFlow<Long?>(null)
    private val createNoteRequests = MutableStateFlow<Long?>(null)
    private var widgetSequence = 0L
    private fun readRequests(intent: Intent) {
        val sequence = ++widgetSequence
        widgetRequests.value = WidgetNoteLinks.read(intent, sequence)
        calendarRequests.value = sequence.takeIf { com.notessync.app.widget.CalendarOpenLinks.matches(intent) }
        createNoteRequests.value = sequence.takeIf { WidgetNoteLinks.createsNote(intent) }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readRequests(intent)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) readRequests(intent)
        val settings = SettingsRepository.get(this)
        setContent {
            val state by settings.state.collectAsStateWithLifecycle()
            val widgetRequest by widgetRequests.collectAsState()
            val calendarRequest by calendarRequests.collectAsState()
            val createNoteRequest by createNoteRequests.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (state.themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            LaunchedEffect(darkTheme, systemDark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { darkTheme },
                    navigationBarStyle = SystemBarStyle.auto(
                        Color.argb(0xe6, 255, 255, 255), Color.argb(0x80, 27, 27, 27)
                    ) { darkTheme }
                )
            }
            NoteSyncTheme(
                darkTheme = darkTheme,
                accentColor = state.accentColor,
                fontScale = state.fontScale,
                appFont = state.appFont,
                glassAppearance = state.glassAppearance,
                interfaceStyle = state.interfaceStyle
            ) {
                AppNavHost(widgetRequest, onWidgetHandled = { handled ->
                    if (widgetRequests.value?.sequence == handled) widgetRequests.value = null
                }, calendarRequest = calendarRequest, onCalendarHandled = { handled ->
                    if (calendarRequests.value == handled) calendarRequests.value = null
                }, createNoteRequest = createNoteRequest, onCreateNoteHandled = { handled ->
                    if (createNoteRequests.value == handled) createNoteRequests.value = null
                })
            }
        }
    }
}
