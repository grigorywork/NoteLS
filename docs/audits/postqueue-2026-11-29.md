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


## Автосинхронизация/transport source audit

Прослежены AutomaticSyncRuntime/AutomaticEngine/AndroidAutoNetwork, SyncWorkGate, SyncSession/FrameTransport, SessionCrypto/PairingHandshake и markAcknowledged. Runtime прекращает network generation приforeground=false/manualpause/отключении/trust revocation; DB flow conflated/debounced, retries ограничены3 на request, delay750 толькоесли пришёл новыйevent, не idle timer. Сockets/discovery/resources привязаны кcancelledgeneration; foreground/readiness/identity guard передdataaccess. Childdrawing/subtask mutations в нормальных путях также обновляют parentnote, поэтому observednotes invalidation покрывает их; прямые invalidation-onlychild paths runtime здесьнеподтверждены.

Проверена гипотеза feedback loop отack: реальный markAcknowledged вызывает version-bound UPDATE с AND dirty=1 (не старый markSyncedBySyncId), поэтому clean note не пишет себя снова; изменившаяся послеcapture версия не очищается. Один extra invalidation отdirty1→0 возможен, бесконечногоself-loop изэтогопути не следует. Existing AutomaticEngineTest3/SyncAcknowledgementTest3/StreamingRoom/crypto cases сопоставлены, новый прогон не заявляется.

Frame kind/length проверяются ДОpayloadallocation; max32MiB metadata и256KiBchunk, zero/nonfinalchunk не допускается, bytes/last/ID/hash и actualfilesize проверяются. AESGCM sequence/headerAAD+directional keys/fresh ECDHauthenticated transcript, no downgrades; send counter+wire write пододнимlock. Aggregate metadata по-прежнему один32MiBframe: это явное существующее ограничение протокола, много заметок суммарно выше лимита отдельно не воспроизводились и не объявлены новым подтверждённым дефектом. Дополнительного подтверждённого дефекта в просмотренном source не найдено; физическое энергопотребление/actualnetworkprivacy здесь не измерено.


## Шифрованные backup: source audit границ/аутентификации

Прослежены EncryptedBackupStreams/BackupEncryptedIO/Envelope/Identity, BackupManager create+restore+protectLocalCopies/AutoBackupQueue и existing EncryptedBackupStreamsTest7. 64KiB независимые AEADrecords: headerAAD+kind+seq+length, orderedseq, boundedlength доallocation, authenticatedemptyfinal и EOFбезtrailing; BackupEncryptedIO.read обязательноverifyEnd после ZIPparser action, раннийZIPclose не пропускаетfinaltag. MAX_PLAIN2GiB+64MiB означаетseq значительнонижеIntoverflow. Perarchive key32random +nonce8/seq4, portable RSAOAEPrecipient; парольPBKDF2bounds/header16KiB/UTF8strict/schema/data validation ДОlive restore. Новая recipient identity приpassword change, старыеархивы остаются подстарымпаролем; plaintext key buffers очищаются/toStringredacted/ephemeralaccess неSavedState.

SnapshotDB+WAL копируются подwritertransaction, checkpoint толькоisolatedcopy; filesystem reads+encryption вне liveDBtransaction. Restore staging/FK/payload validations/attachmentsbeforelive, parentchildcopy однаTX; старыефайлы удаляютсятолькопослеcommit. Lockorder transfergate→operation одинаковcreate/restore; autoqueue coalesced finiteworker, noidleloop. Auto output .pending→fsync→rename, protectlocal .protecting cleanup; caller owns descriptor черезFilterOutputStream.close=flush. ZIPentry/path/depth/total/uncompressed/CRC checks сохраняются, raw directorypayloadreject.

Дополнительного подтверждённого дефекта здесьнеобнаружено, это source review с existingregressions, не новый crypto/runtime/physicalKeystore/battery pass. Cancelchecks в encryption приrecord/write, ZIPfilecopy cancellationlatency отдельно наустройстве не измерялась.


## Drawing/history/создание дочерних данных: source audit

Прослежены EditorDrawing pointer session/identity/windowfocus/left-rightsysteminset keys, boundedpending2049overflow sentinel/2048normal/UPsinglecommit/cancellationfinally, off-main codec+completed-stroke DBwrite вVM. Canvas paths cached by immutablepaper, высота продолжаетбумагу безрастяженияink; futureopaque read-only/explicitremove. Historystroke/resize/clear atomic, 50steps/2MiBconservativebudget, transient selection/pendingformatting отдельно. Undo/redo вычисляет apply до перемещениястека; drawing/subtask conflict/limit catches сохраняют draft/history, livepeer additions/removals и таймеры не воскрешаются. Bodyhistorylimit толькопредупреждает, не textcap (учтеноAUD001).

Проверены все production noteDao.upsert callsites: editornew, diarynew, quotenew, syncnew/conflict. UI-дубликаторсуществующейзаметки не найден; syncconflictcopy явно переноситdrawing, conversion task→ordinary делаетUPDATEвтойжеродительскойстроке, FK child остаётся. Purgeclearsdrawing иphysicalCASCADE просмотреныранее. Existing drawing/history/nativeinput regressions остаются; нового runtimepass поэтойsourceпроверке не заявляется. Дополнительного подтверждённого дефекта здесьнеобнаружено.


## Аналитика: privacy/date/source audit; AUD-003 arithmetic risk pending

AnalyticsSummary/Periods/ViewModel/Clock просмотрены: protectednote/book/diary исключаются, stale scope/privacy cache скрывается, freshid+UUIDaccess передopen; windowprevious/current disjoint поLocalDate/zone/DST иcapturednow, UIpage20, ближайшийdeadline/midnight timer толькоSTARTED lifecycle. Нет нового backgroundticker.

AUD-003 source риск AnalyticsMath average/total: Long sum выполняется доdivision и безsaturation, хотя отдельные taskElapsedMillis допустимы какnonnegativeLong иTaskTimer/RunningClockTime используютsaturation. ПараMAX иMAX илиMAX и1 может wrap; mean математически представим вLong, поэтому overflow промежуточнойсуммы недопустим. Подготовлены scratch-only3pureKotlin regressions с независимымBigInteger mean reference/totalceiling/обычным1000+3000+0/negative control, пока НЕскомпилированы/НЕзапущены. Это проверка extreme imported/boundary metadata, не физическое измерение многомиллионолетнего таймера. Пока источник риска, не runtimeconfirmedдефект.


## AUD-002 — NativeCompose воспроизведение подтверждено

CI46271610455/job141373553745 нанеизменённомproduct72:8tests/2fail/0ignored. Обаprivatecases(note/book) failed exact Revoked body must no longer be rendered expected0 actual1. Stdout обоих readable=false,bodyNodes1,titleNodes1,editorPresent=true,accessDenied=false; publicnegativecontrol readable=true/body1/title1 остаётсявидимым/pass; все5legacyFindUIpass. Передnegativeassert выполнена exactparentDBunchanged проверка, онапрошла. Runtime12SHA512/HTMLcounts/casenames/traces/ZIP165469bytes API SHA2560fb852a12d9ff29dd77b013e67eb4c6f3ef01eaab313c78ec1d9b7561b08192b независимо проверены. Lint/assemble не выполнялись послеfailedtesttask.

