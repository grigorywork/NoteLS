## Target3 чистый; последний followup — переключение поиска и диктовки

CI46243281915/job141284675354SUCCESS90/0fail/0ignored/all14new/lint0errors29warnings3info/build10m41s. Artifact15303690610ZIP295952SHA92891c298f8dd8a69bc841124841ee252c789b392cebcfe7b8104d5a06a87c9c independentlyAPI/HTML/all16classsum/actual14names/runtime12SHA512/lintXML checked.2freshoriginalPNG снова осмотрены.113host+Java35helpercompiled ACTUALPASS. Test cleanup join/barrier прошёл, отрицательныйtarget2 сохранён. Это доказательствоC5ca/DA8036, НЕ следующего изменённого source.

Sourceaudit обнаружил неатомарное переключение с диктовки: отмена старого распознавателя откладывалась до Compose effect; обратный переход оставлял поиск открытым. Не заявляем наблюдение этого на APK. Подготовлен synchronous onFind: скрытьvoice/очиститьpendingfocus/cancelrecognizer до открытияfind; onFinal/startVoice отвергают find-open, открытиеvoice закрываетfind. НовыйNativeCompose/Robolectric тест вызывает РЕАЛЬНЫЙ production OnClick и поздний ShadowSpeechRecognizer result в ОДНОМ UI-turn доeffects; проверяет immediate destruction/no text/history change и обратный переход/очисткуquery. Реальное распознавание/сетевые/платные вызовы НЕисполняются.

Теперь15 новых cases, target104(90+11Voice+3Audio) ожидаетсяНЕpass, full1056 ожидаетсяНЕpass. В release native добавлены rawXML обеих сменпанелей без запускамикрофона; общий64PNG/19root count сохраняется. Полный код/тесты/подпись/Native71 ещё не подтверждены.

## Первый target прошёл; после source-audit подготовлен повтор

CI46241187024/job141278120265SUCCESS90/0fail/0ignored/all14new/lint0errors30warnings3info/build10m18s наac05d9d4636c59e4537d7e0fbd990a5deecdde84 (diagnosticafc0da927afef1a685d75219034349d2d89028dd). Artifact15302302441 ZIP296482 SHA79a6929418e1dc71f6eeeda9511c53cf147b8c62c8d7fca4cce76fe2be12b10e independentlyAPI/HTML/allclasssum/actual14case names/lintXML/exact12runtimeSHA512 checked. Оба новых originalPNG осмотрены (RU320+fakeIME,EN1.6), manifest hashbound. Это НЕ full/Signed/native97 и НЕ доказательство следующей изменённой версии.

Source-audit нашёл повторное форматирование всего документа на каждый запрос/регистр. Подготовлено разделение document-render и query-matcher effects: immutable document key/cache, отдельный worker cache и немедленный guard старых результатов сохранены. Это вывод по коду, не измерение скорости устройства. Усилена существующая EN NativeCompose проверка заменой запроса NEEDLE после переключения регистра;14 новых cases сохраняются. Единственное новое lint ModifierParameter исправлено перестановкой private PreviewBlock optional modifier без suppression/baseline. Нужен freshtarget90→normalfull1055, обаожидаютсяНЕpass.

Новый actual-release helper на публичном AccessibilityNodeInfo character-location API и UiAutomation prepared: selected glyph/focus/actualIMEwindow + same-nonceXMLPNG,7переходов/регистр/цикл, clear/ONSTOP/samePID/resume/ordinarydeath/exactDBallfields. Python113host checks0fail иPython/YAML/shell syntax пройдены; Java97компиляция/native97 ЕЩЁНЕисполнялись. Нужны ALL96legacy+NEW97 API28+35/19rootstates/64freshoriginalPNG, независимая сверкаraw иручнойосмотр. Ни один syntax/host результат не является Android pass.

# Этап97 — поиск по основному тексту открытой заметки

Кандидат1.10.71/code94/Room21/data2/security3. Реализация и14 новых тестов подготовлены; ни компиляция, ни тесты, ни native97 ещё НЕ подтверждены. Main и installer остаются verified1.10.70/code93. Room/schema/подпись не меняются.

«Действия → Найти в тексте»: временный запрос, подсветка видимого основного текста, счётчик/предыдущее/следующее с циклическим переходом, переключатель регистра Aa. Заголовок, вложения, рисунки, таблицы и подзадачи не входят в область поиска. В предпросмотре скрытые выполненные строки не участвуют. Переход прокручивает первый символ совпадения без изменения selection/typinggroup/formatting/history/DB/dates и сохраняет фокус запроса/IME.

Буквальный Unicode code-point KMP с UTF16 диапазонами, простой Unicode case без нормализации/многосимвольных замен (ß не равно ss), максимум256 codepoints в запросе и1000 сохранённых совпадений;1000+ означает, что найдены дополнительные. Фоновый cancellable Dispatchers.Default job на событие, проверка отмены каждые512 codepoints; нет polling/service/tick. Отдельный transformation cache на worker, сохранены style/paragraph/source-line annotations/offsetmapping/checkbox hit mapping.

Запрос не SavedState/DB/sync; результат связан с identity/source/format/preview/query/generation, устаревший результат скрывается в той же композиции до выполнения cancellation effect. Fresh committed identity/access/notebook/session guard, ON_STOP/access/identity/closing закрывают поиск; pending drawing gesture отключается при поиске. Включение голосового ввода/модалей не должно оставлять конкурирующий ввод.

Написаны7core Unicode/literal/case/UTF16/caps/cancel/large/paragraph tests,3render/state tests (annotations/styles/stale/nav/clear),4NativeCompose+Room actualscreen tests (RU320+IME/nextprevwrap/selectedglyph/exactDBdate/history;EN1.6;previewcheckbox;protectedrevocation). EXPECTED full1055, не pass. Целевые selectors включают все14new и прежние editor/history/privacy/dates/форматирование. До полной цепочки target/audit→normalFULL→autoSigned→independentAPK→freshALLlegacy+native97API28+35→осмотрPNG этап97 НЕ закрывать.

Нужны sourceaudit и реальные результаты GHA; никаких localSDK/Gradle. После97 рефакторинг с gates, затем НОВЫЕ3 активных часа аудита→3ч исправлений/оптимизации, оба0ms.
