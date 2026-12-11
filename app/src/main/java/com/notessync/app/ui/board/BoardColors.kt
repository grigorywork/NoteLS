package com.notessync.app.ui.board

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.uiText
import com.notessync.app.ui.tasks.taskColorOption
import com.notessync.app.ui.tasks.taskColorOptionOrNull
import com.notessync.app.ui.theme.AppDropdownMenu

internal val boardColorOptions = listOf("slate", "cyan", "blue", "violet", "pink", "mint", "yellow")
    .map(::taskColorOption)

internal fun boardColor(key: String?): Color? =
    taskColorOptionOrNull(key)?.accent

@Composable
internal fun boardTint(key: String?, base: Color, strength: Float = 0.21f): Color =
    boardColor(key)?.let { lerp(base, it, strength) } ?: base

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BoardColorMenu(expanded: Boolean, label: String, selectedKey: String,
    onDismiss: () -> Unit, onSelect: (String) -> Unit) {
    AppDropdownMenu(expanded, onDismissRequest = onDismiss, modifier = Modifier.width(224.dp)) {
        Text(label, Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            style = MaterialTheme.typography.titleSmall)
        FlowRow(Modifier.padding(horizontal = 16.dp), maxItemsInEachRow = 4) {
            boardColorOptions.forEach { option ->
                val chosen = selectedKey == option.key
                IconButton(onClick = { onSelect(option.key) }, modifier = Modifier.size(48.dp).semantics {
                    contentDescription = option.label
                    selected = chosen
                }) {
                    BoardPaintBlob(option.completedContainer)
                    if (chosen) Icon(Icons.Default.Check, null, Modifier.size(17.dp), tint = Color(0xFF18212C))
                }
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        DropdownMenuItem(text = { Text(uiText("По умолчанию")) },
            leadingIcon = { Icon(Icons.Default.RestartAlt, null) }, onClick = { onSelect("") })
    }
}

@Composable
internal fun BoardPaintBlob(tint: Color, modifier: Modifier = Modifier.size(27.dp)) {
    Canvas(modifier) {
        val outline = Path().apply {
            moveTo(15f, 3f)
            cubicTo(18f, 1f, 19f, 5f, 21f, 5f)
            cubicTo(25f, 3f, 28f, 4f, 27f, 8f)
            cubicTo(26f, 10f, 24f, 11f, 28f, 14f)
            cubicTo(31f, 18f, 24f, 17f, 26f, 22f)
            cubicTo(25f, 27f, 21f, 23f, 17f, 25f)
            cubicTo(13f, 29f, 10f, 28f, 10f, 24f)
            cubicTo(7f, 21f, 2f, 25f, 4f, 19f)
            cubicTo(6f, 16f, 1f, 16f, 2f, 13f)
            cubicTo(3f, 10f, 8f, 12f, 7f, 8f)
            cubicTo(5f, 4f, 10f, 3f, 12f, 6f)
            cubicTo(14f, 7f, 14f, 3f, 15f, 3f)
            close()
        }
        scale(size.width / 32f, size.height / 30f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(outline, tint)
        }
    }
}
