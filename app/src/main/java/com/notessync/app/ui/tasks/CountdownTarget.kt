package com.notessync.app.ui.tasks

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

internal val taskCountdownPresets = listOf(
    "10 минут" to 10,
    "15 минут" to 15,
    "30 минут" to 30,
    "1 час" to 60,
    "2 часа" to 120,
    "4 часа" to 240,
    "6 часов" to 360,
    "День" to 24 * 60
)

/** Nearest future local time. Handles DST gaps and both instants of an overlap. */
object CountdownTarget {
    fun endOfDay(now: Instant, zone: ZoneId): Instant? =
        TaskDeadlines.endOfDay(now.atZone(zone).toLocalDate(), zone)
            ?.let(Instant::ofEpochMilli)?.takeIf { it > now }

    fun next(now: Instant, hour: Int, minute: Int, zone: ZoneId): Instant {
        val time = LocalTime.of(hour, minute)
        val today = now.atZone(zone).toLocalDate()
        return (0L..2L).asSequence().flatMap { days ->
            val local = today.plusDays(days).atTime(time)
            val offsets = zone.rules.getValidOffsets(local)
            if (offsets.isEmpty()) sequenceOf(local.atZone(zone).toInstant())
            else offsets.asSequence().map { local.toInstant(it) }.sorted()
        }.first { it > now }
    }
}
