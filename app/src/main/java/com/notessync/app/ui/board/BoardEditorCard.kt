package com.notessync.app.ui.board

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** The board remains visible around the editor, including on narrow gesture-navigation screens. */
@Composable
internal fun BoardEditorCard(content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val width = (boardColumnWidth(maxWidth) * 1.75f).coerceAtMost((maxWidth - 24.dp).coerceAtLeast(1.dp))
        Surface(
            modifier = Modifier.width(width).fillMaxHeight(.84f).testTag("board-editor-card"),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            tonalElevation = 4.dp,
            shadowElevation = 6.dp,
            content = content
        )
    }
}
