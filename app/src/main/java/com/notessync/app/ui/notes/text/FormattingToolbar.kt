package com.notessync.app.ui.notes.text

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.uiText
import com.notessync.app.notes.text.FormatKind
import com.notessync.app.settings.AppFont
import com.notessync.app.ui.notes.md.MarkdownEdit
import com.notessync.app.ui.theme.AppDropdownMenu

internal enum class FormatMenu { FULL, FONT, SIZE, COLOR, HIGHLIGHT, ALIGN, LIST }
internal enum class FormatAnchor { TOP, FONT, COLOR, HIGHLIGHT, ALIGN, LIST, CONTEXT }
internal data class FormatPopup(val anchor: FormatAnchor, val menu: FormatMenu)

internal class FormattingActions(
    val toggle: (FormatKind) -> Unit,
    val format: (FormatKind, String?) -> Unit,
    val heading: (Int) -> Unit,
    val list: (MarkdownEdit.ListKind) -> Unit,
    val align: (String) -> Unit,
    val indent: (Int) -> Unit,
    val selectAll: () -> Unit
)

internal data class BoardFormattingControls(
    val expanded: Boolean,
    val onToggle: () -> Unit,
    val onDraw: (() -> Unit)?,
    val onUndo: (() -> Unit)?,
    val onRedo: (() -> Unit)?
)

