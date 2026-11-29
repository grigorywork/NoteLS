# Активный аудит после87–97 и рефакторинга

Baseline verified1.10.72/code95/Room21, runtimeb165e4877d49ed883284ace95ceabb3d6ff46974, closeaf1f6578b2bd9d25aa828959b0cdc193335d230f. Все прежние gates завершены; proof ../editor-maintenance-1.10.72-verification.json. Текущая ветка codex/post-queue-audit-2026-11-29. Production app не изменён, нового73кандидата нет.

Поручение: НОВЫЕ3фактическихACTIVEhoursaudit →3ACTIVEhoursfixopt. Реальные закрытые UTC интервалы/счётчики — ../post-queue-2026-11-27-state.json. Implementation/refactoring/CIqueue+wait/сетевоеожидание/idle/паузы/overlap исключаются. Открытый интервал при прерывании не превращать в засчитанный idle хвост. Находки/тесты не заменяют длительность; оба3hокна НЕзавершены.

## AUD-001 — большая заметка вместе с рисунком (первичная гипотеза; фактический результат ниже)

Статус: static risk identified, **runtime ещё НЕ воспроизведён**, дефект пока не объявлен подтверждённым. getSyncSnapshotSince выбирает notes.* и linkedDrawingData в одной строке курсора; RoomSyncDataSource использует этот SQL snapshot до relation batches200 и последующего hashing внеTX. Стандартный CursorWindow Android28/35 равен2048KiB по официальным исходникам; источник/строки/SHA256 — postqueue-2026-11-29-platform-evidence.json. OEM overlays/Robolectric поведение проверяются отдельно, размер окна тестом не уменьшается.

Обычный текст около2MiB не обрезается EditorDocument: изменение применяется до предупреждения history limit. Поддерживаемый рисунок ограничен256KiB/8000points/256strokes, общийSyncMessage frame32MiB. Сумма валидных полей может быть больше одногоCursorWindow, оставаясь меньше wire frame. Существующий StreamingRoomTest проверяет451маленькуюзаметку/крошечныйрисунок и <=12SELECT/единственный drawingJOIN/consistent old snapshot/hashoutsideTX/5swriter, не этот размер.

Добавлена только диагностическая NativeRoom регрессия SyncCursorWindowAuditTest, пока НЕскомпилирована/НЕзапущена.3кейса наSDK28+35 (6expected): отдельное чтение большого родителя и полноценного известного рисунка; ordinarysync безрисунка; ordinarysync с темиже данными+проверкой SHA/UUID/parent/dates. Frame кодируется настоящим codec и должен быть меньше прежних32MiB; никакого изменения CursorWindow/defaults/production/порогов/таймаутов. Вместе со StreamingRoomTest4 ожидается10tests, НЕpass доactualreport. Если native simulation не воспроизведёт риск, это НЕдоказательство Android APK: классифицировать фактический результат/при необходимости отдельный actualAndroid diagnostic.

До3активныхчасоваудита production fixes не применять. Реальные исправления после аудита требуют новой версии, target/full/Signed/independentAPK/freshALL97native/64originals, прежних signingpin/Room/privacy/battery guards. No localSDKGradle/no subagents/newautomation/comments. Подробные находки — postqueue-2026-11-29-findings.json.


## Проверка хранения/backup/sync рисунков — source audit

Прослежены DrawingStore/NoteDrawing/NoteDrawingDao, BackupManager restore/copyTable, BackupArchive, NoteDao.update и RoomSyncDataSource.applyNote/conflict handling. Restore мигрирует staged DB и проверяет foreign keys/владельцев/byteCount/UTF8 size/16MiB library/10000 rows/codec ДО удаления live rows. Родители копируются раньше FK child, удаляются в обратном порядке; live copy проходит одну transaction. Purge чистит drawing в NoteDao.update; physical deletion CASCADE. DTO absence сохраняет старый raw, explicit empty удаляет, dirty conflict copy получает свой исходный raw. Unknown bounded future payload остаётся byte-exact; current extended payload сначала проверяет известные поля и затем read-only. Обычные unrelated metadata updates используют UPDATE, не REPLACE.

Нового подтверждённого дефекта в этих просмотренных путях не обнаружено. Это source review с сопоставлением существующих DrawingPersistenceTest5/NoteDrawingTest6 и backup regressions, НЕ новый runtime pass. Существующая sync row-size гипотеза AUD-001 всё ещё требует фактического результата диагностического CI. Library-budget failure может остановить applyChanges после уже завершённых entity transactions — это существующая документированная entity-by-entity cancellation/commit модель, не объявлено ошибкой batch atomicity.


## Проверка поиска и приватного состояния — source audit

