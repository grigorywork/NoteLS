package com.notessync.app.ui.theme

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MenuDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

@Composable
internal fun AppDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        containerColor = overlayContainerColor(MenuDefaults.containerColor, LocalGlassTheme.current.enabled),
        content = content,
    )
}

// Overlays cover other content, which must not show through the controls.
internal fun overlayContainerColor(standard: Color, glass: Boolean, base: Color = standard): Color =
    if (glass) base.copy(alpha = 1f) else standard
