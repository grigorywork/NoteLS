package com.notessync.app.settings

import com.notessync.app.i18n.uiText

import android.content.Context
import com.notessync.app.i18n.UiLanguage
import com.notessync.app.i18n.UiStrings
import com.notessync.app.reminders.createReminderChannel
import com.notessync.app.widget.CalendarWidgetProvider
import com.notessync.appearance.AppColorPreset
import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class ThemeMode {
    SYSTEM, LIGHT, DARK;

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }
}
enum class NotesLayout(val title: String) {
    LIST("Список"),
    GRID("Две колонки"),
    COMPACT("Компактный список"),
    BY_DAY("По дням")
}

// Этап 27: как выглядит выполненный пункт чек-листа.
enum class CompletedStyle { STRIKE, HIDE }

// Этап 79: где стоит единственная панель оформления текста в заметке.
enum class FormattingBarPosition { BOTTOM, TOP }

// Этап 29: акцентный цвет интерфейса (обводка, кнопки, выделение).
enum class AccentColor(private val labelRu: String) {
    DYNAMIC("Системный"),
    VIOLET("Фиолетовый"),
    BLUE("Синий"),
    GREEN("Зелёный"),
    ORANGE("Оранжевый"),
    PINK("Розовый"),
    TEAL("Бирюзовый");
    val label: String get() = uiText(labelRu)
}

// Этап 32: голосовой ввод — движок распознавания и структуризация речи.
enum class VoiceEngine(private val labelRu: String) {
    ONLINE("Онлайн (системный сервис)"),
    LOCAL("На устройстве (без интернета)");
    val label: String get() = uiText(labelRu)
}

enum class VoiceControl(private val labelRu: String) {
    HOLD("Удерживать"), TAP("Нажать для старта и остановки");
    val label: String get() = uiText(labelRu)
}

enum class VoiceLanguage(private val labelRu: String, private val tag: String?) {
    SYSTEM("Язык устройства", null), RUSSIAN("Русский", "ru-RU"), ENGLISH("English", "en-US");
    val label: String get() = uiText(labelRu)
    fun languageTag(): String = tag ?: java.util.Locale.getDefault().toLanguageTag()
}

enum class VoiceStructure(private val labelRu: String) {
    RAW("Как есть"),
    POINTS("По пунктам"),
    MAIN_IDEA("Основная мысль");
    val label: String get() = uiText(labelRu)
}

// Этап 34: системные семейства шрифтов на выбор (стандартные, любимые людьми).
// Этап 38: + встроенные популярные шрифты (OFL, все с кириллицей) — лежат в res/font.
enum class AppFont(private val labelRu: String) {
    SYSTEM("Стандартный"),
    ROBOTO("Roboto"),
    OPEN_SANS("Open Sans"),
    MONTSERRAT("Montserrat"),
    INTER("Inter"),
    PT_SANS("PT Sans"),
    NUNITO("Nunito"),
    RUBIK("Rubik"),
    MANROPE("Manrope"),
    PLAYFAIR("Playfair Display"),
    MERRIWEATHER("Merriweather"),
    SANS("Гротеск"),
    SERIF("С засечками"),
    MONO("Моноширинный"),
    CURSIVE("Рукописный");

    /** Этап 38: встроенный файл шрифта (res/font) или системное семейство. */
    val isBundled: Boolean
        get() = this != SYSTEM && this != SANS && this != SERIF &&
            this != MONO && this != CURSIVE
    val label: String get() = uiText(labelRu)
}

// Этап 37: стиль интерфейса. GLASS — «матовое стекло» как в Kimi на iPhone:
// полупрозрачные панели с тонкой кромкой поверх мягкого градиента-авроры.
enum class InterfaceStyle(private val labelRu: String) {
    CLASSIC("Классика"),
    GLASS("Матовое стекло");
    val label: String get() = uiText(labelRu)
}

// Этап 39: как часто делать автобэкап заметок.
// intervalMillis = -1 — после каждой заметки; 0 — только вручную.
enum class BackupFrequency(private val labelRu: String, val intervalMillis: Long) {
    MANUAL("Только вручную", 0L),
    AFTER_NOTE("После каждой заметки", -1L),
    DAILY("Раз в день", 86_400_000L),
    EVERY_3_DAYS("Раз в 3 дня", 3 * 86_400_000L),
    EVERY_10_DAYS("Раз в 10 дней", 10 * 86_400_000L),
    MONTHLY("Раз в месяц", 30 * 86_400_000L);
    val label: String get() = uiText(labelRu)
}

