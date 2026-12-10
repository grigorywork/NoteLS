package com.notessync.app.ui.home

import com.notessync.app.i18n.uiText
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import com.notessync.app.security.biometrics.*
import androidx.compose.runtime.derivedStateOf
import androidx.compose.material.icons.filled.PushPin
import com.notessync.app.ui.notes.noteCardContainer
import com.notessync.app.ui.notes.noteAccent
import com.notessync.app.ui.notes.NoteCardMenu
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.*
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.settings.NotesLayout
import com.notessync.app.notes.text.notePreviewText
import com.notessync.app.ui.notes.NoteGridCard
import com.notessync.app.ui.notes.NotePhotoPreview
import com.notessync.app.data.local.model.*
import com.notessync.app.i18n.UiStrings
import com.notessync.app.ui.tasks.*
import com.notessync.app.ui.notes.md.MarkdownLite
import com.notessync.app.ui.tasks.CountdownIndicator
import com.notessync.app.ui.tasks.TaskTimerIndicator
import com.notessync.app.ui.theme.GlassPanelShape
import com.notessync.app.ui.theme.LocalGlassTheme
import com.notessync.app.ui.theme.glassBorder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@Composable
private fun LockedTaskCard(onClick: () -> Unit, horizontalPadding: Dp = 16.dp) {
    val glass = LocalGlassTheme.current
    ElevatedCard(
        onClick = onClick,
        shape = if (glass.enabled) GlassPanelShape else CardDefaults.elevatedShape,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = 6.dp)
            .glassBorder()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Default.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(end = 16.dp)
            )
            Column {
                Text(uiText("Защищённая задача"), style = MaterialTheme.typography.titleMedium)
                Text(
                    uiText("Введите пароль для открытия"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NoteCard(
    note: NoteCardEntry,
    timestamps: CardTimestamps,
    showPriority: Boolean = true,
    photo: AttachmentEntity? = null,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onToggleCompleted: () -> Unit,
    onToggleTimer: () -> Unit,
    onSelect: () -> Unit = {}, onPin: () -> Unit = {}, onRestore: () -> Unit = {},
    selecting: Boolean = false, selected: Boolean = false, active: Boolean = true, deadlineNow: Long = System.currentTimeMillis(),
    onProtection: (() -> Unit)? = null, compact: Boolean = false, timeOnly: Boolean = false
) {
    val glass = LocalGlassTheme.current
    val container = noteCardContainer(note)
    val accent = noteAccent(note, container)
    val contentColor = if (note.isTask && note.isCompleted) Color(0xFF1D1B20) else MaterialTheme.colorScheme.onSurfaceVariant
    val shape = if (glass.enabled) GlassPanelShape else CardDefaults.elevatedShape
    val cardModifier = Modifier
        .fillMaxWidth().testTag("note-card-${note.id}").combinedClickable(onClick = onClick, onLongClick = onSelect)
        .padding(horizontal = 16.dp, vertical = if (compact) 2.dp else 6.dp)
        .then(if (glass.enabled) Modifier.glassBorder() else Modifier)
    val body: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = if (note.isTask) 4.dp else 16.dp, top = if (compact) 0.dp else 4.dp,
                    bottom = if (compact) 0.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selecting) Checkbox(selected, { onSelect() }, modifier = Modifier.semantics { contentDescription = uiText("Выбрать: ") + notePreviewText(note.title, 128) })
            if (note.isTask && !selecting && !note.isDeleted) {
                Checkbox(
                    checked = note.isCompleted,
                    onCheckedChange = { onToggleCompleted() },
                    modifier = Modifier.semantics {
                        contentDescription = (if (note.isCompleted) uiText("Снять выполнение: ") else uiText("Выполнить задачу: ")) +
                            notePreviewText(note.title, 128).ifBlank { uiText("Без названия") }
                    },
                    colors = CheckboxDefaults.colors(
                        checkedColor = accent,
                        uncheckedColor = accent
                    )
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                val priority = note.isTask && showPriority && note.taskPriority != 0
                if (!priority && !note.isProtected && !note.isPinned && !note.isFavorite) {
                    CardTitle(note.title, accent)
                } else Row(verticalAlignment = Alignment.CenterVertically) {
                    if (priority) {
                        Icon(androidx.compose.material.icons.Icons.Default.Flag,
                            contentDescription = com.notessync.app.ui.tasks.TaskPriority.from(note.taskPriority).label,
                            tint = com.notessync.app.ui.tasks.priorityColor(note.taskPriority), modifier = Modifier.padding(end = 4.dp))
                    }
                    if (note.isProtected) {
                        Icon(
                            Icons.Default.Lock,
                            contentDescription = uiText("Защищено паролем"),
                            modifier = Modifier.padding(end = 4.dp)
                        )
                    }
                    if (note.isPinned) Icon(Icons.Default.PushPin, uiText("Закреплено"), modifier = Modifier.padding(end = 4.dp))
                    if (note.isFavorite) {
                        Icon(
                            Icons.Default.Star,
                            contentDescription = uiText("Избранное"),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(end = 4.dp)
                        )
                    }
                    CardTitle(note.title, accent)
                }
                if (!compact && note.hasTables) Text(uiText("Таблица"), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!compact && photo != null) NotePhotoPreview(photo, 120)
                if (!compact && note.content.isNotBlank()) {
                    Text(
                        // HF-1: в карточках списка тоже отрисованный текст, без ** и [ ].
                        text = remember(note.content, note.textFormat) { MarkdownLite.parse(notePreviewText(note.content), formatting = note.textFormat, clipFormatting = true) },
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalContentColor.current.let { if (note.isTask) it.copy(alpha = .75f) else it },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (note.isTask) {
                    TaskTimerIndicator(
                        elapsedMillis = note.taskElapsedMillis,
                        startedAt = note.taskTimerStartedAt,
                        modifier = Modifier.padding(top = 4.dp),
                        contentColor = accent, animateIcon = true, active = active
                    )
                    if (note.taskCountdownMillis > 0L || note.taskCountdownEndAt != null) {
                        CountdownIndicator(
                            countdownMillis = note.taskCountdownMillis,
                            endAt = note.taskCountdownEndAt,
                            modifier = Modifier.padding(top = 4.dp),
                            animateIcon = true, contentColor = accent, active = active,
                            deadlineCountdown = note.taskDueAt != null && note.taskDueAt == note.taskCountdownEndAt
                        )
                    }
                }
                if (note.isTask) TaskDeadlineLabel(note.taskDueAt, deadlineNow, note.isCompleted, accent)
                Text(
                    text = if (note.updatedAt == 0L) uiText("Никогда") else
                        remember(note.updatedAt, timestamps, timeOnly) { timestamps.format(note.updatedAt, timeOnly) },
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalContentColor.current.let { if (note.isTask) it.copy(alpha = .65f) else it }
                )
            }
            if (note.isTask && !selecting && !note.isDeleted) {
                IconButton(
                    onClick = onToggleTimer,
                    enabled = !note.isCompleted || note.taskTimerStartedAt != null
                ) {
                    Icon(
                        if (note.taskTimerStartedAt != null) Icons.Default.Pause
                        else Icons.Default.PlayArrow,
                        contentDescription = if (note.taskTimerStartedAt != null) {
                            uiText("Поставить таймер на паузу")
                        } else {
                            uiText("Запустить таймер")
                        }
                    )
                }
            }
            NoteCardMenu(note, onDelete, onSelect, onPin, onRestore, onProtection)
        }
    }
    if (compact) {
        // Text and controls sit inside the rounded padding; an offscreen clipping layer is unnecessary.
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            Box(cardModifier.background(container, shape)) { body() }
        }
    } else {
        Card(colors = CardDefaults.cardColors(containerColor = container, contentColor = contentColor),
            shape = shape, modifier = cardModifier) { body() }
    }
}

@Composable
private fun CardTitle(title: String, color: Color) {
    Text(notePreviewText(title, 256).ifBlank { uiText("Без названия") },
        style = MaterialTheme.typography.titleMedium, color = color, maxLines = 1,
        overflow = TextOverflow.Ellipsis)
}

/** Keep the same visible record across lane changes and insertion of date headings. */
@OptIn(ExperimentalFoundationApi::class)

@Composable
internal fun NotesCardsLayout(notes: List<NoteCardEntry>, locked: List<TaskUnlockTarget>, layout: NotesLayout,
    photos: Map<Long, AttachmentEntity>, showPriority: Boolean,
    gridState: LazyStaggeredGridState = rememberLazyStaggeredGridState(),
    listState: LazyListState = rememberLazyListState(),
    onOpen: (NoteCardEntry) -> Unit, onUnlock: (TaskUnlockTarget) -> Unit, onDelete: (NoteCardEntry) -> Unit,
    onToggleCompleted: (NoteCardEntry) -> Unit, onToggleTimer: (NoteCardEntry) -> Unit,
    selected: Set<Long> = emptySet(), onSelect: (NoteCardEntry) -> Unit = {},
    onPin: (NoteCardEntry) -> Unit = {}, onRestore: (NoteCardEntry) -> Unit = {}, deadlineNow: Long = System.currentTimeMillis(),
    onProtection: (NoteCardEntry) -> Unit = {}
) {
    val grid = layout == NotesLayout.GRID
    val byDay = layout == NotesLayout.BY_DAY
    val zone = ZoneId.systemDefault()
    val locale = UiStrings.locale
    val timeZone = TimeZone.getDefault()
    val timestamps = remember(locale, zone, timeZone) { CardTimestamps(locale, zone, timeZone) }
    val today = Instant.ofEpochMilli(deadlineNow).atZone(zone).toLocalDate()
    val (pinned, unpinned) = remember(notes, byDay) {
        if (byDay) notes.partition { it.isPinned } else emptyList<NoteCardEntry>() to notes
    }
    val days = remember(unpinned, byDay, zone) {
        if (byDay) unpinned.groupBy { Instant.ofEpochMilli(it.updatedAt).atZone(zone).toLocalDate() }
            .toSortedMap(reverseOrder())
        else emptyMap()
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = if (grid && maxWidth >= 280.dp) 2 else 1
        var previousColumns by rememberSaveable { mutableIntStateOf(columns) }
        var previousLayout by rememberSaveable { mutableStateOf(layout) }
        var anchorIndex by rememberSaveable { mutableIntStateOf(if (grid) gridState.firstVisibleItemIndex else listState.firstVisibleItemIndex) }
        var anchorKey by rememberSaveable { mutableStateOf<String?>(null) }
        var anchorAtStart by rememberSaveable { mutableStateOf(if (grid) !gridState.canScrollBackward else !listState.canScrollBackward) }
        LaunchedEffect(layout, columns, gridState, listState) {
            if (previousLayout != layout || previousColumns != columns) {
                val keys = buildList {
                    locked.forEach { add("locked-${it.id}:${it.syncId}") }
                    if (pinned.isNotEmpty()) {
                        add("day-pinned")
                        pinned.forEach { add(it.cardKey()) }
                    }
                    if (byDay) days.forEach { (day, rows) ->
                        add("day-$day")
                        rows.forEach { add(it.cardKey()) }
                    } else unpinned.forEach { add(it.cardKey()) }
                }
                if (keys.isNotEmpty()) {
                    val position = anchorKey?.let(keys::indexOf) ?: -1
                    val revealFirstDay = previousLayout != layout && byDay && anchorAtStart
                    val target = when {
                        revealFirstDay -> 0
                        position >= 0 -> position
                        else -> anchorIndex.coerceIn(keys.indices)
                    }
                    if (grid) gridState.scrollToItem(target) else listState.scrollToItem(target)
                }
                previousLayout = layout
                previousColumns = columns
            }
            snapshotFlow {
                if (grid) {
                    gridState.layoutInfo.visibleItemsInfo.firstOrNull { (it.key as? String)?.startsWith("day-") == false }
                        ?.let { Triple(it.key as String, it.index, !gridState.canScrollBackward) }
                } else {
                    listState.layoutInfo.visibleItemsInfo.firstOrNull { (it.key as? String)?.startsWith("day-") == false }
                        ?.let { Triple(it.key as String, it.index, !listState.canScrollBackward) }
                }
            }.collect { anchor ->
                if (anchor != null) {
                    anchorKey = anchor.first
                    anchorIndex = anchor.second
                    anchorAtStart = anchor.third
                }
            }
        }
        val noteCard: @Composable (NoteCardEntry, Boolean) -> Unit = { note, timeOnly ->
            val active = if (note.isTask && (note.taskTimerStartedAt != null || note.taskCountdownEndAt != null)) {
                val key = note.cardKey()
                val visible by remember(grid, gridState, listState, key) {
                    derivedStateOf {
                        if (grid) gridState.layoutInfo.visibleItemsInfo.any { it.key == key }
                        else listState.layoutInfo.visibleItemsInfo.any { it.key == key }
                    }
                }
                visible
            } else false
            if (grid) NoteGridCard(note, photos[note.id], showPriority,
                { onOpen(note) }, { onDelete(note) }, { onToggleCompleted(note) }, { onToggleTimer(note) },
                { onSelect(note) }, { onPin(note) }, { onRestore(note) }, selected.isNotEmpty(), note.id in selected, active, deadlineNow, { onProtection(note) })
            else NoteCard(note, timestamps, showPriority, photos[note.id], { onOpen(note) }, { onDelete(note) },
                { onToggleCompleted(note) }, { onToggleTimer(note) }, { onSelect(note) }, { onPin(note) },
                { onRestore(note) }, selected.isNotEmpty(), note.id in selected, active, deadlineNow, { onProtection(note) },
                compact = layout == NotesLayout.COMPACT, timeOnly = timeOnly)
        }
        val cardsModifier = Modifier.fillMaxSize().testTag("notes-cards")
        if (grid) {
            LazyVerticalStaggeredGrid(columns = StaggeredGridCells.Fixed(columns), state = gridState,
                modifier = cardsModifier, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 160.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalItemSpacing = 12.dp) {
                items(locked, key = { "locked-${it.id}:${it.syncId}" }, span = { StaggeredGridItemSpan.FullLine }) { task ->
                    LockedTaskCard({ onUnlock(task) }, horizontalPadding = 0.dp)
                }
                items(unpinned, key = NoteCardEntry::cardKey, contentType = { "grid" }) { noteCard(it, false) }
            }
        } else {
            LazyColumn(state = listState, modifier = cardsModifier, contentPadding = PaddingValues(bottom = 160.dp)) {
                items(locked, key = { "locked-${it.id}:${it.syncId}" }) { task -> LockedTaskCard({ onUnlock(task) }) }
                if (pinned.isNotEmpty()) {
                    item("day-pinned", contentType = "day") { NoteDayHeading(uiText("Закреплённые")) }
                    items(pinned, key = NoteCardEntry::cardKey, contentType = { it.isTask }) { noteCard(it, false) }
                }
                if (byDay) days.forEach { (day, rows) ->
                    item("day-$day", contentType = "day") { NoteDayHeading(noteDayLabel(day, today)) }
                    items(rows, key = NoteCardEntry::cardKey, contentType = { it.isTask }) { noteCard(it, true) }
                } else items(unpinned, key = NoteCardEntry::cardKey, contentType = { it.isTask }) { noteCard(it, false) }
            }
        }
    }
}

// One formatter per visible list on the UI thread, shared by recycled card compositions.
internal class CardTimestamps(locale: Locale, zone: ZoneId, private val displayTimeZone: TimeZone) {
    private val dateTime by lazy(LazyThreadSafetyMode.NONE) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale).apply { timeZone = displayTimeZone }
    }
    private val time by lazy(LazyThreadSafetyMode.NONE) {
        DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).withZone(zone)
    }
    private val minutePrecision by lazy(LazyThreadSafetyMode.NONE) {
        (dateTime as? SimpleDateFormat)?.toPattern()?.none { it == 's' || it == 'S' } == true
    }
    private var lastMinute = Long.MIN_VALUE
    private var lastOffset = 0
    private var lastDate = ""

    fun format(timestamp: Long, timeOnly: Boolean): String {
        if (timeOnly) return time.format(Instant.ofEpochMilli(timestamp))
        val offset = displayTimeZone.getOffset(timestamp)
        // Historical time zones can shift by seconds and split a UTC minute.
        if (!minutePrecision || offset % 60_000 != 0) return dateTime.format(Date(timestamp))
        val minute = Math.floorDiv(timestamp, 60_000L)
        if (minute != lastMinute || offset != lastOffset) {
            lastDate = dateTime.format(Date(timestamp))
            lastMinute = minute
            lastOffset = offset
        }
        return lastDate
    }
}

private fun NoteCardEntry.cardKey() = "note-$id:$syncId"

private fun noteDayLabel(day: LocalDate, today: LocalDate): String {
    val locale = UiStrings.locale
    val pattern = if (day.year == today.year) "d MMMM" else "d MMMM uuuu"
    val date = day.format(DateTimeFormatter.ofPattern(pattern, locale))
    return when (day) {
        today -> "${uiText("Сегодня")} · $date"
        today.minusDays(1) -> "${uiText("Вчера")} · $date"
        else -> date
    }
}

@Composable
private fun NoteDayHeading(title: String) {
    Text(title, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}
