package com.notessync.app.ui.common

import com.notessync.app.i18n.uiText
import com.notessync.app.i18n.UiStrings

import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private data class CachedDateTimeFormat(val locale: Locale, val formatter: DateFormat)
private val dateFormat = ThreadLocal<CachedDateTimeFormat>()

fun formatDateTime(timestamp: Long): String {
    if (timestamp == 0L) return uiText("Никогда")
    val locale = UiStrings.locale
    val zone = TimeZone.getDefault()
    val formatter = dateFormat.get()?.takeIf { it.locale == locale && it.formatter.timeZone == zone }?.formatter
        ?: DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale).also {
            it.timeZone = zone
            dateFormat.set(CachedDateTimeFormat(locale, it))
        }
    return formatter.format(Date(timestamp))
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1_048_576 -> uiText("%.1f МБ").format(com.notessync.app.i18n.UiStrings.locale, bytes / 1_048_576f)
    bytes >= 1024 -> uiText("%.1f КБ").format(com.notessync.app.i18n.UiStrings.locale, bytes / 1024f)
    else -> uiText("%1\$s Б", (bytes))
}
