package com.notessync.app.ui.tasks

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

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

    fun dayBounds(now: Long, zone: ZoneId): Pair<Long, Long> {
        val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return day.atStartOfDay(zone).toInstant().toEpochMilli() to day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }
    fun nextRefresh(now: Long, nearest: Long?, zone: ZoneId, capturedAt: Long = now): Long {
        if (nearest != null && nearest >= capturedAt && nearest < now) return now + 1
        val midnight = dayBounds(now, zone).second
        return minOf(midnight, nearest?.takeIf { it >= now && it < Long.MAX_VALUE }?.plus(1) ?: midnight)
    }
}
