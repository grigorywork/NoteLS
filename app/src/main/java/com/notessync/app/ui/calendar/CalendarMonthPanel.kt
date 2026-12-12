package com.notessync.app.ui.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notessync.app.data.local.model.CalendarNoteEntry
import com.notessync.app.i18n.UiStrings
import com.notessync.app.i18n.uiText
import com.notessync.app.settings.MonthCalendarStyle
import com.notessync.app.settings.WidgetCompletedStyle
import com.notessync.app.ui.tasks.DEFAULT_TASK_COLOR
import com.notessync.app.ui.tasks.taskColorOption
import com.notessync.app.ui.theme.AppDropdownMenu
import com.notessync.app.widget.WidgetDayEntry
import com.notessync.app.widget.WidgetDayPreview
import com.notessync.app.widget.WidgetPreviewLine
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun CalendarMonthPanel(
    state: CalendarState,
    style: MonthCalendarStyle,
    gridMaxHeight: Dp,
    horizontalMargin: Dp,
    gridPadding: Dp,
    textScale: Float,
    completedStyle: WidgetCompletedStyle,
    coloredTasks: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onAddTask: () -> Unit,
    onSelectDate: (LocalDate) -> Unit,
    onStyleChange: (MonthCalendarStyle) -> Unit
) {
    val palette = style.palette
    val panel = Color(palette.panel)
    val accent = Color(palette.accent)
    val ink = Color(palette.ink)
    val rule = Color(palette.divider)
    val today = LocalDate.now()
    val rail = style == MonthCalendarStyle.AGENDA
    val glass = style == MonthCalendarStyle.GLASS
    val weekBands = style == MonthCalendarStyle.WEEKS
    val borderedGrid = style == MonthCalendarStyle.TEAL
    val shell = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp,
        bottomStart = if (rail) 0.dp else 22.dp, bottomEnd = if (rail) 0.dp else 22.dp)
    val allWeeks = remember(state.cells) { state.cells.chunked(7) }
    val weeks = if (allWeeks.lastOrNull()?.all { !it.inMonth && it.date != state.selectedDate &&
            state.notesByDay[it.date.toEpochDay()].isNullOrEmpty() } == true) allWeeks.dropLast(1) else allWeeks
    val weekGap = if (weekBands) 5.dp else 0.dp
    val weekSpace = gridMaxHeight - weekGap * (weeks.size - 1).coerceAtLeast(0)
    val rowHeight = (weekSpace / weeks.size.coerceAtLeast(1)).coerceIn(
        if (rail) 44.dp else 56.dp, if (rail) 48.dp else 64.dp)
    val scaledRowHeight = rowHeight * (textScale * LocalDensity.current.fontScale).coerceAtLeast(1f)
    val gridShape = RoundedCornerShape(10.dp)
    val actionContainer = if (glass) accent.copy(alpha = .08f) else Color.Transparent
    val navigationColors = IconButtonDefaults.iconButtonColors(containerColor = actionContainer)

    Column(
        Modifier.fillMaxWidth().padding(horizontal = horizontalMargin).clip(shell)
            .then(if (glass) Modifier.background(
                Brush.linearGradient(listOf(lerp(panel, accent, .13f).copy(alpha = .94f), panel.copy(alpha = .96f))))
            else Modifier.background(panel))
            .then(if (rail) Modifier else Modifier.border(1.dp, rule, shell))
            .padding(start = gridPadding, end = gridPadding, top = 2.dp, bottom = if (rail) 5.dp else 8.dp)
    ) {
        CalendarMonthToolbar(title = { CalendarMonthTitle(state.month, ink, Color(palette.muted)) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onPrevious, colors = navigationColors) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, uiText("Предыдущий месяц"), tint = ink)
                }
                IconButton(onClick = onNext, colors = navigationColors) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, uiText("Следующий месяц"), tint = ink)
                }
                IconButton(onClick = onAddTask) {
                    Box(Modifier.size(width = 34.dp, height = 30.dp).background(accent, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Add, uiText("Быстрая задача на выбранный день"), tint = Color(palette.onAccent),
                            modifier = Modifier.size(20.dp))
                    }
                }
                MonthAppearanceMenu(style, ink, actionContainer, onStyleChange)
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
            listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс").forEachIndexed { index, day ->
                Text(uiText(day), Modifier.weight(1f), color = if (index >= 5) accent else Color(palette.muted),
                    textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = gridMaxHeight)
                .testTag("calendar-month-grid").semantics { testTagsAsResourceId = true }
                .then(if (borderedGrid) Modifier.clip(gridShape).border(1.dp, rule, gridShape) else Modifier)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(weekGap)
        ) {
            weeks.forEachIndexed { row, week ->
                val current = week.any { it.date == today }
                val weekShape = RoundedCornerShape(11.dp)
                val band = if (weekBands) Modifier.clip(weekShape)
                    .background(Color(if (current) palette.currentWeek else palette.week))
                    .then(if (current) Modifier.border(1.dp, rule, weekShape) else Modifier) else Modifier
                Row(
                    Modifier.fillMaxWidth().height(scaledRowHeight).then(band)
                        .then(if (!weekBands && (row > 0 || glass || style == MonthCalendarStyle.LINEN))
                            Modifier.drawWithContent {
                                drawContent()
                                drawLine(rule, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx())
                            } else Modifier)
                ) {
                    week.forEachIndexed { column, cell ->
                        CalendarMonthCell(cell, style, textScale, cell.date == state.selectedDate, cell.date == today,
                            state.notesByDay[cell.date.toEpochDay()].orEmpty(), completedStyle, coloredTasks,
                            onClick = { onSelectDate(cell.date) }, modifier = Modifier.weight(1f).fillMaxHeight()
                                .then(if (borderedGrid && column > 0) Modifier.drawWithContent {
                                    drawContent()
                                    drawLine(rule, Offset.Zero, Offset(0f, size.height), 1.dp.toPx())
                                } else Modifier))
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarMonthToolbar(title: @Composable () -> Unit, actions: @Composable () -> Unit) {
    Layout(content = {
        title()
        actions()
    }, modifier = Modifier.fillMaxWidth()) { children, constraints ->
        val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val heading = children[0].measure(childConstraints)
        val controls = children[1].measure(childConstraints)
        val width = constraints.maxWidth
        // Keep the mockup's single row when the localized title and actions fit at actual font size.
        val singleRow = heading.width + controls.width <= width
        val height = constraints.constrainHeight(if (singleRow) maxOf(heading.height, controls.height)
            else heading.height + controls.height)
        layout(width, height) {
            heading.placeRelative(0, if (singleRow) (height - heading.height) / 2 else 0)
            controls.placeRelative(width - controls.width,
                if (singleRow) (height - controls.height) / 2 else heading.height)
        }
    }
}

@Composable
private fun CalendarMonthTitle(month: YearMonth, ink: Color, muted: Color) {
    val locale = UiStrings.locale
    val name = month.month.getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) }
    val yearStyle = MaterialTheme.typography.labelMedium.toSpanStyle().copy(color = muted)
    Text(buildAnnotatedString {
        append(name)
        append(" ")
        withStyle(yearStyle) { append(month.year.toString()) }
    }, Modifier.padding(start = 5.dp), color = ink, style = MaterialTheme.typography.titleLarge,
        maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun MonthAppearanceMenu(style: MonthCalendarStyle, ink: Color, container: Color,
    onStyleChange: (MonthCalendarStyle) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, colors = IconButtonDefaults.iconButtonColors(containerColor = container)) {
            Icon(Icons.Default.MoreVert, uiText("Оформление календаря"), tint = ink)
        }
        AppDropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            MonthCalendarStyle.entries.forEach { option ->
                val active = option == style
                DropdownMenuItem(
                    text = { Text(option.label) },
                    onClick = { expanded = false; onStyleChange(option) },
                    trailingIcon = if (active) ({ Icon(Icons.Default.Check, contentDescription = null) }) else null,
                    modifier = Modifier.testTag("calendar-month-style-${option.name}").semantics { selected = active }
                )
            }
        }
    }
}

@Composable
private fun CalendarMonthCell(
    cell: CalendarCell,
    style: MonthCalendarStyle,
    textScale: Float,
    selected: Boolean,
    today: Boolean,
    entries: List<CalendarNoteEntry>,
    completedStyle: WidgetCompletedStyle,
    coloredTasks: Boolean,
    onClick: () -> Unit,
    modifier: Modifier
) {
    val palette = style.palette
    val accent = Color(palette.accent)
    val dots = style == MonthCalendarStyle.AGENDA
    val outlineToday = today && style == MonthCalendarStyle.GLASS
    val filled = today && !outlineToday
    val startAligned = style == MonthCalendarStyle.GLASS || style == MonthCalendarStyle.LINEN
    val dateShape = if (style == MonthCalendarStyle.TEAL || style == MonthCalendarStyle.LINEN)
        RoundedCornerShape(8.dp) else CircleShape
    val sundayOrSaturday = cell.date.dayOfWeek.value >= 6
    val cellBackground = when {
        today -> Color(palette.todayCell)
        sundayOrSaturday && (style == MonthCalendarStyle.TEAL || style == MonthCalendarStyle.LINEN) -> Color(palette.weekend)
        else -> Color.Transparent
    }
    val cellSurface = if (cellBackground == Color.Transparent) Color(palette.panel) else cellBackground
    val dateInk = when {
        filled -> Color(palette.onAccent)
        selected || outlineToday -> accent
        !cell.inMonth -> readableMonthInk(Color(palette.outside), Color(palette.ink), cellSurface)
        else -> Color(palette.ink)
    }
    val entryCount = if (dots && entries.isNotEmpty()) uiText("Записей: %d", entries.size) else null
    Column(
        modifier
            .then(if (style == MonthCalendarStyle.GLASS && today) Modifier.clip(RoundedCornerShape(13.dp)) else Modifier)
            .background(cellBackground)
            .clickable(onClickLabel = uiText("Показать записи дня"), onClick = onClick)
            .semantics {
                this.selected = selected
                if (entryCount != null) stateDescription = entryCount
            }
            .padding(horizontal = 3.dp, vertical = if (dots) 2.dp else 3.dp),
        horizontalAlignment = if (startAligned) Alignment.Start else Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Box(
            Modifier.widthIn(min = 24.dp).heightIn(min = 24.dp).clip(dateShape)
                .then(when {
                    filled -> Modifier.background(accent)
                    selected || outlineToday -> Modifier.border(1.dp, accent, dateShape)
                    else -> Modifier
                }).padding(horizontal = 3.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(cell.date.dayOfMonth.toString(), color = dateInk,
                style = if (cell.inMonth || today || selected) MaterialTheme.typography.labelLarge
                else MaterialTheme.typography.labelMedium, maxLines = 1)
        }
        if (dots) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                repeat(minOf(3, entries.size)) { index ->
                    val entry = entries[index]
                    val dot = when {
                        entry.isCompleted && completedStyle.usesGreen -> Color(palette.completed)
                        coloredTasks && entry.isTask -> taskColorOption(entry.taskColor).completedContainer
                        !coloredTasks -> accent
                        index == 1 -> Color(0xFFE2BCDB)
                        index == 2 -> Color(0xFFB4C9F3)
                        else -> accent
                    }
                    Box(Modifier.size(4.dp).background(dot, CircleShape))
                }
            }
        } else if (entries.isNotEmpty()) {
            val language = UiStrings.language
            val previews = remember(entries, language) {
                val source = entries.take(if (entries.size > 2) 1 else 2).map {
                    WidgetDayEntry(it.title, it.isTask, it.isCompleted, it.taskColor)
                }
                WidgetDayPreview.lines(source, entries.size.toLong(), language)
            }
            previews.forEachIndexed { index, line ->
                MonthEntryChip(line, style, textScale, completedStyle, coloredTasks, cellSurface,
                    more = entries.size > 2 && index == previews.lastIndex)
            }
        }
    }
}

