# NoteLS 1.10.90 для Android

В теме «Матовое стекло» непрозрачный фон получили боковая панель, выпадающие меню и панели поверх заметки. В меню добавления у рисунка появился значок карандаша. Значок календаря в шапке редактора открывает календарь и действия с датой записи.

На главной снижена нагрузка при прокрутке карточек. Поиск по заголовкам и тексту ускорился для запросов с датами и номерами. В испытании с 10 700 длинными заметками запрос из букв оставался медленным, а на эмуляторах сохранялись задержки кадров. [Аудит и сравнение времени](audits/notels-1.10.90-maintenance-2026-12-06.md)

## Проверки выпуска

Версия 1.10.90, код 111, Room 24. Коммит `9b8ca39eee60e2ee56604c7fc8b6a7072e332f13`. SHA-256 APK `ca34ba8d445580fcd5b66c7e066cfeb2d36f0a9d502a655dae49e99e54a55c49`. [Подписанный APK в ZIP](https://github.com/grigorywork/NoteLS/actions/runs/47682950002/artifacts/16001544288)

- Прошли 1 380 тестов. Android Lint завершился без ошибок. [Полная проверка](https://github.com/grigorywork/NoteLS/actions/runs/47677923040)
- После исправления доставки обновлений доски в UI три повтора прошли все 42 проверки, включая сохранение аналитики и позиции карточки. [Проверки доски](https://github.com/grigorywork/NoteLS/actions/runs/47676300331/artifacts/15999416447)
- На Android 15 установка поверх оригинальной 1.10.89 сохранила заметку, встроенные фото и таблицу, тему, ярлык и месячный виджет с прозрачностью 35%. [Обновление](https://github.com/grigorywork/NoteLS/actions/runs/47682950002/artifacts/16001843072)
- Внешний вид меню в светлом и тёмном режиме проверен на подписанном APK. [Android 9](https://github.com/grigorywork/NoteLS/actions/runs/47683635615/artifacts/16001518813) · [Android 15](https://github.com/grigorywork/NoteLS/actions/runs/47683635615/artifacts/16001879155)
- На мятной карточке главного экрана контраст текста и даты составил 5,99:1 на Android 9 и 6,03:1 на Android 15. У кнопки оформления ячеек отдельное имя для TalkBack.
- Запуск, отправка текста и работа месячного виджета после завершения процесса подтверждены на 15 эмуляторных образах от Android 8.0 до Android 17. [Основная матрица](https://github.com/grigorywork/NoteLS/actions/runs/47684200250) · [Android 12L](https://github.com/grigorywork/NoteLS/actions/runs/47685168915/artifacts/16003125943)
- В дополнительном прогоне Android 12L с Google APIs начальное обновление виджета оставалось в очереди системы. Сетка из 35 дней появилась на том же виджете примерно через 27 секунд и сохранилась после завершения процесса. [Наблюдение](https://github.com/grigorywork/NoteLS/actions/runs/47685763644/artifacts/16002049508)
- Повторный тест подписанного APK включал 10 700 заметок, 21 400 изображений, 10 700 голосовых записей и таблицы. [Android 9](https://github.com/grigorywork/NoteLS/actions/runs/47683635615/artifacts/16002129868) · [Android 15](https://github.com/grigorywork/NoteLS/actions/runs/47685095355/artifacts/16003390974)
- За два активных часа аудита прошли 149 504 проверки в 20 группах. [Аудит](https://github.com/grigorywork/NoteLS/actions/runs/47651028474)
- За два активных часа после исправлений прошли 124 903 проверки в 21 группе. [Прогон исправлений](https://github.com/grigorywork/NoteLS/actions/runs/47683506690)
- Результаты 32 основных сценариев и 214 оригинальных снимков сверены с одним подписанным APK. [Android 9](https://github.com/grigorywork/NoteLS/actions/runs/47692136081/artifacts/16006092198) · [Поиск, рисунки и виджеты на Android 15](https://github.com/grigorywork/NoteLS/actions/runs/47688583414/artifacts/16004861958) · [Доска Android 15](https://github.com/grigorywork/NoteLS/actions/runs/47691579582/artifacts/16005960013) · [Календарь, рабочее пространство, отправка текста и кнопка «Назад» на Android 15](https://github.com/grigorywork/NoteLS/actions/runs/47694075093/artifacts/16006087515)
- [Контрольные проверки APK](https://github.com/grigorywork/NoteLS/actions/runs/47683596339/artifacts/16002124738)

## Нагрузка на 10 700 заметках

Подписанные версии 1.10.89 и 1.10.90 проверены на одном наборе данных. На эмуляторах установленное приложение с набором занимало 2,96–3,09 ГБ.

| Показатель | Android 9 | Android 15 |
| --- | ---: | ---: |
| Поиск фразы с номером в конце заметки | 14,15 → 5,99 с | 9,73 → 8,63 с |
| ОЗУ при открытой длинной заметке с двумя фото | 126,3 → 125,8 МиБ | 105,0 → 113,4 МиБ |
| Процессорное время за три минуты фона | 5,85 → 1,21 с | 1,39 → 0,02 с |

Расход батареи телефона не измерялся. В архиве Android 15 есть расчётная оценка BatteryStats эмулятора. [Android 9](https://github.com/grigorywork/NoteLS/actions/runs/47683635615/artifacts/16002129868) · [Android 15](https://github.com/grigorywork/NoteLS/actions/runs/47685095355/artifacts/16003390974)

## Значок в меню «Поделиться»

После выбора «Листа с галочкой» Android 9 показывает его и в списке приложений, и в меню отправки. Проверенный Android 15 оставляет в системном меню значок приложения «Градиент», при этом отправка открывает NoteLS через выбранный ярлык. Стандартное меню Android 15 берёт отдельный значок ярлыка только у приложений с системным разрешением. [Снимки Android 15](https://github.com/grigorywork/NoteLS/actions/runs/47694075093/artifacts/16006087515) · [Код меню Android](https://android.googlesource.com/platform/packages/modules/IntentResolver/+/refs/tags/android-15.0.0_r1/java/src/com/android/intentresolver/TargetPresentationGetter.java#99)

## Поиск по буквам

Отдельный прототип индекса SQLite на Android 9 и 15 ускорил запросы по редким русским и английским фразам до 4–10 мс на уровне базы. Индекс занимал около 48 МБ и строился за 24–29 секунд. Частая фраза с совпадениями во всех заметках обрабатывалась примерно столько же, сколько при обычном поиске. Эти результаты относятся к прототипу. [Замеры Android](https://github.com/grigorywork/NoteLS/actions/runs/47683795956)
