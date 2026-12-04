package com.notessync.app.launcher

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.ui.settings.LauncherIconSettings
import com.notessync.app.ui.theme.NoteSyncTheme
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "ru-w320dp-h720dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LauncherIconUiTest {
    @get:Rule val compose = createComposeRule()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var view: View
    private lateinit var restoration: StateRestorationTester
    @After fun cleanup() { LauncherIcons(app).select(LauncherIcon.GLASS); SettingsRepository.get(app).apply { setUiLanguage(UiLanguage.RUSSIAN); setFontScale(SettingsRepository.FONT_NORMAL) } }
    private fun content(english: Boolean = false) {
        SettingsRepository.get(app).apply { setUiLanguage(if (english) UiLanguage.ENGLISH else UiLanguage.RUSSIAN)
            setFontScale(if (english) SettingsRepository.FONT_LARGE else SettingsRepository.FONT_NORMAL) }
        restoration = StateRestorationTester(compose)
        restoration.setContent { NoteSyncTheme(fontScale = if (english) 1.6f else 1f) { val currentView = LocalView.current; SideEffect { view = currentView }
            Box(Modifier.requiredSize(320.dp, 600.dp).testTag("icon-viewport")) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { LauncherIconSettings() }
            }
        } }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("launcher-icon-busy").fetchSemanticsNodes().isEmpty() }
        // Selection loading and image decoding are independent; a selected radio is not image evidence.
        compose.waitUntil(15_000) { LauncherIcon.entries.all { icon ->
            compose.onAllNodesWithTag("launcher-preview-${icon.name.lowercase()}-ready", useUnmergedTree = true)
                .fetchSemanticsNodes().size == 1
        } }
    }
    private fun choice(icon: LauncherIcon) = compose.onNodeWithTag("launcher-icon-${icon.name.lowercase()}")
    private fun awaitSelected(icon: LauncherIcon) {
        // Two direct actions run before recomposition: absence of a busy node can still
        // describe the OLD frame. Wait for the positive result, then assert platform state.
        compose.waitUntil(15_000) {
            compose.onAllNodesWithTag("launcher-icon-${icon.name.lowercase()}").fetchSemanticsNodes()
                .singleOrNull()?.config?.getOrNull(SemanticsProperties.Selected) == true &&
                compose.onAllNodesWithTag("launcher-icon-busy").fetchSemanticsNodes().isEmpty()
        }
    }
    @Test fun `four previews select actual launcher and show selected state on narrow screen`() {
        content()
        for (target in listOf(LauncherIcon.PAPER, LauncherIcon.FROSTED, LauncherIcon.GLASS, LauncherIcon.GRADIENT)) {
            choice(target).performScrollTo().assertIsDisplayed().performClick()
            awaitSelected(target)
            choice(target).assertIsSelected()
            assertEquals(target, LauncherIcons(app).current())
        }
        screenshot("launcher-icons-ru-320")
    }
    @Test fun `two clicks before recomposition keep the first pending choice and recreation restores it`() {
        content()
        val paper = choice(LauncherIcon.PAPER).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        val frosted = choice(LauncherIcon.FROSTED).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        compose.runOnIdle { paper(); frosted() }
        awaitSelected(LauncherIcon.PAPER)
        choice(LauncherIcon.PAPER).assertIsSelected()
        choice(LauncherIcon.FROSTED).assertIsNotSelected()
        assertEquals(LauncherIcon.PAPER, LauncherIcons(app).current())
        restoration.emulateSavedInstanceStateRestore()
        awaitSelected(LauncherIcon.PAPER)
        compose.waitUntil(15_000) { LauncherIcon.entries.all { icon ->
            compose.onAllNodesWithTag("launcher-preview-${icon.name.lowercase()}-ready", useUnmergedTree = true)
                .fetchSemanticsNodes().size == 1
        } }
        choice(LauncherIcon.PAPER).assertIsSelected()
        assertEquals(LauncherIcon.PAPER, LauncherIcons(app).current())
        screenshot("launcher-icons-paper-restored-320")
    }
    @Test fun `English large text labels and choices stay reachable`() {
        content(english = true)
        compose.onNodeWithText("App icon").assertIsDisplayed()
        for (label in listOf("Gradient", "Pink glass", "Frosted", "Folded note")) compose.onNodeWithText(label).performScrollTo().assertIsDisplayed()
        screenshot("launcher-icons-en-large-320")
    }
    @Test fun `retained accessibility actions use the newly published enabled choice`() {
        content()
        val oldFrosted = choice(LauncherIcon.FROSTED).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        choice(LauncherIcon.PAPER).performClick()
        awaitSelected(LauncherIcon.PAPER)
        screenshot("launcher-icons-before-stale-callback")
        compose.runOnIdle { oldFrosted() }
        screenshot("launcher-icons-after-stale-callback")
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("launcher-icon-busy").fetchSemanticsNodes().isEmpty() }
        awaitSelected(LauncherIcon.FROSTED)
        choice(LauncherIcon.FROSTED).assertIsSelected()
        assertEquals(LauncherIcon.FROSTED, LauncherIcons(app).current())
    }
    private fun screenshot(name: String) {
        var dark = 0; var pink = 0
        try {
            compose.waitUntil(15_000) {
                // An Image semantics node can precede its rendered frame. Check actual native pixels.
                compose.mainClock.advanceTimeByFrame(); compose.waitForIdle()
                val viewport = compose.onNodeWithTag("icon-viewport").fetchSemanticsNode().boundsInRoot
                val image = compose.onNodeWithTag("launcher-preview-glass-ready", useUnmergedTree = true)
                    .fetchSemanticsNode().boundsInRoot
                dark = 0; pink = 0
                compose.runOnIdle {
                    val bitmap = Bitmap.createBitmap(viewport.width.toInt(), viewport.height.toInt(), Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bitmap); canvas.translate(-viewport.left, -viewport.top); view.draw(canvas)
                    val left = (image.left - viewport.left + image.width * 180 / 1254).toInt()
                    val right = (image.left - viewport.left + image.width * 1110 / 1254).toInt()
                    val top = (image.top - viewport.top + image.height * 315 / 1254).toInt()
                    val bottom = (image.top - viewport.top + image.height * 1025 / 1254).toInt()
                    if (left >= 0 && top >= 0 && right <= bitmap.width && bottom <= bitmap.height) {
                        for (y in top until bottom) for (x in left until right) {
                            val color = bitmap.getPixel(x, y)
                            val r = android.graphics.Color.red(color); val g = android.graphics.Color.green(color); val b = android.graphics.Color.blue(color)
                            if (r < 125 && g < 80 && b < 145) dark++
                            if (r > 150 && b > 120 && g < 200) pink++
                        }
                    }
                    bitmap.recycle()
                }
                dark > 10 && pink > 100
            }
        } catch (error: Throwable) { capture(name + "-not-painted"); throw error }
        println("ICON_PREVIEW_PAINT name=$name dark=$dark pink=$pink")
        capture(name)
    }
    private fun capture(name: String) {
        val box = compose.onNodeWithTag("icon-viewport").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle {
            val bitmap = Bitmap.createBitmap(box.width.toInt(), box.height.toInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap); canvas.translate(-box.left, -box.top); view.draw(canvas)
            File("build/reports/settings-preview/$name.png").apply { parentFile?.mkdirs() }.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }
}
