package com.notessync.app.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LineWeight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.SwapHoriz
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
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.notessync.app.ui.theme.AppDropdownMenu

private val inks = listOf(
    0xff202124L to "Чёрные чернила",
    0xff2457c5L to "Синие чернила",
    0xffb3261eL to "Красные чернила",
    0xff26723aL to "Зелёные чернила",
    0xff9a5a0aL to "Оранжевые чернила",
    0xff7443a8L to "Фиолетовые чернила",
    0xffb23a74L to "Розовые чернила"
)

private val lineWidths = listOf(30 to "Тонкая линия", 60 to "Обычная линия",
    120 to "Толстая линия", 200 to "Очень толстая линия")

private enum class DrawingMenu { INK, LINE, PAPER, ACTIONS }

/** Pending points are session UI state. Only a successful single-pointer UP publishes one stroke. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditorDrawing(state: DrawingState, identity: String, enabled: Boolean,
    onStroke: (InkStroke) -> Unit, onResize: (Int) -> Unit, onResizeWidth: (Int) -> Unit,
    onClear: () -> Unit, onRemove: () -> Unit,
    gestureInsets: WindowInsets = WindowInsets.systemGestures) {
    if (!state.present) return
    val paper = state.document
    var drawing by remember(identity) { mutableStateOf(false) }
    var color by remember(identity) { mutableLongStateOf(0xff202124L) }
    var width by remember(identity) { mutableIntStateOf(60) }
    var menu by remember(identity, enabled, paper != null) { mutableStateOf<DrawingMenu?>(null) }
    val pendingPath = remember(identity) { Path() }
    var pendingStart by remember(identity) { mutableStateOf(Offset.Zero) }
    var pendingCount by remember(identity) { mutableIntStateOf(0) }
    val commit by rememberUpdatedState(onStroke)
    val focus = LocalFocusManager.current
    val active = enabled && drawing && LocalWindowInfo.current.isWindowFocused && paper != null
    val label = uiText("Полотно рисунка")
    // A drawing starting in the system's Back region can leave the editor before UP.
    // Keep the actual paper outside those horizontal regions; do not exclude Back globally.
    val horizontalGestures = gestureInsets.only(WindowInsetsSides.Horizontal)
    val gestureLeft = horizontalGestures.getLeft(LocalDensity.current, LocalLayoutDirection.current)
    val gestureRight = horizontalGestures.getRight(LocalDensity.current, LocalLayoutDirection.current)
    val paths = paper?.strokes?.map { stroke ->
        key(identity, stroke.id) {
            remember(stroke) {
                val path = Path().apply {
                    stroke.points.forEachIndexed { index, point ->
                        if (index == 0) moveTo(point.x.toFloat(), point.y.toFloat())
                        else lineTo(point.x.toFloat(), point.y.toFloat())
                    }
                }
                stroke to path
            }
        }
    }.orEmpty()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("editor-drawing")) {
        Text(uiText("Рисунок"), style = MaterialTheme.typography.titleSmall)
        if (paper == null) Text(uiText("Рисунок создан в новой версии. Данные сохранены без изменений."))
        if (enabled) Row {
            if (paper != null) {
                FilledIconToggleButton(checked = drawing,
                    onCheckedChange = { drawing = it; focus.clearFocus() }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Edit, uiText(if (drawing) "Рисование включено" else "Рисовать"))
                }
                DrawingToolsMenu(Icons.Default.Palette, "Цвет чернил", menu == DrawingMenu.INK,
                    { menu = DrawingMenu.INK }, { menu = null }) {
                    inks.forEach { (ink, name) ->
                        DropdownMenuItem(
                            text = { Text(uiText(name)) },
                            leadingIcon = { Icon(Icons.Default.Circle, null, Modifier.size(20.dp), tint = Color(ink)) },
                            trailingIcon = { if (color == ink) Icon(Icons.Default.Check, uiText("Выбрано")) },
                            onClick = { color = ink; menu = null }
                        )
                    }
                }
                DrawingToolsMenu(Icons.Default.LineWeight, "Толщина линии", menu == DrawingMenu.LINE,
                    { menu = DrawingMenu.LINE }, { menu = null }) {
                    lineWidths.forEach { (size, name) ->
                        DrawingMenuItem(Icons.Default.LineWeight, name, selected = width == size) {
                            width = size; menu = null
                        }
                    }
                }
                DrawingToolsMenu(Icons.Default.AspectRatio, "Размер полотна", menu == DrawingMenu.PAPER,
                    { menu = DrawingMenu.PAPER }, { menu = null }) {
                    DrawingMenuItem(Icons.Default.UnfoldMore, "Больше полотна", paper.height < Drawings.MAX_HEIGHT) {
                        menu = null; onResize((paper.height + Drawings.SIZE_STEP).coerceAtMost(Drawings.MAX_HEIGHT))
                    }
                    DrawingMenuItem(Icons.Default.UnfoldLess, "Меньше полотна", paper.height > paper.minimumHeight) {
                        menu = null; onResize((paper.height - Drawings.SIZE_STEP).coerceAtLeast(paper.minimumHeight))
                    }
                    DrawingMenuItem(Icons.Default.SwapHoriz, "Шире полотно", paper.width < Drawings.MAX_WIDTH) {
                        menu = null; onResizeWidth((paper.width + Drawings.SIZE_STEP).coerceAtMost(Drawings.MAX_WIDTH))
                    }
                    DrawingMenuItem(Icons.Default.SwapHoriz, "Уже полотно", paper.width > paper.minimumWidth) {
                        menu = null; onResizeWidth((paper.width - Drawings.SIZE_STEP).coerceAtLeast(paper.minimumWidth))
                    }
                }
            }
            DrawingToolsMenu(Icons.Default.MoreVert, "Действия с рисунком", menu == DrawingMenu.ACTIONS,
                { menu = DrawingMenu.ACTIONS }, { menu = null }) {
                if (paper != null) DrawingMenuItem(Icons.Default.DeleteOutline, "Очистить рисунок", paper.strokes.isNotEmpty()) {
                    menu = null; onClear()
                }
                DrawingMenuItem(Icons.Default.RemoveCircleOutline, "Убрать полотно") { menu = null; onRemove() }
            }
        }
        if (enabled && drawing && paper != null)
            Text(uiText("Для прокрутки выключите рисование."), style = MaterialTheme.typography.bodySmall)
        if (paper != null) BoxWithConstraints(Modifier.fillMaxWidth().windowInsetsPadding(horizontalGestures)) {
            val viewportWidth = maxWidth
            val canvasWidth = viewportWidth * (paper.width.toFloat() / Drawings.WIDTH)
            val canvasHeight = viewportWidth * (paper.height.toFloat() / Drawings.WIDTH)
            Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState(), enabled = !active)) {
                Canvas(Modifier.width(canvasWidth).height(canvasHeight).border(1.dp, MaterialTheme.colorScheme.outline)
                    .clipToBounds().testTag("drawing-paper").semantics { contentDescription = label }
                    .pointerInput(identity, active, paper, color, width, viewportWidth, gestureLeft, gestureRight) {
                        if (!active) { pendingCount = 0; return@pointerInput }
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = true)
                            fun point(position: Offset) = InkPoint(
                                (position.x / size.width * paper.width).toInt().coerceIn(0, paper.width),
                                (position.y / size.width * paper.width).toInt().coerceIn(0, paper.height))
                            val first = point(down.position)
                            val points = ArrayList<InkPoint>()
                            points += first
                            pendingStart = Offset(first.x.toFloat(), first.y.toFloat())
                            pendingPath.reset()
                            pendingPath.moveTo(first.x.toFloat(), first.y.toFloat())
                            pendingCount = 1
                            down.consume()
                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val current = event.changes.find { it.id == down.id } ?: break
                                    if (event.changes.any { it.id != down.id && it.pressed } || current.isConsumed) break
                                    val next = point(current.position)
                                    if (points.size <= Drawings.MAX_STROKE_POINTS && next != points.last()) {
                                        points += next
                                        if (points.size <= Drawings.MAX_STROKE_POINTS) {
                                            // Mutate the path on the UI thread. The draw phase observes the count.
                                            pendingPath.lineTo(next.x.toFloat(), next.y.toFloat())
                                            pendingCount = points.size
                                        } else pendingCount = 0
                                    }
                                    current.consume()
                                    if (!current.pressed) {
                                        // Oversized gestures reach the same model validation and report its limit.
                                        commit(InkStroke(UUID.randomUUID().toString(), points.toList(), color, width))
                                        break
                                    }
                                }
                            } finally {
                                pendingCount = 0
                                pendingPath.reset()
                            }
                        }
                    }) {
                    drawRect(Color.White)
                    val scale = size.width / paper.width
                    with(drawContext.canvas) {
                        save(); scale(scale, scale)
                        paths.forEach { (stroke, path) ->
                            if (stroke.points.size == 1) drawCircle(Color(stroke.color), stroke.width / 2f,
                                Offset(stroke.points[0].x.toFloat(), stroke.points[0].y.toFloat()))
                            else drawPath(path, Color(stroke.color), style = Stroke(stroke.width.toFloat(), cap = StrokeCap.Round))
                        }
                        when {
                            pendingCount == 1 -> drawCircle(Color(color), width / 2f, pendingStart)
                            pendingCount > 1 -> drawPath(pendingPath, Color(color), style = Stroke(width.toFloat(), cap = StrokeCap.Round))
                        }
                        restore()
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawingToolsMenu(icon: ImageVector, label: String, open: Boolean,
    onOpen: () -> Unit, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Box {
        IconButton(onClick = onOpen, modifier = Modifier.size(48.dp)) { Icon(icon, uiText(label)) }
        AppDropdownMenu(expanded = open, onDismissRequest = onDismiss, content = content)
    }
}

@Composable
private fun DrawingMenuItem(icon: ImageVector, label: String, enabled: Boolean = true,
    selected: Boolean = false, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(uiText(label)) },
        leadingIcon = { Icon(icon, null) },
        trailingIcon = { if (selected) Icon(Icons.Default.Check, uiText("Выбрано")) },
        enabled = enabled,
        onClick = onClick
    )
}
