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
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.rememberNavController
import com.notessync.app.i18n.uiText
import com.notessync.app.notes.SharedNoteDraft
import com.notessync.app.security.applock.AppLockGate
import com.notessync.app.security.applock.AppLockSession
import com.notessync.app.security.applock.AppLockSettings
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.settings.ThemeMode
import com.notessync.app.ui.navigation.AppNavHost
import com.notessync.app.ui.navigation.MainEntryRequests
import com.notessync.app.ui.theme.NoteSyncTheme

class MainActivity : FragmentActivity() {
    private val entryRequests: MainEntryRequests by viewModels()

    private fun readRequests(intent: Intent) {
        if (!entryRequests.receive(intent)) showEntryError()
    }

    private fun showEntryError() = runOnUiThread {
        if (!isFinishing && !isDestroyed) Toast.makeText(this, uiText("Не удалось открыть в NoteLS"), Toast.LENGTH_SHORT).show()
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
        val appLock = AppLockSettings.get(this)
        val initialSystemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        applySystemBarStyle(settings.state.value.themeMode.isDark(initialSystemDark))
        if (savedInstanceState == null) readRequests(launchIntent)
        setContent {
            val state by settings.state.collectAsStateWithLifecycle()
            val navController = rememberNavController()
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
                    AppNavHost(navController, entryRequests,
                        isEntryAuthorized = { !appLock.enabled.value || AppLockSession.state.value.unlocked },
                        onEntryError = ::showEntryError)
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