Прослежены NoteTextSearch KMP/codepoint→original UTF16, query256/result1000+ и cancel каждые512 codepoints; immutable document-render key отдельно от query key, сравнение полного input перед публикацией результата. EditorFindState не SavedState и не вызывает onContentChange/onTitleChange, отдельный BringIntoView использует актуальный TextLayoutResult и не меняет selection. Preview использует displayed-only текст и сохраняет SOURCE_LINE_ANNOTATION для checkbox. UI readiness зависит от текущей UUID/committed identity/session; ON_STOP, modal и access revoke закрывают query, pending keyboard-show отменяется focus/window/close. Voice cancel синхронно выполняется до find.start, late final callback не пишет при открытом find. Исходники сопоставлены с существующими Search7/Rendering3/FindUI5/Voice11, без заявления нового runtime pass.

Нового подтверждённого дефекта в просмотренных путях нет. Ограничение simple Unicode case без NFC/многобуквенного ß→ss — явно заданное поведение, не ошибочная потеря UTF16 offset. U+200B обрабатывается как paragraph anchor в transformed displayed text; произвольный буквальный U+200B отдельно не проверялся.


## AUD-001 — фактическое NativeRoom воспроизведение

CI46269620903/job141367359691:10tests/2fail/0ignored, оба failures — supported ink must not make an individually readable large note unsyncable наAPI28 и35. В обоих stack traces SQLiteBlobTooBigException: Row too big to fit into CursorWindow, actual generated NoteDao_Impl.getSyncSnapshotSince → RoomSyncDataSource.kt:87. Все8controls прошли: отдельно body+knownink читаются, body безink syncable наобоихSDK; все4legacyStreamingRoom tests сохранены/pass включая прежние<=12SELECT/oneJOIN/consistent captured vectors/hashoutsideTX/5swriter.

Actual body2031616bytes, knownink201576bytes, JSONwire2268485bytes, системный config2048KiB. Архив11325bytes/API SHA256bbb469e6804a9a232a5299ad6fd54ceb9db4b54a119e1e0bc8c3ad21190111ab независимо проверен вместе с HTML sums/case names/officialruntime12SHA512. Lint/assemble не выполнялись после failed test task. Это реальная NativeRoom regression, НЕactual release APK/физический телефон proof. Никакой CursorWindow размер не подменялся.

Production app EXACT verified72; NoteDao byte-exact pre-refactoring71, поэтому этот исходный запрос не изменён рефакторингом. Данные не обрезать/лимитSELECT не повышать/предыдущие concurrency guards не ослаблять. Исправления — после всего3hactive audit, с собственной полной цепочкой. Точное proof: postqueue-2026-11-29-cursor-red1.json.


## AUD-001 — отдельная actual Android SQL диагностика подготовлена

Добавлен scripts/audit_cursor_window_probe.py и5host negative controls. Fixture использует authoritativeRoom21DDL26, точный current/pre-refactoring getSyncSnapshotSince SQL, теже body2031616/knownink201576. Отдельный disposable helper package выполняет ordinary Android SQLiteDatabase.rawQuery без изменения CursorWindow: parent-only sync, separate parent/child controls, combined snapshot внутриTX, repeat parent/child after snapshot; в артефакты только nonce/source/query/schema/fixtureSHA/хэши/размеры и исключение, безrawSQLite/ключей/пользовательских данных. Обе возможные native observations (readable/SQLiteBlobTooBigException) фиксируются честно, произвольная SQLошибка/неправильныйnonce/API/hash/изменённыйcontrol отвергаются.

5host evidence guards PASS; Python/YAMLsyntax и hostSQLite fixture structure проверены. Java35 compile/native execution ещё НЕпроверены. Подготовленный narrow workflow только temporary diagnostic branch, не Main; без Gradle/NoteLS rebuild/resign, не заменяет actualreleaseAPK/full64native gates. Это дополнительная проверка AndroidSQLite независимо отNativeRoom/Robolectric, НЕзапуск самого NoteLSAPK/его UI.


## Идущие задачи/подзадачи: source audit приватности и энергопотребления

Прослежены RunningTaskNotifications/Entry/Actions/Receiver/TimeReceiver, SubtaskQueries/Actions/Alarms/Dao, NoteDao running/privacy projections, AlarmReconciler и VisibleClock; сопоставлены существующие RunningClockTimeTest3/RunningTaskQueryActionsTest7/SubtaskNotificationsTest6, не новый runtime прогон. Queries — bounded scalar metadata, title SQL CASE скрывается дляprotected note/book/diary даже приunlocked session, deleted/purged/completed закрываются. Commands сверяют parentid+UUID+childid+expectedclockAt внутриRoomTX, пишут только timing metadata, не старый body/table. Immutable explicit PI/non-exported receivers, authentication-required actions, clock restart/idreuse/expiry отбрасывают stale control.