Все8freshORIGINALPNG реальноосмотрены:6before/after note/book/public +2legacyFind. В note/book afterlock текст/заголовок (иимяблокнота) остаютсянаэкране, footerdates сталиplaceholder; publicbefore/after целый. UI callback моделируетреальныйonBack/pop иубралбыeditor, еслибыполучилего, нотутонневызывался. Причинапроявления: live readable predicate ужеfalse, ноbody/title/currenteditor не используютего какpresentation/accessguard; initaccesscollectorочищаеттолькоDiary. Это NativeComposeproduction-screen proof, НЕactualsignedAPK/физическоесрабатывание. Предложеннаяactualreleaseпроверкадолжнаиспользоватьзаконный publicUI/navigation/multiactivity путь отзывасессии, безreflection/backdoor. Productfixнеприменён/вокнепосле3hаудита. Proof postqueue-2026-11-29-access-red2.json.


## AUD-003 focused regression prepared

AnalyticsOverflowAuditTest3 перенесеныизscratch вauditbranch; вместе с неизменёнными AnalyticsMathTest14+AnalyticsSummaryTest5 ожидается22total, НЕpass. Две extreme arithmetic regression и одинordinarycontrol, realproductionmath functions/BigInteger test reference, никакихлинейныхphysicaltime/performanceclaims/измененияproduct. Следующийdiagnosticworkflow selectors толькоэтитрикласса, неMain. AUD002все8rawPNGсохраненыbyteexact docs/design/postqueue-audit-2026-11-29/access-red2.


## AUD-004 — primary task timer source arithmetic risk, runtime pending

TaskTimer.elapsedAt вычисляет Long(now-start) иstored+delta доcoerceAtLeast0, в отличие от saturatedRunningClockTime вуведомлениях/подзадачах. TaskCompletion.toggle/NoteActions.paused реально используютего, поэтому validLongMAXstored+1можетпревратитьсяв0 приpause/completion; countdownRemaining(end-now) тоже доcomparison, extreme past/future можетwrap. EditorTaskTiming positive-now duration addition ужеguarded; unusedcountdownStart не объявлен подтверждённымUIдефектом. Подготовлены scratch-only4pureKotlin cases: independentBigInteger reference, expired/future control, realTaskCompletion metadata/body/notebook preservation+elapsed, ordinarycontrol. ПокаНЕcompile/НЕrun, никакогофизическогомиллионолетнеготаймера/доказанноговлияниянаобычныедаты не заявляется.


## Media source audit; AUD-005 pending attachment ownership risk

EditorMedia freshowner checks underexisting saveMutex/RoomTX, parentmetadata caches onlyaftercommit, failedfileinsert cleanup, camera token/revoke, audio prepare/cancel/commit/release иdecoderboundedlimit/semaphore2/EXIForientation/cancelledbitmaprecycle просмотрены. Photos copy limit10MiB/privatepending+fsync+rename, audio draft limits10MiB/20min/privateowner; толькоsupported completedattachments входятbackup. Media-specific locks andfreshqueries не подтверждаютcachedbodyissue ширеэкранатекста, отдельного runtimeclaimнет.

AUD-005: receiveAttachment.publish проверяет fresh parentUUID/purge иrow ownershipеслиrowсуществует, ноеслиmetadata row ужеудалён, всёещёrenamepending→finalpath иupdateFile0 игнорируется. Возможныorphanbytes послеmetadata removal/cleanup во времяpending transfer (не UIresurrection). Подготовлены scratch3NativeRoom cases: pending→actualDAOmetadata delete+parentrevision→commit/noorphan; replacedparentUUID negativecontrol; unchangedowner validpayload positivecontrol. ПокаНЕcompile/НЕrun, compatibility oldbytearraycontract отдельноучестьпередfix. Существующиеwrongowner/purge/hash/streaming4asserts сохраняются.


## AUD-003 — actual pureKotlin подтверждение

CI46272572921/job141376542700:22/2/0, Math14+Summary5+newordinarycontrol pass. Среднее [LongMAX,LongMAX] actual-1 вместоматематическипредставимогоLongMAX; total[MAX,1] отрицательный (negativeassertfailed преждеpolicyceiling). Exactcase names/traces/всеHTMLclasssums/официальныеruntime12SHA512/API ZIP13091bytes SHA256e2a82cedce676a36ef044f716acd256e4a6a26b183d798610ebc83101f7a6a53 независимо проверены. Lint/assemble послеfailedtestнеисполнялись. Это настоящий запускproduction Kotlinmath, не benchmark/физическиогромныйтаймер; schema/resources/pin/product неизменны. Proof postqueue-2026-11-29-math-red3.json.


## AUD004/005 combined diagnostic prepared

Один focused target объединяет TaskTimerOverflowAuditTest4/AttachmentOrphanAuditTest3 + неизменённые TaskTimerTest6/RunningClockTimeTest3/StreamingRoomTest4 =20expected, НЕpass. Разные source риски проверяются независимыми production-function/NativeRoom cases, возможны3timer+1orphan failures; не выдавать ожидаемыечисла заactual. Все прежние SQL/hash/identity/5swriter/limits/assertions сохранены, нетproductfix/versionbump/schemachange. NormalMainworkflow не меняется; --tests толькоdiagnosticbranch.


## Внешние intents/navigation/launcher source audit

WidgetNoteLinks bounds id/UUID иfreshpublic-onlyaccess передopen, protectednote/book/diary не открываются черезтакойlink. MainActivitysequence иfinallyhandled сравниваютactualrequest generation, отменённыйстарыйrequest не сбрасываетновый. Plannerexactaction+URI, warmplanner saveNowforce передcalendar; разныеguards не означаютactualtaskpin измерение. NavHostNoneexit+currententryguard удаляютactualoutgoingprivatecomposition, а не полагаютсянаinternalNavcleanup. Это соответствуетexistingPlannerActivityNavigation/Motion/WidgetLink regressions, не новоеactualAPKtest.

LauncherPackageManager durablechoice, API33atomicselect иoldtarget-first/revert подprocesslock, stable3aliases/Mainalwaysenabled. Previewbounded32..512/off-main/recycledoriginal, contoursharedresourcealias-only, defaultPlannergraph прежний; комментарийвPlannerShortcut всёещёназываетиконкуcalendarartwork, ноactualresourceR.mipmap.ic_launcher/pinkglass ужеточнодоказан compiled/native96proof (не новаяscopeподмена). Внешне alteredwidgetURI сампосебе неgrantприватныйдоступ: extras всёравно проходятfreshSQLpublicguard/редакторfreshload. Нового подтверждённого дефекта здесьнеобнаружено. ВозможныеasyncUI/transientraces бездетерминированноговоспроизведения не объявлялисьновымибагами.


