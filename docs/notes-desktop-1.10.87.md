# NoteLS 1.10.87 для Windows и Fedora

- Windows x64. [EXE в ZIP](https://github.com/grigorywork/NoteLS/actions/runs/47852845914/artifacts/16073443767) · [MSI в ZIP](https://github.com/grigorywork/NoteLS/actions/runs/47852845914/artifacts/16074522397)
- Fedora x86_64. [RPM в ZIP](https://github.com/grigorywork/NoteLS/actions/runs/47855398338/artifacts/16075877159)

Фото открываются над текстом. Ширину можно менять прямо в редакторе. Размер хранится в метаданных снимка, исходный файл сохраняется. Таблицы открываются под текстом. Кнопка «Таблица» подсвечивается, если в заметке есть таблица. Цвет фона виден и в редакторе, и на главной. [Окно Windows](https://github.com/grigorywork/NoteLS/actions/runs/47855779786/artifacts/16075873905) · [Окно Fedora](https://github.com/grigorywork/NoteLS/actions/runs/47856880431/artifacts/16075862444)

В «Матовом стекле» боковая панель, меню и диалоги закрывают текст под ними. В меню «Действия» можно создать заметку из текста в буфере обмена. Рядом с командой добавления рисунка появился карандаш. Перенос, копирование и еженедельные копии доступны через значок календаря.

Компактный список рисует карточки без слоя обрезки и подготавливает меню при первом открытии. Поиск по длинным заметкам выполняется в фоновом потоке.

## Проверки

- На Windows Server 2022 прошли 33 теста. EXE обновил NoteLS 1.10.84 и открыл прежнюю библиотеку. [Сборка и тесты](https://github.com/grigorywork/NoteLS/actions/runs/47852845914/artifacts/16074043232)
- На Fedora прошли 33 теста. RPM запущен через штатный ярлык на Fedora 44 и 45. Обновление с 1.10.86 и сохранение размера фото после перезапуска проверены на Fedora 44. [Fedora 44](https://github.com/grigorywork/NoteLS/actions/runs/47855398338/artifacts/16076646795) · [Fedora 45](https://github.com/grigorywork/NoteLS/actions/runs/47855398338/artifacts/16076173447)
- В нативных тестах Windows и Fedora зашифрованный обмен передал 116 записей (75,2 МиБ текста). Обмен настольного кода с подписанным Android 1.10.92 проверен вручную и автоматически на эмуляторе Android 15 с настольным процессом на Linux. [Обмен с Android](https://github.com/grigorywork/NoteLS/actions/runs/47852845914/artifacts/16075452500)
- Выбранный размер фото, ячейки, размеры строк и столбцов, цвет заметки и вложения проверены после повторного открытия библиотеки. [Windows](https://github.com/grigorywork/NoteLS/actions/runs/47855779786/artifacts/16075873905) · [Fedora](https://github.com/grigorywork/NoteLS/actions/runs/47856880431/artifacts/16075862444)

Исходный коммит `46b4becdae354150e6f9309cb8d4a39adeb21c91`. SHA-256 файлов в ZIP приведены ниже.

| Файл | SHA-256 |
| --- | --- |
| `NoteLS-1.10.87.exe` | `728e3599a58e96ee555ade3b58613db40f8747c94833405fe61f77747c8f9280` |
| `NoteLS-1.10.87.msi` | `b4fde87afc190ff12f1b021f571b89580d74f98d55f30f2b33dc2eb0873b2162` |
| `notels-1.10.87-1.x86_64.rpm` | `d319bc0b4605b5f0d9a2bfceadf34f28cbc2151ad4538ff2b78440b743f38f68` |
