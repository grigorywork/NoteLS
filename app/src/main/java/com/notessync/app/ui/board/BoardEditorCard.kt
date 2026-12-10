package com.notessync.app.ui.board

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.notessync.app.ui.theme.LocalGlassTheme
import com.notessync.app.ui.theme.overlayContainerColor

/** The board remains visible around the editor, including on narrow gesture-navigation screens. */
@Composable
internal fun BoardEditorCard(compact: Boolean = false, content: @Composable () -> Unit) {
    val frame = Modifier.fillMaxSize().imePadding()
    BoxWithConstraints(
        if (compact) frame.navigationBarsPadding().padding(bottom = 8.dp) else frame,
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