## Credential UI/settings source audit

BackupCoordinator generation/active/challenge guards, disposablelifecycle ON_STOP cleanup, transientBackupAccess close и CharArrayfinallyzeroing просмотрены. Passworddialog remember(mode), неSavedState/rememberSaveable; maskedfields/autocorrectoff/256charbound, submitclearsUIstrings. Staleunlock/biometriccompletion не публикуется вновуюrestoregeneration, challenge одноразовый/привязанauthorizedCipher; acceptedsetup/backupcommit можетзавершитьсяпослеpause, но unlocklease дляstoppedowner закрывается. Existingcoordinator/biometric/keyrotationregressions остаются, новыйruntimepass не заявляется.

SettingsRepository самсильныйOnSharedPreferenceChangeListener, StateFlow обновляетсяпособытию/R8-safe; новыеmotion/calendar enums имеютinvalid/default/noop guards, boundedCalendarTextSize/RemoteViews5systemfamilies. НекоторыестарыеgetBoolean/getFloat внеrunCatching, но supportedUIsetter paths типыключей не меняют; deliberate corruption произвольныхlegacy prefs здесьнепроверялась и не объявлена новымподтверждённымбагом. Новогоbackgroundsettingspoll/keyexport/credentialSavedState впросмотренномsourceнеобнаружено.


### Fresh timer/attachment diagnostic — 2026-11-29T14:41UTC

Run46273304937/job141378840177:20/4fail/0ignored,13legacy+3new controls pass. Independent API/HTML/5class sums/exact traces/6SDK12SHA512 checks in `postqueue-2026-11-29-timer-owner-red4.json`. AUD-004 confirmed: primary elapsed MAX+1 and real completion erase accrued duration to0; expired MIN endpoint wraps toMAX. These are imported/boundary data, not physical extreme-duration measurements. Later parameters after first failing assertion are not claimed executed. AUD-005 confirmed NativeRoom28: late verified stream publishes orphan bytes after its metadata row was deleted; exact fresh parent unchanged and staged temporary clean before final orphan assertion. Both identity-replacement/live-owner controls and4Streaming regressions pass. No actual Signed APK claim; lint/assemble did not run after test failure. No production fix.

Large editor body accepted-save/read safety is under separate source review: prepared scratch-only API28/35 regression with safe rejection-or-exact-roundtrip and halfMiB controls. Not compiled/dispatched/confirmed.

### External media/provider source review

FileProvider is non-exported and exposes only app attachments plus temporary camera cache; external original-photo launch uses explicit user action and read-only URI grant. Camera tokens are strict UUID.jpg, import10MiB-bounded, temporary grants revoked in cleanup, and target pending file is fsynced/atomic. Audio resolution rechecks fresh attachment owner, note UUID/access/session and canonical path under app attachments before playback. Boot receiver accepts only BOOT_COMPLETED/MY_PACKAGE_REPLACED and bounds asynchronous recovery8s. No arbitrary-files grant or new background loop confirmed.

Cached photo dialog/attachment UI shares the ordinary-editor presentation revocation surface of AUD-002: `visiblePhoto` derives from cached attachments and UI.openPhoto rather than a fresh readability predicate. This is source-only scope for future privacy fix; no independent image/modal revocation reproduction yet, and explicit external user-granted file access is not claimed automatically revoked. Preserve existing intentional external-opening behavior while fixing app-owned cached presentation.

### Calendar wall-clock/day boundary source review

QuickTask initial intent/SavedState day is validated1900..2100, deadline picker bounds imported initial dates, DiaryScreen catches invalid epoch days. Reminder date-picker converts UTC date components into local calendar deliberately; alarmPendingIntent encodes full localID+kind and delivery checks freshUUID/deadline/notdeleted/notcompleted/public-only snapshot. Wall-clock/SystemUI rebasing and subtask reconciliation are event-bounded8s, deadline screen uses foreground time broadcasts; no repeated new timer.

Separate UNCONFIRMED monthly-widget event coverage risk: `updatePeriodMillis=0`; monthly manifest/provider handles only widget update and explicit month/refresh, whereas weekly receives DATE_CHANGED/TIME_SET/TIMEZONE_CHANGED. Application font-config key excludes time/date and lifecycle entry does not unconditionally refresh month. Prepared scratch-only5case event diagnostic with prior launcher snapshot, three date/time events, working AppWidgetUpdate and unrelated-broadcast controls. It does not change device time and is not yet compiled/run or an actual midnight APK observation. Preserve event-only/battery constraint for any eventual fix.

### Notebook metadata and deletion consistency recheck

All production NotebookDao.upsert callers create new UUID notebooks/diary parents. Existing ordinary rename/protection changes and sync apply use update, avoiding REPLACE/FK SET NULL detachment of notes. Rename/protection/delete paths reload sameID+UUID in Room transaction, gate diary and protected access, and soft-delete+detach supported ordinary children atomically; diary deletion is separately denied. Sync keeps prior diary parent when old peer omits/detaches it; ordinary notebook tombstone intentionally detaches notes. Version acknowledgements require exact timestamp+dirty1 and do not acknowledge concurrent later edits. No additional supported-path defect confirmed, and notebook-owned notes are not silently moved by routine rename/sync metadata updates. This is source recheck, not another run of closed feature tests.

### Global list search/query and session-size boundaries

List queries bind search/filter/tag/user values, escape literalLIKE `%`, `_`, backslash, share the same privacy and task predicates between cards and minimum-deadline query, and use card projections instead of full body reads. Query-key generation invalidates stale UI before fresh results; per-card first-photo lookup is bounded metadata, not per-image decode/query. No SQL injection confirmed.

UNCONFIRMED boundaries retained for later diagnostic design: global query is unbounded unlike in-note query256cp; SQLite has a platform LIKE-pattern cap, and unlocked session sets add one bind per note/book without a declared cap. Very long pasted global query or many unlocked entries may exceed a platform SQL limit. No actual regression dispatched for these, no claim that supported Android builds use a particular bind limit, and no silent query/right truncation proposed. Full-library list materialization is current architecture; no new idle/background loop or measured memory/performance claim.

### Exit/save outcome source review

`flushOnExit` freezes edits, waits protection/save mutex and metadata jobs, then discards only a fresh empty draft; SQL/child/encoding exceptions restore isClosing=false and reportSAVE_FAILED. `saveNow=false` cases are fresh identity/deleted/access/target denial; these already route away via accessDenied or delete state, rather than an ordinary transient write failure. Semantic no-op returns accepted=true despite didWrite=false, preserving exact fresh dates/children. Child SQL failure precedes cache/ID publication; retries retain draft. Ignoring the bool in flush is recorded as a control-flow detail, not a new confirmed draft-loss defect absent a permitted save failure returning false. Fresh empty-exit read includes drawing checks and never deletes a peer-owned replacement identity. Existing regression evidence remains closed, no new pass inferred.

