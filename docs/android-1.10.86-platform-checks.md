# NoteLS 1.10.86 на Android 8–17

На 15 официальных образах Android x86_64 проверен один и тот же подписанный APK версии 1.10.86, код сборки 107.
В каждом окружении приложение установилось и запустилось. Месячный виджет показал 35 дат и открытую запись при прозрачности 35%.
Сетка и запись остались на том же виджете после завершения процесса NoteLS.

[Подписанный APK в ZIP](https://github.com/grigorywork/NoteLS/actions/runs/47527270921/artifacts/15936316593)

SHA-256 APK — `b4b00f4fb37d3b6dcbdf83e583cc83593ed2475e14a0d33aea11b7db867b0e19`.

| Android | API | Протокол проверки |
|---|---|---|
| 8.0 | 26 | [Скриншоты и результат](https://github.com/grigorywork/NoteLS/actions/runs/47535189469/artifacts/15938902150) |
| 8.1 | 27 | [Скриншоты и результат](https://github.com/grigorywork/NoteLS/actions/runs/47535189469/artifacts/15939366520) |
| 9 | 28 | [Скриншоты и результат](https://github.com/grigorywork/NoteLS/actions/runs/47535189469/artifacts/15938648164) |
| 10 | 29 | [Скриншоты и результат](https://github.com/grigorywork/NoteLS/actions/runs/47535189469/artifacts/15939655853) |
| 11 | 30 | [Скриншоты и результат](https://github.com/grigorywork/NoteLS/actions/runs/47535189469/artifacts/15939626473) |
| 12 | 31 | [Скриншоты и результат](https://github.com/grigorywork/NoteLS/actions/runs/47537869211/artifacts/15939933365) |
| 12L | 32 | [Скриншоты и результат](https://github.com/grigorywork/NoteLS/actions/runs/47535189469/artifacts/15940170227) |
| 13 | 33 | [Скриншоты и результат](https://github.com/grigorywork/NoteLS/actions/runs/47535189469/artifacts/15939682959) |
| 14 | 34 | [Скриншоты и результат](https://github.com/grigorywork/NoteLS/actions/runs/47535189469/artifacts/15939932388) |
| 15 | 35 | [Скриншоты и результат](https://github.com/grigorywork/NoteLS/actions/runs/47535189469/artifacts/15940156613) |
| 16 | 36 | [Скриншоты и результат](https://github.com/grigorywork/NoteLS/actions/runs/47535189469/artifacts/15940073246) |
| 16 QPR1 | 36.1 | [Скриншоты и результат](https://github.com/grigorywork/NoteLS/actions/runs/47538507150/artifacts/15940925663) |
| 17 | 37.0 | [Скриншоты и результат](https://github.com/grigorywork/NoteLS/actions/runs/47535189469/artifacts/15940362396) |
| 17 QPR1 | 37.1 | [Скриншоты и результат](https://github.com/grigorywork/NoteLS/actions/runs/47538923048/artifacts/15940372768) |
| 17 QPR2 | 37.2 | [Скриншоты и результат](https://github.com/grigorywork/NoteLS/actions/runs/47538923048/artifacts/15941106605) |

На Android 12 успешно проверены стандартный образ и образ с Google API. При одном из повторных холодных запусков Android задержал отправку события обновления виджета в очереди системных рассылок. Та же сетка заполнилась сама примерно через 27 секунд после добавления. [Успешный прогон Google API](https://github.com/grigorywork/NoteLS/actions/runs/47537869211/artifacts/15940213294) · [Прогон с задержкой и журналом системы](https://github.com/grigorywork/NoteLS/actions/runs/47538966790/job/145732671830)

Для квартальных образов Android 16 и 17 проверена фактическая версия SDK из свойства `ro.build.version.sdk_full`. Первые прогоны этих образов остановились на чтении версии перед установкой приложения. [Исходная матрица](https://github.com/grigorywork/NoteLS/actions/runs/47535189469)
