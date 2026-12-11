package com.notessync.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.ai.AiProvider
import com.notessync.app.ai.TransformConfig
import com.notessync.app.settings.AppFont
import com.notessync.app.settings.BackupFrequency
import com.notessync.app.settings.GlassAppearance
import com.notessync.app.settings.GlassBackdrop
import com.notessync.app.settings.GlassTint
import com.notessync.appearance.AppColorPreset
import com.sun.jna.Platform
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import java.awt.SystemTray
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal enum class ThemeMode { SYSTEM, LIGHT, DARK }
internal enum class NotesLayout {
    LIST, GRID, COMPACT, BY_DAY;

    fun label() = when (this) {
        LIST -> t("Список", "List")
        GRID -> t("Сетка", "Grid")
        COMPACT -> t("Компактный список", "Compact list")
        BY_DAY -> t("По дням", "By day")
    }
}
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
    val glassStyle: Boolean = false,
    val glassTransparency: Float = .5f,
    val glassFrost: Float = 0f,
    val glassTint: GlassTint = GlassTint.THEME,
    val glassBackdrop: GlassBackdrop = GlassBackdrop.AURORA,
    val editorHistory: Boolean = true,
    val advancedFormatting: Boolean = true,
    val formattingAtTop: Boolean = false,
    val showTables: Boolean = true,
    val archiveCompleted: Boolean = false,
    val showTaskPriorities: Boolean = true,
    val hideCheckedItems: Boolean = false,
    val notifications: Boolean = true,
    val keepInTray: Boolean = false,
    val autoSync: Boolean = true,
    val audioRecording: Boolean = true,
    val backupFrequency: BackupFrequency = BackupFrequency.EVERY_10_DAYS,
    val lastAutoBackupAt: Long = 0,
    val autoBackupConfiguredAt: Long = 0,
    val transformEnabled: Boolean = false,
    val transformProvider: AiProvider = AiProvider.LOCAL_RULES,
    val transformModel: String = "",
    val calendarFont: AppFont? = null,
    val calendarTextSize: CalendarTextSize = CalendarTextSize.NORMAL,
    @Transient
    val colorPreset: String = AppColorPreset.DEFAULT.name
) {
    val appColorPreset get() = AppColorPreset.entries.firstOrNull { it.name == colorPreset } ?: AppColorPreset.DEFAULT
    val glass get() = GlassAppearance(glassTransparency, glassFrost, glassTint, glassBackdrop).safe()
    val transformConfig get() = TransformConfig(transformEnabled, transformProvider, transformProvider.fixedModel ?: transformModel)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(
    settings: DesktopSettings,
    busy: Boolean,
    dismiss: () -> Unit,
    openSync: () -> Unit,
    backup: (Boolean) -> Unit,
    probe: SettingsMouseGeometry? = null,
    dataDirectory: Path,
    automaticBackupFailed: Boolean,
    update: ((DesktopSettings) -> DesktopSettings) -> Unit
) {
    val fonts = AppFont.entries.map { it to it.label }
    val themes = listOf(
        ThemeMode.SYSTEM to t("Системная", "System"),
        ThemeMode.LIGHT to t("Светлая", "Light"),
        ThemeMode.DARK to t("Тёмная", "Dark")
    )
    val colorPresets = AppColorPreset.entries.map { it to t(it.labelRu, it.labelEn) }
    val classicColors = settings.appColorPreset == AppColorPreset.DEFAULT
    val accents = AccentColor.entries.zip(listOf(
        t("Системный", "System"), t("Фиолетовый", "Violet"), t("Синий", "Blue"),
        t("Зелёный", "Green"), t("Оранжевый", "Orange"), t("Розовый", "Pink"), t("Бирюзовый", "Teal")
    ))
    val layouts = NotesLayout.entries.map { it to it.label() }
    val sizes = listOf(1f to t("Обычный", "Normal"), 1.15f to t("Крупный", "Large"), 1.3f to t("Очень крупный", "Extra large"))
    var expanded by remember { mutableStateOf<SettingsSection?>(null) }
    fun back() {
        if (busy) return
        if (expanded == null) dismiss() else expanded = null
    }
    Scaffold(Modifier.fillMaxSize().onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown && it.key == Key.Escape && !busy) {
            back()
            true
        } else false
    }, containerColor = MaterialTheme.colorScheme.background, topBar = {
        TopAppBar(title = { Text(t("Настройки", "Settings")) },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            navigationIcon = {
                IconButton(onClick = ::back, enabled = !busy) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, t("Назад", "Back"))
                }
            })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val languages = listOf(null to t("Системный", "System")) + UiLanguage.entries.map { it to it.nativeName }
            SettingsChoice(t("Язык", "Language"), settings.language, languages, !busy) { value -> update { it.copy(language = value) } }
            SettingsGroup(t("Внешний вид", "Appearance"), Icons.Default.Settings,
                expanded == SettingsSection.APPEARANCE, settings.animations,
                headerModifier = if (probe == null) Modifier else Modifier.onGloballyPositioned { probe.appearance = it.boundsInRoot() },
                toggle = { expanded = expanded.toggle(SettingsSection.APPEARANCE) }) {
                SettingsSwitch(t("Анимации интерфейса", "Interface animations"), settings.animations, !busy,
                    switchModifier = if (probe == null) Modifier else Modifier.onGloballyPositioned { probe.animations = it.boundsInRoot() }) { value ->
                    update { it.copy(animations = value) }
                }
                SettingsChoice(t("Тема", "Theme"), settings.appColorPreset, colorPresets, !busy) { value ->
                    update { it.copy(colorPreset = value.name) }
                }
                if (classicColors) {
                    SettingsChoice(t("Режим экрана", "Display mode"), settings.theme, themes, !busy) { value ->
                        update { it.copy(theme = value) }
                    }
                    SettingsChoice(t("Акцент", "Accent"), settings.accent, accents, !busy) { value ->
                        update { it.copy(accent = value) }
                    }
                }
                SettingsChoice(t("Стиль интерфейса", "Interface style"), settings.glassStyle,
                    listOf(false to t("Классика", "Classic"), true to t("Матовое стекло", "Frosted glass")), !busy) { value ->
                    update { it.copy(glassStyle = value) }
                }
                if (settings.glassStyle) {
                    SettingsChoice(t("Оттенок стекла", "Glass tint"), settings.glassTint,
                        GlassTint.entries.map { it to it.label }, !busy) { value -> update { it.copy(glassTint = value) } }
                    SettingsChoice(t("Фон стекла", "Glass backdrop"), settings.glassBackdrop,
                        GlassBackdrop.entries.map { it to it.label }, !busy) { value -> update { it.copy(glassBackdrop = value) } }
                    SettingsSlider(t("Прозрачность", "Transparency"), settings.glass.transparency, !busy) { value ->
                        update { it.copy(glassTransparency = value) }
                    }
                    SettingsSlider(t("Матовость", "Frost"), settings.glass.frost, !busy) { value ->
                        update { it.copy(glassFrost = value) }
                    }
                }
                SettingsChoice(t("Шрифт", "Font"), settings.font, fonts, !busy) { value -> update { it.copy(font = value) } }
                SettingsChoice(t("Размер шрифта", "Font size"), settings.fontScale, sizes, !busy) { value -> update { it.copy(fontScale = value) } }
                SettingsChoice(t("Вид заметок", "Notes layout"), settings.layout, layouts, !busy) { value -> update { it.copy(layout = value) } }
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
                SettingsChoice(t("Выполненные пункты чек-листа", "Checked checklist items"), settings.hideCheckedItems,
                    listOf(false to t("Зачёркивать", "Strikethrough"), true to t("Скрывать", "Hide")), !busy) { value ->
                    update { it.copy(hideCheckedItems = value) }
                }
            }
            SettingsGroup(t("Задачи и календарь", "Tasks and calendar"), Icons.Default.DateRange,
                expanded == SettingsSection.TASKS, settings.animations,
                toggle = { expanded = expanded.toggle(SettingsSection.TASKS) }) {
                SettingsSwitch(t("Архивировать выполненные", "Archive completed"), settings.archiveCompleted, !busy) { value ->
                    update { it.copy(archiveCompleted = value) }
                }
                SettingsSwitch(t("Приоритеты задач", "Task priorities"), settings.showTaskPriorities, !busy) { value ->
                    update { it.copy(showTaskPriorities = value) }
                }
                val notificationLabel = if (Platform.isWindows()) t("Уведомления Windows", "Windows notifications")
                    else t("Уведомления рабочего стола", "Desktop notifications")
                SettingsSwitch(notificationLabel, settings.notifications, !busy) { value ->
                    update { it.copy(notifications = value) }
                }
                if (Platform.isWindows() || SystemTray.isSupported()) {
                    SettingsSwitch(t("Сворачивать в область уведомлений при закрытии", "Keep running in the notification area"),
                        settings.keepInTray, !busy) { value -> update { it.copy(keepInTray = value) } }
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
            SettingsGroup(t("Преобразователь текста", "Text transformer"), Icons.Default.Edit,
                expanded == SettingsSection.TRANSFORM, settings.animations,
                toggle = { expanded = expanded.toggle(SettingsSection.TRANSFORM) }) {
                TransformSettings(settings, dataDirectory, busy, update)
            }
            SettingsGroup(t("Голос и аудио", "Voice and audio"), Icons.Default.Call,
                expanded == SettingsSection.VOICE, settings.animations,
                toggle = { expanded = expanded.toggle(SettingsSection.VOICE) }) {
                SettingsSwitch(t("Запись аудио в заметку", "Record audio in notes"), settings.audioRecording, !busy) { value ->
                    update { it.copy(audioRecording = value) }
                }
                if (Platform.isWindows()) {
                    Text(t("Для диктовки поставьте курсор в текст заметки и нажмите Win+H.",
                        "Place the cursor in the note and press Win+H to use Windows voice typing."),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            SettingsGroup(t("Резервное копирование", "Backup"), Icons.Default.Lock,
                expanded == SettingsSection.BACKUP, settings.animations,
                toggle = { expanded = expanded.toggle(SettingsSection.BACKUP) }) {
                TextButton(onClick = { backup(false) }, enabled = !busy) {
                    Text(t("Создать защищённую копию", "Create an encrypted backup"))
                }
                TextButton(onClick = { backup(true) }, enabled = !busy) {
                    Text(if (Platform.isWindows()) t("Восстановить из копии Windows", "Restore a Windows backup")
                        else t("Восстановить из копии NoteLS", "Restore a NoteLS backup"))
                }
                SettingsChoice(t("Частота автоматических копий", "Automatic backup frequency"), settings.backupFrequency,
                    BackupFrequency.entries.map { it to it.label }, !busy) { value ->
                    update { it.copy(backupFrequency = value) }
                }
                if (settings.backupFrequency != BackupFrequency.MANUAL) {
                    if (settings.autoBackupConfiguredAt <= 0) Text(
                        t("При создании защищённой копии выберите этот пароль для автоматических копий.",
                            "Choose a password for automatic backups when creating an encrypted copy."),
                        style = MaterialTheme.typography.bodySmall)
                    else if (settings.lastAutoBackupAt > 0) {
                        val date = Instant.ofEpochMilli(settings.lastAutoBackupAt).atZone(ZoneId.systemDefault())
                            .format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))
                        Text(t("Последняя защищённая копия", "Last encrypted backup") + " · $date",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (automaticBackupFailed) Text(
                    t("Не удалось создать автоматическую резервную копию.", "Automatic backup failed."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            SettingsGroup(t("О программе", "About"), Icons.Default.Info,
                expanded == SettingsSection.ABOUT, settings.animations,
                toggle = { expanded = expanded.toggle(SettingsSection.ABOUT) }) {
                Text("NoteLS " + System.getProperty("notels.version", ""), style = MaterialTheme.typography.titleSmall)
                Text(t("Разработчик", "Developer") + " · MSS9LN")
            }
        }
    }
}

private enum class SettingsSection { APPEARANCE, EDITOR, TASKS, TRANSFORM, VOICE, SYNC, BACKUP, ABOUT }

private fun SettingsSection?.toggle(section: SettingsSection) = if (this == section) null else section

@Composable
private fun SettingsGroup(label: String, icon: ImageVector, expanded: Boolean, animated: Boolean,
    headerModifier: Modifier = Modifier, toggle: () -> Unit, content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column {
            Row(headerModifier.fillMaxWidth().clickable(onClick = toggle).padding(horizontal = 14.dp, vertical = 13.dp),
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
internal fun <T> SettingsChoice(label: String, selected: T, choices: List<Pair<T, String>>, enabled: Boolean, change: (T) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Choice(choices.firstOrNull { it.first == selected }?.second ?: label, choices, enabled = enabled, select = change)
    }
}

@Composable
internal fun SettingsSwitch(label: String, checked: Boolean, enabled: Boolean, switchModifier: Modifier = Modifier,
    change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, change, switchModifier.menuDescription(label), enabled = enabled)
    }
}

@Composable
private fun SettingsSlider(label: String, stored: Float, enabled: Boolean, commit: (Float) -> Unit) {
    var value by remember(stored) { mutableStateOf(stored) }
    Column {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Slider(value, { value = it }, Modifier.menuDescription(label),
            onValueChangeFinished = { commit(value) }, enabled = enabled)
    }
}
