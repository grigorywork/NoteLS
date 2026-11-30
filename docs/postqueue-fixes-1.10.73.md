# Исправления после активного аудита — кандидат1.10.73/code96

Аудит завершён:10805756actualACTIVEms/147интервалов. По последнему уточнению пользователя работа продолжается автономно здесь;3активныхчасаисправлений/оптимизации считаются отдельно от CI/сети/пауз/admin.

Кандидат73/Room21 не является installer. Последний проверенный installer72; main остаётся на его закрытом refactor checkpoint. Подтверждены20неисправленныхнаходок в docs/audits/postqueue-2026-11-29-findings.json; отсутствие ошибок ещё не заявлено.

Первая группа изменения кода направлена на AUD002/012/015: ограниченные текущими операциями auth attempts с атомарным отзывом/выдачей, сохранением freshRoom binding и очисткой отменённых владельцев; whole-editor current-session render и late-input/modal/media guards; корректный выбранный родитель пустого черновика и его event invalidation. Добавлены проверки ресурса после disposed scopes, исходного фото и нового защищённого родителя; усилен same-UI-turn callback контроль существующих приватных редакторов.

Target1:17классов/107ожидаемыхпроверок, включая10NotebookCreation, прежниеNotebookBio/Diary/History/Voice/Find/Photo/protection controls. Счётчик expected НЕ означает pass. Kotlin compile/lint/assemble выполняются толькоGHA. Никаких assertions/deadlines не ослаблено. Пока ни focused runtime, ни actualSigned73, ни native73 не выполнены.

Остальные подтверждённые причины ещё требуют исправлений. Все audit-regressions остаются в очереди normalFULL; нельзя удалять/игнорировать их ради зелёного частичного FULL. До выдачи изменённого APK требуются реальные targeted/full/Signed/independentAPK/actualALL97API28+35/64freshoriginalPNG и relevant fixed-behavior proof. Подпись/Secret/Room21 identity/исходныеиконки/4AI модели остаются прежними.


Target1 фактически завершился107/4/0 (103pass,17classes), app/test compiled, lint/assemble после падения не выполнены. НезависимаяAPI/ZIP/HTML/classnames/runtime12pins проверка: docs/postqueue-fixes-1.10.73-first-targeted.json. Все9оригинальныхPNG осмотрены; приватные тексты после отзыва скрыты, public control сохранён. Это не proof нового releaseAPK.

Четыре реальные причины исправлены в следующем кандидате, без изменения tests/assertions/deadlines: inactive coroutine owners отвергаются до регистрации auth attempt; authorized closing UI остаётся видимым при отключённых действиях; queued Voice focus/final callbacks привязаны к текущему editor owner; scalar access/date snapshot сохраняется по identity даже при locked session, а доступ вычисляется динамически при каждом использовании. Целевой повтор: те же107/17, expectedNOTpass до фактического результата. Остальные17root causes ещё не исправлены.


Target2: actual107/0/0, все17классов и прежние107case names независимо проверены. **Общийrun FAILED lint**,1StateFlowValueCalledInComposition в исходном audit ReminderPickerTimezoneAuditTest:59 (сама причина часового пояса пока не исправлена). Fixture теперь collectAsState; assertions/timeouts/clock прежние, без suppression/baseline. Все9freshoriginalPNG осмотрены/hashbound; proof docs/postqueue-fixes-1.10.73-second-targeted.json. Это не закрытие3root causes/неreleasepass.

Следующая группаAUD003/004: точное среднее BigInteger, насыщенная сумма, первичный stopwatch/countdown используют прежний RunningClockTime, положительный countdown start не переполняет дедлайн. Сохраняются прежние46numeric/controlcases и107privacy/auth/draft; добавлена1проверка переполнения запуска. Target3 expected154/25classesNOTpass, normalFULL/Signed/native73 ещё не запускались.


Target3 фактически154/0/0 в25классах, lint0error/29warning/3info и assemble success. API/ZIP/HTML/allnames/runtime12pins проверены независимо,8PNG byteequal уже осмотренным target2 и1freshchangedVoice original осмотрен (толькоfooterdate). Proof docs/postqueue-fixes-1.10.73-third-targeted.json. Это частичный targeted-pass, кандидат73 ещё неinstaller.

Следующая группаAUD001/005/006: обычные identity/day/trash/dirty readers и единый joined sync snapshot читают bounded UTF8BLOB→HEX fragments в одном фактическом SQL; полная сборка байтов до декодирования сохраняет NUL/supplementary/null/все30полей, старые privacy/order/limit и Room21 schema прежние. Restore остаётся после staged validators и внутри прежнего live TX/FK-порядка, переносит типизированные bounded фрагменты без ATTACH и усечения. Pending attachment публикуется только при свежей существующей metadata row того же родителя. Streaming counter теперь считает WITH как read, прежний <=12, exactvectors, hashoutsideTX/5s writer без ослаблений. Добавлены6NativeRoom SDK28/35 cases aggregatefields/NUL/UTF8split/unknownink/typedbackup; весь этот новый код ещё НЕcompiled/verified.


