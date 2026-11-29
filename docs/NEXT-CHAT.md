# NoteLS — точка продолжения

Этапы 87–97 и рефакторинг закрыты. Текущая работа — **новые 3 активных часа аудита, затем 3 активных часа исправлений и оптимизации**. Пользователь разрешил автономное продолжение, включая ожидания CI; не завершать ход только ради ожидания. Нового исполнителя, subagents или automation не создавать.

Последний проверенный installer: **1.10.72 / code95 / Room21 / data2 / security3**. Основной код приложения после рефакторинга не менялся. Исправления версии73 ещё не начинались: сначала закончить аудит. Проверенные ранее гейты не означают отсутствие найденных позднее дефектов.

## Текущий checkpoint, 29 ноября 2026, 15:28 UTC

- Main: `af1f6578b2bd9d25aa828959b0cdc193335d230f`.
- Рабочая ветка `codex/post-queue-audit-2026-11-29`, checkpoint `dc34ae52ebc86b5d3b15aa6f77b175d68c8524cb`. После него могли измениться документы/ledger; проверять дерево.
- Production runtime: `b165e4877d49ed883284ace95ceabb3d6ff46974`. Audit branch добавляет диагностические тесты, сценарии и доказательства; это не новая версия приложения.
- Аудит: **3 134 764 мс из 10 800 000**; оптимизация: **0**. Это снимок, точные текущие значения и UTC интервалы — `docs/post-queue-2026-11-27-state.json`. Ожидания CI/сети, idle, паузы, прежнюю реализацию и рефакторинг не считать.
- Единственный текущий diagnostic CI: **46278474985**, source `ca3064664bef6405d474db02439e5f03e4572912`, temporary branch `codex/postqueue-boundary-red8`. Ожидается 36 тестов (10 новых +26 прежних); результат ещё не подтверждён. App/test заморожены, второй dispatch/Gradle запрещён. Diagnostic `--tests` workflow не сливать в main.

## Результаты аудита

Восемь находок и точные границы доказательств: `docs/audits/postqueue-2026-11-29-findings.json`, отчёт `docs/audits/postqueue-2026-11-29.md` и связанные verification JSON.

1. Большая заметка + рисунок переполняют общий cursor-row синхронизации. Подтверждено NativeRoom и отдельным actual Android SQL на API28/35; отдельный SQL helper не APK NoteLS.
2. **Actual подписанный APK72, Android28/35:** после обычной блокировки блокнота во втором стандартном окне первое окно продолжает показывать приватный заголовок/текст. Повторный запрос пароля подтверждает блокировку; task/PID/XML и неизменность целых note/book строк проверены независимо. Все 6 свежих оригинальных PNG осмотрены. Proof `postqueue-2026-11-29-privacy-native3.json`; это подтверждённый дефект, не успешный гейт исправленного приложения.
3. Переполнение суммы и среднего длительностей в аналитике.
4. Переполнение основного таймера/завершения задачи при предельных импортированных значениях.
5. Приём файла после удаления его attachment-row оставляет файл без записи в базе.
6. Редактор принимает body больше 2MiB, после чего обычное чтение parent-row падает; рисунок не нужен. Подтверждено VM/NativeRoom28/35, не actual APK save-flow.
7. Месячный provider игнорирует события даты/времени. Подтверждён вызов provider под Robolectric; реальная полночь не измерена. Platform evidence учитывает ограничения фоновой доставки; manifest-only исправление не считать достаточным без проверки.
8. Apply преобразования может перезаписать peer revision, появившуюся после access-read. Детерминированный real Room barrier, без AI/network. Прежняя capture/save-mutex защита проходит; это отдельная apply-гонка.

Текущие 10 новых boundary cases проверяют очень длинный LIKE, отсутствующий widget ID и literal U+200B против синтетического paragraph anchor. Пока не объявлять эти гипотезы подтверждёнными. Предыдущие RED прогоны сохранены; не ослаблять assertions, query budget, данные или timeouts.

## Продолжение

Сначала свежие `AGENTS.md`, `docs/CODEX-HANDOFF.md`, `docs/requests-2026-11-27.md`, конец `agent.md`, ledger, scratch `notels-postqueue-audit/current-checkpoint.json`, реальные refs/tree/processes/Actions. Metadata исходного чата ранее зависал; не reset/restart и не повторять бесконечно. При живом конкурирующем исполнителе не менять дерево.

`active_clock.py` начинает конкретную работу и закрывает интервал до CI/network wait/idle. Не начислять неизвестный хвост после прерывания. После 3 активных часов — исправления с target/lint/assemble → normal FULL → existing auto Signed → independent APK/source/pin/Room → fresh ALL97 API28/35, все 64 оригинальных PNG и проверки новых дефектов. Сохранять public-editor negative controls, приватные drafts/modal/input и byte-exact восстановление больших записей; планы в scratch — не реализованные исправления.

No local SDK/Gradle builds, только GHA. Подпись/Secret прежние, без bootstrap/ключей/login requests. No reset/clean/forcepush, GitHub comments/внешних сообщений/дубликатов. Полные ограничения — AGENTS. Исполненные publish/save/ready/close helpers с устаревшими leases не повторять.

Installer72: https://github.com/grigorywork/NoteLS/actions/runs/46265210835/artifacts/15312610386 . Proof `docs/editor-maintenance-1.10.72-verification.json`. Исторические handoffs сохранены byte-exact в `docs/archive/handoffs-2026-11-29/manifest.json`.
