package com.notessync.app.ui.tasks

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

private const val MINUTES_PER_HOUR = 60L
private const val MINUTES_PER_DAY = 24 * MINUTES_PER_HOUR

@Stable
internal class ScrollDurationPickerState internal constructor(
    initialMinutes: Long,
    private val maxMinutes: Long,
    internal val showDays: Boolean
) {
    init {
        require(maxMinutes in 1..Int.MAX_VALUE.toLong())
    }

    var totalMinutes by mutableLongStateOf(initialMinutes.coerceIn(0L, maxMinutes))
        private set

    internal val days: Int get() = if (showDays) (totalMinutes / MINUTES_PER_DAY).toInt() else 0
    private val dayStart: Long get() = days * MINUTES_PER_DAY
    internal val hours: Int get() = ((totalMinutes - dayStart) / MINUTES_PER_HOUR).toInt()
    internal val minutes: Int get() = (totalMinutes % MINUTES_PER_HOUR).toInt()
    internal val dayCount: Int get() = (maxMinutes / MINUTES_PER_DAY).toInt() + 1
    internal val hourCount: Int get() {
        val remaining = ((maxMinutes - dayStart) / MINUTES_PER_HOUR).toInt()
        return (if (showDays) remaining.coerceAtMost(23) else remaining) + 1
    }
    internal val minuteCount: Int get() = (maxMinutes - dayStart - hours * MINUTES_PER_HOUR)
        .coerceAtMost(59L).toInt() + 1

    internal fun selectDay(day: Int) {
        totalMinutes = (day * MINUTES_PER_DAY + hours * MINUTES_PER_HOUR + minutes).coerceIn(0L, maxMinutes)
    }

    internal fun selectHour(hour: Int) {
        totalMinutes = (dayStart + hour * MINUTES_PER_HOUR + minutes).coerceIn(0L, maxMinutes)
    }

    internal fun selectMinute(minute: Int) {
        totalMinutes = (dayStart + hours * MINUTES_PER_HOUR + minute).coerceIn(0L, maxMinutes)
    }
}

@Composable
internal fun rememberScrollDurationPickerState(
    initialMinutes: Long,
    maxMinutes: Long,
    showDays: Boolean = false
): ScrollDurationPickerState = rememberSaveable(initialMinutes, maxMinutes, showDays,
    saver = Saver(save = { it.totalMinutes },
        restore = { ScrollDurationPickerState(it, maxMinutes, showDays) })) {
    ScrollDurationPickerState(initialMinutes, maxMinutes, showDays)
}