// Этап 36: как выглядит выполненная задача в виджете (зелёная / зачёркнутая / оба).
enum class WidgetCompletedStyle(private val labelRu: String) {
    GREEN("Зелёные"),
    STRIKE("Зачёркнутые"),
    BOTH("Зелёные и зачёркнутые");

    val usesGreen: Boolean get() = this == GREEN || this == BOTH
    val usesStrike: Boolean get() = this == STRIKE || this == BOTH
    val label: String get() = uiText(labelRu)
}

data class SettingsState(
    val uiLanguage: UiLanguage = UiLanguage.RUSSIAN,
    val notesLayout: NotesLayout = NotesLayout.LIST,
    val editorHistory: Boolean = true,
    val showTables: Boolean = true,
    val photoResize: Boolean = true,
    val cameraCapture: Boolean = true,
    val audioRecording: Boolean = true,
    val aiEnabled: Boolean = false,
    val quickTransformButton: Boolean = true,
    val autoSyncEnabled: Boolean = true,
    val aiProvider: com.notessync.app.ai.AiProvider = com.notessync.app.ai.AiProvider.LOCAL_RULES,
    val aiModel: String = "",
    val quickTaskTime: Boolean = true,
    val advancedFormatting: Boolean = true,
    // Этап 79: одна панель оформления — снизу (как раньше) или сверху под заголовком.
    val formattingBarPosition: FormattingBarPosition = FormattingBarPosition.BOTTOM,
    val showTaskPriorities: Boolean = true,
    val archiveCompletedTasks: Boolean = false,
    val drawerQuote: DrawerQuoteAppearance = DrawerQuoteAppearance(),
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val appColorPreset: AppColorPreset = AppColorPreset.DEFAULT,
    val fontScale: Float = 1.0f,
    // Прозрачность виджета-календаря (Этап 8): 0.0 — невидимый фон, 1.0 — непрозрачный.
    val widgetAlpha: Float = 0.85f,
    val completedStyle: CompletedStyle = CompletedStyle.STRIKE,
    val accentColor: AccentColor = AccentColor.DYNAMIC,
    val voiceEngine: VoiceEngine = VoiceEngine.ONLINE,
    val voiceControl: VoiceControl = VoiceControl.HOLD,
    val voiceLanguage: VoiceLanguage = VoiceLanguage.SYSTEM,
    val voiceStructure: VoiceStructure = VoiceStructure.POINTS,
    // Этап 33: цветная подсветка задач в виджете (чтобы не сливались).
    val widgetColoredTasks: Boolean = false,
    // Этап 34: шрифт интерфейса.
    val appFont: AppFont = AppFont.SYSTEM,
    // Null inherits the app font; widget typography is independent of Compose.
    val calendarFont: AppFont? = null,
    val calendarTextSize: CalendarTextSize = CalendarTextSize.NORMAL,
    val calendarWidgetTypography: CalendarWidgetTypography = CalendarWidgetTypography(),
    // Этап 37: классика или матовое стекло.
    val interfaceStyle: InterfaceStyle = InterfaceStyle.CLASSIC,
    val glassAppearance: GlassAppearance = GlassAppearance(),
    // Этап 36: стиль выполненных задач в виджете.
    val widgetCompletedStyle: WidgetCompletedStyle = WidgetCompletedStyle.BOTH,
    // Этап 39: частота автобэкапа и время последнего (0 — ещё не делался).
    val backupFrequency: BackupFrequency = BackupFrequency.EVERY_10_DAYS,
    val lastBackupAt: Long = 0L,
    val lastAutoBackupAt: Long = 0L,
    val automaticDurationUnits: Boolean = true,
    val runningTaskNotifications: Boolean = true,
    val uiAnimations: Boolean = true,
    val calendarMonthStyle: MonthCalendarStyle = MonthCalendarStyle.TEAL,
    val monthWidgetStyle: MonthCalendarStyle = MonthCalendarStyle.TEAL
) {
    fun darkAppearance(systemDark: Boolean): Boolean = appColorPreset.dark ?: themeMode.isDark(systemDark)
}

