## Актуально30ноября2026 — новое поручение: доски объектов

Версия1.10.73 и прежние87–97/refactor/audit/fixopt полностью закрыты. Новый этап98/кандидат1.10.74: реализовать рабочую доску отдельного блокнота/объекта, без шаблонов, с минимумом текста, с учётом Windows и будущей синхронизации ПК↔телефон. Пример объекта: «Школа · Юбилейная, 3».

Последнее прямое поручение пользователя: **«Перейди в другой чат»**. Оно заменяет исторический запрет переноса ниже. Передача: **[docs/OBJECT-BOARDS-NEXT-CHAT.md](docs/OBJECT-BOARDS-NEXT-CHAT.md)** (из docs читать OBJECT-BOARDS-NEXT-CHAT.md). Инструмент создания/переноса чата недоступен; новый чат/исполнитель не запущен. Только документы плана/состояния/передачи, product implementation ещё не начата; старые clocks и выключенные automation не продолжать. Локальная ветка `codex/object-boards-1.10.74` от861ac; проверить актуальные refs/status/CI перед продолжением. Далее исторические отчёты закрытой работы.

## Исправления и оптимизация завершены — 1.10.73/code96/Room21

Этапы87–97, рефакторинг, новый аудит и исправления закрыты. Проверены20областей исправлений с ограничениями измеренного scope в acceptance matrix. Runtime `232c27fd7862bd9adbd913364d252519e9a09f0e`; FULL46390506607:1294/0/0/282классов/lint0. Новый Signed46394256051/artifact15365709533: постояннаяподпись, Room21, новыйDEX и compiledresources независимо проверены. Свежие primary+critical Android28/35:33qemu+uid0roots, все138оригинальныхPNG осмотрены и привязаны к тем же архивам. APK SHA256 `33f5855f9d27f6fba39f6c767975c50d727c2f79b52308af98f02c7fb04c47d6`.

Аудит: 10805756actualACTIVEms; исправления/оптимизация: 16254287actualACTIVEms. ОжиданияCI/сети/idle/неизвестные хвосты не засчитаны. Scratch журнал согласован с сохранённым canonical prefix только после всех проверок.

Installer: https://github.com/grigorywork/NoteLS/actions/runs/46394256051/artifacts/15365709533
Proof: docs/postqueue-fixes-1.10.73-verification.json. Полная история аудита/negativeproofs сохранена. Это эмуляторы; физический телефон, батарея, framepacing, физическийстилус и естественнаяполночь не измерены. LegacyQuickUILoading unique cause остаётся неклассифицированной; свежие proper192 и FULL1294 сохранили исходные assertions/deadlines; прежние269случаев включены в полный прогон.


## Постоянные ограничения и прежний контекст

Аудитзакрыт 2026-11-29T21:38:33.504169+00:00:10805756actualACTIVEms/147интервалов,20подтверждённыхНЕисправленныхпроблем. Далее3активныхчасаисправлений/оптимизацииздесь; текущийopt0. Итог docs/audits/postqueue-2026-11-29-summary.md; точныеproofs/ограничения/ledgerобязательны.

Актуальное прямое уточнение пользователя 2026-11-29T21:27:47.719208+00:00: «Ок не переносить», «Закончшь тут но работай автономно», «Запустишь все без моего вмешательства». **Переход в другой чат ОТМЕНЁН.** Закончить3активныхчасааудита и затем выполнить3активныхчасаисправлений/оптимизации В ЭТОМ ЖЕ ЧАТЕ автономно, без подтверждений между шагами. Ниже прежние указания anotherchat/newchat исторические и заменены этим уточнением. Новыхчатов/исполнителей/automation не создавать.

# Правила работы с NoteLS

## Текущее поручение

Этапы87–97 и рефакторинг закрыты. Продолжать разрешённую пользователем очередь: НОВЫЕ3активныхчасааудита →3активныхчасаисправленийиоптимизации. Не завершать ход только ради ожидания CI. Текущие счётчики и закрытые UTC интервалы — в ledger; implementation/refactoring/CI wait/idle/паузы/overlap исключать. Журнал времени — `docs/post-queue-2026-11-27-state.json`.

Последний проверенный installer: 1.10.72/code95/Room21/data2/security3. Свежая точка продолжения — `docs/NEXT-CHAT.md`, техническая передача — `docs/CODEX-HANDOFF.md`, текущая работа — `docs/editor-maintenance-1.10.72.md`. Рефакторинг1.10.72 закрыт, далее новые3активныхчасааудита→3часаисправлений/оптимизации; актуальные счётчики — в ledger. Старые этапы не повторять.