### Actual-release privacy diagnostic design (not executed)

Prepared source-grounded candidate in scratch/privacy-release-plan.json: two standard MainActivities in distinct OS tasks, samePID; unlock/open private notebook through real password UI in first, public drawer Lock action in second, confirm real password dialog returns, then OS task focus back to original editor. Real taskID/PID and fresh XML/PNG plus exact note+book DB rows required. No app internal reflection/test-only release hooks and no product rebuild/resign. MainActivity supports standard tasks; whether this full navigation sequence succeeds on actual emulators remains unverified. No claim of ordinary launcher duplication or physical multi-window exposure. This prepares a relevant public-UI reproduction for AUD-002, not an implemented fix or actualAPK pass.


### AUD-006 accepted editor write cannot be read — actual diagnostic

Run46274280567/job141381901239:14/2fail/0ignored; actualVM onAPI28/35 accepts2105344ASCII bytes, currentID1, HISTORY_LIMIT only; subsequent ordinary getById raises SQLiteBlobTooBigException under unchanged2048KiB. Both524288byte exact roundtrip controls and10NotebookCreation pass. Independent API ZIP11275/SHA01b3b8861ccb266d20e87dc3507728f4257c86264f32e0fdcfe0da6c38d346b4/HTMLall2class sums/exactcases/6SDK12SHA512 checked. Proof large-editor-red5.json. No actual minifiedAPK/user-device claim. No drawing in this reproduction, so AUD001 split parent/ink alone would not solve it. Any future storage policy must account for already committed oversized records and must preserve full data rather than truncation/raisingwindowlimit. No production changes; fixes after audit.

### Existing transformer/credential source audit (offline only)

Existing enabled/provider/config checks require explicit Generate; no request starts on dialog open. Local rules remain offline. Existing transports use fixedTLS endpoints/no redirects,16k input/32k output/64KiB response, bounded8KiB provider error classification without displaying raw messages, connect/read/overall deadlines and disconnect on cancellation. Free routes keep exact model IDs/zero-price ceiling/no fallback or retry; no provider/model/key changed and no network AI call was made. API credentials remain AndroidKeystore AESGCM with randomIV/provider separation and backup exclusions, no plaintext fallback. Result is previewed and explicit replace is a single editor history action; ON_STOP/dispose closes session.

Separate UNCONFIRMED apply-side stale-read gap: `applyTransform` checks fresh TransformAccess outside saveMutex/DB write transaction, then mutates document and uses general persist. A peer write after that read may be accepted using the older access snapshot and overwritten. Existing three capture regressions cover capture ordering, not this apply boundary. Prepare deterministic realRoom read-completion barrier plus peer-before-read and ordinary-apply controls; no production changes, no new AI/network.

Prepared scratch-only TransformApplyRevisionAuditTest3: actual DAO delegates every method to realRoom except one suspend boundary AFTER getTransformAccess has read its snapshot; a real peer update commits before the read resumes. Assert exact whole peer row survives and stale apply is refused. Controls: peer already present before access read is refused, unchanged source applies explicit offline text preserving identity/created/notebook. Same15s barrier bounds as existing capture test, no network/recognizer. No compile/runtime claim; app/test frozen under live calendar diagnostic.

### Credential revisions/session binding source recheck

Notebook sessions use localIDs and task sessions use globalUUIDs. Supported sync apply explicitly locks a notebook before every accepted metadata revision and locks task session inside accepted note transaction before commit; restore locks all sessions inside staged validated replacement transaction. Production notebooks are soft-deleted, new inserts have new auto-generated IDs/UUIDs, existing sync metadata uses update. Thus a hypothetical direct SQL row-ID replacement inheriting an unlock is not established as a supported-path issue. Credential operations re-read fresh password record/UUID after asyncKDF and before noncancellable commit. A rollback may conservatively leave a session locked; it does not grant new access. These existing revocation events reinforce the need for AUD-002 app-owned presentation to react immediately, but no additional independent credential-binding defect confirmed.

Actual privacy probe is now prepared in scratch/audit_editor_revocation_probe.py (NOT copied into repository/not executed Android): immutable72APK hash, PBKDF2 synthetic notebook, real user password dialog, two separate samePID standard tasks, public notebook Lock followed by a fresh real unlock dialog, OS task return, original title/body observations, fresh current XML nonce and exact unchanged note+book DB. A success is explicitly observations_only_NOT_stage_pass. Five pure host tests pass for current-vs-background/wrong/ambiguous task records and exact text/bounds/currentpackage/freshnonce rejection. They do not prove actual UI navigation. No native workflow dispatched, no APK build/resign.

Prepared isolated privacy-native2 temporary workflow in scratch: one read-only job, exact Signed72 run/name/source/download, immutableAPK SHA/nondebug/version95/min26target35/permanent oneSigner v2v3 checks,5hostguards, separate fixturehelper GHAcompile and both actual emulators. YAML/inlinePython/shell syntax checked only; not dispatched. It cannot become a full-stage native pass and does not replace any64legacy gates. Initial host unittest invocation used an invalid absolute module argument; rerun by actual module name passed5/0 with unchanged parser, not an Android failure.


### AUD-007 actual provider event gap (not actual midnight measurement)

CI46275035674/job141384257420:11/3fail/0ignored. Native provider underRobolectric28 ignores DATE_CHANGED/TIME_SET/TIMEZONE_CHANGED, prior RemoteViews sentinel remains; ordinary host update and unrelated-event controls pass plus6legacyTypography/WeeklyDates. Independent API12329bytes/SHA3f6a6b6406e10e224bf3181e0cf95904b6931500bfb87aa26ac7605457af9f91/HTMLall3class sums/exact5eventstdout/runtime12SHA512 verified. Source manifest/provider lacks events, period0. This confirms missing event handling, not real midnight device observation; actual broadcast delivery restrictions need review before a fix (manifest additions alone may be insufficient). Proof calendar-event-red6.json. No production changes/lint/assemble/native APK pass.

Official Android9r61/15r1 AlarmManagerService fetched read-only (source URL/SHA/line excerpts in calendar-platform-evidence.json). TIME_SET/TIMEZONE broadcasts explicitly include background recipients; TIME_TICK is registered-only. DATE_CHANGED is distinct: intent lacks INCLUDE_BACKGROUND; a similarly named flag in PendingIntent creation flags must not be conflated with intent flags. Therefore a manifest-only DATE fix is not yet justified as cold-start delivery proof; inspect platform implicit-broadcast exemptions or validate actual cold-widget midnight. No device time was changed and no app fix applied.


### AUD-008 apply-side peer revision race confirmed

