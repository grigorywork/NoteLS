package com.notessync.app.ui.motion

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.ui.navigation.AppNavigationHost
import com.notessync.app.ui.navigation.appScreen
import com.notessync.app.ui.navigation.Routes
import com.notessync.app.ui.navigation.publicScreen
import com.notessync.app.ui.settings.MotionSettings
import com.notessync.app.ui.tasks.TaskTimerIndicator
import com.notessync.app.ui.theme.NoteSyncTheme
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "ru-w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MotionUiTest {
    private class Scale : MotionDurationScale {
        var value by mutableFloatStateOf(1f)
        override val scaleFactor get() = value
    }
    private val scale = Scale()
    @get:Rule val compose = createComposeRule(effectContext = scale)
    private var appEnabled by mutableStateOf(true)
    private var entryClicks = 0
    private lateinit var view: View
    private val settings get() = SettingsRepository.get(RuntimeEnvironment.getApplication())
    @Before fun before() {
        SettingsRepository::class.java.getDeclaredField("instance").apply { isAccessible = true; set(null, null) }
        settings.setUiAnimations(true); settings.setUiLanguage(UiLanguage.RUSSIAN)
    }
    @After fun after() { settings.setUiAnimations(true); settings.setUiLanguage(UiLanguage.RUSSIAN) }

    private fun bitmap(): Bitmap {
        val result = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnIdle { view.draw(Canvas(result)) }
        return result
    }
    private fun green(): Int {
        val bounds = compose.onNodeWithTag("sample").fetchSemanticsNode().boundsInRoot
        val image = bitmap()
        return AndroidColor.green(image.getPixel(bounds.center.x.toInt(), bounds.center.y.toInt())).also { image.recycle() }
    }
    private fun sample(route: String = Routes.QUOTES) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            view = LocalView.current
            AppMotionContent(appEnabled) {
                Box(Modifier.requiredSize(100.dp).background(Color.Red).testTag("sample")) {
                    PublicScreenEntry(route) {
                        val interactions = remember { MutableInteractionSource() }
                        Box(Modifier.fillMaxSize().background(Color.White).testTag("entry-action")
                            .clickable(interactionSource = interactions, indication = null) { entryClicks++ })
                    }
                }
            }
        }
        compose.mainClock.advanceTimeByFrame(); compose.waitForIdle()
    }
    @Test fun `existing Compose effect scale changes policy live without replacing composition`() {
        var compositions = 0
        compose.setContent { AppMotionContent(appEnabled) {
            DisposableEffect(Unit) { compositions++; onDispose {} }
            Text(if (LocalAppMotion.current.enabled) "moving" else "still")
            if (LocalAppMotion.current.systemDisabled) Text("system-off")
        } }
        compose.onNodeWithText("moving").assertIsDisplayed()
        compose.runOnIdle { scale.value = 0f }
        compose.onNodeWithText("still").assertIsDisplayed(); compose.onNodeWithText("system-off").assertIsDisplayed()
        compose.runOnIdle { scale.value = 1f; appEnabled = false }
        compose.onNodeWithText("still").assertIsDisplayed(); compose.onNodeWithText("system-off").assertDoesNotExist()
        compose.runOnIdle { appEnabled = true }
        compose.onNodeWithText("moving").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, compositions) }
    }
    @Test fun `entry has a real intermediate native frame and reaches full opacity`() {
        sample()
        val first = green()
        compose.onNodeWithTag("entry-action").performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, entryClicks) }
        compose.mainClock.advanceTimeBy(64); compose.waitForIdle(); val middle = green()
        compose.mainClock.advanceTimeBy(200); compose.waitForIdle(); val last = green()
        println("MOTION_NATIVE_GREEN first=$first middle=$middle last=$last")
        assertTrue(first in 220..249); assertTrue(middle > first); assertEquals(255, last)
    }
    @Test fun `app off snaps an in-flight entry and enabling it does not flash the existing screen`() {
        sample(); assertTrue(green() < 250)
        compose.runOnIdle { appEnabled = false }; compose.mainClock.advanceTimeByFrame(); compose.waitForIdle()
        assertEquals(255, green())
        compose.runOnIdle { appEnabled = true }; compose.mainClock.advanceTimeByFrame(); compose.waitForIdle()
        assertEquals(255, green())
    }
    @Test fun `private outgoing composition is disposed before public entry animation completes`() {
        compose.mainClock.autoAdvance = false
        lateinit var controller: NavHostController
        var disposed = false
        compose.setContent { AppMotionContent(true) {
            controller = rememberNavController()
            AppNavigationHost(controller, "private") {
                appScreen("private") {
                    DisposableEffect(Unit) { onDispose { disposed = true } }
                    Text("PRIVATE_OUTGOING")
                }
                publicScreen(Routes.QUOTES) { Text("PUBLIC_CURRENT") }
            }
        } }
        compose.mainClock.advanceTimeByFrame(); compose.waitForIdle()
        compose.onNodeWithText("PRIVATE_OUTGOING").assertIsDisplayed()
        compose.runOnIdle { controller.navigate(Routes.QUOTES) }
        compose.mainClock.advanceTimeBy(32); compose.waitForIdle()
        println("MOTION_NAV32 current=${controller.currentBackStackEntry?.destination?.route} disposed=$disposed")
        println(compose.onRoot(useUnmergedTree = true).printToString())
        compose.onNodeWithText("PRIVATE_OUTGOING").assertDoesNotExist()
        compose.onNodeWithText("PUBLIC_CURRENT").assertIsDisplayed()
        compose.runOnIdle { assertTrue(disposed) }
    }
    @Test fun `sensitive and unknown routes are opaque from their first frame`() {
        var route by mutableStateOf(Routes.EDITOR)
        compose.mainClock.autoAdvance = false
        compose.setContent { view = LocalView.current; AppMotionContent(true) {
            Box(Modifier.requiredSize(100.dp).background(Color.Red).testTag("sample")) {
                PublicScreenEntry(route) { Box(Modifier.fillMaxSize().background(Color.White)) }
            }
        } }
        for (value in listOf(Routes.EDITOR, Routes.editor(1), Routes.DIARY, Routes.SETTINGS,
            "settings?section=transform", Routes.SYNC, Routes.SCANNER, "unknown")) {
            compose.runOnIdle { route = value }; compose.mainClock.advanceTimeByFrame(); compose.waitForIdle()
            assertEquals(value, 255, green())
        }
    }
    @Test fun `running stopwatch decoration stops with app motion off while running status remains visible`() {
        compose.mainClock.autoAdvance = false
        val started = System.currentTimeMillis()
        compose.setContent { view = LocalView.current; AppMotionContent(appEnabled) {
            Surface { TaskTimerIndicator(61_000, started, animateIcon = true) }
        } }
        fun icon(): Int {
            val bounds = compose.onNodeWithContentDescription("Секундомер работает").fetchSemanticsNode().boundsInRoot
            val image = bitmap(); var hash = 1
            for (y in bounds.top.toInt() until bounds.bottom.toInt()) for (x in bounds.left.toInt() until bounds.right.toInt())
                hash = 31 * hash + image.getPixel(x, y)
            image.recycle(); return hash
        }
        compose.mainClock.advanceTimeBy(32); compose.waitForIdle(); val before = icon()
        compose.mainClock.advanceTimeBy(2_000); compose.waitForIdle(); assertNotEquals(before, icon())
        compose.runOnIdle { appEnabled = false }; compose.mainClock.advanceTimeByFrame(); compose.waitForIdle(); val stopped = icon()
        compose.mainClock.advanceTimeBy(2_000); compose.waitForIdle(); assertEquals(stopped, icon())
        compose.onNodeWithContentDescription("Секундомер работает").assertIsDisplayed()
    }
    private fun settingsContent(english: Boolean) {
        settings.setUiLanguage(if (english) UiLanguage.ENGLISH else UiLanguage.RUSSIAN)
        compose.setContent {
            view = LocalView.current
            val state by settings.state.collectAsState()
            NoteSyncTheme(darkTheme = true, dynamicColor = false, fontScale = if (english) 1.6f else 1f) {
                Surface(Modifier.requiredSize(320.dp, 640.dp).testTag("motion-viewport")) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                        MotionSettings(state.uiAnimations, settings::setUiAnimations)
                    }
                }
            }
        }
    }
    private fun screenshot(name: String) {
        val bounds = compose.onNodeWithTag("motion-viewport").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle {
            val image = Bitmap.createBitmap(bounds.width.toInt(), bounds.height.toInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image); canvas.translate(-bounds.left, -bounds.top); view.draw(canvas)
            File("build/reports/ui-motion-preview/$name.png").apply { parentFile.mkdirs() }.outputStream().use {
                image.compress(Bitmap.CompressFormat.PNG, 100, it)
            }; image.recycle()
        }
    }
    @Test fun `RU320 switch remains a user preference when the system disables motion live`() {
        settingsContent(false)
        compose.onNodeWithTag("settings-motion").assertIsOn().performClick().assertIsOff()
        compose.runOnIdle { assertFalse(settings.state.value.uiAnimations); scale.value = 0f }
        compose.onNodeWithText("Системные анимации отключены").assertIsDisplayed()
        compose.onNodeWithTag("settings-motion").performClick().assertIsOn()
        compose.onNodeWithTag("system-motion-disabled").assertIsDisplayed()
        compose.runOnIdle { assertTrue(settings.state.value.uiAnimations) }
        screenshot("motion-ru-320-system-off")
    }
    @Test fun `English large font switch and supporting text stay inside320 and off is stored`() {
        settingsContent(true)
        compose.onNodeWithText("Smooth transitions").assertIsDisplayed()
        val bounds = compose.onNodeWithTag("settings-motion").performClick().assertIsOff().fetchSemanticsNode().boundsInRoot
        val viewport = compose.onNodeWithTag("motion-viewport").fetchSemanticsNode().boundsInRoot
        assertTrue(bounds.left >= viewport.left && bounds.right <= viewport.right)
        compose.onNodeWithText("Screen transitions and decorative effects").assertIsDisplayed()
        compose.runOnIdle { assertFalse(settings.state.value.uiAnimations) }
        screenshot("motion-en-large-320-off")
    }
}
