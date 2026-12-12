package com.notessync.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ViewDay
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.notessync.app.data.local.model.CalendarNoteEntry
import com.notessync.app.i18n.UiStrings
import com.notessync.app.i18n.uiText
import com.notessync.app.settings.MonthCalendarPalette
import com.notessync.app.settings.MonthCalendarStyle
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.settings.WidgetCompletedStyle
import com.notessync.app.ui.calendar.CalendarMonthPanel
import com.notessync.app.ui.calendar.CalendarViewModel
import com.notessync.app.ui.calendar.calendarTimeLabel
import com.notessync.app.ui.calendar.readableMonthInk
import com.notessync.app.ui.notes.md.MarkdownLite
import com.notessync.app.ui.tasks.taskColorOption
import com.notessync.app.ui.theme.scaledTypography
import com.notessync.app.widget.QuickNoteActivity
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Этап 36: тот же спокойный календарь, что и виджет, внутри приложения. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarScreen(
    onBack: () -> Unit,
    onOpenNote: (Long, Boolean) -> Unit,
    onAddEntry: (Long, Boolean) -> Unit,
    viewModel: CalendarViewModel = viewModel(),
    agendaMode: Boolean = false
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val settingsRepository = remember(context) { SettingsRepository.get(context) }
    val settings by settingsRepository.state.collectAsStateWithLifecycle()
    var showMonth by rememberSaveable(agendaMode) { mutableStateOf(!agendaMode) }
    val monthStyle = settings.calendarMonthStyle
    val railPalette = monthStyle.palette.takeIf { showMonth && monthStyle == MonthCalendarStyle.AGENDA }
    val showBodyPreview = railPalette == null
    LifecycleStartEffect(viewModel, showBodyPreview) {
        viewModel.showDayBodyPreview(showBodyPreview)
        onStopOrDispose { viewModel.showDayBodyPreview(false) }
    }
    val quickAdd = {
        context.startActivity(QuickNoteActivity.intent(context, state.selectedDate.toEpochDay()))
    }

    MaterialTheme(typography = scaledTypography(
        settings.fontScale * settings.calendarTextSize.scale, settings.calendarFont ?: settings.appFont)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(uiText(if (showMonth) "Календарь" else "Дела дня"),
                        style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = uiText("Назад"))
                        }
                    },
                    actions = {
                        IconButton(onClick = { showMonth = !showMonth; viewModel.selectAgendaDate(state.selectedDate) }) {
                            Icon(if (showMonth) Icons.Default.ViewDay else Icons.Default.CalendarMonth,
                                uiText(if (showMonth) "Показать дела дня" else "Показать месяц"))
                        }
                        IconButton(onClick = { onAddEntry(state.selectedDate.toEpochDay(), false) }) {
                            Icon(Icons.AutoMirrored.Filled.Notes, contentDescription = uiText("Новая заметка в полном редакторе"))
                        }
                        TextButton(onClick = viewModel::showToday) { Text(uiText("Сегодня")) }
                    }
                )
            },
            floatingActionButton = {
                if (!showMonth) {
                    FloatingActionButton(onClick = quickAdd) {
                        Icon(Icons.Default.Add, contentDescription = uiText("Быстрая задача на выбранный день"))
                    }
                }
            }
        ) { padding ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
                val compact = maxWidth <= 320.dp
                val viewportHeight = maxHeight
                val monthMargin = if (compact) 3.dp else 10.dp
                Column(Modifier.fillMaxSize()) {
                    if (showMonth) {
                        val reservedHeight = if (railPalette == null) 150.dp else 184.dp
                        val available = (viewportHeight - reservedHeight).coerceAtLeast(32.dp)
                        val gridFraction = if (railPalette == null) .69f else .52f
                        CalendarMonthPanel(
                            state = state,
                            style = monthStyle,
                            gridMaxHeight = minOf(viewportHeight * gridFraction, available),
                            horizontalMargin = monthMargin,
                            gridPadding = if (compact) 3.dp else 7.dp,
                            textScale = settings.fontScale * settings.calendarTextSize.scale,
                            completedStyle = settings.widgetCompletedStyle,
                            coloredTasks = settings.widgetColoredTasks,
                            onPrevious = viewModel::previousMonth,
                            onNext = viewModel::nextMonth,
                            onAddTask = quickAdd,
                            onSelectDate = viewModel::selectDate,
                            onStyleChange = { settingsRepository.updateCalendarMonthStyle(it) }
                        )
                    } else {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { viewModel.selectAgendaDate(state.selectedDate.minusDays(1)) }) {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, uiText("Предыдущий день"))
                            }
                            Text(selectedDayTitle(state.selectedDate), Modifier.weight(1f),
                                textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
                            IconButton(onClick = { viewModel.selectAgendaDate(state.selectedDate.plusDays(1)) }) {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, uiText("Следующий день"))
                            }
                        }
                    }

                    if (railPalette == null) HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
                    val rail = if (railPalette == null) Modifier else Modifier.padding(horizontal = monthMargin)
                        .clip(RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp))
                        .background(Color(railPalette.panel))
                    val listState = key(state.selectedDate.takeIf { railPalette != null }) { rememberLazyListState() }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth().then(rail), state = listState) {
                        if (showMonth) item {
                            if (railPalette != null) {
                                HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = Color(railPalette.divider))
                            }
                            Text(
                                text = selectedDayTitle(state.selectedDate),
                                style = MaterialTheme.typography.titleMedium,
                                color = railPalette?.let { Color(it.accent) } ?: MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp)
                            )
                        }
                        if (state.selectedNotes.isEmpty()) {
                            item {
                                Text(
                                    text = uiText("На этот день записей нет.\nНажмите +, чтобы добавить заметку или задачу."),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = railPalette?.let { Color(it.muted) } ?: MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 24.dp)
                                )
                            }
                        } else {
                            items(state.selectedNotes, key = { it.id }) { note ->
                                CalendarNoteRow(
                                    note = note,
                                    completedStyle = settings.widgetCompletedStyle,
                                    monthPalette = railPalette,
                                    onClick = { onOpenNote(note.id, note.isTask) },
                                    onToggleCompleted = { viewModel.toggleCompleted(note) }
                                )
                                if (railPalette == null) HorizontalDivider(modifier = Modifier.padding(start = 64.dp))
                            }
                        }
                        item { Spacer(Modifier.height(if (showMonth) 16.dp else 88.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarNoteRow(
    note: CalendarNoteEntry,
    completedStyle: WidgetCompletedStyle,
    monthPalette: MonthCalendarPalette?,
    onClick: () -> Unit,
    onToggleCompleted: () -> Unit
) {
    val taskColor = taskColorOption(note.taskColor)
    val background = monthPalette?.let { Color(it.event) }
    val foreground = monthPalette?.let { Color(it.onEvent) } ?: MaterialTheme.colorScheme.onSurface
    val muted = monthPalette?.let { Color(it.muted) } ?: MaterialTheme.colorScheme.onSurfaceVariant
    val accent = if (background == null) taskColor.accent
        else readableMonthInk(taskColor.completedContainer, foreground, background)
    val completedGreen = if (monthPalette != null) Color(monthPalette.completed)
    else if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
        Color(0xFF81C784)
    } else {
        Color(0xFF2E7D32)
    }
    val titleColor = when {
        note.isCompleted && completedStyle.usesGreen -> completedGreen
        note.isTask && !note.isCompleted && monthPalette == null -> accent
        else -> foreground
    }
    val decoration = if (note.isCompleted && completedStyle.usesStrike) {
        TextDecoration.LineThrough
    } else {
        TextDecoration.None
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (background == null) Modifier else Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                .clip(RoundedCornerShape(8.dp)).background(background))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = if (background == null) 6.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (note.isTask) {
            Checkbox(
                checked = note.isCompleted,
                onCheckedChange = { onToggleCompleted() },
                colors = CheckboxDefaults.colors(
                    checkedColor = completedGreen,
                    uncheckedColor = accent
                )
            )
        } else {
            Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                Icon(
                    Icons.AutoMirrored.Filled.Notes,
                    contentDescription = null,
                    tint = muted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        val title = note.title.ifBlank { if (note.isTask) uiText("Задача") else uiText("Без названия") }
        val time = calendarTimeLabel(note.calendarMinute)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (time == null || monthPalette != null) title else "$time · $title",
                style = if (monthPalette == null) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                color = titleColor,
                textDecoration = decoration,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (monthPalette == null && note.content.isNotBlank()) {
                Text(
                    text = remember(note.content, note.textFormat) { MarkdownLite.parse(note.content, formatting = note.textFormat) },
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (monthPalette != null && time != null) {
            Text(time, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall, color = muted,
                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun selectedDayTitle(date: LocalDate): String {
    val locale = UiStrings.locale
    val formatted = date.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", locale))
    return formatted.replaceFirstChar { it.titlecase(locale) }
}
