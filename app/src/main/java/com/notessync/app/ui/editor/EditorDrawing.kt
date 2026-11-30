package com.notessync.app.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LineWeight
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.uiText
import com.notessync.app.notes.drawing.*
import java.util.UUID

/** Pending points are session UI state. Only a successful single-pointer UP publishes one stroke. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditorDrawing(state: DrawingState, identity: String, enabled: Boolean,
    onStroke: (InkStroke) -> Unit, onResize: (Int) -> Unit, onClear: () -> Unit, onRemove: () -> Unit,
    gestureInsets: WindowInsets = WindowInsets.systemGestures) {
    if (!state.present) return
    val paper = state.document
    var drawing by remember(identity) { mutableStateOf(false) }
    var color by remember(identity) { mutableStateOf(0xff202124L) }
    var width by remember(identity) { mutableIntStateOf(60) }
    var pending by remember(identity) { mutableStateOf<List<InkPoint>>(emptyList()) }
    val commit by rememberUpdatedState(onStroke)
    val focus = LocalFocusManager.current
    val active = enabled && drawing && LocalWindowInfo.current.isWindowFocused && paper != null
    val label = uiText("Полотно рисунка")
    // A drawing starting in the system's Back region can leave the editor before UP.
    // Keep the actual paper outside those horizontal regions; do not exclude Back globally.
    val horizontalGestures = gestureInsets.only(WindowInsetsSides.Horizontal)
    val gestureLeft = horizontalGestures.getLeft(LocalDensity.current, LocalLayoutDirection.current)
    val gestureRight = horizontalGestures.getRight(LocalDensity.current, LocalLayoutDirection.current)
    val paths = remember(paper) { paper?.strokes?.map { stroke -> stroke to Path().apply {
        stroke.points.forEachIndexed { index, p -> if (index == 0) moveTo(p.x.toFloat(), p.y.toFloat()) else lineTo(p.x.toFloat(), p.y.toFloat()) }
    } }.orEmpty() }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("editor-drawing")) {
        Text(uiText("Рисунок"), style = MaterialTheme.typography.titleSmall)
        if (paper == null) Text(uiText("Рисунок создан в новой версии. Данные сохранены без изменений."))
        if (enabled) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (paper != null) {
                FilledIconToggleButton(checked = drawing,
                    onCheckedChange = { drawing = it; focus.clearFocus() }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Edit, uiText(if (drawing) "Рисование включено" else "Рисовать"))
                }
                IconButton(onClick = { onResize((paper.height - 2_500).coerceAtLeast(paper.minimumHeight)) },
                    enabled = paper.height > paper.minimumHeight, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.UnfoldLess, uiText("Меньше полотна"))
                }
                IconButton(onClick = { onResize((paper.height + 2_500).coerceAtMost(Drawings.MAX_HEIGHT)) },
                    enabled = paper.height < Drawings.MAX_HEIGHT, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.UnfoldMore, uiText("Больше полотна"))
                }
                IconButton(onClick = onClear, enabled = paper.strokes.isNotEmpty(), modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.DeleteOutline, uiText("Очистить рисунок"))
                }
            }
            IconButton(onClick = onRemove, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.RemoveCircleOutline, uiText("Убрать полотно"))
            }
        }
        if (enabled && drawing && paper != null) {
            Text(uiText("Для прокрутки выключите рисование."), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(0xff202124L to "Чёрные чернила", 0xff2457c5L to "Синие чернила", 0xffb3261eL to "Красные чернила").forEach { (ink, name) ->
                    FilledTonalIconToggleButton(checked = color == ink, onCheckedChange = { color = ink },
                        modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Circle, uiText(name), Modifier.size(20.dp), tint = Color(ink))
                    }
                }
                FilledTonalIconToggleButton(checked = width == 120, onCheckedChange = { width = if (it) 120 else 60 },
                    modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.LineWeight, uiText("Толстая линия"))
                }
            }
        }
        if (paper != null) BoxWithConstraints(Modifier.fillMaxWidth().windowInsetsPadding(horizontalGestures)) {
            val canvasHeight = maxWidth * (paper.height.toFloat() / Drawings.WIDTH)
            Canvas(Modifier.fillMaxWidth().height(canvasHeight).border(1.dp, MaterialTheme.colorScheme.outline)
                .clipToBounds().testTag("drawing-paper").semantics { contentDescription = label }
                .pointerInput(identity, active, paper, color, width, maxWidth, gestureLeft, gestureRight) {
                    if (!active) { pending = emptyList(); return@pointerInput }
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        fun point(position: Offset) = InkPoint(
                            (position.x / size.width * Drawings.WIDTH).toInt().coerceIn(0, Drawings.WIDTH),
                            (position.y / size.width * Drawings.WIDTH).toInt().coerceIn(0, paper.height))
                        var overflow = false
                        val points = ArrayList<InkPoint>()
                        points += point(down.position); pending = points.toList(); down.consume()
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val current = event.changes.find { it.id == down.id } ?: break
                                if (event.changes.any { it.id != down.id && it.pressed } || current.isConsumed) break
                                val next = point(current.position)
                                if (next != points.last()) {
                                    if (points.size <= Drawings.MAX_STROKE_POINTS) points += next else overflow = true
                                    pending = points.take(Drawings.MAX_STROKE_POINTS)
                                }
                                current.consume()
                                if (!current.pressed) {
                                    // Oversized gestures reach the same model validation and report its limit.
                                    commit(InkStroke(UUID.randomUUID().toString(), points.toList(), color, width))
                                    break
                                }
                                if (overflow) pending = emptyList()
                            }
                        } finally { pending = emptyList() }
                    }
                }) {
                drawRect(Color.White)
                val scale = size.width / Drawings.WIDTH
                with(drawContext.canvas) {
                    save(); scale(scale, scale)
                    paths.forEach { (stroke, path) ->
                        if (stroke.points.size == 1) drawCircle(Color(stroke.color), stroke.width / 2f,
                            Offset(stroke.points[0].x.toFloat(), stroke.points[0].y.toFloat()))
                        else drawPath(path, Color(stroke.color), style = Stroke(stroke.width.toFloat(), cap = StrokeCap.Round))
                    }
                    if (pending.isNotEmpty()) {
                        val path = Path().apply { pending.forEachIndexed { index, p ->
                            if (index == 0) moveTo(p.x.toFloat(), p.y.toFloat()) else lineTo(p.x.toFloat(), p.y.toFloat())
                        } }
                        if (pending.size == 1) drawCircle(Color(color), width / 2f, Offset(pending[0].x.toFloat(), pending[0].y.toFloat()))
                        else drawPath(path, Color(color), style = Stroke(width.toFloat(), cap = StrokeCap.Round))
                    }
                    restore()
                }
            }
        }
    }
}