@Composable
private fun MonthEntryChip(line: WidgetPreviewLine, style: MonthCalendarStyle, textScale: Float,
    completedStyle: WidgetCompletedStyle, coloredTasks: Boolean, cellSurface: Color, more: Boolean) {
    val palette = style.palette
    val light = style == MonthCalendarStyle.LINEN
    val task = if (coloredTasks && !more) line.colorKey?.let(::taskColorOption) else null
    val alternate = task != null && task.key != DEFAULT_TASK_COLOR
    val background = Color(if (alternate) palette.alternateEvent else palette.event)
    val defaultInk = Color(palette.onEvent)
    val proposedInk = when {
        line.isCompleted && completedStyle.usesGreen -> Color(palette.completed)
        task != null -> if (light) task.accent else task.completedContainer
        else -> defaultInk
    }
    val ink = remember(more, proposedInk, defaultInk, background, cellSurface, palette) {
        if (more) readableMonthInk(Color(palette.muted), Color(palette.ink), cellSurface)
        else readableMonthInk(proposedInk, defaultInk, background)
    }
    val shape = RoundedCornerShape(if (style == MonthCalendarStyle.GLASS) 7.dp else 4.dp)
    val chip = if (more) Modifier else Modifier.clip(shape).background(background)
        .then(if (light) Modifier.drawWithContent {
            drawContent()
            val width = 2.dp.toPx()
            drawLine(if (alternate) Color(0xFFB98674) else Color(0xFF9AAB94),
                Offset(width / 2, 0f), Offset(width / 2, size.height), width)
        } else Modifier)
        .padding(start = if (light) 3.dp else 2.dp, end = 1.dp)
    Text(line.text, Modifier.fillMaxWidth().then(chip), color = ink,
        textAlign = if (more) TextAlign.Center else TextAlign.Start,
        textDecoration = if (line.isCompleted && completedStyle.usesStrike) TextDecoration.LineThrough else TextDecoration.None,
        style = MaterialTheme.typography.labelSmall.copy(fontSize = (9 * textScale).sp, lineHeight = (11 * textScale).sp),
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}

internal fun readableMonthInk(candidate: Color, fallback: Color, background: Color): Color {
    val surface = background.luminance()
    for (step in 0..4) {
        val color = if (step == 0) candidate else lerp(candidate, fallback, step / 4f)
        val luminance = color.luminance()
        val ratio = (maxOf(surface, luminance) + .05f) / (minOf(surface, luminance) + .05f)
        if (ratio >= 4.5f) return color
    }
    return fallback
}