Системный chronometer обновляет секундные цифры, приложение наблюдает событияRoom/preferences/foreground и одну ближайшую countdown boundary; SubtaskAlarms один nearest one-shot, backlog100 за проход; VisibleClock ticker только STARTED UI lifecycle. Нет нового appservice/wakelock/backgroundpersecondticker в просмотренных путях. Wall-clock/timezone rebase разовый; saturated arithmetic прикрывает extremes, долгие/corrupt интервалы показывают static bounded text. Блокировки alarms/reconciliation/rendering просмотрены: после parent transactions команды переходят кalarm locks, refreshNow не берёт SubtaskAlarms lock приrendering mutex; подтверждённого lock-cycle не найдено.

Дополнительного подтверждённого дефекта здесь не обнаружено; это source evidence, не измерение физической батареи/framepacing/устройства.


## Владение блокнотом/save source audit и AUD-002 (неподтверждённый риск)

NotebookTarget связывает localid+syncId, проверяет fresh identity/deletion/session; маршрут creation несёт обоих. Save parent+child+dates atomic, caches/SavedState/id публикуются толькопослеcommit, semantic no-op сохраняетdates/rawfuturepayload. Explicit local move choice учитывает version, external parent/deletion побеждает stale metadata, diary не выносится наружу. discardIfEmpty повторно проверяет fresh content/drawing/subtasks/attachments/timers передsoftdelete. Подтверждённого нового дефекта владения блокнотом не найдено.

AUD-002: source риск ordinary protected editor после session revocation. Init access collector очищает текст/историю только diary, find/drawing используют live editorReadable; обычные title/body в EditorTextFields не используют этот live predicate. ExistingFindUI проверяет удалениеquery/панели приlockAll, но не самbody/title. Требуется NativeCompose production-screen regression с protectednote/protectedbook/publicnegativecontrol/DBunchanged, никакого заявления подтверждённой утечки пока. Реальные UIдействия lockTask обычно закрывают текущий редактор; отдельно проверить именно live access revocation и маршрут, не называть это автоматической блокировкой приbackground (обычныесессии так не блокируются).


## AUD-001 — actual Android SQLite подтверждение (отдельный fixture APK)

Run46270967277/job141371559860 SUCCESS, actualAndroid28 и35 steps6/7 success. На обоих системный config2048KiB, exact current getSyncSnapshotSince SQL внутриtransaction выдаёт SQLiteBlobTooBigException/Row too big to fit into CursorWindow при combinedrow. Все6positivecontrols (3/API) pass, повторные parent/child afterquery хэши/размеры/identity сохранены. Nativefixture input/query/schema SHA, разныеfreshnonceAPI28/35, instrumentation success/currentnonce, actualqemu/uid0 проверены независимо. ZIP4000bytes/API SHA25656db6650bba4876631d377fbbd74685cea2d3b58078f88c6802f2f63f73820e7, exact8files/noSQLite/APK/key в артефакте. 5hostguards+actualJava35compile также прошли. Proof postqueue-2026-11-29-cursor-native1.json.

Это реальное выполнение AndroidSQLite в отдельном временном диагностическом APK, не запуск UI/синхронизации самого подписанного NoteLSAPK и не физический телефон. Вместе с NativeRoomgeneratedDAO2fail и точнымSQL подтверждает root cause отдельной слишкомширокойстроки; productfix ещё не применён. Время CI/emulatorwait не засчитано auditactive.


## AUD-002 диагностическая NativeCompose регрессия подготовлена

EditorLiveAccessAuditTest3 использует настоящий NoteEditorScreen в nativegraphics/Room/API28: ordinary protected task, ordinary protected notebook, publicnote negativecontrol. Сначала реальные body/title видимы; затем происходит реальное изменениеProtectionSession.lockAll, production back-callback удаляетscreen какnavigation, еслионбудетвызван. Считаются все unmerged body/title semantics nodes, снимаются before/after6PNG; rawparent row до/после должен совпадать. Publiccontrol тоже получает изменённуюsession и обязаностатьсявидимым. Рисование/поиск отдельно не запускаются: цель именно cached ordinary text. Пока НЕскомпилировано/НЕвыполнено, риск не объявлен подтверждённым.

Focused target включает3новых+5существующихEditorFindUiTest =8expected, НЕpass. Productionapp/все старые assertions/timeouts безизменений, normalworkflow НЕменяется; диагностический --testsworkflow только в отдельной ветке.