/** Настройки приложения (Этап 6): тема и размер шрифта. */
class SettingsRepository private constructor(context: Context) : SharedPreferences.OnSharedPreferenceChangeListener {

    private val appContext = context.applicationContext
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(read())
    val state: StateFlow<SettingsState> = _state

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        val current = read()
        _state.value = current
        UiStrings.language = current.uiLanguage
    }

    init {
        UiStrings.language = _state.value.uiLanguage
        // SharedPreferences keeps listeners weakly. The singleton repository must be
        // the listener itself: R8 can remove an otherwise unread callback field.
        prefs.registerOnSharedPreferenceChangeListener(this)
    }

    // Аудит 2026-11-11: неизвестное значение (даунгрейд, повреждённые prefs)
    // больше не роняет приложение — берётся значение по умолчанию.
    private inline fun <reified T : Enum<T>> enumPref(key: String, default: T): T =
        runCatching {
            enumValueOf<T>(prefs.getString(key, default.name)!!)
        }.getOrDefault(default)

    private fun read() = SettingsState(
        uiAnimations = runCatching { prefs.getBoolean("ui_animations", true) }.getOrDefault(true),
        uiLanguage = enumPref("ui_language", UiLanguage.RUSSIAN),
        notesLayout = enumPref("notes_layout", NotesLayout.LIST),
        editorHistory = prefs.getBoolean("editor_history", true),
        showTables = prefs.getBoolean("show_tables", true),
        photoResize = prefs.getBoolean("photo_resize", true),
        cameraCapture = prefs.getBoolean("camera_capture", true),
        audioRecording = prefs.getBoolean("audio_recording", true),
        autoSyncEnabled = runCatching { prefs.getBoolean(KEY_AUTO_SYNC, true) }.getOrDefault(false),
        aiEnabled = runCatching { prefs.getBoolean("ai_enabled", false) }.getOrDefault(false),
        quickTransformButton = runCatching { prefs.getBoolean("quick_transform_button", true) }.getOrDefault(true),
        aiProvider = enumPref("ai_provider", com.notessync.app.ai.AiProvider.LOCAL_RULES),
        aiModel = runCatching { prefs.getString("ai_model", "").orEmpty().take(160) }.getOrDefault(""),
        quickTaskTime = prefs.getBoolean("quick_task_time", true),
        advancedFormatting = prefs.getBoolean("advanced_formatting", true),
        formattingBarPosition = enumPref("formatting_bar_position", FormattingBarPosition.BOTTOM),
        showTaskPriorities = prefs.getBoolean("show_priorities", true),
        archiveCompletedTasks = runCatching { prefs.getBoolean("archive_completed_tasks", false) }.getOrDefault(false),
        runningTaskNotifications = runCatching { prefs.getBoolean("running_task_notifications", true) }.getOrDefault(true),
        automaticDurationUnits = runCatching { prefs.getBoolean("automatic_duration_units", true) }.getOrDefault(true),
        drawerQuote = runCatching { DrawerQuoteAppearance(
            prefs.getBoolean("drawer_quote_enabled", true), prefs.getString("drawer_quote_text", "").orEmpty(),
            enumPref("drawer_quote_font", AppFont.SYSTEM), prefs.getFloat("drawer_quote_size", 16f),
            prefs.getLong("drawer_quote_text_color", 0L), prefs.getLong("drawer_quote_background", 0L)
        ).safe() }.getOrDefault(DrawerQuoteAppearance()),
        themeMode = enumPref(KEY_THEME, ThemeMode.SYSTEM),
        appColorPreset = enumPref(KEY_APP_COLOR_PRESET, AppColorPreset.DEFAULT),
        fontScale = prefs.getFloat(KEY_FONT_SCALE, 1.0f),
        widgetAlpha = prefs.getFloat(KEY_WIDGET_ALPHA, 0.85f),
        completedStyle = enumPref(KEY_COMPLETED_STYLE, CompletedStyle.STRIKE),
        accentColor = enumPref(KEY_ACCENT_COLOR, AccentColor.DYNAMIC),
        voiceEngine = enumPref(KEY_VOICE_ENGINE, VoiceEngine.ONLINE),
        voiceControl = enumPref("voice_control", VoiceControl.HOLD),
        voiceLanguage = enumPref("voice_language", VoiceLanguage.SYSTEM),
        voiceStructure = enumPref(KEY_VOICE_STRUCTURE, VoiceStructure.POINTS),
        widgetColoredTasks = prefs.getBoolean(KEY_WIDGET_COLORED_TASKS, false),
        appFont = enumPref(KEY_APP_FONT, AppFont.SYSTEM),
        calendarFont = runCatching { prefs.getString("calendar_font", null)?.let { enumValueOf<AppFont>(it) } }.getOrNull(),
        calendarTextSize = enumPref("calendar_text_size", CalendarTextSize.NORMAL),
        calendarWidgetTypography = CalendarWidgetTypography(
            enumPref("calendar_widget_font", CalendarWidgetFont.DEFAULT),
            enumPref("calendar_widget_text_size", CalendarTextSize.NORMAL)),
        calendarMonthStyle = enumPref(KEY_CALENDAR_MONTH_STYLE, MonthCalendarStyle.TEAL),
        monthWidgetStyle = enumPref(KEY_WIDGET_MONTH_STYLE, MonthCalendarStyle.TEAL),
        interfaceStyle = enumPref(KEY_INTERFACE_STYLE, InterfaceStyle.CLASSIC),
        glassAppearance = GlassAppearance(
            transparency = runCatching { prefs.getFloat("glass_transparency", 0.5f) }.getOrDefault(0.5f),
            frost = runCatching { prefs.getFloat("glass_frost", 0f) }.getOrDefault(0f),
            tint = enumPref("glass_tint", GlassTint.THEME),
            backdrop = enumPref("glass_backdrop", GlassBackdrop.AURORA)
        ).safe(),
        widgetCompletedStyle = enumPref(KEY_WIDGET_COMPLETED_STYLE, WidgetCompletedStyle.BOTH),
        backupFrequency = enumPref(KEY_BACKUP_FREQUENCY, BackupFrequency.EVERY_10_DAYS),
        lastBackupAt = prefs.getLong(KEY_LAST_BACKUP_AT, 0L),
        lastAutoBackupAt = prefs.getLong(KEY_LAST_AUTO_BACKUP_AT, 0L)
    )

    fun setUiLanguage(language: UiLanguage) {
        if (_state.value.uiLanguage == language) return
        prefs.edit().putString("ui_language", language.name).apply()
        val current = read()
        _state.value = current
        UiStrings.language = current.uiLanguage
        appContext.createReminderChannel()
        CalendarWidgetProvider.refreshAll(appContext, force = true)
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME, mode.name).apply()
    }

    fun setAppColorPreset(preset: AppColorPreset) {
        prefs.edit().putString(KEY_APP_COLOR_PRESET, preset.name).apply()
    }

    fun setFontScale(scale: Float) {
        prefs.edit().putFloat(KEY_FONT_SCALE, scale).apply()
    }

    fun setWidgetAlpha(alpha: Float) {
        prefs.edit().putFloat(KEY_WIDGET_ALPHA, alpha.coerceIn(0.15f, 1.0f)).apply()
    }

    fun setCompletedStyle(style: CompletedStyle) {
        prefs.edit().putString(KEY_COMPLETED_STYLE, style.name).apply()
    }

    fun setAccentColor(accent: AccentColor) {
        prefs.edit().putString(KEY_ACCENT_COLOR, accent.name).apply()
    }

    fun setVoiceEngine(engine: VoiceEngine) {
        prefs.edit().putString(KEY_VOICE_ENGINE, engine.name).apply()
    }

    fun setVoiceLanguage(language: VoiceLanguage) { prefs.edit().putString("voice_language", language.name).apply(); _state.value = read() }

    fun setVoiceControl(control: VoiceControl) { prefs.edit().putString("voice_control", control.name).apply(); _state.value = read() }

    fun setVoiceStructure(structure: VoiceStructure) {
        prefs.edit().putString(KEY_VOICE_STRUCTURE, structure.name).apply()
    }

    fun setWidgetColoredTasks(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WIDGET_COLORED_TASKS, enabled).apply()
    }

    fun setNotesLayout(value: NotesLayout) { prefs.edit().putString("notes_layout", value.name).apply(); _state.value = read() }

    fun setQuickTaskTime(value: Boolean) { prefs.edit().putBoolean("quick_task_time", value).apply(); _state.value = read() }

    fun setAutoSyncEnabled(value: Boolean) { prefs.edit().putBoolean(KEY_AUTO_SYNC, value).apply(); _state.value = read() }

    internal fun persistAutoSyncEnabled(value: Boolean): Boolean {
        val saved = prefs.edit().putBoolean(KEY_AUTO_SYNC, value).commit()
        _state.value = read()
        return saved
    }

    fun setAiEnabled(value: Boolean) { prefs.edit().putBoolean("ai_enabled", value).apply(); _state.value = read() }
    fun setQuickTransformButton(value: Boolean) { prefs.edit().putBoolean("quick_transform_button", value).apply(); _state.value = read() }
    fun setAiProvider(value: com.notessync.app.ai.AiProvider) { prefs.edit().putString("ai_provider", value.name).apply(); _state.value = read() }
    fun setAiModel(value: String) { prefs.edit().putString("ai_model", value.trim().take(160)).apply(); _state.value = read() }
    fun setAudioRecording(value: Boolean) { prefs.edit().putBoolean("audio_recording", value).apply(); _state.value = read() }

    fun setCameraCapture(value: Boolean) { prefs.edit().putBoolean("camera_capture", value).apply(); _state.value = read() }

    fun setPhotoResize(value: Boolean) { prefs.edit().putBoolean("photo_resize", value).apply(); _state.value = read() }

    fun setShowTables(value: Boolean) { prefs.edit().putBoolean("show_tables", value).apply(); _state.value = read() }

    fun setUiAnimations(value: Boolean) {
        if (_state.value.uiAnimations == value) return
        prefs.edit().putBoolean("ui_animations", value).apply()
        _state.value = read()
    }

    fun setEditorHistory(value: Boolean) { prefs.edit().putBoolean("editor_history", value).apply(); _state.value = read() }

    fun setAdvancedFormatting(value: Boolean) { prefs.edit().putBoolean("advanced_formatting", value).apply(); _state.value = read() }