/** Toolbar actions share the same popup and document commands in both editor layouts. */
@Composable
internal fun FormattingToolbar(
    active: Map<FormatKind, String?>, advanced: Boolean, activeList: MarkdownEdit.ListKind?,
    popup: FormatPopup?, onPopup: (FormatPopup?) -> Unit, actions: FormattingActions,
    enabled: Boolean, showTables: Boolean, hasTables: Boolean, onTable: () -> Unit, onInsert: () -> Unit,
    board: BoardFormattingControls? = null
) {
    @Composable fun RowScope.font() {
        FormatTool(Modifier.weight(1f), FormatAnchor.FONT, FormatMenu.FULL, popup, onPopup,
            uiText("Оформление текста"), enabled, active, advanced, activeList, actions,
            pinnedBold = board != null) {
            Icon(Icons.Default.TextFields, null, Modifier.size(20.dp))
        }
    }
    @Composable fun RowScope.color() {
        FormatTool(Modifier.weight(1f), FormatAnchor.COLOR, FormatMenu.COLOR, popup, onPopup,
            uiText("Цвет текста"), enabled, active, advanced, activeList, actions) {
            ColorTool(Icons.Default.FormatColorText, active[FormatKind.COLOR], MaterialTheme.colorScheme.primary)
        }
    }
    @Composable fun RowScope.highlight() {
        FormatTool(Modifier.weight(1f), FormatAnchor.HIGHLIGHT, FormatMenu.HIGHLIGHT, popup, onPopup,
            uiText("Подложка"), enabled, active, advanced, activeList, actions) {
            ColorTool(Icons.Default.BorderColor, active[FormatKind.HIGHLIGHT], MaterialTheme.colorScheme.tertiary)
        }
    }
    @Composable fun RowScope.align() {
        FormatTool(Modifier.weight(1f), FormatAnchor.ALIGN, FormatMenu.ALIGN, popup, onPopup,
            uiText("Выравнивание"), enabled, active, advanced, activeList, actions, isSelected = true) {
            Icon(alignmentIcon(active[FormatKind.ALIGN] ?: "START"), null, Modifier.size(20.dp))
        }
    }
    @Composable fun RowScope.listStyle() {
        FormatTool(Modifier.weight(1f), FormatAnchor.LIST, FormatMenu.LIST, popup, onPopup,
            uiText("Вид списка"), enabled, active, advanced, activeList, actions, activeList != null) {
            when (activeList) {
                MarkdownEdit.ListKind.NUMBER -> Icon(Icons.Default.FormatListNumbered, null, Modifier.size(20.dp))
                MarkdownEdit.ListKind.LETTER -> Text(if (com.notessync.app.i18n.UiStrings.language == com.notessync.app.i18n.UiLanguage.RUSSIAN) "а≡" else "a≡", style = MaterialTheme.typography.bodyMedium)
                MarkdownEdit.ListKind.CHECKLIST -> Icon(Icons.Default.Checklist, null, Modifier.size(20.dp))
                else -> Icon(Icons.AutoMirrored.Filled.FormatListBulleted, null, Modifier.size(20.dp))
            }
        }
    }
    @Composable fun RowScope.table() {
        if (showTables) BoxWithConstraints(Modifier.weight(1f)) {
            val showCaption = board == null && maxWidth >= 48.dp && MaterialTheme.typography.labelSmall.fontSize.value <= 13f
            val label = uiText("Таблица")
            IconButton(onClick = onTable, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                .semantics { contentDescription = label; selected = hasTables }) {
                Column(
                    Modifier.background(
                        if (hasTables) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                        RoundedCornerShape(8.dp)
                    ).padding(horizontal = 3.dp, vertical = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(Icons.Default.GridOn, null, Modifier.size(18.dp))
                    if (showCaption) Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
    }

    val toolbar = Modifier.fillMaxWidth().padding(horizontal = 6.dp).heightIn(min = 48.dp)
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 44.dp) {
        Surface(color = MaterialTheme.colorScheme.surface) {
            Column {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f))
                Row(toolbar, verticalAlignment = Alignment.CenterVertically) {
                    font()
                    if (advanced) {
                        color()
                        if (board == null) { highlight(); align() }
                    }
                    if (board != null) {
                        IconToggleButton(checked = active[FormatKind.BOLD] == "1", enabled = enabled,
                            onCheckedChange = { actions.toggle(FormatKind.BOLD) }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.FormatBold, uiText("Жирный"), Modifier.size(20.dp))
                        }
                    }
                    listStyle()
                    if (board == null) table()
                    IconButton(onClick = onInsert, enabled = enabled, modifier = Modifier.weight(1f).heightIn(min = 44.dp)) {
                        Icon(if (board == null) Icons.Default.Add else Icons.Default.AttachFile, uiText("Вставить"), Modifier.size(20.dp))
                    }
                    if (board != null) IconButton(onClick = board.onToggle, modifier = Modifier.weight(1f)
                        .testTag("board-editor-tools-toggle")) {
                        Icon(if (board.expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            uiText(if (board.expanded) "Свернуть инструменты" else "Дополнительные инструменты"))
                    }
                }
                if (board?.expanded == true) {
                    Row(toolbar.testTag("board-editor-extra-tools"), verticalAlignment = Alignment.CenterVertically) {
                        if (advanced) { highlight(); align() }
                        table()
                        IconButton(onClick = { board.onDraw?.invoke() }, enabled = enabled && board.onDraw != null, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Draw, uiText("Добавить рисунок"), Modifier.size(20.dp))
                        }
                        IconButton(onClick = { board.onUndo?.invoke() }, enabled = enabled && board.onUndo != null, modifier = Modifier.weight(1f)) {
                            Icon(Icons.AutoMirrored.Filled.Undo, uiText("Отменить"), Modifier.size(20.dp))
                        }
                        IconButton(onClick = { board.onRedo?.invoke() }, enabled = enabled && board.onRedo != null, modifier = Modifier.weight(1f)) {
                            Icon(Icons.AutoMirrored.Filled.Redo, uiText("Повторить", context = "history"), Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FormatTool(modifier: Modifier, anchor: FormatAnchor, menu: FormatMenu,
    popup: FormatPopup?, onPopup: (FormatPopup?) -> Unit, label: String, enabled: Boolean,
    active: Map<FormatKind, String?>, advanced: Boolean, activeList: MarkdownEdit.ListKind?,
    actions: FormattingActions, isSelected: Boolean = false, pinnedBold: Boolean = false,
    content: @Composable RowScope.() -> Unit) {
    Box(modifier) {
        IconButton(onClick = { onPopup(FormatPopup(anchor, menu)) }, enabled = enabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).semantics {
                contentDescription = label; selected = isSelected
            }) {
            Row(Modifier.background(if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                RoundedCornerShape(8.dp)).padding(horizontal = 3.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp), content = content)
        }
        FormattingPopup(popup, anchor, onPopup, active, advanced, activeList, actions, pinnedBold = pinnedBold)
    }
}

@Composable
private fun ColorTool(icon: ImageVector, hex: String?, fallback: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(20.dp))
        Box(Modifier.width(18.dp).height(2.dp).background(hexColor(hex) ?: fallback))
    }
}

internal fun alignmentIcon(value: String): ImageVector = when (value) {
    "CENTER" -> Icons.Default.FormatAlignCenter
    "END" -> Icons.AutoMirrored.Filled.FormatAlignRight
    "JUSTIFY" -> Icons.Default.FormatAlignJustify
    else -> Icons.AutoMirrored.Filled.FormatAlignLeft
}

private fun hexColor(value: String?): Color? = value?.toLongOrNull(16)?.let { Color(it) }
private val alignments = listOf("START" to "По левому краю", "CENTER" to "По центру", "END" to "По правому краю", "JUSTIFY" to "По ширине")
private val colors = listOf("По теме" to null, "Белый" to "FFFFFFFF", "Чёрный" to "FF202124", "Серый" to "FF757575",
    "Красный" to "FFE53935", "Оранжевый" to "FFFF9800", "Жёлтый" to "FFFFD54F", "Зелёный" to "FF43A047", "Синий" to "FF1E88E5", "Фиолетовый" to "FFAB47BC")

@Composable
internal fun FormattingPopup(popup: FormatPopup?, anchor: FormatAnchor, onPopup: (FormatPopup?) -> Unit,
    active: Map<FormatKind, String?>, advanced: Boolean, activeList: MarkdownEdit.ListKind?, actions: FormattingActions,
    cellMode: Boolean = false, mixedKinds: Set<FormatKind> = emptySet(), onReset: (() -> Unit)? = null,
    pinnedBold: Boolean = false) {
    AppDropdownMenu(expanded = popup?.anchor == anchor, onDismissRequest = { onPopup(null) }) {
        if (popup?.anchor == anchor) {
            fun close(action: () -> Unit) { action(); onPopup(null) }
            fun open(menu: FormatMenu) { onPopup(popup.copy(menu = menu)) }
            when (popup.menu) {
                FormatMenu.FULL -> {
                    Row(Modifier.padding(horizontal = 8.dp)) {
                        listOf(Triple(FormatKind.BOLD, Icons.Default.FormatBold, "Жирный"),
                            Triple(FormatKind.ITALIC, Icons.Default.FormatItalic, "Курсив"),
                            Triple(FormatKind.UNDERLINE, Icons.Default.FormatUnderlined, "Подчёркнутый"),
                            Triple(FormatKind.STRIKE, Icons.Default.StrikethroughS, "Зачёркнутый"))
                            .filter { (!pinnedBold || it.first != FormatKind.BOLD) &&
                                    (advanced || it.first in listOf(FormatKind.BOLD, FormatKind.ITALIC)) }.forEach { (kind, icon, label) ->
                                IconToggleButton(checked = active[kind] == "1", onCheckedChange = { actions.toggle(kind) }) {
                                    Icon(icon, uiText(label), Modifier.size(20.dp))
                                }
                            }
                    }
                    if (advanced && !cellMode) Row(Modifier.padding(horizontal = 8.dp)) {
                        IconButton(onClick = { open(FormatMenu.FONT) }) { Icon(Icons.Default.FontDownload, uiText("Шрифт")) }
                        IconButton(onClick = { open(FormatMenu.SIZE) }) { Icon(Icons.Default.FormatSize, uiText("Размер")) }
                        if (anchor != FormatAnchor.FONT) {
                            IconButton(onClick = { open(FormatMenu.COLOR) }, modifier = Modifier.testTag("format-menu-color")) {
                                Icon(Icons.Default.FormatColorText, uiText("Цвет текста"))
                            }
                            IconButton(onClick = { open(FormatMenu.HIGHLIGHT) }) { Icon(Icons.Default.BorderColor, uiText("Подложка")) }
                            IconButton(onClick = { open(FormatMenu.ALIGN) }) {
                                Icon(alignmentIcon(active[FormatKind.ALIGN] ?: "START"), uiText("Выравнивание"))
                            }
                        }
                    }
                    if (advanced && cellMode) {
                        DropdownMenuItem(text = { Text(uiText("Размер") + ": " + (if (FormatKind.SIZE in mixedKinds) uiText("Разное оформление") else active[FormatKind.SIZE] ?: uiText("По теме"))) }, onClick = { open(FormatMenu.SIZE) })
                        DropdownMenuItem(text = { Text(uiText("Шрифт") + ": " + (if (FormatKind.FONT in mixedKinds) uiText("Разное оформление") else AppFont.entries.firstOrNull { it.name == active[FormatKind.FONT] }?.label ?: uiText("По теме"))) }, onClick = { open(FormatMenu.FONT) })
                        DropdownMenuItem(text = { Text(uiText("Цвет текста")) }, onClick = { open(FormatMenu.COLOR) })
                        DropdownMenuItem(text = { Text(uiText("Подложка")) }, onClick = { open(FormatMenu.HIGHLIGHT) })
                        DropdownMenuItem(text = { Text(uiText("Выравнивание")) }, leadingIcon = { Icon(alignmentIcon(active[FormatKind.ALIGN] ?: "START"), null) }, onClick = { open(FormatMenu.ALIGN) })
                    }
                    if (!cellMode) Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        (1..3).forEach { level -> TextButton(onClick = { close { actions.heading(level) } }) { Text("H$level") } }
                    }
                    if (!cellMode && anchor != FormatAnchor.FONT) IconButton(onClick = { open(FormatMenu.LIST) }, modifier = Modifier.padding(start = 8.dp)) {
                        Icon(Icons.AutoMirrored.Filled.FormatListBulleted, uiText("Вид списка"))
                    }
                    if (advanced) Row(Modifier.padding(horizontal = 8.dp)) {
                        IconButton(onClick = { actions.indent(-1) }) { Icon(Icons.AutoMirrored.Filled.FormatIndentDecrease, uiText("Уменьшить отступ")) }
                        IconButton(onClick = { actions.indent(1) }) { Icon(Icons.AutoMirrored.Filled.FormatIndentIncrease, uiText("Увеличить отступ")) }
                        if (!cellMode) IconButton(onClick = { close(actions.selectAll) }) {
                            Icon(Icons.Default.SelectAll, uiText("Весь текст"))
                        }
                    }
                    if (onReset != null) DropdownMenuItem(text = { Text(uiText("Сбросить оформление")) },
                        onClick = { close(onReset) })
                    if (mixedKinds.isNotEmpty()) {
                        Text(uiText("Разное оформление"), Modifier.padding(12.dp), style = MaterialTheme.typography.labelSmall)
                    }
                }
                FormatMenu.SIZE -> (listOf(uiText("По теме") to null) + listOf(12,14,16,18,20,24,28,32,40,48).map { "$it" to "$it" }).forEach { (label, value) ->
                    FormatOption(label, FormatKind.SIZE !in mixedKinds && active[FormatKind.SIZE] == value) { close { actions.format(FormatKind.SIZE, value) } }
                }
                FormatMenu.FONT -> (listOf(uiText("По теме") to null) + AppFont.entries.map { it.label to it.name }).forEach { (label, value) ->
                    FormatOption(label, FormatKind.FONT !in mixedKinds && active[FormatKind.FONT] == value) { close { actions.format(FormatKind.FONT, value) } }
                }
                FormatMenu.COLOR, FormatMenu.HIGHLIGHT -> {
                    val kind = if (popup.menu == FormatMenu.COLOR) FormatKind.COLOR else FormatKind.HIGHLIGHT
                    colors.forEach { (label, value) -> DropdownMenuItem(text = { Text(uiText(label)) },
                        leadingIcon = { hexColor(value)?.let { Box(Modifier.size(18.dp).background(it)) } },
                        trailingIcon = { if (kind !in mixedKinds && active[kind] == value) Icon(Icons.Default.Check, null) },
                        modifier = Modifier.semantics { selected = kind !in mixedKinds && active[kind] == value },
                        onClick = { close { actions.format(kind, value) } }) }
                }
                FormatMenu.ALIGN -> alignments.forEach { (value, label) ->
                    DropdownMenuItem(text = { Text(uiText(label)) }, leadingIcon = { Icon(alignmentIcon(value), null) },
                        trailingIcon = { if (FormatKind.ALIGN !in mixedKinds && (active[FormatKind.ALIGN] ?: "START") == value) Icon(Icons.Default.Check, null) },
                        modifier = Modifier.semantics { selected = FormatKind.ALIGN !in mixedKinds && (active[FormatKind.ALIGN] ?: "START") == value },
                        onClick = { close { actions.align(value) } })
                }
                FormatMenu.LIST -> listOf(MarkdownEdit.ListKind.NUMBER to "Нумерованный", MarkdownEdit.ListKind.LETTER to "Буквенный",
                    MarkdownEdit.ListKind.BULLET to "Маркированный", MarkdownEdit.ListKind.CHECKLIST to "Чек-лист").forEach { (kind, label) ->
                    DropdownMenuItem(text = { Text(uiText(label)) }, leadingIcon = {
                        Text(when (kind) { MarkdownEdit.ListKind.NUMBER -> "1. 2. 3."; MarkdownEdit.ListKind.LETTER -> if (com.notessync.app.i18n.UiStrings.language == com.notessync.app.i18n.UiLanguage.RUSSIAN) "а) б) в)" else "a) b) c)"; MarkdownEdit.ListKind.BULLET -> "• • •"; else -> "☐" })
                    }, trailingIcon = { if (kind == activeList) Icon(Icons.Default.Check, null) },
                        onClick = { close { actions.list(kind) } })
                }
            }
        }
    }
}

@Composable
private fun FormatOption(label: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(label) }, modifier = Modifier.semantics { this.selected = selected }, trailingIcon = { if (selected) Icon(Icons.Default.Check, null) }, onClick = onClick)
}