## Работа и сохранность

- Основной репозиторий `grigorywork/NoteLS`, рабочая копия `/workspace/NoteLS`. Проверять реальные GitHub refs/tree/активные Actions и локальные изменения перед продолжением; старый checkpoint не заменяет свежий статус.
- Читать текущие NEXT-CHAT/CODEX-HANDOFF, `docs/requests-2026-11-27.md`, ledger и конец `agent.md`; исторический контекст `ПЕРЕДАЧА-ПРОЕКТА.md` не отменяет новых поручений/подписи/ограничений сборки.
- Пользователь разрешил автономную реализацию/аудит/исправления/проверки/сохранение в GitHub без повторных вопросов. Общаться кратко по-русски; user timezone Europe/Moscow, evidence UTC.
- Не создавать subagents, второго исполнителя, дублирующую automation/CI. Единственная automation продолжения `Automation_77f6cdf246d081919e70dc96758fc6e9`; обновлять её на настоящем прерывании. Старый fallback `Automation_071fe34793b881919672b7f4cf8dca94` выключен.
- Исходный чат durable/6af8f9a9-0620-8191-98f9-a99f3829107e ранее idle/interrupted; если появились признаки живой работы, не конкурировать. Metadata ранее зависал — не reset/restart/бесконечные retries.
- Нельзя reset/clean/forcepush/терять чужое дерево или main-only handoffs. Проверять процессы/markers после переподключения; исполненные mutation helpers с устаревшими leases НЕ запускать повторно.
- Предпочитать GitHub tools для metadata/log/artifacts; `docs/maintenance-tools/repo_api.py` для неподдерживаемых операций, только force=false и свежая lease. Не отправлять GitHub comments/внешние сообщения без отдельного поручения.
- Каждый законченный этап/рефакторинг: аудит изменения, исправления, подходящие регрессии/lint/сборка, журнал и GitHub; следующий этап только после полного закрытия текущего.

## Сборка и доказательства

- **Локальные SDK/Gradle builds/компиляция запрещены; только GitHub Actions.** Host Python tests/syntax разрешены. Google build-tools35 в scratch — ТОЛЬКО независимая APK inspection, не локальная сборка.
- Не два Gradle/dispatch одновременно. App/test заморожены при живом target; main/app/test/docs заморожены от normal FULL через Signed до actual native. Diagnostic workflow с `--tests` НИКОГДА не сливать в main; обычный android.yml должен остаться полным.
- После приложения: target/lint/assemble + аудит → normal FULL → существующий auto Signed с тем же Secret/source → независимая APK проверка → свежий actual minified release-GC API28+35 со ВСЕМИ legacy/relevant guards → осмотр оригинальных PNG → закрытие.
- Не объявлять expected count/pass/actual Android по синтаксису, Java compile или старому APK. Реальная product change требует новой полной цепочки. Только доказанный harness defect допускает script-only retry ТОГО ЖЕ APK без ослабления assertions/увеличения UI/native/report deadlines/лишнего rebuild/resign.
- Независимая проверка: ZIP API size/digest/exact3 unique/APK+README+SUMS/source/package/version/nondebug/min26target35/actual apksigner v2v3/oneSigner/pin/newDEX/compiled resources/actual Room. Старый `verify_artifacts.py` с Room18 не доказывает Room21.
- Room21: 9 entities/26 compiled DDL, identity `0610c5e174dadda504b83c49ec634110`, schema SHA256 `d659439889b91b9830ffa6c62e8d504d6194bd6322636d5d4bde50f8b65b0698`. Экспорт схемы только настоящий processor GHA; identity не выдумывать.
- Сохранять negative proofs/проваленные прогоны; не выдавать найденную отдельную гонку за единственную причину другого необъяснённого сбоя. Свежие PNG/hashmanifest должны быть связаны с тем же archive; truncated output не считается осмотром. Success ZIP без raw SQLite fixtures.
- Current native baseline: ALL97/19 actual qemu+uid0 roots/64 fresh original PNG (16 calendar+8 drawing+6 dates+4 motion+10 icons+20 find). Нельзя заменить новой проверкой старые guards.
- Физический телефон/батарея/стилус/framepacing/pinned shortcut creation не измерены. Синтетический emulator stylus не физическое измерение; JUnit resize не actual APK resize.
- Выдавать клиенту HTTPS artifact/свежую OAI ZIP ссылку, не локальный путь APK; OAI URL истекает через 5 минут, скачать/проверить сразу и не коммитить bearer URL.

## Подпись и приватность