fun setFormattingBarPosition(value: FormattingBarPosition) { prefs.edit().putString("formatting_bar_position", value.name).apply(); _state.value = read() }
    fun setShowTaskPriorities(value: Boolean) { prefs.edit().putBoolean("show_priorities", value).apply(); _state.value = read() }
    fun setArchiveCompletedTasks(value: Boolean) { prefs.edit().putBoolean("archive_completed_tasks", value).apply(); _state.value = read() }
    fun setRunningTaskNotifications(value: Boolean) { prefs.edit().putBoolean("running_task_notifications", value).apply(); _state.value = read() }
    fun setAutomaticDurationUnits(value: Boolean) { prefs.edit().putBoolean("automatic_duration_units", value).apply(); _state.value = read() }
    fun setDrawerQuoteAppearance(value: DrawerQuoteAppearance) {
        val v = value.safe()
        prefs.edit().putBoolean("drawer_quote_enabled", v.enabled).putString("drawer_quote_text", v.customText)
            .putString("drawer_quote_font", v.font.name).putFloat("drawer_quote_size", v.size)
            .putLong("drawer_quote_text_color", v.textColor).putLong("drawer_quote_background", v.backgroundColor).apply()
        _state.value = read()
    }

    fun setCalendarTypography(font: AppFont?, size: CalendarTextSize) {
        if (_state.value.calendarFont == font && _state.value.calendarTextSize == size) return
        prefs.edit().putString("calendar_font", font?.name).putString("calendar_text_size", size.name).apply()
        _state.value = read()
    }

    fun setCalendarWidgetTypography(value: CalendarWidgetTypography) {
        if (_state.value.calendarWidgetTypography == value) return
        prefs.edit().putString("calendar_widget_font", value.font.name)
            .putString("calendar_widget_text_size", value.size.name).apply()
        _state.value = read()
        // One user event updates installed month/week widgets. Compact notes keep their style.
        com.notessync.app.widget.CalendarWidgetProvider.refreshAll(appContext, force = true)
    }

    fun updateCalendarMonthStyle(style: MonthCalendarStyle) {
        if (_state.value.calendarMonthStyle == style) return
        prefs.edit().putString(KEY_CALENDAR_MONTH_STYLE, style.name).apply()
        if (_state.value.calendarMonthStyle != style) _state.value = read()
    }

    fun updateMonthWidgetStyle(style: MonthCalendarStyle) {
        if (_state.value.monthWidgetStyle == style) return
        prefs.edit().putString(KEY_WIDGET_MONTH_STYLE, style.name).apply()
        if (_state.value.monthWidgetStyle != style) _state.value = read()
        CalendarWidgetProvider.refreshMonthStyle(appContext)
    }

    fun setAppFont(font: AppFont) {
        prefs.edit().putString(KEY_APP_FONT, font.name).apply()
    }

    fun setInterfaceStyle(style: InterfaceStyle) {
        prefs.edit().putString(KEY_INTERFACE_STYLE, style.name).apply()
    }

    fun setGlassAppearance(value: GlassAppearance) {
        val v = value.safe()
        prefs.edit().putFloat("glass_transparency", v.transparency).putFloat("glass_frost", v.frost)
            .putString("glass_tint", v.tint.name).putString("glass_backdrop", v.backdrop.name).apply()
        _state.value = read()
    }

    fun setWidgetCompletedStyle(style: WidgetCompletedStyle) {
        prefs.edit().putString(KEY_WIDGET_COMPLETED_STYLE, style.name).apply()
    }

    fun setBackupFrequency(frequency: BackupFrequency) {
        prefs.edit().putString(KEY_BACKUP_FREQUENCY, frequency.name).apply()
    }

    fun setLastBackupAt(timestamp: Long) {
        prefs.edit().putLong(KEY_LAST_BACKUP_AT, timestamp).apply()
        _state.value = read()
    }

    fun setLastAutoBackupAt(timestamp: Long) {
        prefs.edit().putLong(KEY_LAST_AUTO_BACKUP_AT, timestamp)
            .putLong(KEY_LAST_BACKUP_AT, timestamp).apply()
        _state.value = read()
    }

    companion object {
        private const val PREFS = "settings"
        private const val KEY_AUTO_SYNC = "auto_sync"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_APP_COLOR_PRESET = "app_color_preset"
        private const val KEY_FONT_SCALE = "font_scale"
        private const val KEY_WIDGET_ALPHA = "widget_alpha"
        private const val KEY_CALENDAR_MONTH_STYLE = "calendar_month_style"
        private const val KEY_WIDGET_MONTH_STYLE = "calendar_widget_month_style"
        private const val KEY_COMPLETED_STYLE = "completed_style"
        private const val KEY_ACCENT_COLOR = "accent_color"
        private const val KEY_VOICE_ENGINE = "voice_engine"
        private const val KEY_VOICE_STRUCTURE = "voice_structure"
        private const val KEY_WIDGET_COLORED_TASKS = "widget_colored_tasks"
        private const val KEY_APP_FONT = "app_font"
        private const val KEY_INTERFACE_STYLE = "interface_style"
        private const val KEY_WIDGET_COMPLETED_STYLE = "widget_completed_style"
        private const val KEY_BACKUP_FREQUENCY = "backup_frequency"
        private const val KEY_LAST_BACKUP_AT = "last_backup_at"
        private const val KEY_LAST_AUTO_BACKUP_AT = "last_auto_backup_at"

        // Пресеты прозрачности для кнопки в виджете (цикл по тапу).
        val WIDGET_ALPHA_PRESETS = floatArrayOf(1.0f, 0.85f, 0.6f, 0.35f)

        const val FONT_COMPACT = 0.85f
        const val FONT_NORMAL = 1.0f
        const val FONT_LARGE = 1.15f

        @Volatile private var instance: SettingsRepository? = null

        fun get(context: Context): SettingsRepository =
            instance ?: synchronized(this) {
                instance ?: SettingsRepository(context.applicationContext).also { instance = it }
            }
    }
}
