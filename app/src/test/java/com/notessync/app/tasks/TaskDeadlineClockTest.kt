package com.notessync.app.tasks

import com.notessync.app.ui.tasks.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class TaskDeadlineClockTest {
    @Test fun `one boundary wakeup selects the nearest future deadline then midnight and ignores stale deadlines`() {
        val now = Instant.parse("2026-11-13T12:00:00Z").toEpochMilli(); val zone = ZoneId.of("UTC")
        assertEquals(now + 101, TaskDeadlines.nextRefresh(now, now + 100, zone))
        assertEquals(now + 1, TaskDeadlines.nextRefresh(now, now, zone))
        assertEquals(now + 1_001, TaskDeadlines.nextRefresh(now + 1_000, now + 100, zone, capturedAt = now))
        val midnight = Instant.parse("2026-11-14T00:00:00Z").toEpochMilli()
        assertEquals(midnight, TaskDeadlines.nextRefresh(now, now - 1, zone))
        assertEquals(midnight, TaskDeadlines.nextRefresh(now, Long.MAX_VALUE, zone))
    }
    @Test fun `invalid external choices normalize and deadline bounds reject invalid epochs`() {
        assertEquals(TaskFilters(), TaskFilters(priority = 99, notebookId = -1, tagId = 0).normalized())
        assertTrue(TaskDeadlines.valid(null)); assertTrue(TaskDeadlines.valid(0))
        assertFalse(TaskDeadlines.valid(Long.MIN_VALUE)); assertFalse(TaskDeadlines.valid(Long.MAX_VALUE))
    }

    @Test fun `a deadline gap never changes the selected date or time`() {
        val zone = ZoneId.of("Europe/Berlin")
        val date = LocalDate.of(2027, 3, 28)
        assertNull(TaskDeadlines.localTimeMillis(date, LocalTime.of(2, 30), zone))
        val valid = requireNotNull(TaskDeadlines.localTimeMillis(date, LocalTime.of(3, 30), zone))
        assertEquals(date.atTime(3, 30), Instant.ofEpochMilli(valid).atZone(zone).toLocalDateTime())
        assertNull(TaskDeadlines.localTimeMillis(LocalDate.MAX, LocalTime.NOON, ZoneOffset.UTC))
    }

    @Test fun `day only deadline is the final instant of the local day across both clock changes`() {
        val berlin = ZoneId.of("Europe/Berlin")
        val spring = LocalDate.of(2027, 3, 28)
        val autumn = LocalDate.of(2027, 10, 31)
        val springEnd = Instant.parse("2027-03-28T21:59:59.999Z")
        val autumnEnd = Instant.parse("2027-10-31T22:59:59.999Z")
        assertEquals(springEnd.toEpochMilli(), TaskDeadlines.endOfDay(spring, berlin))
        assertEquals(autumnEnd.toEpochMilli(), TaskDeadlines.endOfDay(autumn, berlin))
        assertEquals(springEnd, CountdownTarget.endOfDay(Instant.parse("2027-03-28T10:00:00Z"), berlin))
        assertNull(CountdownTarget.endOfDay(springEnd, berlin))
        assertNull(TaskDeadlines.endOfDay(LocalDate.of(2011, 12, 30), ZoneId.of("Pacific/Apia")))
    }
}
