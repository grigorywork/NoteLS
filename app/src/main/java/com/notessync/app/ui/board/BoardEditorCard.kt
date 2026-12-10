package com.notessync.app.ui.board

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.notessync.app.ui.theme.LocalGlassTheme
import com.notessync.app.ui.theme.overlayContainerColor
import kotlin.math.ceil

/** The board remains visible around the editor, including on narrow gesture-navigation screens. */
@Composable
internal fun BoardEditorCard(compact: Boolean, hostWindowManager: WindowManager, content: @Composable () -> Unit) {
    val frame = Modifier.fillMaxSize()
    BoxWithConstraints(
        if (compact) frame.compactTaskFrame(hostWindowManager) else frame.imePadding(),
        contentAlignment = if (compact) Alignment.BottomCenter else Alignment.Center
    ) {
        val availableWidth = (maxWidth - 24.dp).coerceAtLeast(1.dp)
        val panel = if (compact) {
            Modifier.width(availableWidth.coerceAtMost(520.dp)).testTag("board-task-panel")
        } else {
            val width = (boardColumnWidth(maxWidth) * 1.75f).coerceAtMost(availableWidth)
            val height = if (maxWidth >= 600.dp) (maxHeight * .84f).coerceAtMost(560.dp) else maxHeight * .80f
            Modifier.width(width).height(height).testTag("board-editor-card")
        }
        Surface(
            modifier = panel,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            color = overlayContainerColor(MaterialTheme.colorScheme.surface, LocalGlassTheme.current.enabled,
                MaterialTheme.colorScheme.surfaceContainer),
            contentColor = contentColorFor(MaterialTheme.colorScheme.surface),
            tonalElevation = 4.dp,
            shadowElevation = 6.dp,
            content = content
        )
    }
}

@Composable
private fun Modifier.compactTaskFrame(hostWindowManager: WindowManager): Modifier {
    var windowBottomOverlap by remember { mutableIntStateOf(0) }
    var navigationOverlap by remember { mutableIntStateOf(0) }
    val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        onGloballyPositioned { coordinates ->
            val top = coordinates.positionOnScreen().y
            if (!top.isFinite()) return@onGloballyPositioned

            // A fullscreen Compose dialog can be measured taller than the space it occupies
            // below the status bar. Use the activity's window limits in screen coordinates.
            val metrics = hostWindowManager.currentWindowMetrics
            val types = android.view.WindowInsets.Type.navigationBars() or
                android.view.WindowInsets.Type.mandatorySystemGestures() or
                android.view.WindowInsets.Type.displayCutout()
            val frameBottom = ceil(top + coordinates.size.height).toInt()
            val windowBottom = metrics.bounds.bottom
            val navigationBottom = metrics.windowInsets.getInsetsIgnoringVisibility(types).bottom
            windowBottomOverlap = (frameBottom - windowBottom).coerceAtLeast(0)
            navigationOverlap = (frameBottom - (windowBottom - navigationBottom)).coerceAtLeast(0)
        }
    } else this

    val keyboard = WindowInsets.ime.add(WindowInsets(bottom = windowBottomOverlap))
    val navigation = WindowInsets.navigationBars.union(WindowInsets(bottom = navigationOverlap))
    return frame.windowInsetsPadding(keyboard.union(navigation)).padding(bottom = 8.dp)
}
