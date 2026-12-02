# Продолжение работы над NoteLS

## Windows x64 1.10.79 · 2 декабря 2026

Фирменная иконка NoteLS отображается в заголовке окна. Проверены переносимая версия и прямая установка поверх 1.10.78 с сохранением доски. Прошли все 27 тестов Windows, перенос мышью, сохранение из редактора и настройка анимаций. [MSI](https://github.com/grigorywork/NoteLS/actions/runs/46935250228/artifacts/15637491963) · [Переносимая сборка](https://github.com/grigorywork/NoteLS/actions/runs/46935250228/artifacts/15637516881) · [Снимки и тесты](https://github.com/grigorywork/NoteLS/actions/runs/46935250228/artifacts/15637183838)

Обмен 170 длинными заметками в каждом направлении повторно проверен на подписанном Android 1.10.78 и ядре Windows 1.10.79 на Linux JVM. Проверка SQLite и сравнение текста после повторного открытия прошли на обоих API. [Android 9](https://github.com/grigorywork/NoteLS/actions/runs/46937033079/artifacts/15637239661) · [Android 15](https://github.com/grigorywork/NoteLS/actions/runs/46938448503/artifacts/15638956705)

## Android 1.10.78 · 2 декабря 2026

Продолжать из `main` репозитория `grigorywork/NoteLS`. Выпущен подписанный APK версии 1.10.78, код 99, Room 23. Все 1 353 теста прошли. На Android 9 и 15 проверены доска, редактор, настройки, напоминания, защита записей и виджеты. Обновление с 1.10.75 на Android 15 сохранило заметку и выбранную тему. [APK в ZIP](https://github.com/grigorywork/NoteLS/actions/runs/46927348312/artifacts/15632334413) · [Обновление](https://github.com/grigorywork/NoteLS/actions/runs/46927348312/artifacts/15633916067) · [Основной прогон](https://github.com/grigorywork/NoteLS/actions/runs/46929798520/artifacts/15634750456) · [Дополнительный прогон](https://github.com/grigorywork/NoteLS/actions/runs/46933613541/artifacts/15636363571)

Android и Windows 1.10.78 делят большие зашифрованные изменения на порции. На Android 9 и 15 передано по 170 заметок размером 200 000 байт в каждом направлении. Повторное открытие подтвердило сохранность текста и встречной заметки. Проверка использовала подписанный APK и ядро Windows 1.10.78 на Linux JVM. Обмен с Android 1.10.75 использует прежний формат. [Android 9](https://github.com/grigorywork/NoteLS/actions/runs/46934214398/artifacts/15636044298) · [Android 15](https://github.com/grigorywork/NoteLS/actions/runs/46934214398/artifacts/15635217261)

Завершены три активных часа аудита и три активных часа оптимизации. В проверке запросов аналитики прежняя и новая версии вернули одинаковые результаты в 8,7 млн сравнений. Параллельная нагрузочная проверка Windows завершила 55 082 зашифрованных обмена и 27 541 повторное открытие библиотеки. [Журнал проверок](notels-distribution-2026-12-02-verification.json)

Формат доски по-прежнему ограничивает размер записи объекта 256 КиБ. Очень большая очередь или результат слияния могут превысить этот лимит. При воспроизведении на Windows 1.10.77 отклонённое добавление сохранило исходные заметки и назначения после перезапуска.

## Windows x64 1.10.78 · 2 декабря 2026

Проверенная сборка с исходника `7e2308ca60ff74bba26857a0f16cc350996f1de3`. Прошли 27 тестов, установка поверх 1.10.77, перенос задач мышью и обмен с подписанным Android 1.10.75. Архивы примерно на 9,1 МиБ меньше. [Инструкция](notels-windows.md) · [MSI](https://github.com/grigorywork/NoteLS/actions/runs/46920139648/artifacts/15627282604) · [Переносимая сборка](https://github.com/grigorywork/NoteLS/actions/runs/46920139648/artifacts/15627262725)

## Windows x64 1.10.77 · 2 декабря 2026

Готовая сборка выполнена из ветки `codex/notels-windows-parity`, исходник `dfce424de2c4e84881792ef6b51717c131a46867`. Проверены перетаскивание и прокрутка доски, сохранение из редактора, настройка анимаций и открытие библиотек Windows 1.10.75 и 1.10.76. Подписанный Android 1.10.75 получил задачу через автоматически возобновлённый сеанс. [Инструкция](notels-windows.md) · [MSI](https://github.com/grigorywork/NoteLS/actions/runs/46889220601/artifacts/15609250228) · [Переносимая сборка](https://github.com/grigorywork/NoteLS/actions/runs/46889220601/artifacts/15609015446).

## Предыдущий выпуск Windows x64 1.10.75

Продолжать из `main` репозитория `grigorywork/NoteLS`. Windows-порт завершён, проверенная сборка сделана с коммита `b23d6ab`. Рабочий сценарий проходит через блокнот «Работа», объект и его доску. Доступны перестановка задач в очереди, свои шаблоны, ввод сведений по этапам, заметки и календарь. Шаблоны и аналитика находятся в меню ⋮ доски.

На Windows Server 2022 прошли 20 тестов, запуск переносимого варианта и открытие той же базы после установки MSI. Обмен с подписанным Android 1.10.75 проверен отдельно на Android 15 с ядром Windows-сборки на Linux. Завершены час аудита и час исправлений. В Windows обмен запускается вручную. Установщик выпущен без цифровой подписи. [Инструкция и результаты проверок](notels-windows.md) · [MSI в ZIP](https://github.com/grigorywork/NoteLS/actions/runs/46764207547/artifacts/15550250269) · [Переносимая сборка](https://github.com/grigorywork/NoteLS/actions/runs/46764207547/artifacts/15550295289)

## Android 1.10.75

В рабочем блокноте можно включить режим «Объекты», распределить задачи, открыть список или доску конкретного объекта. Для очереди есть ручка перестановки и отмена. В меню ⋮ на доске находятся шаблоны и аналитика. Добавлены «Документы», свои шаблоны и ручные сведения по этапам. Боковое меню стало компактнее. [Инструкция и журнал](notels-1.10.75-implementation.md)

NoteLS 1.10.75 выпущен. Прошли все 1 350 тестов и проверки подписанного APK на эмуляторах Android 9 и 15. Установка поверх 1.10.74 сохранила тестовую заметку, тему и обычную доску. Версия 1.10.75 зафиксирована как база следующего обновления. [Скачать подписанный APK в ZIP](https://github.com/grigorywork/NoteLS/actions/runs/46700969250/artifacts/15517419030) · [Результат обновления](https://github.com/grigorywork/NoteLS/actions/runs/46700969250/artifacts/15516797963)

## Выпущенная база 1.10.74

NoteLS 1.10.74 выпущен. Редактор, настройки, оба Android-виджета и доска готовы. Завершены рефакторинг, два часа активного аудита и два часа активной оптимизации. Прошли все 1324 теста и проверки подписанного APK на эмуляторах Android 9 и 15. [Скачать обновление](https://github.com/grigorywork/NoteLS/actions/runs/46593645143/artifacts/15459933741) [Журнал реализации](notels-1.10.74-implementation.md) [Состояние этапа](object-boards-1.10.74-state.json)

В доску можно перейти с главной и из обычного блокнота. Есть выбор и сравнение блокнотов, перенос пальцем и мышью, «Выполненные», два отсчёта задачи и полный редактор в карточке. Утверждены пять состояний макета. [Обзор](object-boards-1.10.74-mockups.html?state=overview) · [Меню карточки](object-boards-1.10.74-mockups.html?state=actions) · [Редактор](object-boards-1.10.74-mockups.html?state=editor) · [Цвет колонки](object-boards-1.10.74-mockups.html?state=column) · [Цвет заметки](object-boards-1.10.74-mockups.html?state=note)

## Исходная передача

Дальше сохранена историческая передача к версии 1.10.74. Для работы с режимом «Объекты» и шаблонами в версии 1.10.75 используйте инструкцию в начале файла. [План первого этапа](object-boards-1.10.74-plan.md)

## Что нужно пользователю

- **Сделать настоящую доску, НЕ шаблоны.** Режим отдельного блокнота как проект Todoist; не общая доска всех задач.
- Много рабочих объектов. Пример, полученный от пользователя: «школа. улица юбилейная 3». Использовать как пример «Школа · Юбилейная, 3», не создавать реальные записи автоматически.
- Задачи: аксонометрия, реестр, акт, объём подсистемы, сканирование паспортов; раздел/карточка может быть «На подписи». Это названия обычных задач и колонок, не поручение добавлять OCR, расчёт инженерных объёмов или генераторы актов.
- Создание и явное назначение/перенос задач в выбранный объект, свои колонки и порядок, перенос карточек, существующие подзадачи/редактор/checkbox/таймеры.
- Существующее оформление NoteLS, минимум текста, короткие заголовки/иконки/меню. Не делать шаблоны, автоматически заполненные проекты или обязательную схему стадий.
- Сразу учитывать будущий Windows-порт и синхронизацию ПК↔телефон: общее переносимое ядро, стабильные UUID, офлайн-правки, независимое объединение разных элементов, deterministic same-item conflict handling, tombstones, совместимость со старым peer. Windows-клиент ещё не реализован.
- Пять согласованных состояний доски доступны в макетах выше. Сценарии реализованы в рабочей версии.
- Пользователь разрешил автономную реализацию и проверки; краткие ответы по-русски, без повторных вопросов/подтверждений. Не запускать subagents/дублирующих исполнителей/automation и не отправлять внешние сообщения/GitHub comments.

## Реальное состояние на передаче

Репозиторий `/workspace/NoteLS`, GitHub `grigorywork/NoteLS`. Локальная ветка `codex/object-boards-1.10.74` создана от CLOSED `861ac3fd8b18ef696e6d0e8727f5dfad4fb6e345`. До передачи добавлены только документы нового плана и состояния; **product/app/test/schema/workflow не менялись, доска ещё не реализована**. Новых тестов/макетов/сборок/APK/CI для74 нет. Перед любым действием проверить фактические refs, status, процессы и Actions; не считать данные передачи заменой проверки.

Текущий план: **один новый этап98, пять частей**: (1) варианты UI; (2) переносимые данные/синхронизация; (3) объекты и назначение задач; (4) доска/колонки/карточки; (5) проверки/выпуск. Кандидат1.10.74/code97, Room22 — лишь проектное ожидание, не существующая схема. Подробности: `docs/object-boards-1.10.74-plan.md`, статус: `docs/object-boards-1.10.74-state.json`.

## Исследованные точки реализации

- `data/local/entity/NotebookEntity.kt`: объект можно сделать явно включённой доской обычного блокнота; Diary отдельно. Старые блокноты/записи не переопределять и не перераспределять.
- Рассматривается отдельная таблица board metadata с FK notebookId, без нового поля в30-полевом NoteEntity и без переписывания безопасных fragments SQL. Решение пока НЕ реализовано и требует проверки. UUID блокнота/колонки/заметки на wire, числовой Room id только локальный.
- Переносимое Kotlin-ядро без Android/Room/Context/Compose/Java API: модели колонок/размещений, порядок, команды, проверка и merge. Отдельный Android storage adapter. Не использовать whole-document LWW, теряющий разные офлайн-правки.
- `sync/protocol/Messages.kt`: NotebookDto можно расширить optional board wrapper; отсутствие у старого peer не означает удалить локальную доску. `RoomSyncDataSource.kt`: merge board metadata независимо от outer notebook timestamp и захват в общем snapshot ограниченным bulk query, без N+1; `SyncLimits.kt`: проверка до TX. Неизвестные будущие версии сохранять byte-exact/read-only.
- `data/local/AppDatabase.kt`: сейчас version21/9entities; новая миграция и schema только из реального GHA processor. `data/backup/BackupManager.kt`: allowlist/FK order, staged migrations/validation до live restore; добавить board invalidation без polling.
- `ui/screens/NotesListScreen.kt`, `ui/notes/NotesViewModel.kt`, `ui/home/NotesDrawer.kt`, `HomeNotebookDialogs.kt`: текущие notebook routes/создание/доступ можно использовать. Board view только для явно выбранного notebook, AllNotes остаётся агрегатом. `notes/NotebookTarget.kt` уже проверяет id/syncId/notdeleted/Diary/session; retained callbacks требуют повторной свежей проверки перед TX.
- `data/local/model/NoteListEntry.kt`: NoteCardEntry — безопасная ограниченная проекция для карточек. Не тащить целые большие тела/пароли в board UI и не делать отдельный запрос на карточку.
- Completion/архив/таймеры остаются прежними; произвольное имя колонки не меняет isCompleted автоматически. Перемещение внутри доски не меняет текст/дедлайн/дату заметки. Перенос в другой объект только явно с проверкой обеих сторон в TX.
- `i18n/UiCatalog.kt` поддерживает позиционные `%1$s`, не `%d`. UI RU/EN, 320dp/largefont/IME, touch targets44–48dp, lazy visible columns/cards. Никакого постоянного polling/service/wakelock.

## Обязательные ограничения и проверки

Читать свежий AGENTS и соответствующие исходники полностью перед правкой. **Не компилировать Android/Kotlin/Gradle локально, только GHA.** Host Python/source/syntax разрешены. Один Gradle/dispatch; app/test заморожены при target, main/app/test/docs при normalFULL→Signed→native. Temporary --tests workflow не сливать в main. Новая product change требует новой полной цепочки; старые73 proof не доказывают74.

Сохранять доступ/UUID/session/fresh parent/Diary, защиту приватных меню/drag callbacks и синхронное скрытие при lock/ONSTOP; backup AEAD/validation/unknownfuture/raw/typed data. Сохранять <=12 actualREAD inclWITH, ONE consistent drawing JOIN, hashes outsideTX,5s writer, большие/NUL/supplementary данные без усечения или увеличения CursorWindow/querycap. Значимые регрессии core merge/order/tombstone/offline, миграция со старой21, backup/sync/legacy omission, fresh ownership/revocation, Compose и native жесты/меню.

Подпись только существующим `NOTELS_SIGNING_MATERIAL`; pin `c94bdfcf4d5a4ce0cfa51809707bf94f9034b1a1a47cd89a2a13e9577845661c`. Ключи/secret/bootstrap/login не менять и не запрашивать. Четыре AI/ключи/archive сохранять, реальные/платные AI вызовы не делать. No reset/clean/forcepush/lost tree. Свежие leases/force:false; completed mutation helpers не переигрывать.

После реализации: focused target/lint/assemble и аудит → normal FULL без --tests → существующий autoSigned same source/Secret → независимый NEW APK/schema/signature/DEX/resources → свежие API28+35 все прежние/relevant guards плюс board сценарии → фактически осмотреть все требуемые оригинальные PNG того же архива → docs/release. Не выдавать expected за pass или концепты за реальные screenshots.

## Закрытая база — не начинать заново

Версия1.10.73/code96/Room21/data2/security3 закрыта в861ac. ALL87–97/refactor/audit/fixopt закрыты. FULL46390506607:1294/0/0/282/lint0; Signed46394256051/art15365709533; APK SHA25633f5855f9d27f6fba39f6c767975c50d727c2f79b52308af98f02c7fb04c47d6; свежие33native roots/138original manual views завершены. Proof `docs/postqueue-fixes-1.10.73-verification.json`. Installer: https://github.com/grigorywork/NoteLS/actions/runs/46394256051/artifacts/15365709533

Старые audit/optimization clocks закрыты, не открывать/не дописывать для нового этапа. Все прежние scratch save/target/ready/dispatch/close helpers stale/executed. Automation77f6 и fallback071fe выключены, не возобновлять. Исторические pending указания под заголовками закрытия в AGENTS/NEXT/CODEX относятся к прошлой работе.
