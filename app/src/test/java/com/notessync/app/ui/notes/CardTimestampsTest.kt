package com.notessync.app.ui.notes

import com.notessync.app.ui.home.CardTimestamps
import java.text.DateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class CardTimestampsTest {
    @Test fun `the shared minute cache preserves local date and historical clock offsets`() {
        val timestamps = listOf(
            "1970-01-01T00:00:20Z", "1970-01-01T00:00:50Z",
            "2026-11-01T05:30:00Z", "2026-11-01T05:30:59Z", "2026-11-01T05:31:00Z",
            "2026-11-01T06:30:00Z", "2026-11-02T00:00:00Z"
        ).map { Instant.parse(it).toEpochMilli() }
        for (locale in listOf(Locale.US, Locale("ru", "RU"))) {
            for (name in listOf("America/New_York", "Africa/Monrovia", "UTC")) {
                val zone = TimeZone.getTimeZone(name)
                val formatter = CardTimestamps(locale, ZoneId.of(name), zone)
                val expected = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale)
                    .apply { timeZone = zone }
                for (timestamp in timestamps + timestamps.asReversed()) {
                    assertEquals("$name $timestamp", expected.format(Date(timestamp)),
                        formatter.format(timestamp, timeOnly = false))
                }
            }
        }
    }
}
