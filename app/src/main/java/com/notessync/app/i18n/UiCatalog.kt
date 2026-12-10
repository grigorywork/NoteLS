package com.notessync.app.i18n

/** Fixed UI messages only. English data is allocated on first use; Russian is the original key. */
object UiCatalog {
    internal val english: Map<String, String> by lazy {
        buildMap(730) {
            addInfrastructureEnglish()
            addEditorEnglish()
            addNavigationEnglish()
            addSettingsEnglish()
            addFeaturesEnglish()
            addQuotesEnglish()
            addBackupSecurityEnglish()
            addFreeModelsEnglish()
            addDiaryEnglish()
            put("Включить доску", "Enable board")
            put("Доска", "Board")
            put("Колонка", "Column")
            put("Запустить секундомер", "Start stopwatch")
            put("Приостановить секундомер", "Pause stopwatch")
            put("Без колонки", "Unassigned")
            put("Поиск блокнотов", "Find notebooks")
            put("Новая колонка", "New column")
            put("Удалить колонку?", "Delete column?")
            put("Задачи останутся без колонки.", "Tasks will move to Unassigned.")
            put("Удалить колонку", "Delete column")
            put("Куда переместить карточки", "Move cards to")
            put("Сдвинуть влево", "Move left")
            put("Сдвинуть вправо", "Move right")
            put("Прокрутить доску влево", "Scroll board left")
            put("Прокрутить доску вправо", "Scroll board right")
            put("Перетащить колонку", "Drag column")
            put("В начало", "Move to top")
            put("В конец", "Move to bottom")
            put("Выбрать блокнот", "Choose notebook")
            put("Сравнить блокноты", "Compare notebooks")
            put("Сравнить", "Compare")
            put("Закрыть сравнение", "Close comparison")
            put("Цвет колонки", "Column color")
            put("Действия с колонкой", "Column actions")
            put("Действия с карточкой", "Card actions")
            put("Открыть карточку", "Open card")
            put("Открыть задачу", "Open task")
            put("Выполнена", "Completed")
            put("Не выполнена", "Incomplete")
            put("Дублировать", "Duplicate")
            put("Перенести в…", "Move to…")
            put("Вернуть в работу", "Reopen")
            put("Отметить выполненной", "Complete")
            put("Свернуть инструменты", "Collapse tools")
            put("Дополнительные инструменты", "More tools")
            put("Закрыть карточку", "Close card")
            put("Серо-синий", "Slate")
            put("По умолчанию", "Reset to default")
            put("Для просмотра доски обновите NoteLS", "Update NoteLS to view this board")
        }
    }

    fun translate(language: UiLanguage, key: String, arguments: Array<out Any?> = emptyArray(), context: String? = null): String {
        val template = if (language == UiLanguage.ENGLISH) {
            (if (context == null) null else english["$context|$key"]) ?: english[key] ?: key
        } else key
        if (arguments.isEmpty()) return template
        // One pass: percent signs and placeholders inside a user argument remain literal.
        return buildString(template.length + 16) {
            var offset = 0
            while (offset < template.length) {
                if (template[offset] == '%') {
                    var end = offset + 1
                    while (end < template.length && template[end] in '0'..'9') end++
                    if (end > offset + 1 && end + 1 < template.length && template[end] == '$' && template[end + 1] == 's') {
                        val index = template.substring(offset + 1, end).toIntOrNull()?.minus(1)
                        if (index != null && index in arguments.indices) {
                            append(arguments[index].toString()); offset = end + 2; continue
                        }
                    }
                }
                append(template[offset]); offset++
            }
        }
    }
}
