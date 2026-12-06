package com.notessync.app.ui.board

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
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
internal fun BoardEditorCard(content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.Center) {
        val width = (boardColumnWidth(maxWidth) * 1.75f).coerceAtMost((maxWidth - 24.dp).coerceAtLeast(1.dp))
        val height = if (maxWidth >= 600.dp) (maxHeight * .84f).coerceAtMost(560.dp) else maxHeight * .80f
        Surface(
            modifier = Modifier.width(width).height(height).testTag("board-editor-card"),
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
