package com.notessync.app.widget

import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.TypefaceSpan
import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.RemoteViews
import com.notessync.app.settings.CalendarWidgetTypography

/** Keep existing color/strike/privacy text; only platform Parcelable spans cross the IPC boundary. */
internal object CalendarWidgetText {
    const val PREVIEW_LINES = 2

    /** GridView rows must have a uniform height, including the largest preview slot. */
    fun cellHeight(context: Context, typography: CalendarWidgetTypography): Int {
        val metrics = context.resources.displayMetrics
        fun height(baseSp: Float, lines: Int, bold: Boolean): Float {
            val paint = Paint().apply {
                typeface = Typeface.create(typography.font.family, if (bold) Typeface.BOLD else Typeface.NORMAL)
                textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, baseSp * typography.size.scale, metrics)
            }
            val font = paint.fontMetricsInt
            return (font.bottom - font.top) + (lines - 1) * paint.fontSpacing
        }
        // Two 2dp paddings and the existing 1dp margin; no density/SP approximation.
        return kotlin.math.ceil(maxOf(48f * metrics.density,
            5f * metrics.density + height(13f, 1, true) + height(11f, PREVIEW_LINES, false))).toInt()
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