- Единственный постоянный Secret `NOTELS_SIGNING_MATERIAL`, сертификат SHA256 `c94bdfcf4d5a4ce0cfa51809707bf94f9034b1a1a47cd89a2a13e9577845661c`, pin `.github/signing-certificate.sha256`. Не заменять/генерировать/bootstrap/запрашивать ключи, пароль или owner login. Secrets403 не означает потерю ключа. Private material не выводить/не коммитить/не прикладывать к архивам.
- Debug APK NOT-UPDATE. Историческая подпись до15 ноября2026 не текущая; будущие обновления подписывать тем же постоянным ключом.
- Перед выгрузкой подписанного APK обязательна установка поверх последнего проверенного выпуска на Android 15 с проверкой заметки и настройки. После закрытия выпуска добавлять его код версии, исходный коммит, идентификаторы подписанного прогона и артефакта, SHA-256 APK в `.github/upgrade-baselines.json`. Если архив истёк, для проверки использовать сборку с зафиксированного коммита и постоянной подписью.
- Сохранять 4 существующие AI модели/ключи/default-off/явный send; новые AI/платные вызовы/исторический этап68/iPhone не начинать. Будущие versionName1.10.68+ не запрещены этим историческим исключением.
- Сохранять protection/session/UUID/fresh parent/notebook/diary guards и отсутствие приватных текстов в логах/уведомлениях/старых композициях. Backup allowlists/AEAD/restore-before-live validation/sync identity/conflicts/purge не ослаблять.

## UI и поведение

- Compose/Material Design3, стандартные компоненты, RU/EN, 320dp/крупный шрифт/IME, аккуратная сетка и доступные 44–48dp touch targets. Платформенную логику по возможности изолировать за интерфейсами для будущего KMP.
- Сохранять утверждённое оформление редактора, отдельную таблицу/UndoRedo/форматирование/списки/задачи/даты/footer/единый IME inset. Пароль только в меню списка, не возвращать в редактор.
- Заметки/задачи из блокнота остаются в нём; AllNotes — агрегат. Не перераспределять старые общие записи и не менять существующий archiveCompletedTasks без запроса.
- Рисунки: отдельный bounded note_drawings/atomic parent-child-date/история50 и2MiB/unknown future byte-exact/backup/sync/LEFT JOIN <=12SELECT/hashoutsideTx/5s writer; save по завершённому stroke, не каждому point. Сохранять systemBack insets и отмену pending gesture.
- Анимации: existing framework MotionDurationScale/current-entry privacy/None outgoing/private instant/finite public140ms/off+system0 snap. Без нового observer/poll/infinite loop. Clock text/notifications не отключать с декорациями.
- Иконки: «Градиент» выбран по умолчанию. Сохранять явно выбранный ярлык при обновлении, имена aliases, три прежних варианта и графику приложения, круглого значка и Planner. Визуальную проверку выполнять по пикселям отрисованной иконки.
- Поиск: BODY displayed-only/Unicode original UTF16/форматирование+checkbox mapping/queryfocus/automaticIME без дополнительного tap; transient/noDB/no selection/history/date mutation; доступ/identity/session/ONSTOP закрывают; Voice cancel синхронно и late callback guard.
- Энергопотребление существенно: нет нового app background-per-second polling/service/wakelock/idle loops. Виджеты обновлять по bounded data/config events; системный chronometer в уведомлении, будильник только к нужной границе, lifecycle/cancellation/limits сохранять.

## Строгие native harness guards

Сохранять root_device qemu+actualuid0/bounded offline recovery; LiveHierarchy EXACT5 fresh nonce captures, .2s ТОЛЬКО known NoRoot между оставшимися попытками (max4), прежние15s. running.wait повторяет только узкий NoRoot в прежнем deadline; identity/privacy/stale/malformed fatal. Shared find ждёт NoteLS PACKAGE, SystemUI notifications — отдельный explicit package. Snapshot ВСЕГДА через wait_for_root; default принимает любой валидный текущий package, explicit package/nonce/fixture строги. Calendar grid/launcher tap используют existing readiness, не direct tree. Не добавлять fallback, скрывающий дефект продукта.

## Исторические данные

Точные прежние четыре файла, включая все старые ограничения/решения/negative evidence, сохранены в `docs/archive/handoffs-2026-11-29/` с SHA256/размером/source в manifest.json. Это история, не текущий pending статус; ничего из старых pass не переносить на изменённый APK. Читать относящиеся к задаче подробности в архиве/feature reports. Исторические лицензии: OFL шрифты, атрибуция цитат/контента, собственный код/название/графика; не терять лицензионные обязательства при изменениях.
