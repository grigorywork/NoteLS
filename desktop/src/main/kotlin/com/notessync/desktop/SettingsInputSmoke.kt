package com.notessync.desktop

import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.awt.Robot
import java.awt.Window
import java.awt.event.InputEvent
import kotlin.math.roundToInt

internal class SettingsMouseGeometry {
    var appearance = Rect.Zero
    var animations = Rect.Zero
}

internal suspend fun exerciseSettingsMouse(window: Window, store: DesktopStore, geometry: SettingsMouseGeometry, reopen: Boolean) {
    if (reopen) {
        check(!store.current.settings.animations) { "The setting did not survive reopening NoteLS" }
        return
    }

    check(store.current.settings.animations)
    val robot = Robot(window.graphicsConfiguration.device)
    val transform = window.graphicsConfiguration.defaultTransform
    val location = window.locationOnScreen
    val client = window.insets
    suspend fun click(target: Rect) = withContext(Dispatchers.IO) {
        check(!target.isEmpty)
        val point = target.center
        robot.mouseMove(location.x + client.left + (point.x / transform.scaleX).roundToInt(),
            location.y + client.top + (point.y / transform.scaleY).roundToInt())
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
        Thread.sleep(70)
        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
    }
    click(geometry.appearance)
    withTimeout(4500) { while (geometry.animations.isEmpty) delay(40) }
    delay(230)
    click(geometry.animations)
    withTimeout(4500) { while (store.current.settings.animations) delay(40) }
}
