package com.notessync.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.settings.AppFont
import kotlinx.serialization.Serializable

internal enum class ThemeMode { SYSTEM, LIGHT, DARK }
internal enum class NotesLayout { LIST, GRID }
internal enum class AccentColor { SYSTEM, VIOLET, BLUE, GREEN, ORANGE, PINK, TEAL }
internal enum class CalendarTextSize { NORMAL, LARGE, EXTRA_LARGE }

@Serializable
internal data class DesktopSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val accent: AccentColor = AccentColor.SYSTEM,
    val font: AppFont = AppFont.SYSTEM,
    val fontScale: Float = 1f,
    val language: UiLanguage? = null,
    val layout: NotesLayout = NotesLayout.LIST,
    val animations: Boolean = true,
    val editorHistory: Boolean = true,
    val advancedFormatting: Boolean = true,
    val formattingAtTop: Boolean = false,
    val showTables: Boolean = true,
    val archiveCompleted: Boolean = false,
    val calendarFont: AppFont? = null,
    val calendarTextSize: CalendarTextSize = CalendarTextSize.NORMAL
)

@Composable
internal fun SettingsDialog(
    settings: DesktopSettings,
    busy: Boolean,
    dismiss: () -> Unit,
    openSync: () -> Unit,
    backup: (Boolean) -> Unit,
    update: ((DesktopSettings) -> DesktopSettings) -> Unit
) {
    val fonts = AppFont.entries.map { it to it.label }
    val themes = listOf(
        ThemeMode.SYSTEM to t("Системная", "System"),
        ThemeMode.LIGHT to t("Светлая", "Light"),
        ThemeMode.DARK to t("Тёмная", "Dark")
    )
    val accents = AccentColor.entries.zip(listOf(
        t("Системный", "System"), t("Фиолетовый", "Violet"), t("Синий", "Blue"),
        t("Зелёный", "Green"), t("Оранжевый", "Orange"), t("Розовый", "Pink"), t("Бирюзовый", "Teal")
    ))
    val layouts = listOf(NotesLayout.LIST to t("Список", "List"), NotesLayout.GRID to t("Сетка", "Grid"))
    val sizes = listOf(1f to t("Обычный", "Normal"), 1.15f to t("Крупный", "Large"), 1.3f to t("Очень крупный", "Extra large"))
    var expanded by remember { mutableStateOf<SettingsSection?>(null) }
    Form(t("Настройки", "Settings"), dismiss) {
        val languages = listOf(null to t("Системный", "System")) + UiLanguage.entries.map { it to it.nativeName }
        SettingsChoice(t("Язык", "Language"), settings.language, languages, !busy) { value -> update { it.copy(language = value) } }
        SettingsGroup(t("Внешний вид", "Appearance"), Icons.Default.Settings,
            expanded == SettingsSection.APPEARANCE, settings.animations,
            toggle = { expanded = expanded.toggle(SettingsSection.APPEARANCE) }) {
            SettingsChoice(t("Тема", "Theme"), settings.theme, themes, !busy) { value -> update { it.copy(theme = value) } }
            SettingsChoice(t("Акцентный цвет", "Accent color"), settings.accent, accents, !busy) { value -> update { it.copy(accent = value) } }
            SettingsChoice(t("Шрифт", "Font"), settings.font, fonts, !busy) { value -> update { it.copy(font = value) } }
            SettingsChoice(t("Размер шрифта", "Font size"), settings.fontScale, sizes, !busy) { value -> update { it.copy(fontScale = value) } }
            SettingsChoice(t("Вид заметок", "Notes layout"), settings.layout, layouts, !busy) { value -> update { it.copy(layout = value) } }
            SettingsSwitch(t("Анимации интерфейса", "Interface animations"), settings.animations, !busy) { value ->
                update { it.copy(animations = value) }
            }
        }
        SettingsGroup(t("Редактор", "Editor"), Icons.Default.Edit,
            expanded == SettingsSection.EDITOR, settings.animations,
            toggle = { expanded = expanded.toggle(SettingsSection.EDITOR) }) {
            SettingsSwitch(t("История правок", "Edit history"), settings.editorHistory, !busy) { value -> update { it.copy(editorHistory = value) } }
            SettingsSwitch(t("Расширенное форматирование", "Advanced formatting"), settings.advancedFormatting, !busy) { value ->
                update { it.copy(advancedFormatting = value) }
            }
            SettingsChoice(t("Панель форматирования", "Formatting toolbar"), settings.formattingAtTop,
                listOf(false to t("Внизу", "Bottom"), true to t("Вверху", "Top")), !busy) { value ->
                update { it.copy(formattingAtTop = value) }
            }
            SettingsSwitch(t("Таблицы", "Tables"), settings.showTables, !busy) { value -> update { it.copy(showTables = value) } }
        }
        SettingsGroup(t("Задачи и календарь", "Tasks and calendar"), Icons.Default.DateRange,
            expanded == SettingsSection.TASKS, settings.animations,
            toggle = { expanded = expanded.toggle(SettingsSection.TASKS) }) {
            SettingsSwitch(t("Архивировать выполненные", "Archive completed"), settings.archiveCompleted, !busy) { value ->
                update { it.copy(archiveCompleted = value) }
            }
            SettingsChoice(t("Шрифт календаря", "Calendar font"), settings.calendarFont,
                listOf(null to t("Как в приложении", "App font")) + fonts, !busy) { value ->
                update { it.copy(calendarFont = value) }
            }
            SettingsChoice(t("Размер текста календаря", "Calendar text size"), settings.calendarTextSize,
                CalendarTextSize.entries.zip(sizes.map { it.second }), !busy) { value -> update { it.copy(calendarTextSize = value) } }
        }
        SettingsGroup(t("Синхронизация", "Synchronization"), Icons.Default.Refresh,
            expanded == SettingsSection.SYNC, settings.animations,
            toggle = { expanded = expanded.toggle(SettingsSection.SYNC) }) {
            TextButton(onClick = openSync, enabled = !busy) {
                Text(t("Синхронизация по Wi-Fi", "Wi-Fi synchronization"))
            }
        }
        SettingsGroup(t("Резервное копирование", "Backup"), Icons.Default.Lock,
            expanded == SettingsSection.BACKUP, settings.animations,
            toggle = { expanded = expanded.toggle(SettingsSection.BACKUP) }) {
            TextButton(onClick = { backup(false) }, enabled = !busy) {
                Text(t("Создать защищённую копию", "Create an encrypted backup"))
            }
            TextButton(onClick = { backup(true) }, enabled = !busy) {
                Text(t("Восстановить из копии Windows", "Restore a Windows backup"))
            }
        }
        SettingsGroup(t("О программе", "About"), Icons.Default.Info,
            expanded == SettingsSection.ABOUT, settings.animations,
            toggle = { expanded = expanded.toggle(SettingsSection.ABOUT) }) {
            Text("NoteLS " + System.getProperty("notels.version", ""), style = MaterialTheme.typography.titleSmall)
            Text(t("Разработчик", "Developer") + " · MSS9LN")
        }
    }
}

private enum class SettingsSection { APPEARANCE, EDITOR, TASKS, SYNC, BACKUP, ABOUT }

private fun SettingsSection?.toggle(section: SettingsSection) = if (this == section) null else section

@Composable
private fun SettingsGroup(label: String, icon: ImageVector, expanded: Boolean, animated: Boolean,
    toggle: () -> Unit, content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column {
            Row(Modifier.fillMaxWidth().clickable(onClick = toggle).padding(horizontal = 14.dp, vertical = 13.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null)
            }
            val fields: @Composable () -> Unit = {
                Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
            }
            if (animated) AnimatedVisibility(expanded) { fields() }
            else if (expanded) fields()
        }
    }
}


@Composable
private fun <T> SettingsChoice(label: String, selected: T, choices: List<Pair<T, String>>, enabled: Boolean, change: (T) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Choice(choices.firstOrNull { it.first == selected }?.second ?: label, choices, enabled = enabled, select = change)
    }
}

@Composable
private fun SettingsSwitch(label: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, change, Modifier.menuDescription(label), enabled = enabled)
    }
}