CI46275800065/job141386681118:13/1fail/0ignored,12controls pass including all10legacy EditorTransform/CaptureRace/Session. ActualRoom28 reads access snapshot, test pauses only read completion, real DAO commits newer peer text, apply resumes and accepts=true/peerPreserved=false/contentGeneratedOffline. Exact whole peer-row preservation fails. No fake database/transport/network/paid calls; scheduling boundary is deterministic and no product test hook. Capture own-save fixed guard still queues ownsave, stdoutnull. Independent API13844bytes/SHA23b295f9e6459cb3ce9426a70d34838d677ddbeed21f2380a2300ee97ac89c93/HTMLall4class sums/exact trace+stdout/runtime12SHA512 verified. Actual release/sync UI flow not executed. Future fix must recheck source revision at commit boundary; mutex alone cannot exclude independent peer writes. No production edits.

Resolved core exemption source location: official framework-sysconfig.xml28/35 lists allowed implicit broadcasts and excludes DATE_CHANGED, while AMS adds INCLUDE_BACKGROUND only for configured exemptions. OEM configs and visible-widget service binding may differ, so no actual cold-delivery claim yet. This supports checking cold widgets rather than relying only on provider.onReceive tests. Candidate—not implementation: shared month/week nearest-local-midnight non-wakeup RTC boundary, scheduled only while widgets exist and refreshed/rescheduled on clock/zone/boot/options events; no exact/per-second/wakeup/service loop. Need actual release day/month rollover plus no-widget/no-extra-work controls before any battery/behavior claim. Existing weekly manifest DATE listener alone is not evidence of cold correctness.

Prepared scratch-only GlobalSearchPatternAuditTest: public query has no input bound, real production buildCardQuery/rawCards executes literal50001-character unmatched query under unchanged native SQLite compile options on28/35; parent remains exact even if search throws. Separate ordinary literal `%`, `_`, backslash and unmatched controls. No compile/run/dispatched claim and no actual UI crash assertion. Do not silently truncate query or return unrelated wider results in any future handling.


Privacy-native2 first46276541356/job141388956996 failed BEFORE Android at input inlinePython16: checked sdkVersion spelling while actual trusted35aapt2 uses minSdkVersion. Same signed72 download digest/APKhash/pin/v2v3/packageversion assertions completed before failure;5host passed, no emulator/artifact output. Negative privacy-native-first.json retained. Exact anchored minSdkVersion|sdkVersion parser now demands single26/target35, retains version95/nondebug/hash/cert gates;7host and actual baseline badging pass. Added raw badging/signer diagnostic outputs and independent raw parser checks. SameAPK script/workflow-only retry planned, not a product pass or rebuild.

### Calendar intent ownership source boundary

Monthly provider (exported) writes month_offset_<id> before validating installation; missing-ID also writes offset_INVALID_APPWIDGET_ID (actual0) before its render check. Weekly has installed-widget guard already. Prepared scratch-only3cases: absentID/no preferences, uninstalledID/no preferences or render/error, valid installedID advances and actually updates title. This targets stale action ownership/storage rather than claiming measured malicious-app denial-of-service. No compile/runtime/dispatched proof; native privacy diagnostic remains sole live work and app/test frozen.


Privacy second46276944397/job141390209713: input guards/7host/helperJava35/realAndroid28 passwordunlock/privateeditor succeed; second Activity launch failed Unknown option --activity-new-task, before any lock/revocation,35skipped. APIartifact15317090163ZIP122626SHAfc3e8d35212a26c2a3220861435a43962047206cfac024533ee7ab3ba87ede14 independentlychecked;2originalPNGactuallyviewed and saved, current app PID/task/XML before only. SourceAndroid9Intent.java proves -f supports exactNEW_TASK0x10000000|MULTIPLE_TASK0x08000000; shell taskfocus supported. Replaced unsupported option with exactpublic -f0x18000000, same task/PID/lock/freshXML/DB assertions/deadlines.8hostpass, no actual revocation result/productchange/rebuild/resign. Negativeprivacy-native-second.json retained; script-only same72retry3 planned.

### Literal invisible Unicode source edge

Revisited earlier untestedU+200B edge. Search key() globally maps U+200B to newline in both query and displayed source, while formatter inserts that character for paragraph anchors only when paragraph styles exist. A real user literal U+200B in an unformatted body therefore appears indistinguishable from a line break to matcher. Existing paragraph-anchor positive regression is intentional and must remain semantically true after any fix; distinguishing source-origin synthetic anchors belongs at rendering/search-input boundary rather than globally normalizing user characters. This is source-only/unconfirmed until an actual renderer/matcher regression runs. No search query/cursor/DB mutation introduced.

Prepared scratch-only3 actualFormatter→Matcher tests for unformatted literalU+200B versus true newline, retaining a positive actual paragraph-generated anchor/newline UTF16-range case. Existing core paragraph-anchor test remains meaningful: future provenance-aware API may need explicit anchor positions/context at renderer boundary, but expected literal/paragraph matches and offsets must all be retained. No compiled/native result yet; do not infer runtime confirmation from this source mapping alone.

Next possible serialized boundary diagnostic plan (scratch/boundary-red8-plan.json, NOT applied/dispatched):10new cases across longLIKE/native28+35, missingwidgetID ownership, literalU+200B renderer;26legacy NotesQuery10/Search7/CalendarTypography4/FindRendering3/WeeklyDates2,36total expected and at most6hypothesized failures (not actual). Copying app/test must wait until current native ends and fresh no-live/branch guards pass. No new App/test edits under live native and no diagnostic workflow merge.


### AUD-002 actual immutable signed72 confirmed Android28+35

Third diagnostic46277665980/job141392478227 completed both emulators; this means observations succeeded, NOT corrected product/stage pass. APKsourceB165/SHA9447 immutable, inputsignature/hash/version/nondebug guards retained. APIartifact15317027358ZIP468569SHA75d3e8d20c69883cc6d050916619c91f42d57ce558ada9ac01c21d7f88921f74. Latest independent verifier checked actual job steps8+9 success, rawinput/badging/signer,8distinctfreshXMLnonces/publicLockmenu/passwordre-prompt, samePID and first→second→first tasks(28:7→8→7/PID3177;35:9→10→9/PID2965), wholeNoteBook rows exact before==after and no rawDB/APK/keys in success ZIP.

ALL6FRESHORIGINALPNG actually viewed and SHA-bound to same archive: real second-window password dialog confirms lock, original editor after return still exposes private title/body; dates correctly become placeholders. This upgrades AUD002 from NativeCompose evidence to actual minifiedAPK public-UI reproduction on bothAPIs. No ordinary launcher duplication/physical phone/copy-paste/audio/photo exposure claim. Future fix must immediately remove app-owned private presentation/input/history/modals on access revoke while preserving valid public editor and ordinary writes. No product fix yet; audit3h prerequisite remains. Proof privacy-native3.json and6images committed with next audit checkpoint.

### Privacy repair scope design, no implementation

