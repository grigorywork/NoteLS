# Активный аудит после87–97 и рефакторинга

Baseline verified1.10.72/code95/Room21, runtimeb165e4877d49ed883284ace95ceabb3d6ff46974, closeaf1f6578b2bd9d25aa828959b0cdc193335d230f. Все прежние gates завершены; proof ../editor-maintenance-1.10.72-verification.json. Текущая ветка codex/post-queue-audit-2026-11-29. Production app не изменён, нового73кандидата нет.

Поручение: НОВЫЕ3фактическихACTIVEhoursaudit →3ACTIVEhoursfixopt. Реальные закрытые UTC интервалы/счётчики — ../post-queue-2026-11-27-state.json. Implementation/refactoring/CIqueue+wait/сетевоеожидание/idle/паузы/overlap исключаются. Открытый интервал при прерывании не превращать в засчитанный idle хвост. Находки/тесты не заменяют длительность; оба3hокна НЕзавершены.

## AUD-001 — большая заметка вместе с рисунком

Статус: static risk identified, **runtime ещё НЕ воспроизведён**, дефект пока не объявлен подтверждённым. getSyncSnapshotSince выбирает notes.* и linkedDrawingData в одной строке курсора; RoomSyncDataSource использует этот SQL snapshot до relation batches200 и последующего hashing внеTX. Стандартный CursorWindow Android28/35 равен2048KiB по официальным исходникам; источник/строки/SHA256 — postqueue-2026-11-29-platform-evidence.json. OEM overlays/Robolectric поведение проверяются отдельно, размер окна тестом не уменьшается.

Обычный текст около2MiB не обрезается EditorDocument: изменение применяется до предупреждения history limit. Поддерживаемый рисунок ограничен256KiB/8000points/256strokes, общийSyncMessage frame32MiB. Сумма валидных полей может быть больше одногоCursorWindow, оставаясь меньше wire frame. Существующий StreamingRoomTest проверяет451маленькуюзаметку/крошечныйрисунок и <=12SELECT/единственный drawingJOIN/consistent old snapshot/hashoutsideTX/5swriter, не этот размер.

Добавлена только диагностическая NativeRoom регрессия SyncCursorWindowAuditTest, пока НЕскомпилирована/НЕзапущена.3кейса наSDK28+35 (6expected): отдельное чтение большого родителя и полноценного известного рисунка; ordinarysync безрисунка; ordinarysync с темиже данными+проверкой SHA/UUID/parent/dates. Frame кодируется настоящим codec и должен быть меньше прежних32MiB; никакого изменения CursorWindow/defaults/production/порогов/таймаутов. Вместе со StreamingRoomTest4 ожидается10tests, НЕpass доactualreport. Если native simulation не воспроизведёт риск, это НЕдоказательство Android APK: классифицировать фактический результат/при необходимости отдельный actualAndroid diagnostic.

До3активныхчасоваудита production fixes не применять. Реальные исправления после аудита требуют новой версии, target/full/Signed/independentAPK/freshALL97native/64originals, прежних signingpin/Room/privacy/battery guards. No localSDKGradle/no subagents/newautomation/comments. Подробные находки — postqueue-2026-11-29-findings.json.
