## Этап94 закрыт — NoteLS1.10.68/code91

Внутри заметки есть видимое полотно для пальца/стилуса, явный режим рисования/прокрутки, чернила/толщина и регулируемая высота без растяжения штрихов. Незавершённый жест не сохраняется; отменяется при потере доступа/фокуса, preview, смене документа/ширины. Полотно исключает системные горизонтальные Back-области, изменение отступов отменяет pending input, фактические OS regions проверены на APK. Завершённые штрихи участвуют в общей ограниченной истории и атомарной parent/child/date транзакции. Drawing-only заметки сохраняются. Separate note_drawings не расширяет NoteEntity/list/widget загрузки. Room20→21, backup/sync/legacy omission/explicit clear/conflict/purge/access guards проверены. Будущие ограниченные payload read-only/byte-exact. Нет новых фоновых опросов/служб/wakelock.

Runtime/Signed source30967f688cf27abf5ddde221aa816b98e3e96b42. Full46212960903:1025/0fail/0ignored/all22new/lint0errors; API/ZIP/HTML/суммы классов/lintXML/exactRobolectric12SHA512 и4ComposePNG сверены независимо. Signed46214415877/artifact15290748674; APK SHA256a67f8ad9fbb160354138d4d76f2bcbca4783b411b135fd68d0938957e42aae30. ZIP/API/exact3unique/SUMS/README/source/package68code91/nondebug/min26target35/apksigner v2/v3/oneSigner/permanentpin/newDEX/actualRoom21:9entities/26DDL/identity0610c5e174dadda504b83c49ec634110 independentlyverified.

Свежий actualnative46215125991/job141197373492: ALLlegacy settingsARTGC/launcher/running/subtasks/dates/calendar10events/API28+35 плюс новое полотно. Реально введены synthetic finger/stylus MotionEvent с native tool/source и свежими nonce, проверены отмена без DB/date изменений, Undo/Redo, цвет, высота/сохранение координат, reopen/ordinaryprocessdeath/noopdates/parentidentity. Все raw JSON/XML/hostnonces/13rootuid0/Room21 сверены независимо;30 свежих оригинальных PNG осмотрены (16calendar+8drawing+6dates). Это эмуляторы, не измерение физического стилуса/телефона/батареи.

Установочный ZIP: https://github.com/grigorywork/NoteLS/actions/runs/46214415877/artifacts/15290748674
Доказательства: docs/note-canvas-1.10.68-verification.json. Следующий95: плавные анимации/выключатель/systemreduceMotion, затем96–97. После очереди отдельный рефакторинг с проверками, затем НОВЫЕ3actualactivehoursaudit→3hfixopt, оба0ms; implementation/refactoring/CIwait/idle/паузы/overlap исключены. Каждый этап full→Signed→independentAPK→freshnative→PNG до следующего. GHAonly/no localSDKGradle; подпись/Secret сохранить, без reset/clean/forcepush/дубликатов/externalmessages. Ниже история.

## Этап94 готов к полному CI; НЕ закрыт

Кандидат1.10.68/code91/Room21/data2/security3. Полотно внутри заметки, палец/стилус, явный режим рисования/прокрутки, высота без растяжения штрихов. Сохранение по завершённому штриху, ограниченные векторы в отдельной note_drawings, атомарные parent/child/dates/history, backup/sync/legacy/conflict/purge/access guards. Полотно учитывает горизонтальные системные Back-отступы; изменившиеся отступы отменяют pending input. Доказанный Android35 edge-back defect и отрицательные результаты сохранены. Никаких новых фоновых опросов/служб/wakelock.

Целевой CI46212093777 SUCCESS83/0fail/0ignored/all22new/lint0error. API/ZIP/HTML/суммы классов/lintXML/exact6Robolectric12SHA512 независимо сверены; все четыре свежих NativeCompose PNG осмотрены. Источник app/test/schema: e78fa142ebca4be5fd886e0ae7b88ca596ce5229. Схема21 экспортирована реальным Room processor черезGHA:9entities/identity0610c5e174dadda504b83c49ec634110/schemaSHAd659439889b91b9830ffa6c62e8d504d6194bd6322636d5d4bde50f8b65b0698. Это не доказательство нового releaseAPK.

