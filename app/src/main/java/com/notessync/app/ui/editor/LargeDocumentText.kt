package com.notessync.app.ui.editor

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import com.notessync.app.i18n.uiText
import com.notessync.app.ui.notes.text.SOURCE_LINE_ANNOTATION

/** A rejected platform clipboard transaction must never become an editor crash or a cut. */
internal fun copyDocumentText(clipboard: ClipboardManager, text: AnnotatedString, unavailable: () -> Unit): Boolean =
    try { clipboard.setText(text); true } catch (_: RuntimeException) { unavailable(); false }

private const val SAFE_LAYOUT_HEIGHT = 16000
private const val MEASURE_LINES = 512

/**
 * Measure before handing text to CoreTextField/ClickableText. Their internal full-height
 * placeable is created before a scrolling modifier can clip it to the screen.
 * Normal documents retain the original field. Large ones keep the full model and expose
 * measured, navigable windows; no storage limit, text truncation or fixed-font assumption.
 */
@Composable
internal fun MeasuredDocumentText(rendered: TransformedText, style: TextStyle,
    normal: @Composable () -> Unit, large: @Composable (Int, (AnnotatedString) -> Boolean) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val width = with(density) { (maxWidth - 32.dp).roundToPx() }.coerceAtLeast(1)
        val safeHeight = Constraints.fitPrioritizingWidth(minWidth = 0, maxWidth = width, minHeight = 0, maxHeight = SAFE_LAYOUT_HEIGHT).maxHeight
        val measurer = rememberTextMeasurer(cacheSize = 2)
        val fits: (AnnotatedString) -> Boolean = remember(measurer, style, width, density, safeHeight) {
            { text ->
                val layout = measurer.measure(text, style, maxLines = MEASURE_LINES,
                    constraints = Constraints(maxWidth = width))
                !layout.multiParagraph.didExceedMaxLines && layout.multiParagraph.height <= safeHeight &&
                    !layout.didOverflowWidth
            }
        }
        val bounded = remember(rendered.text, fits) { rendered.text.length > 16384 || !fits(rendered.text) }
        if (bounded) large(width, fits) else normal()
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun LargeDocumentText(
    identity: String,
    value: TextFieldValue,
    rendered: TransformedText,
    style: TextStyle,
    fits: (AnnotatedString) -> Boolean,
    enabled: Boolean,
    tag: String,
    focus: FocusRequester? = null,
    minHeight: Dp = 160.dp,
    find: EditorFindPresentation? = null,
    onValueChange: ((TextFieldValue) -> Unit)? = null,
    onFocus: () -> Unit = {},
    onClipboardEdit: () -> Unit = {},
    onCheckbox: ((Int) -> Unit)? = null,
    copyText: String = value.text,
    inputModifier: Modifier = Modifier,
    selectionToolbar: TextToolbar? = null,
    topPadding: Dp = 16.dp,
    bottomPadding: Dp = 16.dp,
    canRead: () -> Boolean
) {
    var anchor by remember(identity) { mutableIntStateOf(0) }
    var backwards by remember(identity) { mutableStateOf(false) }
    var focused by remember(identity) { mutableStateOf(false) }
    val window = remember(value.text, rendered, anchor, backwards, fits) {
        documentWindow(value.text, anchor.coerceIn(0, value.text.length), backwards) { fits(it.rendered(rendered).text) }
    }
    val local = window.local(value)
    val shown = remember(window, rendered) { window.rendered(rendered) }
    val transformedStart = rendered.offsetMapping.originalToTransformed(window.start)
    val highlighted = highlightFind(rendered.text, find, MaterialTheme.colorScheme.secondaryContainer,
        MaterialTheme.colorScheme.tertiaryContainer).subSequence(transformedStart,
        rendered.offsetMapping.originalToTransformed(window.end))
    val visual = remember(shown, highlighted) { VisualTransformation { TransformedText(highlighted, shown.offsetMapping) } }
    val requester = remember(identity) { BringIntoViewRequester() }
    var layout by remember(identity) { mutableStateOf<TextLayoutResult?>(null) }
    val density = LocalDensity.current
    val horizontalPaddingPx = with(density) { 16.dp.toPx() }
    val topPaddingPx = with(density) { topPadding.toPx() }
    val fieldPadding = PaddingValues(start = 16.dp, top = topPadding, end = 16.dp, bottom = bottomPadding)
    val checkboxWidth = with(density) { 56.dp.toPx() }
    val clipboard = LocalClipboardManager.current
    var copyUnavailable by remember(identity) { mutableStateOf(false) }
    val unavailable: () -> Unit = { copyUnavailable = true }
    val currentUnavailable by rememberUpdatedState(unavailable)
    val currentValue by rememberUpdatedState(value)
    val currentCanRead by rememberUpdatedState(canRead)
    val currentChange by rememberUpdatedState(onValueChange)
    val currentWindow by rememberUpdatedState(window)
    val currentClipboardEdit by rememberUpdatedState(onClipboardEdit)
    val parentToolbar = selectionToolbar ?: LocalTextToolbar.current
    val toolbar = remember(parentToolbar, clipboard) {
        object : TextToolbar by parentToolbar {
            override fun showMenu(rect: androidx.compose.ui.geometry.Rect, onCopyRequested: (() -> Unit)?,
                onPasteRequested: (() -> Unit)?, onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?) {
                fun selected(): TextRange {
                    val full = currentValue
                    val part = currentWindow
                    return if (full.selection.collapsed && full.selection.end !in part.start..part.end) {
                        val localRange = part.local(full).selection
                        TextRange(part.start + localRange.start, part.start + localRange.end)
                    } else full.selection
                }
                fun copy(): Boolean {
                    if (!currentCanRead()) return false
                    val range = selected()
                    return copyDocumentText(clipboard, AnnotatedString(currentValue.text.substring(range.min, range.max)), currentUnavailable)
                }
                parentToolbar.showMenu(rect,
                    onCopyRequested?.let { { copy(); parentToolbar.hide() } },
                    onPasteRequested?.let { {
                        clipboard.getText()?.let { pasted ->
                            currentClipboardEdit()
                            val old = currentValue; val range = selected()
                            currentChange?.invoke(TextFieldValue(old.text.replaceRange(range.min, range.max, pasted.text),
                                TextRange(range.min + pasted.length)))
                            parentToolbar.hide()
                        }
                    } },
                    onCutRequested?.let { {
                        if (copy()) {
                            currentClipboardEdit()
                            val old = currentValue; val range = selected()
                            currentChange?.invoke(TextFieldValue(old.text.removeRange(range.min, range.max), TextRange(range.min)))
                        }
                        parentToolbar.hide()
                    } },
                    onSelectAllRequested?.let { { if (currentCanRead()) currentChange?.invoke(currentValue.copy(selection = TextRange(0, currentValue.text.length))) } })
            }
        }
    }
    // Find remains a whole-document operation; showing a match never writes the editor selection.
    LaunchedEffect(find?.output, find?.index, find?.navigation) {
        val match = find?.selected
        if (match != null && find.output?.text == rendered.text.text) {
            val raw = rendered.offsetMapping.transformedToOriginal(match.start)
            if (raw !in window.start until window.end) { anchor = documentBoundary(value.text, raw); backwards = false }
        }
    }
    LaunchedEffect(value.text, value.selection, focused) {
        if (focused && find?.output == null && value.selection.collapsed &&
            value.selection.end !in window.start..window.end) {
            anchor = documentBoundary(value.text, (value.selection.end - 512).coerceAtLeast(0)); backwards = false
        }
    }
    val selected = find?.selected?.takeIf { find.output?.text == rendered.text.text }
    val matchOffset = selected?.start?.minus(transformedStart)
    val matchRect = layout?.takeIf { it.layoutInput.text.text == highlighted.text }?.let { result ->
        matchOffset?.takeIf { it in 0 until highlighted.length }?.let { result.getBoundingBox(it).translate(horizontalPaddingPx, topPaddingPx) }
    }
    LaunchedEffect(matchRect, find?.navigation) { if (matchRect != null) requester.bringIntoView(matchRect) }
    val caret = layout?.takeIf { it.layoutInput.text.text == highlighted.text }?.let {
        it.getCursorRect(shown.offsetMapping.originalToTransformed(local.selection.end).coerceIn(0, highlighted.length))
            .translate(horizontalPaddingPx, topPaddingPx)
    }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(caret, focused, windowFocused) {
        if (focused && windowFocused && caret != null) requester.bringIntoView(caret)
    }
    fun change(next: TextFieldValue) { onValueChange?.invoke(window.edited(value, next)) }
    fun move(position: Int, reverse: Boolean = false) { anchor = documentBoundary(value.text, position, reverse); backwards = reverse }
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp).testTag("$tag-navigation")) {
            Text(uiText("Часть текста: %1\$s–%2\$s из %3\$s", window.start + 1, window.end, value.text.length),
                style = MaterialTheme.typography.labelSmall, modifier = Modifier.testTag("$tag-section"))
            FlowRow(Modifier.fillMaxWidth()) {
                TextButton(onClick = { move(0) }, enabled = window.start > 0) { Text(uiText("В начало текста")) }
                TextButton(onClick = { move(window.start, true) }, enabled = window.start > 0) { Text(uiText("Назад")) }
                TextButton(onClick = { move(window.end) }, enabled = window.end < value.text.length) { Text(uiText("Далее")) }
            }
            FlowRow(Modifier.fillMaxWidth()) {
                TextButton(onClick = { move(value.text.length, true) }, enabled = window.end < value.text.length) { Text(uiText("В конец текста")) }
                TextButton(onClick = { if (canRead()) copyDocumentText(clipboard, AnnotatedString(copyText), unavailable) },
                    modifier = Modifier.testTag("$tag-copy-all")) { Text(uiText("Копировать весь текст")) }
            }
            if (copyUnavailable) {
                Text(uiText("Не удалось скопировать текст. Выделите меньший фрагмент."),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("$tag-copy-error"))
            }
        }
        val fieldModifier = inputModifier.fillMaxWidth().bringIntoViewRequester(requester)
            .heightIn(min = minHeight).testTag(tag)
        if (onValueChange != null) {
            CompositionLocalProvider(LocalTextToolbar provides toolbar) {
                BasicTextField(value = local, onValueChange = ::change, enabled = enabled, textStyle = style,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), visualTransformation = visual,
                    onTextLayout = { layout = it },
                    modifier = fieldModifier.then(if (focus == null) Modifier else Modifier.focusRequester(focus))
                        .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocus() }
                        .onPreviewKeyEvent { event ->
                            if (!enabled || !event.isCtrlPressed || event.type != KeyEventType.KeyDown) false
                            else if (!canRead()) true
                            else {
                                val selectedRange = if (value.selection.collapsed && value.selection.end !in window.start..window.end)
                                    TextRange(window.start + local.selection.start, window.start + local.selection.end) else value.selection
                                when (event.key) {
                                    Key.A -> { onValueChange(value.copy(selection = TextRange(0, value.text.length))); true }
                                    Key.C -> if (selectedRange.collapsed) false else {
                                        copyDocumentText(clipboard, AnnotatedString(value.text.substring(selectedRange.min, selectedRange.max)), unavailable); true }
                                    Key.X -> if (selectedRange.collapsed) false else {
                                        if (copyDocumentText(clipboard, AnnotatedString(value.text.substring(selectedRange.min, selectedRange.max)), unavailable)) {
                                            onClipboardEdit(); onValueChange(TextFieldValue(value.text.removeRange(selectedRange.min, selectedRange.max), TextRange(selectedRange.min)))
                                        }
                                        true }
                                    Key.V -> clipboard.getText()?.let { pasted ->
                                        onClipboardEdit(); onValueChange(TextFieldValue(value.text.replaceRange(selectedRange.min, selectedRange.max, pasted.text), TextRange(selectedRange.min + pasted.length))); true
                                    } ?: false
                                    else -> false
                                }
                            }
                        }
                        .pointerInput(window, rendered, layout, horizontalPaddingPx, topPaddingPx) {
                            if (onCheckbox == null) return@pointerInput
                            awaitEachGesture {
                                val down = awaitFirstDown(false, PointerEventPass.Initial)
                                val measured = layout ?: return@awaitEachGesture
                                val position = Offset(down.position.x - horizontalPaddingPx, down.position.y - topPaddingPx)
                                val displayed = measured.getOffsetForPosition(position)
                                val raw = window.start + shown.offsetMapping.transformedToOriginal(displayed)
                                val lineStart = value.text.lastIndexOf('\n', raw - 1).let { if (it < 0) 0 else it + 1 }
                                val lineEnd = value.text.indexOf('\n', raw).let { if (it < 0) value.text.length else it }
                                val line = value.text.substring(lineStart, lineEnd)
                                if ((line.startsWith("- [ ] ") || line.startsWith("- [x] ") || line.startsWith("- [X] ")) &&
                                    (raw in lineStart until lineStart + 6 || position.x <= checkboxWidth)) {
                                    down.consume(); waitForUpOrCancellation(PointerEventPass.Initial)?.consume()
                                    onCheckbox(value.text.substring(0, lineStart).count { it == '\n' })
                                }
                            }
                        }, decorationBox = { inner -> Box(Modifier.padding(fieldPadding)) { inner() } })
            }
        } else {
            ClickableText(highlighted, style = style, onTextLayout = { layout = it }, modifier = fieldModifier.padding(fieldPadding),
                onClick = { offset ->
                    val originalOffset = transformedStart + offset
                    rendered.text.getStringAnnotations(SOURCE_LINE_ANNOTATION, originalOffset, originalOffset)
                        .lastOrNull()?.item?.toIntOrNull()?.let { onCheckbox?.invoke(it) }
                })
        }
    }
}