Target4 остановился ДО Java/Gradle/tests: historical cursor SQL fixture читала изменённый working NoteDao, хотя сама декларирует immutableSOURCE72b165.178hosttests/1setUpError;99JUnit не запускались, processor не выполнялся (room ZIP содержит checkout schema). Исправлен только harness: исходный NoteDao72 сохранён byte-exact snapshot/SHA256 и извлекает прежний диагностический SQL. Все старые native assertions/window/quota/deadlines прежние, новый184host+3runtime-prep host pass. Productapp/test EXACT4a5a. Next target4b те же99/16, ожидаемый счётчик неpass. Proof docs/postqueue-fixes-1.10.73-fourth-targeted-host-failure.json. Старый SQLfixture остаётся отрицательной исторической диагностикой, не доказательством исправленного reader.


Storage target4b: actual99/2/0,97pass, app/test compiled, exact runtime12pins/184host/Java35 подтверждены. Все прежние knownink+body, large editor save и own encrypted backup restore cases проходят28+35; Streaming4 (включая WITH в<=12 и5s writer) и orphan3 проходят. Две ошибки — только новый generic typed-copy fixture до начала переноса: RoomDatabase.assertNotMainThread на runInTransaction:75. Исправлен TESTONLY dispatch wholecomponentcase на Dispatchers.IO, как real BackupManager; запрет mainthread остаётся, assertions/deadlines прежние. Target4c expected99/16NOTpass, productionapp EXACT4a5a. Proof docs/postqueue-fixes-1.10.73-storage-second-targeted.json. Lint/assemble после test failure не выполнены; Signed/native73 ещё нет.


Storage target4c: actual99/0/0 в16классах, lint0error/29warning/3info/assemble; API/HTML/allcases/runtime12pins/184host/Java35 independently verified. Actual GHA processor export21 byteequal source identity0610…/9entities; это не APKproof. Proof docs/postqueue-fixes-1.10.73-storage-targeted.json. В report нетPNG (этот набор не сохраняет снимки UI).

Далее восемь boundaryпричин применены, ещё НЕcompiled/verified: iterative quote/escape-aware64depth preflight manifest/envelope/SyncMessage/3existingAI before recursive parse; typed public Intent allowlist отдельно от genuine saved registry; localday UTCmidnight толькоinitialreminderDatePicker; boundliteral INSTR/LOWER без LIKE complexity и без усечения; installed monthwidget guard до prefswrite; дата/время/zone event refresh и одинinexactnonwakeupRTCday PI/privateReceiver толькоприwidgets; renderer-origin paragraph annotations сохраняют исходные U200B/Newline различия иUTF16offsets в edit/preview. Нет новых observers/poll/service/wakelock/платных вызовов.