Теперь normal FULL1025 ОЖИДАЕТСЯ, НЕpass до отчёта→autoSigned существующимSecret→независимыйAPK/actualRoom21→freshactualnative28+35 ALLlegacy+calendar10events/API+новыйdrawingfinger/syntheticstylus/cancel/resize/undo/reopen/processdeath→осмотр30PNG(16calendar+8drawing+6dates). Только после всего close94→95–97. Пока последний verifiedinstaller1.10.67/code90/Room20;93closed. Main/app/test/docs frozen до всех gates, диагностический --testsworkflow не сливать. Только доказанный harness script-only retry того жеAPK допустим без ослабления проверок/таймаутов.

После очереди отдельный рефакторинг с проверками, затем3 новых фактических активных часа аудита→3 часа исправлений/оптимизации. Оба0ms, исключатьimplementation/refactoring/CIwait/idle/паузы/overlap. Не останавливаться только ради CIwait. GHAonly/безlocalSDKGradle; подпись/Secret сохранить, без reset/clean/forcepush/дубликатов/externalmessages. Физический телефон/батарея/стилус не измерены. Ниже история.

## Android35: исправление границ системного жеста Back, новый target ожидается

На том же signed APK46208826376 диагностический запуск46211353693 воспроизвёл edge→interior→edge: палец x62 внутри системной полосы0..78px дважды закрывает редактор, x380 сохраняет один штрих. Полотно начинается на42px. Отрицательные PNG/XML/JSON/window reports сверены; proof в note-canvas-1.10.68-release-second.json.

Полотно получает только горизонтальные WindowInsets.systemGestures; системный Back не отключается. Регрессия проверяет левый/правый отступ, положительный UP и отмену pending при перемещении одинаковой ширины. Native probe сохраняет прежний near-edge ввод и требует фактические OS regions/границы полотна/сохранение редактора. После изменения продукта необходимы НОВЫЕ target83/22new → full1025 → Signed → independent Room21 APK → native28+35 → осмотр30PNG. Это ожидаемые числа, НЕpass. Последний installer67;94не закрыт.

## Этап94 готов к полному CI; НЕ закрыт

Кандидат1.10.68/code91/Room21/data2/security3. Полотно внутри заметки, палец/стилус, явный режим рисования/прокрутки, высота без растяжения штрихов. Сохранение по завершённому штриху, ограниченные векторы в отдельной note_drawings, атомарные parent/child/dates/history, backup/sync/legacy/conflict/purge/access guards. Никаких новых фоновых опросов/служб/wakelock.

Целевой CI46206451014 SUCCESS82/0fail/0ignored/all21new/lint0error. API/ZIP/HTML/суммы классов/lintXML/exact6Robolectric12SHA512 независимо сверены; все три свежих NativeCompose PNG осмотрены. Источник app/test/schema: 3f2fc24921f7e398cebae3ca5e64f9a3ce6a9d6b. Схема21 экспортирована реальным Room processor черезGHA:9entities/identity0610c5e174dadda504b83c49ec634110/schemaSHAd659439889b91b9830ffa6c62e8d504d6194bd6322636d5d4bde50f8b65b0698. Это не доказательство нового releaseAPK.

Теперь normal FULL1024 ОЖИДАЕТСЯ, НЕpass до отчёта→autoSigned существующимSecret→независимыйAPK/actualRoom21→freshactualnative28+35 ALLlegacy+calendar10events/API+новыйdrawingfinger/syntheticstylus/cancel/resize/undo/reopen/processdeath→осмотр16calendar+8drawingPNG. Только после всего close94→95–97. Пока последний verifiedinstaller1.10.67/code90/Room20;93closed. Main/app/test/docs frozen до всех gates, диагностический --testsworkflow не сливать. Только доказанный harness script-only retry того жеAPK допустим без ослабления проверок/таймаутов.

После очереди отдельный рефакторинг с проверками, затем3 новых фактических активных часа аудита→3 часа исправлений/оптимизации. Оба0ms, исключатьimplementation/refactoring/CIwait/idle/паузы/overlap. Не останавливаться только ради CIwait. GHAonly/безlocalSDKGradle; подпись/Secret сохранить, без reset/clean/forcepush/дубликатов/externalmessages. Физический телефон/батарея/стилус не измерены. Ниже история.

## Этап94 готов к полному CI; НЕ закрыт

Кандидат1.10.68/code91/Room21/data2/security3. Полотно внутри заметки, палец/стилус, явный режим рисования/прокрутки, высота без растяжения штрихов. Сохранение по завершённому штриху, ограниченные векторы в отдельной note_drawings, атомарные parent/child/dates/history, backup/sync/legacy/conflict/purge/access guards. Никаких новых фоновых опросов/служб/wakelock.

