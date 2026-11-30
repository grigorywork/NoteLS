package com.notessync.app.ui.editor

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.notes.drawing.*
import com.notessync.app.settings.SettingsRepository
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
@Config(sdk=[28],application=Application::class,qualifiers="ru-w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DrawingUiTest {
    @get:Rule val compose=createComposeRule()
    private var state by mutableStateOf(DrawingState(InkDocument()))
    private var enabled by mutableStateOf(true)
    private var commits=0
    private var viewportWidth by mutableIntStateOf(320)
    private var gestureInsets by mutableStateOf(WindowInsets(0,0,0,0))
    private var contentPaddingPx=0f
    private lateinit var view:View
    @After fun after(){SettingsRepository.get(RuntimeEnvironment.getApplication()).setUiLanguage(UiLanguage.RUSSIAN)}
    private fun content(english:Boolean=false){
        SettingsRepository.get(RuntimeEnvironment.getApplication()).setUiLanguage(if(english)UiLanguage.ENGLISH else UiLanguage.RUSSIAN)
        compose.setContent{view=LocalView.current;contentPaddingPx=with(LocalDensity.current){16.dp.toPx()};NoteSyncTheme(darkTheme=true,dynamicColor=false,fontScale=if(english)1.6f else 1f){
            Column(Modifier.requiredSize(viewportWidth.dp,640.dp).testTag("drawing-viewport").verticalScroll(rememberScrollState())){
                EditorDrawing(state,"identity",enabled,{commits++;state=DrawingState(state.document!!.copy(strokes=state.document!!.strokes+it))},
                    {state=DrawingState(state.document!!.copy(height=it))},
                    {state=DrawingState(state.document!!.copy(version=if(it==Drawings.WIDTH) 1 else 2,width=it))},
                    {state=DrawingState(state.document!!.copy(strokes=emptyList()))},{state=DrawingState()},gestureInsets)
            }
        }};compose.waitForIdle()
    }
    private fun screenshot(name:String){val bounds=compose.onNodeWithTag("drawing-viewport").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle{val bitmap=Bitmap.createBitmap(bounds.width.toInt(),bounds.height.toInt(),Bitmap.Config.ARGB_8888)
            val canvas=Canvas(bitmap);canvas.translate(-bounds.left,-bounds.top);view.draw(canvas)
            File("build/reports/drawing-preview/$name.png").apply{parentFile.mkdirs()}.outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle()}}
    @Test fun `finger gesture commits once on up cancellation never persists and resize preserves ink in RU320`() {
        content();compose.onNodeWithContentDescription("Рисовать").performClick()
        compose.onNodeWithTag("drawing-paper").performTouchInput{down(Offset(20f,20f));moveTo(Offset(80f,90f))}
        compose.runOnIdle{assertEquals(0,commits)}
        compose.onNodeWithTag("drawing-paper").performTouchInput{up()}
        compose.runOnIdle{assertEquals(1,commits);assertEquals(1,state.document!!.strokes.size)}
        val points=state.document!!.strokes.single().points
        compose.onNodeWithTag("drawing-paper").performTouchInput{down(Offset(30f,30f));moveTo(Offset(90f,100f));cancel()}
        compose.runOnIdle{assertEquals(1,commits)}
        compose.onNodeWithContentDescription("Размер полотна").performScrollTo().performClick()
        compose.onNodeWithText("Больше полотна").performClick()
        compose.runOnIdle{assertEquals(10_000,state.document!!.height);assertEquals(points,state.document!!.strokes.single().points)}
        compose.onNodeWithText("Рисунок").performScrollTo().assertIsDisplayed()
        screenshot("drawing-ru-320")
    }
    @Test fun `large English controls scroll at320 and revoked access cancels pending gesture`() {
        content(true);compose.onNodeWithContentDescription("Draw").performClick()
        compose.onNodeWithText("Drawing").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Drawing enabled").assertIsDisplayed()
        compose.onNodeWithContentDescription("Drawing actions").assertIsDisplayed()
        screenshot("drawing-en-large-controls-320")
        compose.onNodeWithTag("drawing-paper").performScrollTo().performTouchInput{down(Offset(20f,20f));moveTo(Offset(40f,60f))}
        compose.runOnIdle{enabled=false};compose.waitForIdle()
        compose.onNodeWithTag("drawing-paper").performTouchInput{up()}
        compose.runOnIdle{assertEquals(0,commits);assertTrue(state.document!!.strokes.isEmpty())}
        screenshot("drawing-en-large-320")
    }

    @Test fun `ink and thickness menus change the next stroke on an extended canvas`() {
        content()
        compose.onNodeWithContentDescription("Цвет чернил").performClick()
        compose.onAllNodes(hasText("чернила", substring = true)).assertCountEquals(7)
        compose.onNodeWithText("Розовые чернила").performClick()
        compose.onNodeWithContentDescription("Толщина линии").performClick()
        compose.onNodeWithText("Очень толстая линия").performClick()
        compose.onNodeWithContentDescription("Размер полотна").performClick()
        compose.onNodeWithText("Шире полотно").performClick()
        compose.runOnIdle { assertEquals(12_500, state.document!!.width) }
        compose.onNodeWithContentDescription("Рисовать").performClick()
        compose.onNodeWithTag("drawing-paper").performScrollTo()
            .performTouchInput { swipe(Offset(20f,20f),Offset(80f,90f),100) }
        compose.runOnIdle {
            val stroke = state.document!!.strokes.single()
            assertEquals(0xffb23a74L, stroke.color)
            assertEquals(200, stroke.width)
        }
        compose.onNodeWithContentDescription("Действия с рисунком").performScrollTo().performClick()
        compose.onNodeWithText("Убрать полотно").assertIsDisplayed()
    }
    @Test fun `viewport width change cancels pending stroke and irregular peer height stays within bounds`() {
        state=DrawingState(InkDocument(height=24_000));content()
        compose.onNodeWithContentDescription("Размер полотна").performClick()
        compose.onNodeWithText("Больше полотна").performClick()
        compose.runOnIdle{assertEquals(Drawings.MAX_HEIGHT,state.document!!.height)}
        compose.runOnIdle{state=DrawingState(InkDocument())}
        compose.onNodeWithContentDescription("Рисовать").performClick()
        compose.onNodeWithTag("drawing-paper").performScrollTo().performTouchInput{swipe(Offset(20f,20f),Offset(90f,100f),100)}
        compose.runOnIdle{assertEquals(1,commits);assertEquals(1,state.document!!.strokes.size)}
        val saved=state.document!!.strokes
        compose.onNodeWithTag("drawing-paper").performScrollTo().performTouchInput{down(Offset(20f,20f));moveTo(Offset(90f,100f))}
        compose.runOnIdle{viewportWidth=280};compose.waitForIdle()
        compose.onNodeWithTag("drawing-paper").performTouchInput{up()}
        compose.runOnIdle{assertEquals(1,commits);assertEquals(saved,state.document!!.strokes)}
    }
    @Test fun `paper avoids both system Back regions and inset movement cancels pending input without changing saved ink`() {
        gestureInsets=WindowInsets(32,0,40,0);content()
        compose.onNodeWithContentDescription("Рисовать").performClick()
        fun assertInsets(left:Int,right:Int) {
            val viewport=compose.onNodeWithTag("drawing-viewport").fetchSemanticsNode().boundsInRoot
            val paper=compose.onNodeWithTag("drawing-paper").fetchSemanticsNode().boundsInRoot
            assertEquals(contentPaddingPx+left,paper.left-viewport.left,1f)
            assertEquals(contentPaddingPx+right,viewport.right-paper.right,1f)
        }
        assertInsets(32,40)
        compose.onNodeWithTag("drawing-paper").performTouchInput{swipe(Offset(2f,20f),Offset(70f,65f),100)}
        compose.runOnIdle{assertEquals(1,commits)}
        val saved=state.document!!.strokes
        val oldWidth=compose.onNodeWithTag("drawing-paper").fetchSemanticsNode().boundsInRoot.width
        compose.onNodeWithTag("drawing-paper").performTouchInput{down(Offset(3f,25f));moveTo(Offset(60f,70f))}
        // The paper moves but keeps the same width: cancellation must also follow inset identity.
        compose.runOnIdle{gestureInsets=WindowInsets(40,0,32,0)};compose.waitForIdle()
        assertInsets(40,32)
        assertEquals(oldWidth,compose.onNodeWithTag("drawing-paper").fetchSemanticsNode().boundsInRoot.width,1f)
        compose.onNodeWithTag("drawing-paper").performTouchInput{up()}
        compose.runOnIdle{assertEquals(1,commits);assertEquals(saved,state.document!!.strokes)}
        screenshot("drawing-gesture-safe-320")
    }
}
