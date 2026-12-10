package com.notessync.app.ui.tasks

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

object TaskDeadlines {
    // Picker years1900..2100 with a margin for every supported UTC offset.
    const val MIN = -2209075200000L
    const val MAX = 4134067200000L
    fun valid(value: Long?) = value == null || value in MIN..MAX

    fun localTimeMillis(date: LocalDate, time: LocalTime, zone: ZoneId): Long? {
        val local = date.atTime(time)
        val offset = zone.rules.getValidOffsets(local).firstOrNull() ?: return null
        return try {
            local.toInstant(offset).toEpochMilli()
        } catch (_: ArithmeticException) {
            null
        }
    }

    fun dayRanges(now: Long, zone: ZoneId): List<Pair<Long, Long>> =
        dayRanges(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), zone)

    fun endOfDay(day: LocalDate, zone: ZoneId): Long? = dayRanges(day, zone).lastOrNull()?.second?.minus(1)

    /** A local date may occupy two separate UTC intervals when clocks cross midnight backwards. */
    private fun dayRanges(day: LocalDate, zone: ZoneId): List<Pair<Long, Long>> {
        val midnight = day.atStartOfDay()
        val nextMidnight = day.plusDays(1).atStartOfDay()
        val rules = zone.rules
        val latest = nextMidnight.toInstant(ZoneOffset.MIN)
        var cursor = midnight.toInstant(ZoneOffset.MAX)
        return buildList {
            while (cursor < latest) {
                val next = rules.nextTransition(cursor)?.instant?.coerceAtMost(latest) ?: latest
                val offset = rules.getOffset(cursor)
                val start = maxOf(cursor, midnight.toInstant(offset))
                val end = minOf(next, nextMidnight.toInstant(offset))
                if (start < end) {
                    val from = start.toEpochMilli()
                    val until = end.toEpochMilli()
                    val last = lastOrNull()
                    if (last != null && last.second == from) set(lastIndex, last.first to until)
                    else add(from to until)
                }
                cursor = next
            }
        }
    }

    fun nextDayChange(now: Long, zone: ZoneId): Long =
        dayRanges(now, zone).first { (from, until) -> now >= from && now < until }.second

    fun nextRefresh(now: Long, nearest: Long?, zone: ZoneId, capturedAt: Long = now): Long {
        if (nearest != null && nearest >= capturedAt && nearest < now) return now + 1
        val boundary = nextDayChange(now, zone)
        return minOf(boundary, nearest?.takeIf { it >= now && it < Long.MAX_VALUE }?.plus(1) ?: boundary)
    }
}