Существующие generated-anchor positive ranges сохранены через явную provenance API; оба rawliteral negative fixtures прежние. Старые query-unit LIKE/ESCAPE implementation checks заменены проверками literal bound arguments/no interpolation, а реальные SQLite `%_\` controls сохранены и усилены50,001matching positive обоихSDK. Добавлены genuine Activity saved-state и malformed option controls, depth/escape и DST boundary случаи. Естественнаяполночь/physicalphone/lastwidgetremoval не объявлены выполненными; privatePI и actualHostdelete ещё требуют свежихnative gates. Target5 exact source-derived count вscratch/target5-plan.json, expectedNOTpass.


Boundary group: focused188/0/0/all33classes,lint0errors31warnings3info/assemble passed;3freshoriginalPNG actuallyviewed. Proof postqueue-fixes-1.10.73-boundaries-targeted.json. Two new static Context lifetime warnings addressed by weak application-context identity cache in following candidate; no suppression.
Remaining state batch APPLIEDUNCOMPILED: three-way peer field merge/conflict preservingdraft/history+atomic transformwrite-source guard; existing-event reminderprivacy/UUIDowner+disabledcountercleanup; conservative MAXACK notes/books; failedrequiredalarmsdurablepending;220/41class meaningful focusedplan EXPECTEDNOTpass. Full source inventory1202/276 expected only/uncompiled; no FULL/Signed/native73 yet and no all20fixed claim.


## 2026-11-30T00:20:44.024460+00:00 — focused loading diagnosis and release harness preparation

State target6b actual232/1/0:231pass, one unchanged legacy QuickTransform ready-panel15s timeout. The isolated original4UI+3capture cases with branch-only stage markers passed7/0; both capture effects completed, so this does not establish a root cause or fix. The test-only diagnostic job later failed because its unused cloud-debug packaging step expected output-metadata.json withoutassemble; no APK/lint claim. Broader264-case diagnostic retains all232 and adds9queued-setup,12fragment-ordering,6large-row and5existing list-protection controls. Expected264 is not a pass. No instrumentation or diagnostic selectors will merge.

Corrective release scripts/workflows and synthetic unsafe72 raw fixtures are integrated;204host guards and AST/YAML/bash syntax passed. New disposable clock-host Java35 and all signed73Android checks remain pending. A source/host-SQL reproduction suggests tied sort keys can interleave fragments; NativeRoom regressions are pending, not a new audit finding.


## 2026-11-30T00:38:51.688044+00:00 — confirmed setup and ordering follow-up

The broader temporary diagnostic executed264/14/0 with all47class counts and6runtime12SHA512 independently verified. All original232cases passed. Ten new NativeRoom failures proved that equal business sort keys interleaved different notes fragments; both identity-order controls passed. Three real PBKDF2 cases proved queued credential setup could regrant after global lock (AUD012extension, not a new audit root). One unrelated-editor control timed out joining all new ViewModel children; it did not reach its grant assertions, and the exact waited child was not captured.

The corrective source now adds note ID before fragment index, preserving all business ordering and byte-exact fields. Setup uses existing bounded owner revocation tickets and fresh credential/identity checks; notebook access publishes only after credential commit with a new fresh-owner transaction. The proper fixture waits for the existing protection busy state or completion callback with the same15seconds, retaining every whole-owner/grant/current-password assertion. No diagnostic markers, original QuickTransform test changes, schema change or timeout increase is included. Proper264/lint/assemble and full/Signed/native/manual gates remain pending.


## 2026-11-30T00:58:01.767785+00:00 — normal full readiness

Proper target7 passed264/0/0 across47classes with lint0errors/29warnings/3info,205host guards and fresh Java35 clock-host compile. Actual Room21 artifact equals trusted schema; all10freshoriginalPNG were viewed and hash-bound. These development gates are not an installer proof. The unchanged tested app/test tree enters normal main FULL1223expected/278classes, then existing automatic Signed, independentAPK inspection, both native flows and138fresh original manual views. The minimum3activehours remains required; CI/network/idle are excluded and source/docs freeze uses a scratch accounting journal until final close.


АКТУАЛЬНО2026-11-30T01:38:09.371163+00:00: FIRSTFULL46332072227/job141563961775 ACTUAL1223/1/0/all278/1222controls; no lint/assemble/Signed73/APK73. Actual35 diagnostic46335341727 independently measured visible+capturedpeerB/whole-rowno-op AND truly-later-peerSTALErefusal on28+35; originalfailure retainedthere. TESTONLYfixture now establishes genuinepeer AFTERcompletedprotectionflush, retainsALLoldassertions/deadlines, adds exactpositive visible/captured/whole-rowcase. Productappunchanged; proper269/48/full1224EXPECTEDnotpass. Failedsourcefreeze journal honestlyreconciledaftercompletedCI; optimization7345629/10800000, minimumNOTdone/noidlecredit. Mainstillfailedsourceeeba7fe7d4eb42001e3f6f755174dc1150df2987/installer72. No duplicateGradle/dispatch/nextimplementation. Oldready/target/closehelpersstale; newtarget8freshmarkers; finishHEREautonomous.


АКТУАЛЬНО2026-11-30T01:52:08.052364+00:00: propertarget8 ACTUAL269/0/0/all48/lint0/205host/newarmedJava35/Room21trustedbyteequal/ALL10freshoriginalPNGviewed. App/testsource75528ff1774f6d40bce9f93ca25dd92d0057b13c, productionmain/scripts EXACTfirsttested9c4; firstFULL1223/1 retained. Testonly genuineSTALEfixture keepsEVERYoldline/assert/15s +ONEexact visible/capture/no-op positive. EnteringNEWnormalmainFULL1224/278EXPECTEDNOTpass; no Signed/APK/native73yet, installerstill72. Main/app/test/docsFROZENuntilfull/Signed/rawprimary+critical/138freshoriginalmanual. ClockSCRATCHjournalhashbound, canonicalledgerimmutableuntilfinalreconciliation. Optimization7829351/10800000closedactualms/audit10805756CLOSED; CI/network/idleexcluded. Newready-fixture8/currentinventory/gates required; alloldhelpersstale/no duplicateGradle/dispatch/endturnonlyCIwait. FinishHEREautonomous/noquestions/handoff/subagents/newautomation.


АКТУАЛЬНО2026-11-30T03:26:30.928627+00:00: priorFULL1224/0 and independentSigned73 succeeded but nativeAPI35failed redundant direct-read NoRoot. Actualoffline96/24 confirmsAUD016dialectextension(all4families/3existingroutes/API28+35,72controlsPASS). ProductJsonDepthonlynowrejectsnonstandardlexemes, old48failingcasesretained+4lexicalguards. Harnessfourdirectreadsreuseexisting15s/narrowNoRoot; noextraquerytap/forceIME/assertionchange. Proper100/9classes/full1276/280 EXPECTEDNOTpass. Mainstilledb7a7da38ba0e0676d3d61ba0a9332c37ee945f/installer72. Optimization8946538/10800000actualclosedms; auditclosed. No newAPKpass; allfuturegatesfresh; finishHEREautonomous.
