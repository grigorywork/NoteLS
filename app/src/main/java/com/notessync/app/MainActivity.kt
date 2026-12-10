package com.notessync.app

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.notessync.app.i18n.uiText
import com.notessync.app.notes.SharedNoteDraft
import com.notessync.app.security.applock.AppLockGate
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.settings.ThemeMode
import com.notessync.app.ui.navigation.AppNavHost
import com.notessync.app.ui.theme.NoteSyncTheme
import com.notessync.app.widget.WidgetNoteLinks
import com.notessync.app.widget.WidgetNoteRequest
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

class MainActivity : FragmentActivity() {
    private val widgetRequests = MutableStateFlow<WidgetNoteRequest?>(null)
    private val calendarRequests = MutableStateFlow<Long?>(null)
    private val createNoteRequests = MutableStateFlow<Long?>(null)
    private val sharedNotes = Channel<SharedNoteDraft>(Channel.BUFFERED)
    private val shareRequests = sharedNotes.receiveAsFlow()
    private var widgetSequence = 0L
    private fun readRequests(intent: Intent) {
        if (SharedNoteDraft.handles(intent)) {
            val draft = SharedNoteDraft.read(intent)
            if (draft == null || sharedNotes.trySend(draft).isFailure) {
                Toast.makeText(this, uiText("Не удалось открыть в NoteLS"), Toast.LENGTH_SHORT).show()
            }
            return
        }
        val sequence = ++widgetSequence
        widgetRequests.value = WidgetNoteLinks.read(intent, sequence)
        calendarRequests.value = sequence.takeIf { com.notessync.app.widget.CalendarOpenLinks.matches(intent) }
        createNoteRequests.value = sequence.takeIf { WidgetNoteLinks.createsNote(intent) }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!SharedNoteDraft.handles(intent)) setIntent(intent)
        readRequests(intent)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        val launchIntent = intent
        if (SharedNoteDraft.handles(launchIntent)) intent = Intent(this, MainActivity::class.java)
        super.onCreate(savedInstanceState)
        val settings = SettingsRepository.get(this)
        val initialSystemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        applySystemBarStyle(settings.state.value.themeMode.isDark(initialSystemDark))
        if (savedInstanceState == null) readRequests(launchIntent)
        setContent {
            val state by settings.state.collectAsStateWithLifecycle()
            val widgetRequest by widgetRequests.collectAsState()
            val calendarRequest by calendarRequests.collectAsState()
            val createNoteRequest by createNoteRequests.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val darkTheme = state.themeMode.isDark(systemDark)
            LaunchedEffect(darkTheme, systemDark) {
                applySystemBarStyle(darkTheme)
            }
            NoteSyncTheme(
                darkTheme = darkTheme,
                accentColor = state.accentColor,
                fontScale = state.fontScale,
                appFont = state.appFont,
                glassAppearance = state.glassAppearance,
                interfaceStyle = state.interfaceStyle
            ) {
                AppLockGate(this@MainActivity) {
                    AppNavHost(widgetRequest, onWidgetHandled = { handled ->
                        if (widgetRequests.value?.sequence == handled) widgetRequests.value = null
                    }, calendarRequest = calendarRequest, onCalendarHandled = { handled ->
                        if (calendarRequests.value == handled) calendarRequests.value = null
                    }, createNoteRequest = createNoteRequest, onCreateNoteHandled = { handled ->
                        if (createNoteRequests.value == handled) createNoteRequests.value = null
                    }, sharedNotes = shareRequests)
                }
            }
        }
    }

    private fun applySystemBarStyle(darkTheme: Boolean) {
        val lightNavigationScrim = Color.argb(0xe6, 255, 255, 255)
        val darkNavigationScrim = Color.argb(0x80, 27, 27, 27)
        val navigationStyle = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                SystemBarStyle.auto(lightNavigationScrim, darkNavigationScrim) { darkTheme }
            // A translucent light scrim over a dark surface can leave legacy buttons below 3:1.
            darkTheme -> SystemBarStyle.dark(Color.BLACK)
            else -> SystemBarStyle.light(lightNavigationScrim, darkNavigationScrim)
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { darkTheme },
            navigationBarStyle = navigationStyle
        )
    }
}

private fun ThemeMode.isDark(systemDark: Boolean): Boolean = when (this) {
    ThemeMode.SYSTEM -> systemDark
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}