Scratch/privacy-fix-scope.json records remaining draft/modal/public-control requirements. Current editorReadable(existing) uses narrow committedDates; draft uses cached drawingDraftParent+NotebookTarget. assignNotebook updates target but not that draft-parent cache, so blindly wrapping all editor UI in current helper may transiently hide reassigned drafts until commit. New draft has no note-row access observer; fresh parent identity/protection events need explicit consideration without polling. Retain public negative control, safe unsaved-draft behavior, cancel pending private UI callbacks, and never persist cleared presentation state. This source analysis scopes eventual fix after full audit; it does not declare an additional independently reproduced draft defect or add an at-rest encryption feature.

### Row-safe recovery scope, not implementation

Scratch/row-recovery-scope.json inventories variable-width parent fields and full-row callers. Actual table caps:100000UTF16 cell text total, JSON1000000 chars; formatting2000marks. Combined metadata/body/table/ink and non-ASCII must remain byte-exact. Split ink alone does not fix AUD006; a failed-full-read fallback may add a13th query to the legacy451-note budget, so do not hide failure by raising query/window limits. SQLite substring character semantics differ from UTF16 byte indexes. Existing oversized rows need recovery, not silent truncation; actual large-editor Compose layout/IME still needs separate evidence after read fix. Aggregate above32MiB metadata remains unconfirmed resource limitation. Proposed immutable72 public large-open/crash+smallcontrol diagnostic is source plan only, not written/dispatched and not an actual keyboard-save claim.


### Boundary diagnostic actual36/6/0 — AUD009–011 confirmed with scope limits

CI46278474985/job141395039265/sourceca3064:36/6fail/0ignored,ALL26legacy and4newpositive controls pass. APIartifact15317138027ZIP25583SHAdf6c7cd8037aaab50acc2825c5db674eb7bcd67dd27b4b17051ef0fefc1bb571 independentlyAPI/HTMLall8class sums/6exacttraces/stdout/runtime12SHA512 verified. No lint/assemble after failed task/no screenshots.

AUD009: actual rawCards underNativeRoom28/35 throws LIKE or GLOB pattern too complex on50001-character query. PRAGMA options empty forLIKE; do not claim observed exact50000 threshold or actual APK process crash. Ordinary literal%/_/backslash/unmatched controls pass; final parent/date assertion did not mask original SQL error.
AUD010: missingID writes month_offset_0=1 (earlier source note incorrectly assumed-1; corrected), uninstalled909909 writes its state and reports caughtNullPointerException. Internal NPE source not fully traced/no actualdeviceDoS/third-partybroadcast proof. Real installed month/header control passes.
AUD011: real unformatted renderer retains rawU200B versus newline; matcher incorrectly returns ranges0..3AND4..7 for either query. True paragraph-format anchor positive and alloldSearch/Renderer controls pass; futureprovenance handling must preserve both literal and intended synthetic anchor matches, no removal of positiveassertions. No production fixes.

### Arithmetic policy and recovery cross-checks

Existing RunningClockTime (RunningTaskEntry.kt) already implements saturated elapsed/remaining with3passing controls; TaskTimer duplicates unsafe math. Future repair can reuse/extract pure policy without changing scheduling/notifications. Exact mean must not divide a saturated intermediate total; keep BigInteger reference and consider exact quotient/remainder or boundedBigInteger, no chosen implementation/performance claim. Later red-loop parameters were not executed after first failure and must be checked green.

Source recovery inventory also found restore.copyTable SELECT* cursor iteration, whereas backup creation copies DB/WAL pages. A large stored parent could be exportable but not restorable by current cursor copy. This is a source-only extension of AUD006 until an actual encrypted roundtrip regression runs; current live restore transaction should roll back safely. No new confirmed backup defect/data-loss claim yet.


2026-11-29T15:46:47.710643+00:00 — Дополнительная backup-гипотеза AUD006: createBackup копирует DB/WAL без полного parent cursor, restore copyTable читает SELECT *. Подготовлены4 API28/35 encrypted roundtrip cases/25legacy; actual результат пока НЕподтверждён. При сбое проверяется полная неизменность текущего sentinel и cleanup, при успехе независимые bounded reads/hash всего content. Production72 unchanged. Неизвестный context-gap интервал отброшен без начисления.


### AUD006 extension: own encrypted backup cannot restore accepted oversized parent

Actual NativeRoom API28+35 run46280354254/job141400889159:29/2fail/0ignored, all25legacy+2ordinary524288byte controls PASS. BackupManager actually creates encrypted archive for2105344byte parent, then real password unlock/restore fails SQLiteBlobTooBigException at copyTable:254. Exact whole current sentinel note, noteCount1 and temp cleanup assertions passed before failing recovery assertion; this proves rollback scope, not whole-DB equality. Controls independently reassemble whole content via bounded reads and compare SHA/title/dates, isolating restore from the previously confirmed ordinary DAO full-row defect. No window override/no ink/no truncation. APIartifact15317982648 ZIP15934 SHA0e56a09f4e5b959f91d8d02c0849a7dcf553506cb69fa7bcb22e69a9e6df7290/HTMLall4classsum/exact2traces/stdout/runtime6SDK12SHA512 independentlyverified. No lint/assemble after failed task/no PNG/actual Signed UI restore not executed. This expands AUD006 recovery scope; eleven numbered findings remain, no inflated independent-root count. Production72 unchanged.


Session diagnostic46281109086/job141403251456 stopped at test compilation only: installed RuntimeEnvironment.getApplication is not generic. No20 tests ran; hypothesis remains unconfirmed. Report artifact15318550629 ZIP1666 SHAe59bf95cc1565b050c629489a5b69b4465331c60017e1811d43e506e7c928e72 contains only runtime.json; sixSDK12SHA512 independently checked. Corrected one fixture API call, preserving all assertions/20selectors/timeouts. Product72 unchanged.


### AUD012 global lock does not invalidate another pending notebook authentication

Corrected diagnostic46281592994/job141404798008/source2735972:20/2fail/0ignored. Both NativeRoom28 policy cases complete real softwareAESGCM proof after actual second NotesViewModel.lockNotebook or ProtectionSession.lockAll and report accepted=true/unlocked=true; exact whole NotebookEntity equality passes first. All16legacy password/biometric/stale-row tests plus2unrelated-book/current-proof controls pass. APIartifact15318920233ZIP16149SHA2db3f041fb97adb2139b2af7c5d176b704ca96be719971daa488df6a2b0a7f5a/HTMLall4class sums/exact2assertions/stdout/runtime6SDK12SHA512 independentlychecked. No lint/assemble after failedtask/noPNG. First compile-only negative retained. Distinct from AUD002 cached presentation: here the global grant is reintroduced. This does NOT prove actual fingerprint sensor bypass, APK prompt/multiwindow UI sequence, physical device or credential change. No keys/signature/product change. Future revocation policy must invalidate old pending proofs and preserve unrelated/current valid controls. The environment reconnect interval occurred with clock paused and receives no audit credit.


### AUD008 extension: favourite-only ordinary editor save overwrites committed peer body

