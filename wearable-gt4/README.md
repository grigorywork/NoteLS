# NoteLS Lite — Huawei WATCH GT 4

0.1.0 / исходный прототип, API 10, FA + JS. Отдельная ветка; Android Gradle и подпись не меняются.

Ввод: выбрать группу букв, затем букву; RU/EN/123, регистр, пробел, удаление последнего символа. Заметки и задачи можно создавать, открывать, редактировать, удалять с подтверждением; у задач есть отметка выполнения. Локальные две чередующиеся JSON-копии, проверка после записи. Лимит прототипа: 8 записей суммарно, 160 символов на запись, 4 KiB на снимок. Данные не шифруются, черновик сохраняется только по ✓. Не использовать для секретных заметок.

## Сборка
В DevEco Studio с HarmonyOS SDK API 10 создать Lite Wearable / Empty Feature Ability (FA, JS), bundle com.notessync.wearable. Перенести файлы entry/src/main/js/default и согласовать config.json с шаблоном; оставить сгенерированный media/icon либо заменить фирменным. Не переносить Android keystore. Проект здесь — исходники для шаблона, не полный сборочный проект. Проверить preview, затем подписать Huawei debug HAP с зарегистрированным устройством и установить согласно инструкции Huawei через совместимый телефон и DevEco Assistant.

## Не реализовано / не проверено
Синхронизация через Wear Engine, блокноты, календарь, уведомления, голосовой ввод, системная IME, Android bridge, интеграция с NoteLS и защищёнными блокнотами. Не компилировалось SDK, не проверялось на физическом GT 4. Русские глифы и обработка кнопок требуют проверки. Не выдавать за установочный релиз.

Документация: https://developer.huawei.com/consumer/en/doc/lite-wearable-guides/lite-wearable-bpta-guide/ ; https://developer.huawei.com/consumer/en/doc/doccenter-references/api/js-apis-system-file/ ; https://developer.huawei.com/consumer/cn/doc/harmonyos-faqs/app-debugging-faq-0005/