Целевой CI46203973163 SUCCESS78/0fail/0ignored/all21new/lint0error. API/ZIP/HTML/суммы классов/lintXML/exact6Robolectric12SHA512 независимо сверены; все три свежих NativeCompose PNG осмотрены. Источник app/test/schema: 109094f57b084ea8c846fbb48f60943d25e874c0. Схема21 экспортирована реальным Room processor черезGHA:9entities/identity0610c5e174dadda504b83c49ec634110/schemaSHAd659439889b91b9830ffa6c62e8d504d6194bd6322636d5d4bde50f8b65b0698. Это не доказательство нового releaseAPK.

Теперь normal FULL1024 ОЖИДАЕТСЯ, НЕpass до отчёта→autoSigned существующимSecret→независимыйAPK/actualRoom21→freshactualnative28+35 ALLlegacy+calendar10events/API+новыйdrawingfinger/syntheticstylus/cancel/resize/undo/reopen/processdeath→осмотр16calendar+8drawingPNG. Только после всего close94→95–97. Пока последний verifiedinstaller1.10.67/code90/Room20;93closed. Main/app/test/docs frozen до всех gates, диагностический --testsworkflow не сливать. Только доказанный harness script-only retry того жеAPK допустим без ослабления проверок/таймаутов.

После очереди отдельный рефакторинг с проверками, затем3 новых фактических активных часа аудита→3 часа исправлений/оптимизации. Оба0ms, исключатьimplementation/refactoring/CIwait/idle/паузы/overlap. Не останавливаться только ради CIwait. GHAonly/безlocalSDKGradle; подпись/Secret сохранить, без reset/clean/forcepush/дубликатов/externalmessages. Физический телефон/батарея/стилус не измерены. Ниже история.

# Этап94 — полотно внутри заметки (WIP)

Кандидат1.10.68/code91/Room21. НЕ установочный выпуск; целевая проверка75/0/0 прошла на53582c0f, после аудита готовится новый78/21new прогон. Последний проверенный выпуск1.10.67/code90, этап93 закрыт.

Добавлены ограниченные векторы и отдельная дочерняя таблица note_drawings, миграция20→21. Фактический экспорт схемы21 должен быть получен от Room processor через GitHub Actions; экспорт21 получен от GHA Room processor: identity0610c5e174dadda504b83c49ec634110, schemaSHA d659439889b91b9830ffa6c62e8d504d6194bd6322636d5d4bde50f8b65b0698. Обычные NoteEntity/list/widget запросы не загружают рисунки. Лимиты:256 штрихов,2048 точек на штрих/8000 всего,256KiB на документ/16MiB на хранилище. Будущие ограниченные payload остаются read-only и побайтово сохраняются.

Полотно расположено внутри редактора между заголовком и текстом, добавляется через «Вставить»→«Добавить рисунок». Высота добавляет место без растяжения штрихов. Режим рисования включается явно, чтобы можно было прокручивать запись. Палец/стилус обрабатываются pointer API; только завершённый UP передаёт штрих модели/истории/autosave. Отмена/потеря фокуса/preview/access/смена документа отменяет незавершённый жест. Физический стилус не проверялся.

Рисунок участвует в общей ограниченной истории, атомарном сохранении с родителем/датами, guard для drawing-only заметок, backup allowlist/предварительной валидации, sync nullable-legacy/explicit-empty semantics и конфликтных копиях. Soft delete сохраняет данные, purge и FK cascade удаляют. Доступ/identity перепроверяются перед SQL commit. Никаких фоновых опросов/служб/wakelock или DB-записи каждой точки.

Первые18 новых случаев прошли в target2:75/0/0/lint0, build9m39s, APK debug не установочный. После аудита добавлены ещё3 случая: поворот/нестандартная высота, удалённый блокнот и SQL-откат восстановления. Новый21new/78total прогон ожидается, не pass. Рисунок/гестуры отменяются при смене ширины. Для крупного английского шрифта добавлен отдельный снимок элементов управления; прежний снимок показывал только прокрученное полотно. Все58 host-Python guards прошли; actual release Android ещё не запускался. Следом целевой CI, фактический schema export, аудит, native release probe94, normal full→Signed прежним Secret→независимый APK/Room21→свежие native28/35 и осмотр PNG. Следующий95 начинать только после полного закрытия94.

После94–97 выполнить отдельный рефакторинг с проверками, затем новые3 фактических активных часа аудита→3 часа исправлений/оптимизации. Оба счётчика0ms; implementation/refactoring/CIwait/idle исключены.
