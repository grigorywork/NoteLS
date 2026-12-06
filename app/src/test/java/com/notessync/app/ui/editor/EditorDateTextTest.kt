package com.notessync.app.ui.editor

import com.notessync.app.i18n.UiLanguage
import com.notessync.app.i18n.UiStrings
import com.notessync.app.ui.common.formatDateTime
import java.text.DateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.junit.Test
import org.junit.Assert.*

class EditorDateTextTest {
    private val timestamp = Instant.parse("2026-11-28T21:30:00Z").toEpochMilli()
    @Test fun `unsaved and invalid dates have no invented time`() {
        for (value in listOf(null, 0L, -1L)) assertEquals("—", editorDateText(value, Locale.US, ZoneId.of("UTC")))
    }
    @Test fun `date follows timezone across midnight and uses application locale`() {
        val ru = editorDateText(timestamp, Locale("ru", "RU"), ZoneId.of("Europe/Moscow"))
        val en = editorDateText(timestamp, Locale.US, ZoneId.of("UTC"))
        assertTrue(ru, ru.contains("29.11.2026") || ru.contains("29.11.26"))
        assertTrue(en, en.contains("11/28/26")); assertNotEquals(ru, en)
    }
    @Test fun `extreme committed millisecond timestamps format without overflow`() {
        assertTrue(editorDateText(Long.MAX_VALUE, Locale.US, ZoneId.of("UTC")).isNotBlank())
    }

    @Test fun `list timestamps use the current language and timezone after cached formatting`() {
        val language = UiStrings.language
        val timeZone = TimeZone.getDefault()
        try {
            val settings = listOf(
                UiLanguage.RUSSIAN to "UTC", UiLanguage.RUSSIAN to "Europe/Moscow", UiLanguage.ENGLISH to "Europe/Moscow",
            )
            val actual = settings.map { (selected, zone) ->
                UiStrings.language = selected
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                val expected = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, selected.locale).format(Date(timestamp))
                assertEquals(expected, formatDateTime(timestamp))
                formatDateTime(timestamp)
            }
            assertEquals(settings.size, actual.distinct().size)
        } finally {
            UiStrings.language = language
            TimeZone.setDefault(timeZone)
        }
    }
}