ActualNativeRoom28 CI46286611161/job141420575447/sourcef5ad2bd:22/2fail/0ignored, all18legacy+2noPeer controls pass. Production VM loadsA, actual RoomSyncDataSource.applyChanges commitsB and test verifiesB inDB, then public toggleFavorite/saveNow accepts and writesoldA despite no local body-edit callback. Both plain notes and tasks affected; favorite=true/UUID/createdAt preservation assertions passed beforeexactcontentfailure. APIartifact15320248887ZIP15158SHA327bfd398314bbf5f0a5c3479250105c8d021fa57c2938352b2ca543b879cc36 independentlyAPIHTMLall4class sums/exact2traces/stdout/6SDK12SHA512verified. This expands AUD008 stale editor save scope beyond explicittransformapply;12numbered findings remain, no inflated rootcount. No AIcalls/actualminifiedtwoDeviceUIconvergence/global last-copy-loss proof. No lintassemble orPNG afterfailedtest. Product72 unchanged; fixes only after full3activehoursaudit.


2026-11-29T17:05:39.129152+00:00 — Дополнительная UNCONFIRMED preview-гипотеза: manifest<64KiB с deeply nested unknown arrays может выйти за Exception boundary. DeclaredkotlinxJSON1.7.3 officialTreeReader/lexer canonicalGitblobSHA independentlyverified; sourceevidenceJSON retained, not a runtimejar/CVEclaim. Objects switchstacklessdepth200, complexarraynesting notcovered; typed unknown skipiterative; formatting/table runCatching catchesThrowable, so not broadly calledcrashing. Prepared27cases(2new actualinspect+25legacy); no productfix.


### AUD013 bounded backup preview escapes Exception boundary as StackOverflowError

ActualRobolectric28 CI46287689589/job141423974853/sourcee2f5e6e:27/1fail/0ignored. Actual BackupManager.inspect receives277byte ZIP/40088byte manifest below64KiBcap,20000nestedarrays inunknownfield; errorType java.lang.StackOverflowError propagates from recursive JsonTreeReader arrays. Ordinarydepth8/104byte manifest/222byte ZIP preview passes and all25legacy archive/crypto/integration cases pass. APIartifact15320354913ZIP15786SHAac85ce4a244da49204ef3811e98965cea99902fc82fc04e5ddebe9be3996a7ad/HTMLall4class sums/exactfailure/stdout/6SDK12SHA512 independentlyverified. Declared1.7.3 upstream canonicalGitblob proof kept; actual resolved runtimeJAR hash not measured. Source BackupCoordinator.operation also catchesException only. No actual Signed APK file-picker/process crash, remote exploitation or CVE claim. No lintassemble/PNG afterfailedtask. Product72 unchanged;13numbered findings, no fixes before3activehours.


## 2026-11-29T17:32:56.408820+00:00 — actual signed72 editor/Intent observations

Native46289550138/job141429784749 completed both28/35, artifact15320784147 ZIP2372969 SHAa4c90aea9be31ce8e3c395c5dd2e228bba1fa78eb500cdcb8f9fc3a85aff844d. Independent exactAPK/pin/source/compiledmanifest/currentnormalcallerUID/task/nonce/wholeRows verification passed; ALL16 fresh originals ACTUALLYVIEWED/hashbound.

AUD006 extension: seeded2105344byte ordinary public record causes actual process fatal SQLiteBlobTooBigException on open in both versions;32KiB control opens and wholeNotes logical hashes remain equal. No actual keyboard2MiB-save measurement.

AUD014: exported QuickNote consumes reserved draft keys from separate foreground ordinary caller normalUID10070/10212. Known synthetic public UUID row is overwritten and converted to task without NoteLS input/save tap. Empty launch and protected-row controls preserve whole current rows; original private text absent. No arbitrary UUID discovery/background launch/private bypass claim. This makes14 numbered findings; AUD006backup+large-open and AUD008favorite are extensions, not extra roots.

Proof [editor-intent-native4](postqueue-2026-11-29-editor-intent-native4.json). Initial independent verifier rejected aapt2 boolean=true rendering; actual typed attribute inspected and strict equivalent boolean parser corrected, no APK/probe/assert/deadline change or CI rerun. Production72 unchanged; no fixes before full3activehours.


Task-password diagnostic46293363356/job141441739574 completed25/4/0: all21legacy pass; four newcases time out15s VIRTUAL before realRoom/KDF barrier. No task-policy conclusion, no newfinding. Negativeproof task-password-red13-first.json; correction moves only two15000ms waits to realDefault dispatcher with same positive conditions/assertions, no app changes. Source-review4 bundles7 additional source/host scopes and exact hashes; no extra confirmed defect.


### AUD012 extended: real task-password proof ignores explicit revocation

Corrected diagnostic46294086218/job141444005959/sourcef3f3acc0142a7d3afaa2b4e3aec6fe68b485de0a actual25/2fail/0ignored; all21legacy and2unrelated/current controls pass. Actual original-provider PBKDF2 finishes before explicit task/globallock, after which releasing its result yieldsaccepted=true/unlocked=true and exactwholeTask unchanged. Fourstdoutprints and2exactpolicyassertions independently verified withAPIartifact15323367716ZIP16471SHAb98e5cff0ca0065aeb7ef816b413b69f17ae3681c78de1f3e36310ea44ee3d27/HTMLall5classes/runtime12pins. Earlier25/4virtualclockharness failure retained separately; current25/2confirms task-password extension ofAUD012, not an extra numberedroot. No actualAPK/passwordprompt/sensor claim, no lintassemble afterfailedtesttask. Product72 unchanged.


### AUD015 blank draft notebook choice blocks first drawing

CI46294878028/job141446472449/sourcee50c4750ba25de1f01b000ea90bc801964b99f4a actual19/2fail/0ignored. Two NativeRoom28/productionVM cases assign ordinary or unlocked protectedbook to blank newdraft, saveNow leaves it legitimately empty/uninserted, then Adddrawing yields readable=false/drawingPresent=false. Directprotectedroute/unparenteddraft controls draw/save correctly; ALLNotebookCreation10+DrawingEditor5 pass. IndependentAPIartifact15323601659ZIP13773SHA1312962c8357ae94e8a3d1051169f45ecd2dd423b4f8e7dcbb0a43f43ddb81dd/HTMLall3classes/exact2asserttraces/fourprints/runtime12pins verified. Production picker directly invokes assignNotebook; no new actualAPK/Composepointer run or lostexistingnote claim. Failure precedes finalsave/parentwholeequality assertions; those are not claimed executed forfailedcases.15numberedfindings; no productfix before3activehours.


## AUD-016 — bounded AI response nesting (offline SDK28/35)

