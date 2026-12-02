package com.notessync.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    Form(t("Настройки", "Settings"), dismiss) {
        Text(t("Оформление", "Appearance"), style = MaterialTheme.typography.titleMedium)
        SettingsChoice(t("Тема", "Theme"), settings.theme, themes, !busy) { value -> update { it.copy(theme = value) } }
        SettingsChoice(t("Акцентный цвет", "Accent color"), settings.accent, accents, !busy) { value -> update { it.copy(accent = value) } }
        SettingsChoice(t("Шрифт", "Font"), settings.font, fonts, !busy) { value -> update { it.copy(font = value) } }
        SettingsChoice(t("Размер шрифта", "Font size"), settings.fontScale, sizes, !busy) { value -> update { it.copy(fontScale = value) } }
        val languages = listOf(null to t("Системный", "System")) + UiLanguage.entries.map { it to it.nativeName }
        SettingsChoice(t("Язык", "Language"), settings.language, languages, !busy) { value -> update { it.copy(language = value) } }
        SettingsChoice(t("Вид заметок", "Notes layout"), settings.layout, layouts, !busy) { value -> update { it.copy(layout = value) } }
        HorizontalDivider()
        Text(t("Редактор", "Editor"), style = MaterialTheme.typography.titleMedium)
        SettingsSwitch(t("История правок", "Edit history"), settings.editorHistory, !busy) { value -> update { it.copy(editorHistory = value) } }
        SettingsSwitch(t("Расширенное форматирование", "Advanced formatting"), settings.advancedFormatting, !busy) { value ->
            update { it.copy(advancedFormatting = value) }
        }
        SettingsChoice(t("Панель форматирования", "Formatting toolbar"), settings.formattingAtTop,
            listOf(false to t("Внизу", "Bottom"), true to t("Вверху", "Top")), !busy) { value ->
            update { it.copy(formattingAtTop = value) }
        }
        SettingsSwitch(t("Таблицы", "Tables"), settings.showTables, !busy) { value -> update { it.copy(showTables = value) } }
        HorizontalDivider()
        Text(t("Задачи и календарь", "Tasks and calendar"), style = MaterialTheme.typography.titleMedium)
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
