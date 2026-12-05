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

    /** Measure the single-line slots that fit inside each equally sized week row. */
    fun cellLayout(context: Context, typography: CalendarWidgetTypography,
        numberSp: Float, previews: Sequence<String>): CellLayout {
        val number = lineHeight(context, typography, "28", numberSp, bold = true)
        val preview = maxOf(lineHeight(context, typography, "AaЯя", 11f),
            previews.distinct().maxOfOrNull { lineHeight(context, typography, it, 11f) } ?: 0)
        return CellLayout(number, preview)
    }

    fun fittingSp(context: Context, typography: CalendarWidgetTypography, samples: List<String>, baseSp: Float,
        widthPx: Int, bold: Boolean = false, heightPx: Int = Int.MAX_VALUE): Float {
        val display = context.resources.displayMetrics
        val paint = textPaint(context, typography, baseSp, bold)
        val metrics = paint.fontMetricsInt
        val lineHeight = (metrics.bottom - metrics.top).coerceAtLeast(1).toFloat()
        val originalSize = paint.textSize
        val usableWidth = (widthPx - display.density.toInt() - 1).coerceAtLeast(1)
        paint.textSize *= minOf(1f, (heightPx - 1).coerceAtLeast(1) / lineHeight)
        // TextView applies the family by span, with its normal typeface as the base.
        // Check the final text size again because native glyph advances are rounded.
        paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        val styledSamples = samples.map { styled(it, typography) }
        for (pass in 0 until 3) {
            val widest = styledSamples.maxOf { Layout.getDesiredWidth(it, paint) }
            if (widest <= usableWidth) break
            paint.textSize *= usableWidth / widest
        }
        val pixels = paint.textSize
        if (pixels == originalSize) return baseSp
        val sp = if (Build.VERSION.SDK_INT >= 34) TypedValue.deriveDimension(TypedValue.COMPLEX_UNIT_SP, pixels, display)
            else pixels / display.scaledDensity
        return sp / typography.size.scale
    }

    /** Measure the exact IPC-styled document, retaining the date/preview paragraph boundary.
     * Merging those paragraphs changes native fallback metrics. Check both the narrow host
     * width and an unellipsized preview so a hidden tall glyph cannot invalidate the bound. */
    fun twoLineRowFits(context: Context, typography: CalendarWidgetTypography, text: CharSequence,
        height: Int, width: Int): Boolean {
        val document = styled(text, typography)
        val paint = TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            // RemoteViews applies family selection through TypefaceSpan, on a normal TextView.
            typeface = Typeface.DEFAULT
            density = context.resources.displayMetrics.density
            textLocales = context.resources.configuration.locales
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                14f * typography.size.scale, context.resources.displayMetrics)
        }
        // The named compile-time value is inlined (1, also on API23–28); no LineBreaker object/API call.
        fun fits(lineWidth: Int): Boolean {
            val builder = StaticLayout.Builder.obtain(document, 0, document.length, paint, lineWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false)
                .setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_HIGH_QUALITY)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NORMAL)
                .setMaxLines(PREVIEW_LINES).setEllipsize(android.text.TextUtils.TruncateAt.END)
            if (Build.VERSION.SDK_INT >= 28) builder.setUseLineSpacingFromFallbacks(true)
            return builder.build().height <= height
        }
        return fits(1_000_000) && fits(width.coerceAtLeast(1))
    }

    fun lineHeight(context: Context, typography: CalendarWidgetTypography, text: CharSequence,
        baseSp: Float, bold: Boolean = false): Int {
        val layout = nativeLayout(context, typography, text, baseSp, bold)
        return (0 until layout.lineCount).maxOf { layout.getLineBottom(it) - layout.getLineTop(it) }.coerceAtLeast(1)
    }

    private fun nativeLayout(context: Context, typography: CalendarWidgetTypography, text: CharSequence,
        baseSp: Float, bold: Boolean): StaticLayout {
        val builder = StaticLayout.Builder.obtain(text, 0, text.length, textPaint(context, typography, baseSp, bold), 1_000_000)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(true)
            .setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_HIGH_QUALITY)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NORMAL)
        if (Build.VERSION.SDK_INT >= 28) builder.setUseLineSpacingFromFallbacks(true)
        return builder.build()
    }

    private fun textPaint(context: Context, typography: CalendarWidgetTypography, baseSp: Float, bold: Boolean): TextPaint =
        // Match RemoteViews TextView's text paint and locale, including metric-affecting spans.
        TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            density = context.resources.displayMetrics.density
            textLocales = context.resources.configuration.locales
            typeface = Typeface.create(typography.font.family, if (bold) Typeface.BOLD else Typeface.NORMAL)
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                baseSp * typography.size.scale, context.resources.displayMetrics)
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