Diagnostic46296225644/job141450713704 completed38/6/0: all26legacy and6ordinary-depth controls pass. All3existing transports fail on both SDKs with exact org.json.JSONTokener recursion/StackOverflowError escaping their Exception boundary; response40118/40202bytes remains below64KiB, connection cleanup passes. All HTTP connections are in-memory, connect() forbids real network; no provider calls or new models. This is a separate parsing boundary from backup kotlinx AUD013, grouped as one finding for all3transports. ActualSignedAPK/provider response not executed. IndependentAPI/HTML/classes/runtime12pins/exact6traces/12prints proof: `postqueue-2026-11-29-transport-json-red15.json`. No product fix applied.


## AUD-008 extension — actual signed72 public two-editor favorite

Native46297840842/job141455762861 onunchangedSigned72 completedbothAPI28/35. Plainnotes andtasks: firsteditorA→secondMainnewOStask/samePID→realbodyappendPEER_B commitsB→focusfirstwithoutwrite→publicFavorite savesoldA. Rawwholeidentity/title/parent/task/createdAt invariants andDBB-beforefavorite verified; all4single-editorfavoritecontrols retainbody. IndependentAPI/archive1632382bytes/SHAff5727defa566e4b272ee3738796334427d3da81da7c16aee0ab8df721a1bb1a/actualPMinputpin/24freshXML/taskrecords/34frozenreadstates checked. **All24freshoriginalPNG actuallyviewed/hashbound**, copiededitor-peer-native5; firsteditoroldA andsecondB visible onbothAPIs. Rootonlyreadinspection explicitlySIGSTOPallfixturethreads, copiesDB+WAL/read-onlyhostSQLite, SIGCONTfinally; no runtimeDBmutationexceptpublicUI afterinitialseed. Notphysical/uninterruptedflow/globalallcopylossclaim. This extendsAUD008, countremains16; notfixedpass. Proof `postqueue-2026-11-29-editor-peer-native5.json`.


## AUD-017 — existing reminder local date shifts in date dialog

46298670834/job141458338664 completed19/3/0: all13legacy andUTC+2separateTaskDeadline controls pass. ActualproductionEditorDialogs/loadedVM/NativeRoom/NativeCompose28: existingJan1 local reminder inMoscow00:30/+14_00:30 forwardsDec31 fromDatePicker Next; -11_23:30 forwardsJan2. Fourexactstdoutrows andthreepolicyasserts independentlyverified withAPI/HTML4classes/runtime12pins. WholeNoteEntityunchangedassertexecutes BEFOREdayfailure. No finalSave/reschedule, signedAPK/physicalDST/screenshot claim. This differsfromAUD007time-eventrefresh. Proof `postqueue-2026-11-29-reminder-timezone-red16.json`. Countnow17, no productfix.


## AUD-018 — previously posted ordinary reminder after notebook protection

Corrected46304662837/job141477155372 completed21/2/0: all15legacy and4newunrelated/currentgenericcontrolsPASS. API28+35 realReminderReceiver/protectNotebook/Room andexistingrunning/subtaskrefresh bodies: freshalarmhidden=true butactiveordinaryalertstillSYNTHETIC_POSTED_TITLE; wholeNoteEntityunchangedassertbeforepolicyfailure. Source/publicationboundarydifferentfromAUD002editor/sessioncache. NoactualSignedSystemUI/physicalnotification orrecallingpreviouslyseencontentclaim. API/HTML4classes/runtime12pins/exact2traces/6prints andexact3fixturecontext-onlydiff independentlyverified; first21/6MainLoopernegative retained. Proof `postqueue-2026-11-29-posted-reminder-red17-fixed.json`. Countnow18; no productfix.

### AUD-019 — Saturated accepted sync version erases new local dirty on late ack

NativeRoom28/35 actualimportDTO.MAX → capturesnapshot → publicNoteActions.PIN → oldmarkSynced clearsdirty, whilePINandwholeotherfieldsremain. Actual13/2/0, ordinary/MAX-1fournew+sevenlegacycontrolsPASS; proof`postqueue-2026-11-29-sync-version-red18.json`. No actualtwopeer/network/ordinaryMAXclock/bodylossclaim. Candidatefixnotapplied; preservelegacyquerybudget/concurrency/byteexact.

### AUD-018 extension — actual signed72 SystemUI on Android28/35

Native6 run46306741926/job141483726503 actualsameSigned72/publicProtectNotebook→owneralertstillpublic,unrelated+initialgenericcontrolsPASS. Whole3Notes+unrelatedBookunchanged/actualnewPBKDF2/2qemuroots/8freshXML/all8originalPNGACTUALLYVIEWED. ROOTprivateReceiverfixturebroadcast triggeredinitialdelivery; notexternalreceiverexport/naturalscheduler/physicalphoneclaim. ExplicitSIGSTOP/read-onlyDBWAL/SIGCONTinspectionpauses. Proof`postqueue-2026-11-29-posted-reminder-native6.json`. Extends018, notnewroot/fixedpass.

### AUD-020 — Actual Android35 alarm quota rejected but recovery acknowledged complete

SameSigned72:501persistedfuture reminders→500actualAlarmManagerentries/platformwarningquota500forUID10210→pending=false/cursor0. Android28all501 andbothsmall10positive; wholeNotes+Booksunchanged. Job46308801640failedONLYlaterimmediatecleanupassert; strictnegativeproofretainsactualfailure, freshcleanupzero/Launcher/noFATAL, ALL5originalPNGviewed. No future7-daydelivery/physical/OEMuniformityclaim. Proof`postqueue-2026-11-29-alarm-capacity-native7-second.json`. Scriptcleanupnowboundedexisting15s/19hostPASS, no thirdretrysolelygreen/no productfix.


2026-11-29T21:17:02.317981+00:00 — AUD013 extension, not new root: offline authenticated FrameTransport/SessionCrypto/typed SyncMessage diagnostic46310059448/job141494196381 actually30/2/0, all22legacy+6newcontrols passed. Unknown20000-array field before discriminator produces JsonTreeReader StackOverflow on28/35 at40152bytes; same field after discriminator decodes, depth3 both orders pass. Exact independent GCM payload decryption before parser passed. APIartifact15328894574ZIP16526/SHA08a2ee1dd53edf614fa93c4c1c7024fa55eda28238f9f44b0ae1bfec112dc70a/HTMLall5classes/8actualstdout/runtime12pins independentlychecked. Same underlying kotlinx recursive-array failure as backupmanifest; canonicalrootcount stays20. No socket, actual network, realkey or Signed APK parser execution; no productfix. Proof `postqueue-2026-11-29-sync-json-red19.json`.


2026-11-29T21:38:33.504169+00:00 — ACTIVEAUDITCOMPLETE10805756ms/147closedintervals.20confirmedUNFIXEDroots; allproductionappremains72. Canonicalfinalsummary: postqueue-2026-11-29-summary.md. Localarchivedevidenceintegrity25uniqueartifacts19JUnit6native/67originalPNGcopies checked. Latestusercancelledchattransfer; phaseoptimizationHERE,0msbeforefirstactualfix. No productpatchinthisaudit.
