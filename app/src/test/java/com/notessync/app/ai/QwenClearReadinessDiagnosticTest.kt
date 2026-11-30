package com.notessync.app.ai

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.settings.SettingsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** Real production section and real software-AES stores, no provider/network or actual account key. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "ru-w320dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QwenClearReadinessDiagnosticTest {
    @get:Rule val compose = createComposeRule()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val settings get() = SettingsRepository.get(app)
    private val releases = mutableListOf<CompletableDeferred<Unit>>()
    private lateinit var drawingView: View
    private class Keys : TransformKeyProvider {
        override fun key(create: Boolean): SecretKey = SecretKeySpec(ByteArray(32) { 19 }, "AES")
        override fun clear() = Unit
    }
    @Before fun before() {
        settings.apply { setUiLanguage(UiLanguage.RUSSIAN); setAiProvider(AiProvider.GROQ_QWEN); setAiModel("fixture-openai-model"); setAiEnabled(true) }
        for (name in listOf(AndroidTransformSecrets.PREFS, AndroidTransformSecrets.GROQ_PREFS)) app.getSharedPreferences(name, 0).edit().clear().commit()
    }
    @After fun after() {
        releases.forEach { it.complete(Unit) }
        settings.apply { setUiLanguage(UiLanguage.RUSSIAN); setAiEnabled(false); setAiProvider(AiProvider.LOCAL_RULES); setAiModel("") }
    }
    private fun provider() = compose.onNodeWithTag("settings-choice-ai-provider")
    private fun providerEnabled(): Boolean = !provider().fetchSemanticsNode().config.contains(SemanticsProperties.Disabled)
    private fun capture(name: String) {
        val bounds = compose.onNodeWithTag("clear-readiness-viewport").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle {
            val bitmap = Bitmap.createBitmap(bounds.width.toInt(), bounds.height.toInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap); canvas.translate(-bounds.left, -bounds.top); drawingView.draw(canvas)
            File("build/reports/qwen-readiness-preview/$name.png").apply { parentFile?.mkdirs() }.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }
    private suspend fun checkClear(paused: Boolean) {
        val open = AndroidTransformSecrets(app, Keys())
        val groq = AndroidTransformSecrets(app, Keys(), AiProvider.GROQ_QWEN)
        open.save("fixture-openai-key"); groq.save("fixture-groq-key")
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>(); releases.add(release)
        if (!paused) release.complete(Unit)
        val controlled = object : TransformSecrets by groq {
            override suspend fun clear() {
                groq.clear() // The exact old wait predicate has already become true here.
                entered.complete(Unit)
                release.await()
            }
        }
        compose.setContent { MaterialTheme {
            drawingView = LocalView.current
            val state by settings.state.collectAsState()
            androidx.compose.material3.Surface(Modifier.requiredSize(320.dp, 720.dp).testTag("clear-readiness-viewport")) {
                Column(Modifier.verticalScroll(rememberScrollState())) { TransformSettingsSection(state, settings, controlled) }
            }
        } }
        compose.waitUntil { compose.onAllNodesWithText("Удалить ключ").fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("Удалить ключ").performScrollTo().performClick()
        // Same existing default Compose wait budget, never a longer timeout.
        compose.waitUntil { entered.isCompleted }
        assertFalse(app.getSharedPreferences(AndroidTransformSecrets.GROQ_PREFS, 0).contains("encrypted"))
        if (paused) {
            provider().performScrollTo().assertIsNotEnabled()
            provider().performClick()
            compose.onNodeWithText("OpenAI").assertDoesNotExist()
            assertEquals(AiProvider.GROQ_QWEN, settings.state.value.aiProvider)
            println("QWEN_CLEAR_OBSERVATION phase=paused prefAbsent=true providerEnabled=${providerEnabled()} optionVisible=false noNetwork=true")
            capture("qwen-clear-paused")
            release.complete(Unit)
        }
        compose.waitUntil { providerEnabled() }
        provider().performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithText("OpenAI").performClick()
        compose.onNodeWithText("Модель OpenAI").performScrollTo().assertTextContains("fixture-openai-model")
        assertEquals("fixture-openai-key", open.read()); assertNull(groq.read())
        assertEquals(AiProvider.OPENAI, settings.state.value.aiProvider)
        println("QWEN_CLEAR_OBSERVATION phase=${if (paused) "released" else "ordinary"} prefAbsent=true providerEnabled=${providerEnabled()} provider=OPENAI openAiWholeKeyUnchanged=true groqKeyAbsent=true noNetwork=true")
        capture(if (paused) "qwen-clear-released" else "qwen-clear-ordinary")
    }
    @Test fun `persisted key absence does not mean the guarded UI clear coroutine finished`() = runBlocking<Unit> {
        checkClear(paused = true)
    }
    @Test fun `ordinary completed clear permits switching provider and preserves independent key and model`() = runBlocking<Unit> {
        checkClear(paused = false)
    }
}
