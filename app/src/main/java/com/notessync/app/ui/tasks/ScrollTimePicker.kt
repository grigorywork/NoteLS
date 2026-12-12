package com.notessync.app.ui.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.uiText
import kotlinx.coroutines.flow.collect
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScrollTimePicker(state: TimePickerState) {
    ScrollHourMinuteWheels(state.hour, 24, { state.hour = it }, state.minute, 60, { state.minute = it })
}

@Composable
internal fun ScrollDurationPicker(state: ScrollDurationPickerState) {
    ScrollHourMinuteWheels(state.hours, state.hourCount, state::selectHour,
        state.minutes, state.minuteCount, state::selectMinute,
        if (state.showDays) DayWheel(state.days, state.dayCount, state::selectDay) else null)
}

private data class DayWheel(val value: Int, val count: Int, val onChange: (Int) -> Unit)

@Composable
private fun ScrollHourMinuteWheels(
    hoursValue: Int,
    hourCount: Int,
    onHoursChange: (Int) -> Unit,
    minutesValue: Int,
    minuteCount: Int,
    onMinutesChange: (Int) -> Unit,
    days: DayWheel? = null
) {
    val hours = uiText("Часы")
    val minutes = uiText("Минуты")
    val dayLabel = if (days != null) uiText("Дни") else ""
    val digits = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace)
    val labels = if (days == null) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium
    val separatorWidth = if (days == null) 20.dp else 12.dp
    val density = LocalDensity.current
    val itemHeight = with(density) { (digits.lineHeight.toDp() + 8.dp).coerceAtLeast(48.dp) }
    val shortViewport = LocalConfiguration.current.screenHeightDp < 560 || density.fontScale > 1.3f
    val wheelHeight = itemHeight * if (shortViewport) 3 else 5

    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            if (days != null) {
                Text(dayLabel, Modifier.weight(1.35f), style = labels, textAlign = TextAlign.Center)
                Spacer(Modifier.width(separatorWidth))
            }
            Text(hours, Modifier.weight(1f), style = labels, textAlign = TextAlign.Center)
            Spacer(Modifier.width(separatorWidth))
            Text(minutes, Modifier.weight(1f), style = labels, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (days != null) {
                val dayDigits = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace)
                TimeWheel(dayLabel, days.value, days.count, itemHeight, dayDigits,
                    Modifier.weight(1.35f).height(wheelHeight).testTag("time-wheel-days"), days.onChange)
                Spacer(Modifier.width(separatorWidth))
            }
            TimeWheel(hours, hoursValue, hourCount, itemHeight, digits,
                Modifier.weight(1f).height(wheelHeight).testTag("time-wheel-hours"), onHoursChange)
            Text(":", Modifier.width(separatorWidth).clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center)
            TimeWheel(minutes, minutesValue, minuteCount, itemHeight, digits,
                Modifier.weight(1f).height(wheelHeight).testTag("time-wheel-minutes"), onMinutesChange)
        }
    }
}

@Composable
private fun TimeWheel(label: String, value: Int, count: Int, itemHeight: Dp, digitsStyle: TextStyle,
    modifier: Modifier, onChange: (Int) -> Unit) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = value)
    val change by rememberUpdatedState(onChange)
    val latestCount by rememberUpdatedState(count)
    var selected by remember { mutableIntStateOf(value) }

    fun select(index: Int) {
        if (index !in 0 until latestCount || index == selected) return
        selected = index
        change(index)
    }

    LaunchedEffect(value, count) {
        if (value != selected) {
            selected = value
            list.requestScrollToItem(value)
        }
    }
    LaunchedEffect(list) {
        snapshotFlow {
            val layout = list.layoutInfo
            val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
            layout.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - center) }?.index
        }.collect { index -> if (index != null) select(index) }
    }

    BoxWithConstraints(modifier) {
        val padding = (maxHeight - itemHeight).coerceAtLeast(0.dp) / 2
        Box(Modifier.align(Alignment.Center).fillMaxWidth().height(itemHeight)
            .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.medium))
        LazyColumn(
            modifier = Modifier.fillMaxSize().selectableGroup().semantics {
                contentDescription = label
                stateDescription = timeDigits(selected)
            }.onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val next = when (event.key) {
                    Key.DirectionUp -> (selected - 1).coerceAtLeast(0)
                    Key.DirectionDown -> (selected + 1).coerceAtMost(count - 1)
                    else -> return@onPreviewKeyEvent false
                }
                if (next != selected) {
                    list.requestScrollToItem(next)
                    select(next)
                }
                true
            }.focusable(),
            state = list,
            contentPadding = PaddingValues(vertical = padding),
            flingBehavior = rememberSnapFlingBehavior(list, SnapPosition.Center)
        ) {
            items(count) { index ->
                val digits = timeDigits(index)
                val chosen = index == selected
                val color = if (chosen) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                Box(
                    Modifier.fillMaxWidth().height(itemHeight)
                        .selectable(selected = chosen, role = Role.RadioButton, onClick = {
                            list.requestScrollToItem(index)
                            select(index)
                        })
                        .semantics { contentDescription = "$label $digits" },
                    contentAlignment = Alignment.Center
                ) {
                    Text(digits, color = color, style = digitsStyle, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

private fun timeDigits(value: Int): String = value.toString().padStart(2, '0')
