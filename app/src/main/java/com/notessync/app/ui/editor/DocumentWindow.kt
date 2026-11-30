package com.notessync.app.ui.editor

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText

/** A view of the original document, never a shortened editor model or stored value. */
internal data class DocumentWindow(val start: Int, val end: Int) {
    fun local(value: TextFieldValue) = TextFieldValue(value.text.substring(start, end),
        TextRange((value.selection.start - start).coerceIn(0, end - start),
            (value.selection.end - start).coerceIn(0, end - start)),
        value.composition?.takeIf { it.min >= start && it.max <= end }?.let {
            TextRange(it.start - start, it.end - start)
        })

    fun rendered(full: TransformedText): TransformedText {
        val a = full.offsetMapping.originalToTransformed(start)
        val b = full.offsetMapping.originalToTransformed(end)
        return TransformedText(full.text.subSequence(a, b), object : OffsetMapping {
            override fun originalToTransformed(offset: Int) =
                (full.offsetMapping.originalToTransformed(start + offset) - a).coerceIn(0, b - a)
            override fun transformedToOriginal(offset: Int) =
                (full.offsetMapping.transformedToOriginal(a + offset) - start).coerceIn(0, end - start)
        })
    }

    /** Prefer the actual selected edit to an ambiguous diff of repeated characters. */
    fun edited(full: TextFieldValue, next: TextFieldValue): TextFieldValue {
        val previous = local(full)
        if (previous.text == next.text) {
            // A renderer can report its clamped selection again after a page change. Keep an
            // explicit whole-document selection until the user actually moves it or edits.
            if (next.selection == previous.selection && (full.selection.min < start || full.selection.max > end)) return full
            return full.copy(selection = TextRange(start + next.selection.start, start + next.selection.end),
                composition = next.composition?.let { TextRange(start + it.start, start + it.end) })
        }
        var a = previous.selection.min
        var b = previous.selection.max
        var c = a + next.text.length - (previous.text.length - (b - a))
        if (c !in a..next.text.length || previous.text.take(a) + next.text.substring(a, c) + previous.text.substring(b) != next.text) {
            a = 0
            while (a < previous.text.length && a < next.text.length && previous.text[a] == next.text[a]) a++
            b = previous.text.length
            c = next.text.length
            while (b > a && c > a && previous.text[b - 1] == next.text[c - 1]) { b--; c-- }
        }
        val insertion = next.text.substring(a, c)
        val acrossWindow = !full.selection.collapsed && (full.selection.min < start || full.selection.max > end)
        val from = if (acrossWindow) full.selection.min else start + a
        val to = if (acrossWindow) full.selection.max else start + b
        val text = full.text.replaceRange(from, to, insertion)
        return if (acrossWindow) TextFieldValue(text, TextRange(from + insertion.length)) else TextFieldValue(text,
            TextRange(start + next.selection.start, start + next.selection.end),
            next.composition?.let { TextRange(start + it.start, start + it.end) })
    }
}

/** Cuts are UTF-16 offsets, but never split a surrogate pair. No normalization or replacement. */
internal fun documentBoundary(text: String, offset: Int, forward: Boolean = false): Int {
    val value = offset.coerceIn(0, text.length)
    return if (value > 0 && value < text.length && text[value - 1].isHighSurrogate() && text[value].isLowSurrogate())
        if (forward) value + 1 else value - 1 else value
}

internal fun documentWindow(text: String, anchor: Int, backwards: Boolean = false,
    fits: (DocumentWindow) -> Boolean): DocumentWindow {
    val edge = documentBoundary(text, anchor, backwards)
    if (text.isEmpty()) return DocumentWindow(0, 0)
    var length = minOf(2048, if (backwards) edge else text.length - edge)
    if (length == 0) return DocumentWindow(edge, edge)
    while (true) {
        val window = if (backwards) DocumentWindow(documentBoundary(text, edge - length), edge)
            else DocumentWindow(edge, documentBoundary(text, edge + length, true))
        if (fits(window) || window.end - window.start <= Character.charCount(text.codePointAt(window.start))) return window
        length = (length / 2).coerceAtLeast(1)
    }
}
