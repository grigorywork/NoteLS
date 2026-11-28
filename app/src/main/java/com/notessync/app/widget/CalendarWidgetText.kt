package com.notessync.app.widget

import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.TypefaceSpan
import android.content.Context
import android.text.TextPaint
import android.text.StaticLayout
import android.text.Layout
import android.os.Build
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.RemoteViews
import com.notessync.app.settings.CalendarWidgetTypography

/** Keep existing color/strike/privacy text; only platform Parcelable spans cross the IPC boundary. */
internal object CalendarWidgetText {
    const val PREVIEW_LINES = 2

    data class CellLayout(val numberHeight: Int, val previewHeight: Int)

    /** One event-bound measurement for all public previews, including fallback glyphs/emoji.
     * Fixed TextView slots make GridView rows uniform even when its final column is empty. */
    fun cellLayout(context: Context, typography: CalendarWidgetTypography,
        previews: Iterable<CharSequence>): CellLayout {
        fun measured(text: CharSequence, baseSp: Float, bold: Boolean) =
            lineHeight(context, typography, text, baseSp, bold, includePad = true)
        val number = (1..31).maxOf { measured(it.toString(), 13f, true) }
        val preview = maxOf(measured("AaЯя", 11f, false),
            previews.maxOfOrNull { measured(it, 11f, false) } ?: 0)
        return CellLayout(number, preview * PREVIEW_LINES)
    }

    /** A conservative union of glyph metrics avoids clipping even if ellipsis hides a fallback glyph. */
    fun twoLineRowFits(context: Context, typography: CalendarWidgetTypography, text: CharSequence, height: Int): Boolean {
        val oneLine = SpannableStringBuilder(text)
        for (index in oneLine.lastIndex downTo 0) if (oneLine[index] == '\n') oneLine.replace(index, index + 1, " ")
        oneLine.append('…')
        val twoLines = SpannableStringBuilder(oneLine.toString()).append('\n').append(oneLine.toString())
        // The date's bold span is metric-affecting. Duplicate it as a distinct span in each
        // union line; colors/strikes do not change height. Native inter-line leading is retained.
        for (span in oneLine.getSpans(0, oneLine.length, android.text.style.StyleSpan::class.java)) {
            val start = oneLine.getSpanStart(span); val end = oneLine.getSpanEnd(span)
            for (offset in listOf(0, oneLine.length + 1)) twoLines.setSpan(
                android.text.style.StyleSpan(span.style), start + offset, end + offset, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return nativeLayout(context, typography, twoLines, 14f, false, includePad = false).height <= height
    }

    private fun lineHeight(context: Context, typography: CalendarWidgetTypography, text: CharSequence,
        baseSp: Float, bold: Boolean, includePad: Boolean): Int {
        val layout = nativeLayout(context, typography, text, baseSp, bold, includePad)
        return (0 until layout.lineCount).maxOf { layout.getLineBottom(it) - layout.getLineTop(it) }.coerceAtLeast(1)
    }

    private fun nativeLayout(context: Context, typography: CalendarWidgetTypography, text: CharSequence,
        baseSp: Float, bold: Boolean, includePad: Boolean): StaticLayout {
        // Match RemoteViews TextView's text paint and locale, including metric-affecting spans.
        val paint = TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            density = context.resources.displayMetrics.density
            textLocales = context.resources.configuration.locales
            typeface = Typeface.create(typography.font.family, if (bold) Typeface.BOLD else Typeface.NORMAL)
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                baseSp * typography.size.scale, context.resources.displayMetrics)
        }
        val builder = StaticLayout.Builder.obtain(text, 0, text.length, paint, 1_000_000)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(includePad)
            .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NORMAL)
        if (Build.VERSION.SDK_INT >= 28) builder.setUseLineSpacingFromFallbacks(true)
        return builder.build()
    }

    fun styled(text: CharSequence, typography: CalendarWidgetTypography): CharSequence {
        val family = typography.font.family ?: return text
        return SpannableStringBuilder(text).apply {
            if (isNotEmpty()) setSpan(TypefaceSpan(family), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    fun set(views: RemoteViews, id: Int, text: CharSequence, baseSp: Float, typography: CalendarWidgetTypography) {
        views.setTextViewText(id, styled(text, typography))
        views.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_SP, baseSp * typography.size.scale)
    }
}
