# Этап97 — поиск по основному тексту открытой заметки

Кандидат1.10.71/code94/Room21/data2/security3. Реализация и14 новых тестов подготовлены; ни компиляция, ни тесты, ни native97 ещё НЕ подтверждены. Main и installer остаются verified1.10.70/code93. Room/schema/подпись не меняются.

«Действия → Найти в тексте»: временный запрос, подсветка видимого основного текста, счётчик/предыдущее/следующее с циклическим переходом, переключатель регистра Aa. Заголовок, вложения, рисунки, таблицы и подзадачи не входят в область поиска. В предпросмотре скрытые выполненные строки не участвуют. Переход прокручивает первый символ совпадения без изменения selection/typinggroup/formatting/history/DB/dates и сохраняет фокус запроса/IME.

Буквальный Unicode code-point KMP с UTF16 диапазонами, простой Unicode case без нормализации/многосимвольных замен (ß не равно ss), максимум256 codepoints в запросе и1000 сохранённых совпадений;1000+ означает, что найдены дополнительные. Фоновый cancellable Dispatchers.Default job на событие, проверка отмены каждые512 codepoints; нет polling/service/tick. Отдельный transformation cache на worker, сохранены style/paragraph/source-line annotations/offsetmapping/checkbox hit mapping.

Запрос не SavedState/DB/sync; результат связан с identity/source/format/preview/query/generation, устаревший результат скрывается в той же композиции до выполнения cancellation effect. Fresh committed identity/access/notebook/session guard, ON_STOP/access/identity/closing закрывают поиск; pending drawing gesture отключается при поиске. Включение голосового ввода/модалей не должно оставлять конкурирующий ввод.

Написаны7core Unicode/literal/case/UTF16/caps/cancel/large/paragraph tests,3render/state tests (annotations/styles/stale/nav/clear),4NativeCompose+Room actualscreen tests (RU320+IME/nextprevwrap/selectedglyph/exactDBdate/history;EN1.6;previewcheckbox;protectedrevocation). EXPECTED full1055, не pass. Целевые selectors включают все14new и прежние editor/history/privacy/dates/форматирование. До полной цепочки target/audit→normalFULL→autoSigned→independentAPK→freshALLlegacy+native97API28+35→осмотрPNG этап97 НЕ закрывать.

Нужны sourceaudit и реальные результаты GHA; никаких localSDK/Gradle. После97 рефакторинг с gates, затем НОВЫЕ3 активных часа аудита→3ч исправлений/оптимизации, оба0ms.
