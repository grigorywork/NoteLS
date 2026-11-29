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
